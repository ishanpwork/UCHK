package com.uch.android.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.ParcelFileDescriptor
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ImageOptimizeResult(
    val bytes: ByteArray,
    val mime: String,
    val width: Int,
    val height: Int,
    val inputBytes: Long,
    val outputBytes: Long,
    val targetMet: Boolean,
    val warnings: List<String>,
)

data class PdfInfoResult(
    val pageCount: Int,
    val isEncrypted: Boolean,
    val hasSignatureMarkers: Boolean,
    val previewThumbnail: Bitmap?,
)

object MediaEngines {
    /**
     * On-device image optimization & EXIF stripping (TR-04, TR-05).
     */
    fun optimizeImageLocally(
        inputBytes: ByteArray,
        format: String,
        quality: Int,
        maxDimension: Int?,
        targetBytes: Long?,
    ): ImageOptimizeResult {
        val original = BitmapFactory.decodeByteArray(inputBytes, 0, inputBytes.size)
            ?: throw IllegalArgumentException("Could not decode image bytes")

        val scaled = if (maxDimension != null && maxDimension > 0 && (original.width > maxDimension || original.height > maxDimension)) {
            val ratio = minOf(maxDimension.toFloat() / original.width, maxDimension.toFloat() / original.height)
            val w = maxOf(1, (original.width * ratio).toInt())
            val h = maxOf(1, (original.height * ratio).toInt())
            Bitmap.createScaledBitmap(original, w, h, true)
        } else {
            original
        }

        val warnings = mutableListOf("EXIF/GPS metadata stripped during local re-encoding.")
        val compressFormat = when (format) {
            "image/png" -> Bitmap.CompressFormat.PNG
            "image/webp" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            else -> Bitmap.CompressFormat.JPEG
        }

        val prepared = if (compressFormat == Bitmap.CompressFormat.JPEG && scaled.hasAlpha()) {
            warnings.add("Alpha transparency flattened onto white background for JPEG.")
            val flat = Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(flat)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(scaled, 0f, 0f, null)
            flat
        } else {
            scaled
        }

        fun encode(q: Int): ByteArray {
            val out = ByteArrayOutputStream()
            prepared.compress(compressFormat, q.coerceIn(15, 100), out)
            return out.toByteArray()
        }

        var best = encode(quality)
        var targetMet = true

        if (targetBytes != null && best.size > targetBytes) {
            if (compressFormat == Bitmap.CompressFormat.PNG) {
                targetMet = false
                warnings.add("Lossless PNG cannot reduce quality; switch to JPEG or WebP for a size cap.")
            } else {
                var low = 15
                var high = quality.coerceIn(15, 100)
                var candidate: ByteArray? = null
                repeat(6) {
                    val mid = (low + high) / 2
                    val probe = encode(mid)
                    if (probe.size <= targetBytes) {
                        candidate = probe
                        low = mid
                    } else {
                        high = mid
                    }
                }
                if (candidate != null) {
                    best = candidate!!
                } else {
                    best = encode(15)
                    targetMet = best.size <= targetBytes
                    if (!targetMet) {
                        warnings.add("Target (${targetBytes} B) unreachable at 15% quality floor; smallest is ${best.size} B.")
                    }
                }
            }
        }

        return ImageOptimizeResult(
            bytes = best,
            mime = format,
            width = prepared.width,
            height = prepared.height,
            inputBytes = inputBytes.size.toLong(),
            outputBytes = best.size.toLong(),
            targetMet = targetMet,
            warnings = warnings,
        )
    }

