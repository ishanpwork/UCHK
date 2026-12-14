package com.uch.android.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

data class AppReleaseInfo(
    val source: String,
    val versionName: String,
    val versionCode: Int,
    val releaseNotes: String,
    val apkUrl: String,
    val sha256: String?,
)

sealed class UpdateCheckResult {
    data class UpdateAvailable(val release: AppReleaseInfo) : UpdateCheckResult()
    data class UpToDate(val checkedSources: List<String>) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

object AppUpdater {
    private const val GITHUB_LATEST_URL = "https://api.github.com/repos/ishanpwork/UCHK/releases/latest"

    suspend fun checkForUpdate(
        localApiOrigin: String,
        currentVersionCode: Int,
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val candidates = listOf(
            "Local UCH Server" to "$localApiOrigin/v1/app/android/latest",
            "GitHub Releases (ishanpwork/UCHK)" to GITHUB_LATEST_URL,
        )

        var latestFound: AppReleaseInfo? = null
        val reachableSources = mutableListOf<String>()
        var lastError: String? = null

        for ((sourceLabel, endpoint) in candidates) {
            try {
                val info = fetchRelease(sourceLabel, endpoint)
                if (info != null) {
                    reachableSources.add(sourceLabel)
                    if (latestFound == null || info.versionCode > latestFound.versionCode) {
                        latestFound = info
                    }
                }
            } catch (e: Exception) {
                lastError = "${sourceLabel}: ${e.message ?: "unreachable"}"
            }
        }

        if (reachableSources.isEmpty()) {
            return@withContext UpdateCheckResult.Error(
                lastError ?: "Could not reach GitHub Releases or local UCH server."
            )
        }

        val best = latestFound
        if (best != null && best.versionCode > currentVersionCode) {
            UpdateCheckResult.UpdateAvailable(best)
        } else {
            UpdateCheckResult.UpToDate(reachableSources)
        }
    }

    private fun openFollowingRedirects(
        startUrl: String,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = 8000,
        readTimeoutMs: Int = 20000,
    ): HttpURLConnection {
        var current = startUrl
        repeat(6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                setRequestProperty("User-Agent", "UCH-Android-Updater")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("Redirect missing Location header")
                current = URL(URL(current), loc).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects while fetching $startUrl")
    }

    private fun fetchRelease(sourceLabel: String, endpoint: String): AppReleaseInfo? {
        val conn = openFollowingRedirects(
            endpoint,
            headers = mapOf("Accept" to "application/vnd.github+json"),
            connectTimeoutMs = 5000,
            readTimeoutMs = 8000,
        )
        try {
            if (conn.responseCode == 404) return null
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode}")
            }
            val text = conn.inputStream.bufferedReader().readText()
            val json = JSONObject(text)

            // Local UCH API feed
            if (json.has("apk_url") && json.has("version_code")) {
                return AppReleaseInfo(
                    source = sourceLabel,
                    versionName = json.getString("version_name"),
                    versionCode = json.getInt("version_code"),
                    releaseNotes = json.optString("release_notes", ""),
                    apkUrl = json.getString("apk_url"),
                    sha256 = json.optString("sha256").takeIf { it.isNotBlank() },
                )
            }

            // GitHub Releases JSON
            val tag = json.optString("tag_name").trimStart('v')
            val assets = json.optJSONArray("assets") ?: return null
            var apkUrl: String? = null
            var shaUrl: String? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                if (name.endsWith(".apk")) apkUrl = a.optString("browser_download_url")
                if (name.endsWith(".sha256")) shaUrl = a.optString("browser_download_url")
            }
            if (apkUrl == null) return null

            val parts = tag.split(".").mapNotNull { it.toIntOrNull() }
            val derivedCode = when (parts.size) {
                3 -> parts[0] * 10000 + parts[1] * 100 + parts[2]
                2 -> parts[0] * 100 + parts[1]
                1 -> parts[0]
                else -> 1
            }
            val body = json.optString("body", "")
            val explicitCode = Regex("versionCode:\\s*(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull()
            val expectedSha = shaUrl?.let { url ->
                runCatching {
                    val c = openFollowingRedirects(url, connectTimeoutMs = 5000, readTimeoutMs = 8000)
                    try {
                        if (c.responseCode in 200..299) {
                            c.inputStream.bufferedReader().readText().trim().split(Regex("\\s+")).firstOrNull()
                        } else null
                    } finally {
                        c.disconnect()
                    }
                }.getOrNull()
            }

            return AppReleaseInfo(
                source = sourceLabel,
                versionName = tag,
                versionCode = explicitCode ?: derivedCode,
                releaseNotes = body.ifBlank { "Release $tag" },
                apkUrl = apkUrl,
                sha256 = expectedSha,
            )
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadAndVerifyApk(
        context: Context,
        release: AppReleaseInfo,
        onProgressPct: ((Int) -> Unit)? = null,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val outFile = File(dir, "uch-update-${release.versionName}.apk")
        val tmpFile = File(dir, "uch-update.tmp")

        val conn = openFollowingRedirects(release.apkUrl, connectTimeoutMs = 10000, readTimeoutMs = 60000)
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Download failed (HTTP ${conn.responseCode})")
            }
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                copyWithProgress(input, tmpFile, total, onProgressPct)
            }
            val bytes = tmpFile.readBytes()
            val actualHash = UchCoreUtils.sha256Hex(bytes)
            if (!release.sha256.isNullOrBlank() && !actualHash.equals(release.sha256, ignoreCase = true)) {
                tmpFile.delete()
                throw SecurityException("APK SHA-256 verification failed! Expected ${release.sha256}, got $actualHash")
            }
            if (outFile.exists()) outFile.delete()
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            outFile
        } finally {
            conn.disconnect()
        }
    }

    private fun copyWithProgress(
        input: InputStream,
        dest: File,
        totalBytes: Long,
        onProgressPct: ((Int) -> Unit)?,
    ) {
        val buf = ByteArray(16 * 1024)
        var copied = 0L
        var lastPct = -1
        dest.outputStream().use { out ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                out.write(buf, 0, read)
                copied += read
                if (totalBytes > 0 && onProgressPct != null) {
                    val pct = ((copied * 100) / totalBytes).toInt().coerceIn(0, 100)
                    if (pct != lastPct) {
                        lastPct = pct
                        onProgressPct(pct)
                    }
                }
            }
        }
    }

    /**
     * Launches Android's package installer.
     * Returns true if installer launched, false if user was sent to grant "Install unknown apps" permission first.
     */
    fun launchApkInstaller(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(permIntent)
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return true
    }
}
