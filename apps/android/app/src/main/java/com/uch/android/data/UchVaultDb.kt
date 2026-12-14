package com.uch.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.media.MediaMetadataRetriever
import android.util.Base64
import com.uch.android.core.E2eeCrypto
import com.uch.android.core.LinkPreview
import com.uch.android.core.UchCoreUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant

data class LocalVersion(
    val id: String,
    val objectId: String,
    val parentVersionIds: List<String>,
    val mime: String,
    val bytes: Long,
    val hashSha256: String,
    val kind: String,
    val blobPath: String,
    val notes: String?,
    val createdAt: String,
)

data class LocalItem(
    val id: String,
    val cloudObjectId: String?,
    val title: String,
    val logicalType: String,
    val sourceType: String,
    val isPinned: Boolean,
    val state: String, // ready | trashed | quarantined
    val storageLocation: String, // local_only | synced
    val originalVersionId: String,
    val currentVersionId: String,
    val htmlText: String?,
    val linkPreview: LinkPreview?,
    val mediaDurationMs: Long?,
    val createdAt: String,
    val updatedAt: String,
    val versions: List<LocalVersion>,
) {
    val activeVersion: LocalVersion?
        get() = versions.find { it.id == currentVersionId } ?: versions.firstOrNull()
}

data class LocalSnippet(
    val id: String,
    val title: String,
    val bodyTemplate: String,
    val updatedAt: String,
)

data class IngestResult(
    val item: LocalItem,
    val deduplicated: Boolean,
)