    fun inspectPdfLocally(context: Context, pdfBytes: ByteArray): PdfInfoResult {
        val raw = pdfBytes.toString(Charsets.ISO_8859_1)
        val encrypted = Regex("/Encrypt\\b").containsMatchIn(raw)
        val signed = Regex("/Type\\s*/Sig\\b").containsMatchIn(raw) || Regex("/ByteRange\\s*\\[").containsMatchIn(raw)
        if (encrypted) return PdfInfoResult(0, isEncrypted = true, hasSignatureMarkers = signed, previewThumbnail = null)

        val tmp = File.createTempFile("inspect_", ".pdf", context.cacheDir)
        return try {
            tmp.writeBytes(pdfBytes)
            ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = renderer.pageCount
                    val thumb = if (count > 0) {
                        renderer.openPage(0).use { page ->
                            val bmp = Bitmap.createBitmap(minOf(page.width, 720), minOf(page.height, 960), Bitmap.Config.ARGB_8888)
                            val canvas = Canvas(bmp)
                            canvas.drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            bmp
                        }
                    } else null
                    PdfInfoResult(count, isEncrypted = false, hasSignatureMarkers = signed, previewThumbnail = thumb)
                }
            }
        } finally {
            tmp.delete()
        }
    }

    private fun checkPdfSignatureRisk(pdfBytes: ByteArray, allowInvalidateSignature: Boolean) {
        val raw = pdfBytes.toString(Charsets.ISO_8859_1)
        if (Regex("/Encrypt\\b").containsMatchIn(raw)) {
            throw IllegalStateException("Encrypted PDF cannot be modified without unlocking first.")
        }
        val signed = Regex("/Type\\s*/Sig\\b").containsMatchIn(raw) || Regex("/ByteRange\\s*\\[").containsMatchIn(raw)
        if (signed && !allowInvalidateSignature) {
            throw IllegalStateException("SIGNATURE_RISK: PDF has signature markers. Confirm invalidation before editing.")
        }
    }

    fun mergePdfsLocally(inputs: List<ByteArray>, allowInvalidateSignature: Boolean = false): ByteArray {
        require(inputs.isNotEmpty()) { "Select at least one PDF to merge" }
        val outDoc = PDDocument()
        val sources = mutableListOf<PDDocument>()
        try {
            for (bytes in inputs) {
                checkPdfSignatureRisk(bytes, allowInvalidateSignature)
                val src = PDDocument.load(ByteArrayInputStream(bytes))
                sources.add(src)
                for (page in src.pages) {
                    outDoc.importPage(page)
                }
            }
            val baos = ByteArrayOutputStream()
            outDoc.save(baos)
            return baos.toByteArray()
        } finally {
            sources.forEach { runCatching { it.close() } }
            outDoc.close()
        }
    }

    fun extractAndRotatePdfLocally(
        pdfBytes: ByteArray,
        oneBasedPages: List<Int>,
        rotateDegrees: Int = 0,
        stripMetadata: Boolean = false,
        allowInvalidateSignature: Boolean = false,
    ): ByteArray {
        checkPdfSignatureRisk(pdfBytes, allowInvalidateSignature)
        PDDocument.load(ByteArrayInputStream(pdfBytes)).use { src ->
            val out = PDDocument()
            try {
                val total = src.numberOfPages
                val valid = oneBasedPages.filter { it in 1..total }
                require(valid.isNotEmpty()) { "No valid page numbers (document has $total pages)" }
                for (pageNum in valid) {
                    val imported = out.importPage(src.getPage(pageNum - 1))
                    if (rotateDegrees != 0) {
                        imported.rotation = (imported.rotation + rotateDegrees) % 360
                    }
                }
                if (stripMetadata) {
                    out.documentInformation = PDDocumentInformation()
                    out.documentCatalog.metadata = null
                }
                val baos = ByteArrayOutputStream()
                out.save(baos)
                return baos.toByteArray()
            } finally {
                out.close()
            }
        }
    }

    fun stripPdfMetadataLocally(pdfBytes: ByteArray, allowInvalidateSignature: Boolean = false): ByteArray {
        checkPdfSignatureRisk(pdfBytes, allowInvalidateSignature)
        PDDocument.load(ByteArrayInputStream(pdfBytes)).use { doc ->
            doc.documentInformation = PDDocumentInformation()
            doc.documentCatalog.metadata = null
            val baos = ByteArrayOutputStream()
            doc.save(baos)
            return baos.toByteArray()
        }
    }

    fun extractPdfTextLocally(pdfBytes: ByteArray): String {
        PDDocument.load(ByteArrayInputStream(pdfBytes)).use { doc ->
            return PDFTextStripper().getText(doc).trim()
        }
    }

    fun imagesToPdfLocally(imageByteList: List<ByteArray>): ByteArray {
        val doc = PdfDocument()
        try {
            imageByteList.forEachIndexed { idx, bytes ->
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: throw IllegalArgumentException("Could not decode image #${idx + 1}")
                val pageInfo = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, idx + 1).create()
                val page = doc.startPage(pageInfo)
                page.canvas.drawBitmap(bmp, 0f, 0f, null)
                doc.finishPage(page)
            }
            val out = ByteArrayOutputStream()
            doc.writeTo(out)
            return out.toByteArray()
        } finally {
            doc.close()
        }
    }

    /** Offline on-device OCR using ML Kit Text Recognition (TR-13). */
    suspend fun runLocalOcrOnImage(imageBytes: ByteArray): String = suspendCancellableCoroutine { cont ->
        val bmp = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
        if (bmp == null) {
            cont.resumeWithException(IllegalArgumentException("Unable to decode image for OCR"))
            return@suspendCancellableCoroutine
        }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val inputImage = InputImage.fromBitmap(bmp, 0)
        recognizer.process(inputImage)
            .addOnSuccessListener { result ->
                recognizer.close()
                if (cont.isActive) cont.resume(result.text.trim())
            }
            .addOnFailureListener { err ->
                recognizer.close()
                if (cont.isActive) cont.resumeWithException(err)
            }
    }

    /**
     * Lossless on-device MP4/audio trim or audio track extraction using MediaExtractor + MediaMuxer (TR-07, TR-08).
     */
    fun trimOrExtractAudioLocally(
        context: Context,
        inputBytes: ByteArray,
        startSec: Double,
        endSec: Double?,
        audioOnly: Boolean,
    ): ByteArray {
        val inFile = File.createTempFile("media_in_", ".mp4", context.cacheDir)
        val outFile = File.createTempFile("media_out_", if (audioOnly) ".m4a" else ".mp4", context.cacheDir)
        try {
            inFile.writeBytes(inputBytes)
            val extractor = MediaExtractor()
            extractor.setDataSource(inFile.absolutePath)
            val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val trackMap = mutableMapOf<Int, Int>()
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (audioOnly && !mime.startsWith("audio/")) continue
                if (!audioOnly && !mime.startsWith("audio/") && !mime.startsWith("video/")) continue
                extractor.selectTrack(i)
                trackMap[i] = muxer.addTrack(format)
            }
            require(trackMap.isNotEmpty()) { "No compatible audio/video tracks found in media file" }

            muxer.start()
            val startUs = (startSec * 1_000_000L).toLong().coerceAtLeast(0L)
            val endUs = endSec?.let { (it * 1_000_000L).toLong() } ?: Long.MAX_VALUE
            if (startUs > 0L) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val buffer = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val trackIdx = extractor.sampleTrackIndex
                if (trackIdx < 0) break
                val sampleTime = extractor.sampleTime
                if (sampleTime > endUs) break
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = sampleTime
                @Suppress("DEPRECATION")
                info.flags = extractor.sampleFlags
                trackMap[trackIdx]?.let { muxIdx ->
                    muxer.writeSampleData(muxIdx, buffer, info)
                }
                extractor.advance()
            }
            muxer.stop()
            muxer.release()
            extractor.release()
            return outFile.readBytes()
        } finally {
            inFile.delete()
            outFile.delete()
        }
    }
}
