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
    val deduplicatedCount: Int = 0,
    val skippedReason: String? = null,
) {
    val anyChanged: Boolean get() = capturedItems.isNotEmpty() || deduplicatedCount > 0
}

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
            return ClipboardCaptureOutcome(emptyList(), 0, "Auto-save is off.")
        }

        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip ?: return ClipboardCaptureOutcome(
            emptyList(),
            0,
            if (manualTrigger) "Clipboard is empty." else null,
        )
        if (clip.itemCount == 0) {
            return ClipboardCaptureOutcome(
                emptyList(),
                0,
                if (manualTrigger) "Clipboard is empty." else null,
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sensitive = clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
            if (sensitive) {
                return ClipboardCaptureOutcome(
                    emptyList(),
                    0,
                    "Skipped sensitive clipboard content (marked private by OS).",
                )
            }
        }

        val sig = buildClipSignature(clip)
        if (!manualTrigger && sig == vault.lastObservedClipSignature) {
            return ClipboardCaptureOutcome(emptyList(), 0, null)
        }

        val capturedNew = mutableListOf<LocalItem>()
        val dedupedItems = mutableListOf<LocalItem>()
        var lastError: String? = null

        for (i in 0 until clip.itemCount) {
            val entry = clip.getItemAt(i)
            val uri = entry.uri
            if (uri != null) {
                val res = ingestClipUri(context, vault, uri, clip.description, sourceTag)
                if (res != null) {
                    if (res.deduplicated) dedupedItems.add(res.item) else capturedNew.add(res.item)
                }
                continue
            }

            val rawHtml = entry.htmlText
            val text = entry.text?.toString() ?: entry.coerceToText(context)?.toString().orEmpty()
            if (text.isBlank()) continue
            if (vault.isSelfGeneratedClipboardWrite(text)) continue

            try {
                val res = vault.ingestTextWithStatus(
                    title = null,
                    text = text,
                    sourceType = sourceTag,
                    forceSensitive = false,
                    htmlText = rawHtml,
                )
                if (res.deduplicated) dedupedItems.add(res.item) else capturedNew.add(res.item)
            } catch (sec: SecurityException) {
                lastError = "Sensitive clip suppressed: ${sec.message}"
            }
        }

        if (capturedNew.isNotEmpty() || dedupedItems.isNotEmpty() || lastError != null) {
            vault.lastObservedClipSignature = sig
        }

        // Enrich copied public URLs lacking fetched titles asynchronously
        if (vault.autoFetchLinkPreviews) {
            val urlItems = (capturedNew + dedupedItems).filter {
                it.logicalType == "url" && it.linkPreview?.title.isNullOrBlank()
            }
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

        val reason = lastError ?: when {
            manualTrigger && capturedNew.isEmpty() && dedupedItems.isNotEmpty() ->
                "Already in Library — moved to top."
            manualTrigger && capturedNew.isEmpty() ->
                "Nothing new on clipboard."
            else -> null
        }

        return ClipboardCaptureOutcome(
            capturedItems = capturedNew,
            deduplicatedCount = dedupedItems.size,
            skippedReason = reason,
        )
    }

    private fun ingestClipUri(
        context: Context,
        vault: UchVaultDb,
        uri: Uri,
        description: ClipDescription,
        sourceTag: String,
    ): IngestResult? {
        return runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            if (bytes.isEmpty() || vault.isSelfGeneratedClipboardWrite(bytes)) return null
            val mimeFromResolver = context.contentResolver.getType(uri)
                ?: (0 until description.mimeTypeCount).firstNotNullOfOrNull { idx ->
                    description.getMimeType(idx).takeIf { it != "*/*" }
                }
            val displayName = resolveName(context, uri) ?: guessFilename(mimeFromResolver)
            vault.ingestBytesWithStatus(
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
