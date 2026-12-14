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

object AppUpdater {
    private const val GITHUB_LATEST_URL = "https://api.github.com/repos/ishanpwork/UCHK/releases/latest"

    suspend fun checkForUpdate(
        context: Context,
        localApiOrigin: String,
        currentVersionCode: Int,
    ): AppReleaseInfo? = withContext(Dispatchers.IO) {
        // 1. Try local UCH server first if reachable, or GitHub Releases
        val candidates = listOf(
            "Local UCH Server" to "$localApiOrigin/v1/app/android/latest",
            "GitHub Releases (ishanpwork/UCHK)" to GITHUB_LATEST_URL,
        )

        var latestFound: AppReleaseInfo? = null
        for ((sourceLabel, endpoint) in candidates) {
            val info = runCatching { fetchRelease(sourceLabel, endpoint) }.getOrNull()
            if (info != null) {
                if (latestFound == null || info.versionCode > latestFound.versionCode) {
                    latestFound = info
                }
            }
        }

        latestFound?.takeIf { it.versionCode > currentVersionCode }
    }

    private fun fetchRelease(sourceLabel: String, endpoint: String): AppReleaseInfo? {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 8000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "UCH-Android-Updater")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader().readText()
            val json = JSONObject(text)

            // Local API JSON format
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

            // GitHub Release format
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
            // Also check explicit "versionCode: N" in release body if provided
            val body = json.optString("body", "")
            val explicitCode = Regex("versionCode:\\s*(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull()
            val expectedSha = shaUrl?.let { url ->
                runCatching { URL(url).readText().trim().split(Regex("\\s+")).firstOrNull() }.getOrNull()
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
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val outFile = File(dir, "uch-update-${release.versionName}.apk")
        val tmpFile = File(dir, "uch-update.tmp")

        val conn = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 10000
            readTimeout = 30000
            setRequestProperty("User-Agent", "UCH-Android-Updater")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Download failed (HTTP ${conn.responseCode})")
            }
            conn.inputStream.use { input ->
                tmpFile.outputStream().use { output -> input.copyTo(output) }
            }
            val bytes = tmpFile.readBytes()
            val actualHash = UchCoreUtils.sha256Hex(bytes)
            if (!release.sha256.isNullOrBlank() && !actualHash.equals(release.sha256, ignoreCase = true)) {
                tmpFile.delete()
                throw SecurityException("APK SHA-256 verification failed! Expected ${release.sha256}, got $actualHash")
            }
            tmpFile.renameTo(outFile)
            outFile
        } finally {
            conn.disconnect()
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(permIntent)
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
    }
}
