package com.uch.android.core

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class MimeInspection(
    val detectedMime: String,
    val logicalType: String,
    val extensionMismatch: Boolean,
    val potentiallyUnsafe: Boolean,
    val notes: String? = null,
)

data class SecretFinding(val kind: String, val maskedPreview: String)

data class SecretScanResult(
    val hasSensitiveContent: Boolean,
    val findings: List<SecretFinding>,
)

object UchCoreUtils {
    private val random = SecureRandom()

    private val EXT_TO_MIME = mapOf(
        "pdf" to "application/pdf",
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "svg" to "image/svg+xml",
        "zip" to "application/zip",
        "txt" to "text/plain",
        "md" to "text/markdown",
        "csv" to "text/csv",
        "tsv" to "text/tab-separated-values",
        "json" to "application/json",
        "html" to "text/html",
        "mp4" to "video/mp4",
        "mp3" to "audio/mpeg",
    )

    private val DANGEROUS_EXTS = setOf("exe", "dll", "bat", "cmd", "msi", "ps1", "sh", "apk", "js")

    fun opaqueId(prefix: String): String {
        val bytes = ByteArray(10)
        random.nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        return "${prefix}_$hex"
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        val mb = bytes / 1_000_000.0
        return "%.2f MB".format(mb)
    }

