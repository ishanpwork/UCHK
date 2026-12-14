package com.uch.android.data

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.uch.android.core.LinkPreviewFetcher
import com.uch.android.core.UchCoreUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

data class ClipboardCaptureOutcome(
    val capturedItems: List<LocalItem>,
    val skippedReason: String? = null,
)

/**
 * Raycast / Maccy-grade multi-type clipboard ingestion for MainActivity & IME Service.
 * Captures text, HTML/rich text, URLs, images, GIFs, audio, video, PDFs, and file URIs
 * across all ClipData items while honoring OS sensitive flags, secret rules, and loop prevention.
 */
object ClipboardCaptureHelper {
    fun captureFromClipboard(
        context: Context,
        vault: UchVaultDb,
        sourceTag: String,
        manualTrigger: Boolean = false,
        onItemsEnriched: (() -> Unit)? = null,
    ): ClipboardCaptureOutcome {
        if (vault.isCapturePaused) {
            return ClipboardCaptureOutcome(emptyList(), "Capture is paused.")
        }

        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip ?: return ClipboardCaptureOutcome(
            emptyList(),
            if (manualTrigger) "Clipboard is empty." else null,
        )
        if (clip.itemCount == 0) {
            return ClipboardCaptureOutcome(
                emptyList(),
                if (manualTrigger) "Clipboard is empty." else null,
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sensitive = clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
            if (sensitive) {
                return ClipboardCaptureOutcome(
                    emptyList(),
                    "OS marked clipboard content as sensitive; skipped capture (IN-03).",
                )
            }
        }

        val sig = buildClipSignature(clip)
        if (!manualTrigger && sig == vault.lastObservedClipSignature) {
            return ClipboardCaptureOutcome(emptyList(), null)
        }

        val captured = mutableListOf<LocalItem>()
        var lastError: String? = null

        for (i in 0 until clip.itemCount) {
            val entry = clip.getItemAt(i)
            val uri = entry.uri
            if (uri != null) {
                val item = ingestClipUri(context, vault, uri, clip.description, sourceTag)
                if (item != null) captured.add(item)
                continue
            }

            val rawHtml = entry.htmlText
            val text = entry.text?.toString() ?: entry.coerceToText(context)?.toString().orEmpty()
            if (text.isBlank()) continue
            if (vault.isSelfGeneratedClipboardWrite(text)) continue

            try {
                val saved = vault.ingestText(
                    title = null,
                    text = text,
                    sourceType = sourceTag,
                    forceSensitive = false,
                    htmlText = rawHtml,
                )
                captured.add(saved)
            } catch (sec: SecurityException) {
                lastError = "Sensitive clip suppressed: ${sec.message}"
            }
        }

        if (captured.isNotEmpty() || lastError != null) {
            vault.lastObservedClipSignature = sig
        }

        // Enrich copied public URLs asynchronously with SSRF-safe Link Preview metadata (IN-09)
        if (vault.autoFetchLinkPreviews) {
            val urlItems = captured.filter { it.logicalType == "url" }
            if (urlItems.isNotEmpty()) {
                CoroutineScope(Dispatchers.IO).launch {
                    var updated = false
                    for (it in urlItems) {
                        val ver = it.activeVersion ?: continue
                        val url = vault.readBlobBytes(ver).toString(Charsets.UTF_8).trim()
                        val preview = LinkPreviewFetcher.fetchPublicPreview(url)
                        if (preview != null && (!preview.title.isNullOrBlank() || !preview.description.isNullOrBlank())) {
                            vault.updateLinkPreview(it.id, preview)
                            updated = true
                        }
                    }
                    if (updated) onItemsEnriched?.invoke()
                }
            }
        }

        return ClipboardCaptureOutcome(
            capturedItems = captured,
            skippedReason = lastError ?: if (manualTrigger && captured.isEmpty()) "Nothing new on clipboard to capture." else null,
        )
    }

    private fun ingestClipUri(
        context: Context,
        vault: UchVaultDb,
        uri: Uri,
        description: ClipDescription,
        sourceTag: String,
    ): LocalItem? {
        return runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            if (bytes.isEmpty() || vault.isSelfGeneratedClipboardWrite(bytes)) return null
            val mimeFromResolver = context.contentResolver.getType(uri)
                ?: (0 until description.mimeTypeCount).firstNotNullOfOrNull { idx ->
                    description.getMimeType(idx).takeIf { it != "*/*" }
                }
            val displayName = resolveName(context, uri) ?: guessFilename(mimeFromResolver)
            vault.ingestBytes(
                title = displayName,
                bytes = bytes,
                filenameHint = displayName,
                sourceType = sourceTag,
                declaredMimeHint = mimeFromResolver,
            )
        }.getOrNull()
    }

    private fun resolveName(context: Context, uri: Uri): String? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx)
                }
            }
        }
        return uri.lastPathSegment
    }

    private fun guessFilename(mime: String?): String = when {
        mime == "image/gif" -> "clipboard.gif"
        mime == "image/png" -> "clipboard.png"
        mime == "image/jpeg" -> "clipboard.jpg"
        mime == "image/webp" -> "clipboard.webp"
        mime?.startsWith("video/") == true -> "clipboard.mp4"
        mime?.startsWith("audio/") == true -> "clipboard.m4a"
        mime == "application/pdf" -> "clipboard.pdf"
        else -> "clipboard_file"
    }

    private fun buildClipSignature(clip: ClipData): String {
        val ts = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) clip.description.timestamp else 0L
        val parts = (0 until clip.itemCount).joinToString("|") { idx ->
            val it = clip.getItemAt(idx)
            "${it.uri?.toString().orEmpty()}:${it.text?.toString()?.take(200).orEmpty()}:${it.htmlText?.take(80).orEmpty()}"
        }
        return "$ts:${UchCoreUtils.sha256Hex(parts.toByteArray())}"
    }
}
