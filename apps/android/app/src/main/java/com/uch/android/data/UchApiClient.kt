package com.uch.android.data

import com.uch.android.core.E2eeCrypto
import com.uch.android.core.UchCoreUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class RemoteShare(
    val id: String,
    val title: String,
    val status: String,
    val mode: String,
    val downloadAllowed: Boolean,
    val maxDownloads: Int?,
    val viewCount: Int,
    val downloadCount: Int,
    val viewerUrl: String,
)

data class RemoteAnalytics(
    val qualifiedOpens: Int,
    val estimatedVisitors: Int,
    val downloadStarts: Int,
    val downloadCompletions: Int,
    val botsExcluded: Int,
)

class UchApiClient(private val vault: UchVaultDb) {

    private fun request(
        path: String,
        method: String = "GET",
        jsonBody: JSONObject? = null,
        rawBytes: ByteArray? = null,
        idempotencyKey: String? = null,
    ): JSONObject {
        val url = URL("${vault.apiOrigin}$path")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8000
            readTimeout = 15000
            vault.sessionToken?.let { setRequestProperty("Authorization", "Bearer $it") }
            idempotencyKey?.let { setRequestProperty("Idempotency-Key", it) }
            if (rawBytes != null) {
                setRequestProperty("Content-Type", "application/octet-stream")
                doOutput = true
            } else if (jsonBody != null) {
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
            }
        }
        try {
            if (rawBytes != null) {
                conn.outputStream.use { it.write(rawBytes) }
            } else if (jsonBody != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(jsonBody.toString()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.readText().orEmpty()
            val parsed = if (text.startsWith("{")) JSONObject(text) else JSONObject()
            if (code !in 200..299) {
                throw IllegalStateException(parsed.optString("message", "HTTP $code error"))
            }
            return parsed
        } finally {
            conn.disconnect()
        }
    }

    suspend fun signIn(email: String, deviceName: String): String = withContext(Dispatchers.IO) {
        val res = request(
            "/v1/auth/session",
            method = "POST",
            jsonBody = JSONObject().apply {
                put("email", email.trim())
                put("device_name", deviceName)
                put("platform", "android")
            }
        )
        val token = res.getString("session_token")
        vault.sessionToken = token
        vault.accountEmail = res.getJSONObject("account").getString("email")
        token
    }

    suspend fun syncItem(item: LocalItem): String = withContext(Dispatchers.IO) {
        if (item.cloudObjectId != null) return@withContext item.cloudObjectId
        val ver = item.activeVersion ?: error("No version bytes")
        val bytes = vault.readBlobBytes(ver)
        val init = request(
            "/v1/uploads",
            method = "POST",
            idempotencyKey = "and_upl_${item.id}_${ver.id}",
            jsonBody = JSONObject().apply {
                put("filename", item.title)
                put("declared_mime", ver.mime)
                put("expected_bytes", bytes.size)
                put("title", item.title)
            }
        )
        val uploadId = init.getString("upload_id")
        request("/v1/uploads/$uploadId/parts/1", method = "PUT", rawBytes = bytes)
        val fin = request(
            "/v1/uploads/$uploadId/finalize",
            method = "POST",
            idempotencyKey = "and_fin_$uploadId",
            jsonBody = JSONObject().put("title", item.title)
        )
        val cloudId = fin.getJSONObject("object").getString("id")
        vault.markSynced(item.id, cloudId)
        cloudId
    }

    suspend fun createAndPublishShare(
        item: LocalItem,
        mode: String = "anyone_with_link",
        password: String? = null,
        downloadAllowed: Boolean = true,
        maxDownloads: Int? = null,
    ): RemoteShare = withContext(Dispatchers.IO) {
        val cloudId = syncItem(item)
        val body = JSONObject().apply {
            put("title", item.title)
            put("object_ids", JSONArray(listOf(cloudId)))
            put("mode", mode)
            if (!password.isNullOrBlank()) put("password", password)
            put("download_allowed", downloadAllowed)
            if (maxDownloads != null) put("max_downloads", maxDownloads)
        }
        val created = request("/v1/shares", method = "POST", jsonBody = body)
        val shareId = created.getString("id")
        val pub = request("/v1/shares/$shareId/publish", method = "POST", jsonBody = JSONObject())
        RemoteShare(
            id = shareId,
            title = item.title,
            status = pub.getString("status"),
            mode = mode,
            downloadAllowed = downloadAllowed,
            maxDownloads = maxDownloads,
            viewCount = 0,
            downloadCount = 0,
            viewerUrl = pub.getString("viewer_url"),
        )
    }

    suspend fun listShares(): List<RemoteShare> = withContext(Dispatchers.IO) {
        val res = request("/v1/shares")
        val arr = res.optJSONArray("shares") ?: JSONArray()
        (0 until arr.length()).map { idx ->
            val o = arr.getJSONObject(idx)
            RemoteShare(
                id = o.getString("id"),
                title = o.getString("title"),
                status = o.getString("status"),
                mode = o.getString("mode"),
                downloadAllowed = o.optInt("download_allowed", 1) == 1,
                maxDownloads = if (o.isNull("max_downloads")) null else o.optInt("max_downloads"),
                viewCount = o.optInt("view_count", 0),
                downloadCount = o.optInt("download_count", 0),
                viewerUrl = o.getString("viewer_url"),
            )
        }
    }

    suspend fun revokeShare(shareId: String): Unit = withContext(Dispatchers.IO) {
        request("/v1/shares/$shareId/revoke", method = "POST", jsonBody = JSONObject())
    }

    suspend fun fetchAnalytics(shareId: String): RemoteAnalytics = withContext(Dispatchers.IO) {
        val res = request("/v1/shares/$shareId/analytics")
        val s = res.getJSONObject("summary")
        RemoteAnalytics(
            qualifiedOpens = s.optInt("qualified_opens", 0),
            estimatedVisitors = s.optInt("estimated_visitors", 0),
            downloadStarts = s.optInt("download_starts", 0),
            downloadCompletions = s.optInt("observable_download_completions", 0),
            botsExcluded = s.optInt("bot_prefetch_excluded", 0),
        )
    }

    suspend fun createTransferCode(item: LocalItem): String = withContext(Dispatchers.IO) {
        val cloudId = syncItem(item)
        val res = request(
            "/v1/transfers",
            method = "POST",
            jsonBody = JSONObject().apply {
                put("object_id", cloudId)
                put("channel", "one_time_code")
                put("ttl_minutes", 15)
            }
        )
        res.getString("pairing_code")
    }

    suspend fun claimTransferCode(code: String): LocalItem = withContext(Dispatchers.IO) {
        val res = request(
            "/v1/transfers/claim",
            method = "POST",
            jsonBody = JSONObject().put("pairing_code", code.trim())
        )
        val bytes = android.util.Base64.decode(res.getString("data_b64"), android.util.Base64.DEFAULT)
        vault.ingestBytes(
            title = res.getString("title"),
            bytes = bytes,
            filenameHint = res.getString("title"),
            sourceType = "one_time_transfer"
        )
    }

    suspend fun createAndPublishCollectionShare(
        title: String,
        items: List<LocalItem>,
        notes: List<String>,
        mode: String = "anyone_with_link",
    ): RemoteShare = withContext(Dispatchers.IO) {
        val colItems = JSONArray()
        for (it in items) {
            val cloudId = syncItem(it)
            colItems.put(JSONObject().apply {
                put("item_kind", "content")
                put("object_id", cloudId)
            })
        }
        for (note in notes) {
            if (note.isNotBlank()) {
                colItems.put(JSONObject().apply {
                    put("item_kind", "note")
                    put("note_sanitized", note.trim())
                })
            }
        }
        val col = request(
            "/v1/collections",
            method = "POST",
            jsonBody = JSONObject().apply {
                put("title", title)
                put("items", colItems)
            }
        )
        val colId = col.getString("id")
        val share = request(
            "/v1/shares",
            method = "POST",
            jsonBody = JSONObject().apply {
                put("share_type", "collection")
                put("title", title)
                put("collection_id", colId)
                put("mode", mode)
            }
        )
        val shareId = share.getString("id")
        val pub = request("/v1/shares/$shareId/publish", method = "POST", jsonBody = JSONObject())
        RemoteShare(
            id = shareId,
            title = title,
            status = pub.getString("status"),
            mode = mode,
            downloadAllowed = true,
            maxDownloads = null,
            viewCount = 0,
            downloadCount = 0,
            viewerUrl = pub.getString("viewer_url"),
        )
    }

    suspend fun listWorkspaces(): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val res = request("/v1/workspaces")
        val arr = res.optJSONArray("workspaces") ?: JSONArray()
        (0 until arr.length()).map { i ->
            val w = arr.getJSONObject(i)
            w.getString("name") to w.getString("role")
        }
    }