    fun sanitizeFilename(raw: String, fallback: String = "untitled"): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = base
            .replace(Regex("[\\u0000-\\u001f\\u007f<>:\"|?*]"), "_")
            .trimStart('.')
            .trim()
        return if (cleaned.isNotEmpty()) cleaned.take(160) else fallback
    }

    private fun startsWith(buf: ByteArray, vararg sig: Int): Boolean {
        if (buf.size < sig.size) return false
        for (i in sig.indices) {
            if ((buf[i].toInt() and 0xFF) != sig[i]) return false
        }
        return true
    }

    private fun asciiAt(buf: ByteArray, offset: Int, text: String): Boolean {
        if (buf.size < offset + text.length) return false
        for (i in text.indices) {
            if (buf[offset + i].toInt().toChar() != text[i]) return false
        }
        return true
    }

    fun detectMimeFromBytes(bytes: ByteArray, filename: String? = null): MimeInspection {
        val ext = filename?.lowercase()?.substringAfterLast('.', "")?.takeIf { it.isNotEmpty() && filename.contains('.') }
        val detected = when {
            asciiAt(bytes, 0, "%PDF-") -> "application/pdf"
            startsWith(bytes, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "image/png"
            startsWith(bytes, 0xFF, 0xD8, 0xFF) -> "image/jpeg"
            asciiAt(bytes, 0, "GIF87a") || asciiAt(bytes, 0, "GIF89a") -> "image/gif"
            asciiAt(bytes, 0, "RIFF") && asciiAt(bytes, 8, "WEBP") -> "image/webp"
            startsWith(bytes, 0x50, 0x4B, 0x03, 0x04) -> "application/zip"
            asciiAt(bytes, 4, "ftyp") -> "video/mp4"
            startsWith(bytes, 0x4D, 0x5A) -> "application/x-msdownload"
            else -> {
                val head = bytes.copyOfRange(0, minOf(bytes.size, 1024)).toString(Charsets.UTF_8).trimStart().lowercase()
                when {
                    head.startsWith("<svg") -> "image/svg+xml"
                    head.startsWith("<!doctype html") || head.startsWith("<html") -> "text/html"
                    ext != null && EXT_TO_MIME[ext]?.startsWith("text/") == true -> EXT_TO_MIME[ext]!!
                    ext == "json" -> "application/json"
                    else -> "text/plain"
                }
            }
        }
        val expected = ext?.let { EXT_TO_MIME[it] }
        val mismatch = expected != null && expected != detected && !(expected.startsWith("text/") && detected == "text/plain")
        val unsafe = detected == "application/x-msdownload" || (ext != null && ext in DANGEROUS_EXTS)
        val logical = when {
            detected == "application/pdf" -> "pdf"
            detected.startsWith("image/") -> "image"
            detected.startsWith("audio/") -> "audio"
            detected.startsWith("video/") -> "video"
            detected == "application/zip" -> "archive"
            detected == "text/csv" || detected == "text/tab-separated-values" -> "table"
            detected == "text/html" || detected == "text/markdown" -> "rich_text"
            detected.startsWith("text/") || detected == "application/json" -> "text"
            else -> "binary"
        }
        return MimeInspection(
            detectedMime = detected,
            logicalType = logical,
            extensionMismatch = mismatch,
            potentiallyUnsafe = unsafe,
            notes = if (mismatch) "Extension .$ext differs from detected type $detected" else null,
        )
    }

    private val SECRET_PATTERNS = listOf(
        "aws_access_key" to Regex("\\bAKIA[0-9A-Z]{16}\\b"),
        "github_token" to Regex("\\bgh[pousr]_[A-Za-z0-9_]{20,}\\b"),
        "stripe_secret_key" to Regex("\\bsk_(live|test)_[0-9a-zA-Z]{16,}\\b"),
        "private_key_pem" to Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----"),
        "jwt_token" to Regex("\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\b"),
        "bearer_auth" to Regex("\\bBearer\\s+[A-Za-z0-9\\-._~+/]+=*", RegexOption.IGNORE_CASE),
    )

    fun detectSensitiveContent(text: String): SecretScanResult {
        val findings = mutableListOf<SecretFinding>()
        for ((kind, regex) in SECRET_PATTERNS) {
            regex.findAll(text).forEach { m ->
                val v = m.value
                val masked = if (v.length <= 8) "********" else "${v.take(4)}…${v.takeLast(4)}"
                findings.add(SecretFinding(kind, masked))
            }
        }
        return SecretScanResult(findings.isNotEmpty(), findings)
    }

    fun transformText(input: String, mode: String): String = when (mode) {
        "strip_html" -> input
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
            .trim()
        "deduplicate_lines" -> input.replace("\r\n", "\n").split("\n").distinct().joinToString("\n")
        "lowercase" -> input.lowercase()
        "uppercase" -> input.uppercase()
        else -> input
            .replace("\r\n", "\n")
            .split("\n")
            .joinToString("\n") { it.replace(Regex("[ \\t]+"), " ").trim() }
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    fun convertTable(raw: String, toJson: Boolean, neutralizeFormulas: Boolean = true): String {
        val lines = raw.trim().replace("\r\n", "\n").split("\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return ""
        val first = lines.first()
        val delim = if (first.count { it == '\t' } >= first.count { it == ',' } && first.contains('\t')) '\t' else ','
        val rows = lines.map { it.split(delim) }
        val headers = rows.first()
        val body = rows.drop(1)
        if (toJson) {
            val arr = JSONArray()
            for (r in body) {
                val obj = JSONObject()
                headers.forEachIndexed { idx, h ->
                    obj.put(h.ifBlank { "col_${idx + 1}" }, r.getOrElse(idx) { "" })
                }
                arr.put(obj)
            }
            return arr.toString(2)
        }
        fun safeCell(c: String): String {
            val guarded = if (neutralizeFormulas && Regex("^[=+\\-@\\t\\r]").containsMatchIn(c)) "'$c" else c
            return if (guarded.contains('"') || guarded.contains(',') || guarded.contains('\n')) {
                "\"${guarded.replace("\"", "\"\"")}\""
            } else guarded
        }
        return rows.joinToString("\n") { row -> row.joinToString(",") { safeCell(it) } }
    }

    fun isUnsafeArchivePath(path: String): Boolean {
        if (path.isBlank() || path.contains('\u0000') || path.startsWith("/") || path.startsWith("\\")) return true
        if (Regex("^[a-zA-Z]:").containsMatchIn(path)) return true
        val segments = path.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        return segments.any { it == ".." || it == "." }
    }

    fun inspectSafeZip(zipBytes: ByteArray, maxEntries: Int = 300, maxTotalBytes: Long = 64L * 1024 * 1024): List<Pair<String, Long>> {
        val out = mutableListOf<Pair<String, Long>>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry: ZipEntry? = zis.nextEntry
            val buf = ByteArray(8192)
            while (entry != null) {
                if (out.size >= maxEntries) throw IllegalArgumentException("Archive exceeds max entry cap ($maxEntries)")
                if (isUnsafeArchivePath(entry.name)) throw IllegalArgumentException("Unsafe archive path rejected: ${entry.name}")
                if (!entry.isDirectory) {
                    var entryBytes = 0L
                    var read = zis.read(buf)
                    while (read > 0) {
                        entryBytes += read
                        total += read
                        if (total > maxTotalBytes) throw IllegalArgumentException("Archive exceeds max uncompressed size cap")
                        read = zis.read(buf)
                    }
                    out.add(entry.name to entryBytes)
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return out
    }

    fun createSafeZip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val baos = ByteArrayOutputStream()
        val used = mutableMapOf<String, Int>()
        ZipOutputStream(baos).use { zos ->
            for ((rawName, data) in entries) {
                val clean = sanitizeFilename(rawName)
                val count = used[clean] ?: 0
                used[clean] = count + 1
                val finalName = if (count == 0) clean else {
                    val dot = clean.lastIndexOf('.')
                    if (dot > 0) "${clean.substring(0, dot)}_${count + 1}${clean.substring(dot)}" else "${clean}_${count + 1}"
                }
                zos.putNextEntry(ZipEntry(finalName))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    fun generateQrBitmap(content: String, sizePx: Int = 512): Bitmap {
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565)
        for (x in 0 until sizePx) {
            for (y in 0 until sizePx) {
                bmp.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
            }
        }
        return bmp
    }
}