class UchVaultDb(private val context: Context) :
    SQLiteOpenHelper(context, "uch_vault.db", null, 2) {

    private val vaultDir: File = File(context.filesDir, "vault").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("uch_prefs", Context.MODE_PRIVATE)
    private val ingestLock = Any()

    init {
        // Clean up any historical duplicates created before v0.3.2
        runCatching { deduplicateExistingItems() }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE local_objects (
                id TEXT PRIMARY KEY,
                cloud_object_id TEXT,
                title TEXT NOT NULL,
                logical_type TEXT NOT NULL,
                source_type TEXT NOT NULL,
                is_pinned INTEGER NOT NULL DEFAULT 0,
                state TEXT NOT NULL,
                storage_location TEXT NOT NULL,
                original_version_id TEXT NOT NULL,
                current_version_id TEXT NOT NULL,
                html_text TEXT,
                link_preview_json TEXT,
                media_duration_ms INTEGER,
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE local_versions (
                id TEXT PRIMARY KEY,
                object_id TEXT NOT NULL REFERENCES local_objects(id) ON DELETE CASCADE,
                parent_version_ids TEXT NOT NULL,
                mime TEXT NOT NULL,
                bytes INTEGER NOT NULL,
                hash_sha256 TEXT NOT NULL,
                kind TEXT NOT NULL,
                blob_path TEXT NOT NULL,
                notes TEXT,
                created_at TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE local_snippets (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                body_template TEXT NOT NULL,
                updated_at TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE local_objects ADD COLUMN html_text TEXT")
            db.execSQL("ALTER TABLE local_objects ADD COLUMN link_preview_json TEXT")
            db.execSQL("ALTER TABLE local_objects ADD COLUMN media_duration_ms INTEGER")
        }
    }

    var isCapturePaused: Boolean
        get() = prefs.getBoolean("capture_paused", false)
        set(value) = prefs.edit().putBoolean("capture_paused", value).apply()

    var isVaultLocked: Boolean
        get() = prefs.getBoolean("vault_locked", false)
        set(value) = prefs.edit().putBoolean("vault_locked", value).apply()

    var autoFetchLinkPreviews: Boolean
        get() = prefs.getBoolean("auto_link_previews", true)
        set(value) = prefs.edit().putBoolean("auto_link_previews", value).apply()

    var apiOrigin: String
        get() = prefs.getString("api_origin", "http://10.0.2.2:4000") ?: "http://10.0.2.2:4000"
        set(value) = prefs.edit().putString("api_origin", value.trimEnd('/')).apply()

    var sessionToken: String?
        get() = prefs.getString("session_token", null)
        set(value) = prefs.edit().putString("session_token", value).apply()

    var accountEmail: String?
        get() = prefs.getString("account_email", null)
        set(value) = prefs.edit().putString("account_email", value).apply()

    var e2eeEnabled: Boolean
        get() = prefs.getBoolean("e2ee_enabled", true)
        set(value) = prefs.edit().putBoolean("e2ee_enabled", value).apply()

    fun getOrCreateE2eeMasterKey(): ByteArray {
        val existing = prefs.getString("e2ee_master_b64", null)
        if (existing != null) return Base64.decode(existing, Base64.NO_WRAP)
        val generated = E2eeCrypto.generateMasterKey()
        prefs.edit().putString("e2ee_master_b64", Base64.encodeToString(generated, Base64.NO_WRAP)).apply()
        return generated
    }

    fun getFormattedRecoveryKey(): String = E2eeCrypto.formatRecoveryKey(getOrCreateE2eeMasterKey())

    // Loop & unchanged-clipboard deduplication across focus/listener callbacks (IN-12, IN-19)
    @Volatile
    private var lastWrittenHashCache: String? = null
    @Volatile
    private var lastWrittenAtMsCache: Long = 0L
    @Volatile
    private var lastObservedSigCache: String? = null

    private var lastWrittenHash: String?
        get() = lastWrittenHashCache ?: prefs.getString("last_written_hash", null)
        set(v) {
            lastWrittenHashCache = v
            prefs.edit().putString("last_written_hash", v).apply()
        }

    private var lastWrittenAtMs: Long
        get() = if (lastWrittenAtMsCache > 0L) lastWrittenAtMsCache else prefs.getLong("last_written_ms", 0L)
        set(v) {
            lastWrittenAtMsCache = v
            prefs.edit().putLong("last_written_ms", v).apply()
        }

    var lastObservedClipSignature: String?
        get() = lastObservedSigCache ?: prefs.getString("last_obs_clip_sig", null)
        set(v) {
            lastObservedSigCache = v
            prefs.edit().putString("last_obs_clip_sig", v).apply()
        }

    fun markInternalClipboardWrite(bytes: ByteArray) {
        lastWrittenHash = UchCoreUtils.sha256Hex(bytes)
        lastWrittenAtMs = System.currentTimeMillis()
    }

    fun markInternalClipboardWrite(text: String) {
        markInternalClipboardWrite(text.toByteArray(Charsets.UTF_8))
    }

    fun isSelfGeneratedClipboardWrite(bytes: ByteArray): Boolean {
        val h = UchCoreUtils.sha256Hex(bytes)
        return h == lastWrittenHash && (System.currentTimeMillis() - lastWrittenAtMs) < 10_000L
    }

    fun isSelfGeneratedClipboardWrite(text: String): Boolean =
        isSelfGeneratedClipboardWrite(text.toByteArray(Charsets.UTF_8))

    fun readBlobBytes(version: LocalVersion): ByteArray {
        val file = File(vaultDir, version.blobPath)
        return if (file.exists()) file.readBytes() else ByteArray(0)
    }

    fun getBlobFile(version: LocalVersion): File = File(vaultDir, version.blobPath)

    fun listItems(includeTrashed: Boolean = false): List<LocalItem> {
        val items = mutableListOf<LocalItem>()
        val db = readableDatabase
        val where = if (includeTrashed) "state != 'deleted'" else "state != 'deleted' AND state != 'trashed'"
        db.rawQuery(
            "SELECT * FROM local_objects WHERE $where ORDER BY is_pinned DESC, updated_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(c.getColumnIndexOrThrow("id"))
                val versions = loadVersions(db, id)
                val durIdx = c.getColumnIndexOrThrow("media_duration_ms")
                items.add(
                    LocalItem(
                        id = id,
                        cloudObjectId = c.getString(c.getColumnIndexOrThrow("cloud_object_id")),
                        title = c.getString(c.getColumnIndexOrThrow("title")),
                        logicalType = c.getString(c.getColumnIndexOrThrow("logical_type")),
                        sourceType = c.getString(c.getColumnIndexOrThrow("source_type")),
                        isPinned = c.getInt(c.getColumnIndexOrThrow("is_pinned")) == 1,
                        state = c.getString(c.getColumnIndexOrThrow("state")),
                        storageLocation = c.getString(c.getColumnIndexOrThrow("storage_location")),
                        originalVersionId = c.getString(c.getColumnIndexOrThrow("original_version_id")),
                        currentVersionId = c.getString(c.getColumnIndexOrThrow("current_version_id")),
                        htmlText = c.getString(c.getColumnIndexOrThrow("html_text")),
                        linkPreview = LinkPreview.fromJson(c.getString(c.getColumnIndexOrThrow("link_preview_json"))),
                        mediaDurationMs = if (c.isNull(durIdx)) null else c.getLong(durIdx),
                        createdAt = c.getString(c.getColumnIndexOrThrow("created_at")),
                        updatedAt = c.getString(c.getColumnIndexOrThrow("updated_at")),
                        versions = versions,
                    )
                )
            }
        }
        return items
    }

    private fun loadVersions(db: SQLiteDatabase, objectId: String): List<LocalVersion> {
        val out = mutableListOf<LocalVersion>()
        db.rawQuery(
            "SELECT * FROM local_versions WHERE object_id = ? ORDER BY created_at ASC",
            arrayOf(objectId)
        ).use { c ->
            while (c.moveToNext()) {
                val parentsArr = JSONArray(c.getString(c.getColumnIndexOrThrow("parent_version_ids")))
                val parents = (0 until parentsArr.length()).map { parentsArr.getString(it) }
                out.add(
                    LocalVersion(
                        id = c.getString(c.getColumnIndexOrThrow("id")),
                        objectId = objectId,
                        parentVersionIds = parents,
                        mime = c.getString(c.getColumnIndexOrThrow("mime")),
                        bytes = c.getLong(c.getColumnIndexOrThrow("bytes")),
                        hashSha256 = c.getString(c.getColumnIndexOrThrow("hash_sha256")),
                        kind = c.getString(c.getColumnIndexOrThrow("kind")),
                        blobPath = c.getString(c.getColumnIndexOrThrow("blob_path")),
                        notes = c.getString(c.getColumnIndexOrThrow("notes")),
                        createdAt = c.getString(c.getColumnIndexOrThrow("created_at")),
                    )
                )
            }
        }
        return out
    }

    private fun probeMediaDurationMs(file: File, mime: String): Long? {
        if (!mime.startsWith("audio/") && !mime.startsWith("video/")) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun findReadyObjectIdByHashes(hashes: List<String>): String? {
        if (hashes.isEmpty()) return null
        val placeholders = hashes.joinToString(",") { "?" }
        readableDatabase.rawQuery(
            """
            SELECT o.id FROM local_objects o
            JOIN local_versions v ON v.id = o.current_version_id OR v.id = o.original_version_id
            WHERE o.state NOT IN ('deleted', 'trashed') AND v.hash_sha256 IN ($placeholders)
            ORDER BY o.updated_at DESC
            LIMIT 1
            """.trimIndent(),
            hashes.toTypedArray(),
        ).use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return null
    }

    /**
     * Merges any existing non-trashed duplicate items sharing the same active content SHA-256
     * (keeping the pinned / synced / preview-enriched / most-recent item) and removes orphaned blobs.
     */
    fun deduplicateExistingItems(): Int = synchronized(ingestLock) {
        val ready = listItems(includeTrashed = false)
        val byHash = ready.mapNotNull { item ->
            val h = item.activeVersion?.hashSha256 ?: return@mapNotNull null
            h to item
        }.groupBy({ it.first }, { it.second })

        var removed = 0
        writableDatabase.beginTransaction()
        try {
            for ((_, group) in byHash) {
                if (group.size <= 1) continue
                val sorted = group.sortedWith(
                    compareByDescending<LocalItem> { it.isPinned }
                        .thenByDescending { it.cloudObjectId != null }
                        .thenByDescending { it.linkPreview?.title != null }
                        .thenByDescending { !it.htmlText.isNullOrBlank() }
                        .thenByDescending { it.versions.size }
                        .thenByDescending { it.updatedAt }
                )
                val survivor = sorted.first()
                val bestHtml = survivor.htmlText ?: sorted.firstNotNullOfOrNull { it.htmlText }
                val bestPreview = survivor.linkPreview?.takeIf { !it.title.isNullOrBlank() }
                    ?: sorted.firstNotNullOfOrNull { it.linkPreview?.takeIf { lp -> !lp.title.isNullOrBlank() } }
                    ?: survivor.linkPreview

                val survivorValues = ContentValues().apply {
                    if (bestHtml != null && survivor.htmlText == null) put("html_text", bestHtml)
                    if (bestPreview != null && survivor.linkPreview?.title == null && bestPreview.title != null) {
                        put("link_preview_json", bestPreview.toJsonString())
                        put("title", bestPreview.title.take(120))
                    }
                }
                if (survivorValues.size() > 0) {
                    writableDatabase.update("local_objects", survivorValues, "id = ?", arrayOf(survivor.id))
                }

                for (dup in sorted.drop(1)) {
                    writableDatabase.delete("local_objects", "id = ?", arrayOf(dup.id))
                    removed++
                }
            }
            writableDatabase.setTransactionSuccessful()
        } finally {
            writableDatabase.endTransaction()
        }

        if (removed > 0) {
            pruneUnreferencedBlobs()
        }
        removed
    }

    private fun pruneUnreferencedBlobs() {
        val referenced = mutableSetOf<String>()
        readableDatabase.rawQuery("SELECT blob_path FROM local_versions", null).use { c ->
            while (c.moveToNext()) referenced.add(c.getString(0))
        }
        vaultDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name !in referenced) {
                runCatching { file.delete() }
            }
        }
    }

    fun ingestBytesWithStatus(
        title: String,
        bytes: ByteArray,
        filenameHint: String,
        sourceType: String,
        declaredMimeHint: String? = null,
    ): IngestResult = synchronized(ingestLock) {
        val mimeInfo = UchCoreUtils.detectMimeFromBytes(bytes, filenameHint)
        val effectiveMime = if (mimeInfo.detectedMime == "application/octet-stream" && !declaredMimeHint.isNullOrBlank()) {
            declaredMimeHint
        } else {
            mimeInfo.detectedMime
        }
        val effectiveLogical = when {
            effectiveMime == "image/gif" -> "image"
            effectiveMime.startsWith("image/") -> "image"
            effectiveMime.startsWith("audio/") -> "audio"
            effectiveMime.startsWith("video/") -> "video"
            else -> mimeInfo.logicalType
        }

        val hash = UchCoreUtils.sha256Hex(bytes)
        val existingId = findReadyObjectIdByHashes(listOf(hash))
        if (existingId != null) {
            val now = Instant.now().toString()
            writableDatabase.update(
                "local_objects",
                ContentValues().apply { put("updated_at", now) },
                "id = ?",
                arrayOf(existingId),
            )
            return@synchronized IngestResult(
                item = listItems(includeTrashed = true).first { it.id == existingId },
                deduplicated = true,
            )
        }

        val objId = UchCoreUtils.opaqueId("acnt")
        val verId = UchCoreUtils.opaqueId("aver")
        val blobName = "${verId}_${UchCoreUtils.sanitizeFilename(filenameHint)}"
        val blobFile = File(vaultDir, blobName).apply { writeBytes(bytes) }
        val durationMs = probeMediaDurationMs(blobFile, effectiveMime)
        val now = Instant.now().toString()
        val state = if (mimeInfo.potentiallyUnsafe) "quarantined" else "ready"

        writableDatabase.beginTransaction()
        try {
            writableDatabase.insertOrThrow(
                "local_objects",
                null,
                ContentValues().apply {
                    put("id", objId)
                    put("title", UchCoreUtils.sanitizeFilename(title, filenameHint))
                    put("logical_type", effectiveLogical)
                    put("source_type", sourceType)
                    put("is_pinned", 0)
                    put("state", state)
                    put("storage_location", "local_only")
                    put("original_version_id", verId)
                    put("current_version_id", verId)
                    if (durationMs != null) put("media_duration_ms", durationMs)
                    put("created_at", now)
                    put("updated_at", now)
                }
            )
            writableDatabase.insertOrThrow(
                "local_versions",
                null,
                ContentValues().apply {
                    put("id", verId)
                    put("object_id", objId)
                    put("parent_version_ids", "[]")
                    put("mime", effectiveMime)
                    put("bytes", bytes.size.toLong())
                    put("hash_sha256", hash)
                    put("kind", "original")
                    put("blob_path", blobName)
                    put("notes", mimeInfo.notes)
                    put("created_at", now)
                }
            )
            writableDatabase.setTransactionSuccessful()
        } finally {
            writableDatabase.endTransaction()
        }
        return@synchronized IngestResult(
            item = listItems(includeTrashed = true).first { it.id == objId },
            deduplicated = false,
        )
    }

    fun ingestBytes(
        title: String,
        bytes: ByteArray,
        filenameHint: String,
        sourceType: String,
        declaredMimeHint: String? = null,
    ): LocalItem = ingestBytesWithStatus(title, bytes, filenameHint, sourceType, declaredMimeHint).item

    fun ingestTextWithStatus(
        title: String?,
        text: String,
        sourceType: String,
        forceSensitive: Boolean = false,
        htmlText: String? = null,
    ): IngestResult = synchronized(ingestLock) {
        if (!forceSensitive) {
            val scan = UchCoreUtils.detectSensitiveContent(text)
            if (scan.hasSensitiveContent) {
                throw SecurityException(
                    "Sensitive content detected (${scan.findings.joinToString { "${it.kind}:${it.maskedPreview}" }})"
                )
            }
        }
        val trimmed = text.trim()
        val canonicalText = trimmed.replace("\r\n", "\n")
        val isUrl = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(trimmed)
        val rawBytes = text.toByteArray(Charsets.UTF_8)
        val rawHash = UchCoreUtils.sha256Hex(rawBytes)
        val canonicalHash = UchCoreUtils.sha256Hex(canonicalText.toByteArray(Charsets.UTF_8))

        val existingId = findReadyObjectIdByHashes(listOf(rawHash, canonicalHash).distinct())
        if (existingId != null) {
            val now = Instant.now().toString()
            val existing = listItems(includeTrashed = true).first { it.id == existingId }
            val cv = ContentValues().apply {
                put("updated_at", now)
                if (!htmlText.isNullOrBlank() && existing.htmlText.isNullOrBlank()) {
                    put("html_text", htmlText)
                    if (existing.logicalType == "text") put("logical_type", "rich_text")
                }
            }
            writableDatabase.update("local_objects", cv, "id = ?", arrayOf(existingId))
            return@synchronized IngestResult(
                item = listItems(includeTrashed = true).first { it.id == existingId },
                deduplicated = true,
            )
        }

        val defaultPreview = if (isUrl) {
            val host = runCatching { java.net.URL(trimmed).host.removePrefix("www.") }.getOrDefault(trimmed)
            LinkPreview(url = trimmed, domain = host, title = null, description = null, imageUrl = null)
        } else null

        val resolvedTitle = title?.takeIf { it.isNotBlank() }
            ?: defaultPreview?.domain
            ?: trimmed.replace('\n', ' ').take(48)
        val storedBytes = if (isUrl) trimmed.toByteArray(Charsets.UTF_8) else rawBytes
        val storedHash = UchCoreUtils.sha256Hex(storedBytes)
        val objId = UchCoreUtils.opaqueId("acnt")
        val verId = UchCoreUtils.opaqueId("aver")
        val blobName = "${verId}_clip.txt"
        File(vaultDir, blobName).writeBytes(storedBytes)
        val now = Instant.now().toString()

        writableDatabase.beginTransaction()
        try {
            writableDatabase.insertOrThrow(
                "local_objects",
                null,
                ContentValues().apply {
                    put("id", objId)
                    put("title", resolvedTitle.ifBlank { "Text clip" })
                    put("logical_type", if (isUrl) "url" else if (!htmlText.isNullOrBlank()) "rich_text" else "text")
                    put("source_type", sourceType)
                    put("is_pinned", 0)
                    put("state", "ready")
                    put("storage_location", "local_only")
                    put("original_version_id", verId)
                    put("current_version_id", verId)
                    if (!htmlText.isNullOrBlank()) put("html_text", htmlText)
                    if (defaultPreview != null) put("link_preview_json", defaultPreview.toJsonString())
                    put("created_at", now)
                    put("updated_at", now)
                }
            )
            writableDatabase.insertOrThrow(
                "local_versions",
                null,
                ContentValues().apply {
                    put("id", verId)
                    put("object_id", objId)
                    put("parent_version_ids", "[]")
                    put("mime", if (isUrl) "text/uri-list" else "text/plain")
                    put("bytes", storedBytes.size.toLong())
                    put("hash_sha256", storedHash)
                    put("kind", "original")
                    put("blob_path", blobName)
                    put("created_at", now)
                }
            )
            writableDatabase.setTransactionSuccessful()
        } finally {
            writableDatabase.endTransaction()
        }
        return@synchronized IngestResult(
            item = listItems(includeTrashed = true).first { it.id == objId },
            deduplicated = false,
        )
    }

    fun ingestText(
        title: String?,
        text: String,
        sourceType: String,
        forceSensitive: Boolean = false,
        htmlText: String? = null,
    ): LocalItem = ingestTextWithStatus(title, text, sourceType, forceSensitive, htmlText).item

    fun updateLinkPreview(objectId: String, preview: LinkPreview) {
        writableDatabase.update(
            "local_objects",
            ContentValues().apply {
                put("link_preview_json", preview.toJsonString())
                if (!preview.title.isNullOrBlank()) put("title", preview.title.take(120))
                put("updated_at", Instant.now().toString())
            },
            "id = ?",
            arrayOf(objectId)
        )
    }

    fun addDerivedVersion(
        objectId: String,
        parentVersionId: String,
        bytes: ByteArray,
        mime: String,
        notes: String,
    ): LocalItem {
        val verId = UchCoreUtils.opaqueId("aver")
        val hash = UchCoreUtils.sha256Hex(bytes)
        val blobName = "${verId}_derived"
        File(vaultDir, blobName).writeBytes(bytes)
        val now = Instant.now().toString()

        writableDatabase.beginTransaction()
        try {
            writableDatabase.insertOrThrow(
                "local_versions",
                null,
                ContentValues().apply {
                    put("id", verId)
                    put("object_id", objectId)
                    put("parent_version_ids", JSONArray(listOf(parentVersionId)).toString())
                    put("mime", mime)
                    put("bytes", bytes.size.toLong())
                    put("hash_sha256", hash)
                    put("kind", "derived")
                    put("blob_path", blobName)
                    put("notes", notes)
                    put("created_at", now)
                }
            )
            writableDatabase.update(
                "local_objects",
                ContentValues().apply {
                    put("current_version_id", verId)
                    put("updated_at", now)
                },
                "id = ?",
                arrayOf(objectId)
            )
            writableDatabase.setTransactionSuccessful()
        } finally {
            writableDatabase.endTransaction()
        }
        return listItems(includeTrashed = true).first { it.id == objectId }
    }

    fun togglePin(id: String, pinned: Boolean) {
        writableDatabase.update(
            "local_objects",
            ContentValues().apply {
                put("is_pinned", if (pinned) 1 else 0)
                put("updated_at", Instant.now().toString())
            },
            "id = ?",
            arrayOf(id)
        )
    }

    fun setState(id: String, newState: String) {
        if (newState == "deleted") {
            val item = listItems(includeTrashed = true).find { it.id == id }
            item?.versions?.forEach { File(vaultDir, it.blobPath).delete() }
            writableDatabase.delete("local_objects", "id = ?", arrayOf(id))
        } else {
            writableDatabase.update(
                "local_objects",
                ContentValues().apply {
                    put("state", newState)
                    put("updated_at", Instant.now().toString())
                },
                "id = ?",
                arrayOf(id)
            )
        }
    }

    fun markSynced(localId: String, cloudObjectId: String) {
        writableDatabase.update(
            "local_objects",
            ContentValues().apply {
                put("cloud_object_id", cloudObjectId)
                put("storage_location", "synced")
                put("updated_at", Instant.now().toString())
            },
            "id = ?",
            arrayOf(localId)
        )
    }

    // Snippets CRUD (LIB-18)
    fun listSnippets(): List<LocalSnippet> {
        val out = mutableListOf<LocalSnippet>()
        readableDatabase.rawQuery("SELECT * FROM local_snippets ORDER BY updated_at DESC", null).use { c ->
            while (c.moveToNext()) {
                out.add(
                    LocalSnippet(
                        id = c.getString(c.getColumnIndexOrThrow("id")),
                        title = c.getString(c.getColumnIndexOrThrow("title")),
                        bodyTemplate = c.getString(c.getColumnIndexOrThrow("body_template")),
                        updatedAt = c.getString(c.getColumnIndexOrThrow("updated_at")),
                    )
                )
            }
        }
        return out
    }

    fun saveSnippet(title: String, bodyTemplate: String): LocalSnippet {
        val id = UchCoreUtils.opaqueId("asnp")
        val now = Instant.now().toString()
        writableDatabase.insertOrThrow(
            "local_snippets",
            null,
            ContentValues().apply {
                put("id", id)
                put("title", title.trim())
                put("body_template", bodyTemplate)
                put("updated_at", now)
            }
        )
        return LocalSnippet(id, title.trim(), bodyTemplate, now)
    }

    fun deleteSnippet(id: String) {
        writableDatabase.delete("local_snippets", "id = ?", arrayOf(id))
    }

    fun extractSnippetPlaceholders(template: String): List<String> =
        Regex("\\{\\{\\s*([a-zA-Z0-9_.-]+)\\s*\\}\\}")
            .findAll(template)
            .map { it.groupValues[1] }
            .distinct()
            .toList()

    fun resolveSnippet(template: String, values: Map<String, String>): String {
        val missing = extractSnippetPlaceholders(template).filter { values[it].isNullOrBlank() }
        if (missing.isNotEmpty()) {
            throw IllegalArgumentException("Missing values: ${missing.joinToString()}")
        }
        return Regex("\\{\\{\\s*([a-zA-Z0-9_.-]+)\\s*\\}\\}").replace(template) { m ->
            values[m.groupValues[1]] ?: ""
        }
    }

    fun exportManifestJson(): String {
        val root = JSONObject()
        root.put("exported_at", Instant.now().toString())
        val arr = JSONArray()
        for (item in listItems(includeTrashed = true)) {
            val o = JSONObject()
            o.put("id", item.id)
            o.put("title", item.title)
            o.put("logical_type", item.logicalType)
            o.put("storage_location", item.storageLocation)
            val vers = JSONArray()
            item.versions.forEach { v ->
                vers.put(JSONObject().apply {
                    put("id", v.id)
                    put("mime", v.mime)
                    put("bytes", v.bytes)
                    put("hash_sha256", v.hashSha256)
                    put("kind", v.kind)
                })
            }
            o.put("versions", vers)
            arr.put(o)
        }
        root.put("items", arr)
        return root.toString(2)
    }
}