    suspend fun createWorkspace(name: String): Unit = withContext(Dispatchers.IO) {
        request("/v1/workspaces", method = "POST", jsonBody = JSONObject().put("name", name.trim()))
    }

    suspend fun pushEncryptedSyncSnapshot(item: LocalItem): String = withContext(Dispatchers.IO) {
        val devices = request("/v1/devices").optJSONArray("devices")
        val devId = if (devices != null && devices.length() > 0) devices.getJSONObject(0).getString("id") else error("No enrolled device")
        val ver = item.activeVersion ?: error("No active version")
        val masterKey = vault.getOrCreateE2eeMasterKey()
        val plaintext = JSONObject().apply {
            put("title", item.title)
            put("mime", ver.mime)
            put("bytes", ver.bytes)
            put("hash", ver.hashSha256)
        }.toString().toByteArray(Charsets.UTF_8)
        val env = E2eeCrypto.encrypt(masterKey, plaintext, "${item.id}|${ver.id}")
        val mut = JSONObject().apply {
            put("id", UchCoreUtils.opaqueId("mut"))
            put("object_id", item.id)
            put("operation", "upsert")
            put("base_revision", 0)
            put("tombstone", false)
            put("payload_enc_b64", "${env.ivB64}.${env.ciphertextB64}")
        }
        request(
            "/v1/sync/mutations",
            method = "POST",
            idempotencyKey = "sync_${item.id}_${ver.id}",
            jsonBody = JSONObject().apply {
                put("device_id", devId)
                put("mutations", JSONArray(listOf(mut)))
            }
        )
        "Encrypted E2EE snapshot pushed (server stores ciphertext only)"
    }
}
