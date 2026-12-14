package com.uch.android.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.uch.android.core.ImageOptimizeResult
import com.uch.android.core.MediaEngines
import com.uch.android.core.PdfInfoResult
import com.uch.android.core.UchCoreUtils
import com.uch.android.data.LocalItem
import com.uch.android.data.UchVaultDb
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private enum class ToolKind { IMAGE, PDF, TEXT, MEDIA, ZIP }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(
    items: List<LocalItem>,
    initialItem: LocalItem?,
    vault: UchVaultDb,
    onVaultChanged: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeTool by remember(initialItem?.id) {
        mutableStateOf(
            when (initialItem?.logicalType) {
                "image" -> ToolKind.IMAGE
                "pdf" -> ToolKind.PDF
                "text", "rich_text", "table" -> ToolKind.TEXT
                "video", "audio" -> ToolKind.MEDIA
                else -> null
            }
        )
    }

    // Image optimizer + OCR state
    val imageItems = remember(items) { items.filter { it.logicalType == "image" && it.state == "ready" } }
    var selectedImageId by remember(initialItem, imageItems) {
        mutableStateOf(initialItem?.takeIf { it.logicalType == "image" }?.id ?: imageItems.firstOrNull()?.id)
    }
    var targetFormat by remember { mutableStateOf("image/webp") }
    var quality by remember { mutableFloatStateOf(80f) }
    var showAdvancedImage by remember { mutableStateOf(false) }
    var maxDim by remember { mutableStateOf("1600") }
    var targetKb by remember { mutableStateOf("") }
    var imgResult by remember { mutableStateOf<ImageOptimizeResult?>(null) }
    var ocrText by remember { mutableStateOf<String?>(null) }

    // PDF state
    val pdfItems = remember(items) { items.filter { it.logicalType == "pdf" && it.state == "ready" } }
    var selectedPdfIds by remember(initialItem, pdfItems) {
        val initId = initialItem?.takeIf { it.logicalType == "pdf" }?.id ?: pdfItems.firstOrNull()?.id
        mutableStateOf(if (initId != null) setOf(initId) else emptySet())
    }
    var pdfInfo by remember { mutableStateOf<PdfInfoResult?>(null) }
    var showAdvancedPdf by remember { mutableStateOf(false) }
    var pdfPagesSpec by remember { mutableStateOf("1") }
    var pdfRotateDeg by remember { mutableIntStateOf(0) }
    var pdfStripMeta by remember { mutableStateOf(true) }
    var allowSigInvalidate by remember { mutableStateOf(false) }
    var extractedPdfText by remember { mutableStateOf<String?>(null) }

    // Text & Table state
    var textInput by remember(initialItem) {
        val prefill = initialItem?.activeVersion?.takeIf {
            it.mime.startsWith("text/") || it.mime == "application/json"
        }?.let { vault.readBlobBytes(it).toString(Charsets.UTF_8) }
        mutableStateOf(prefill ?: "Name\tRole\tAmount\nAlice\tDesign\t0042\nBob\tOps\t150")
    }
    var textOutput by remember { mutableStateOf("") }

    // Audio / Video state
    val mediaItems = remember(items) {
        items.filter { (it.logicalType == "video" || it.logicalType == "audio") && it.state == "ready" }
    }
    var selectedMediaId by remember(initialItem, mediaItems) {
        mutableStateOf(
            initialItem?.takeIf { it.logicalType == "video" || it.logicalType == "audio" }?.id
                ?: mediaItems.firstOrNull()?.id
        )
    }
    var trimStartSec by remember { mutableStateOf("0") }
    var trimEndSec by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (activeTool == null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Offline Tools", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Everything here runs privately on your phone without uploading files. Pick a task to get started:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                ElevatedCard(onClick = { activeTool = ToolKind.IMAGE }, modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        leadingContent = { Icon(Icons.Default.Image, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        headlineContent = { Text("Shrink Images & Read Text (OCR)") },
                        supportingContent = { Text("Compress photos to a smaller size or extract words from screenshots") },
                        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    )
                }
            }

            item {
                ElevatedCard(onClick = { activeTool = ToolKind.PDF }, modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        leadingContent = { Icon(Icons.Default.PictureAsPdf, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        headlineContent = { Text("Edit, Merge or Extract PDFs") },
                        supportingContent = { Text("Combine PDFs, extract or rotate pages, remove hidden info, or turn images into PDF") },
                        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    )
                }
            }

            item {
                ElevatedCard(onClick = { activeTool = ToolKind.TEXT }, modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        leadingContent = { Icon(Icons.Default.TableChart, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        headlineContent = { Text("Clean Text & Spreadsheets") },
                        supportingContent = { Text("Tidy messy spacing or convert copied tables to CSV or JSON") },
                        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    )
                }
            }

            item {
                ElevatedCard(onClick = { activeTool = ToolKind.MEDIA }, modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        leadingContent = { Icon(Icons.Default.Movie, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        headlineContent = { Text("Trim Video or Extract Audio") },
                        supportingContent = { Text("Cut start/end times or save the audio track from a video") },
                        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    )
                }
            }

            item {
                ElevatedCard(onClick = { activeTool = ToolKind.ZIP }, modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        leadingContent = { Icon(Icons.Default.FolderZip, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        headlineContent = { Text("Bundle Files into a ZIP") },
                        supportingContent = { Text("Package items from your Library into one ZIP archive") },
                        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    )
                }
            }
        } else {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = { activeTool = null }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to all tools")
                    }
                    Text(
                        when (activeTool!!) {
                            ToolKind.IMAGE -> "Shrink Images & Read Text"
                            ToolKind.PDF -> "PDF Studio"
                            ToolKind.TEXT -> "Clean Text & Spreadsheets"
                            ToolKind.MEDIA -> "Trim Audio & Video"
                            ToolKind.ZIP -> "Bundle Safe ZIP"
                        },
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
            }

            when (activeTool!!) {
                ToolKind.IMAGE -> item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Location GPS tags are automatically removed; your original photo stays untouched.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            if (imageItems.isEmpty()) {
                                Text("Add an image in the Library tab first.", style = MaterialTheme.typography.bodyMedium)
                            } else {
                                imageItems.forEach { img ->
                                    FilterChip(
                                        selected = selectedImageId == img.id,
                                        onClick = { selectedImageId = img.id; imgResult = null; ocrText = null },
                                        label = { Text("${img.title} (${UchCoreUtils.formatBytes(img.activeVersion?.bytes ?: 0)})") },
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("image/webp" to "WebP", "image/jpeg" to "JPEG", "image/png" to "PNG").forEach { (mime, label) ->
                                        FilterChip(selected = targetFormat == mime, onClick = { targetFormat = mime }, label = { Text(label) })
                                    }
                                }
                                Text("Quality: ${quality.roundToInt()}%", style = MaterialTheme.typography.labelMedium)
                                Slider(value = quality, onValueChange = { quality = it }, valueRange = 15f..100f)

                                TextButton(onClick = { showAdvancedImage = !showAdvancedImage }) {
                                    Text(if (showAdvancedImage) "Hide Size Limits" else "Target Size & Dimensions (Optional)")
                                    Spacer(Modifier.size(4.dp))
                                    Icon(if (showAdvancedImage) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
                                }
                                AnimatedVisibility(visible = showAdvancedImage) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(value = maxDim, onValueChange = { maxDim = it }, modifier = Modifier.weight(1f), label = { Text("Max width/height (px)") }, singleLine = true)
                                        OutlinedTextField(value = targetKb, onValueChange = { targetKb = it }, modifier = Modifier.weight(1f), label = { Text("Target max KB") }, singleLine = true)
                                    }
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            val item = imageItems.find { it.id == selectedImageId } ?: return@Button
                                            val ver = item.activeVersion ?: return@Button
                                            try {
                                                val res = MediaEngines.optimizeImageLocally(
                                                    inputBytes = vault.readBlobBytes(ver),
                                                    format = targetFormat,
                                                    quality = quality.roundToInt(),
                                                    maxDimension = maxDim.toIntOrNull(),
                                                    targetBytes = targetKb.toLongOrNull()?.times(1000L),
                                                )
                                                imgResult = res
                                                onMessage(if (res.targetMet) "Optimized locally: ${UchCoreUtils.formatBytes(res.outputBytes)}" else "Smallest possible size reached (${UchCoreUtils.formatBytes(res.outputBytes)}).")
                                            } catch (e: Exception) {
                                                onMessage(e.message ?: "Image optimization failed")
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text("Shrink Image") }

                                    FilledTonalButton(
                                        onClick = {
                                            val item = imageItems.find { it.id == selectedImageId } ?: return@FilledTonalButton
                                            val ver = item.activeVersion ?: return@FilledTonalButton
                                            scope.launch {
                                                try {
                                                    val txt = MediaEngines.runLocalOcrOnImage(vault.readBlobBytes(ver))
                                                    ocrText = txt.ifBlank { "(No text detected in image)" }
                                                } catch (e: Exception) {
                                                    onMessage(e.message ?: "OCR failed")
                                                }
                                            }
                                        },
                                    ) { Text("Read Text") }
                                }

                                imgResult?.let { res ->
                                    Surface(
                                        color = if (res.targetMet) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.errorContainer,
                                        shape = MaterialTheme.shapes.small,
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text("${UchCoreUtils.formatBytes(res.inputBytes)} -> ${UchCoreUtils.formatBytes(res.outputBytes)} (${res.width}x${res.height})")
                                            res.warnings.forEach { w -> Text("• $w", style = MaterialTheme.typography.bodySmall) }
                                        }
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            val item = imageItems.find { it.id == selectedImageId } ?: return@FilledTonalButton
                                            vault.addDerivedVersion(item.id, item.activeVersion?.id ?: item.originalVersionId, res.bytes, res.mime, "Optimized (${res.width}x${res.height})")
                                            onVaultChanged()
                                            onMessage("Saved new version to Library.")
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { Text("Save to Library") }
                                }

                                ocrText?.let { txt ->
                                    Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                                        Text(txt, modifier = Modifier.padding(12.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            vault.ingestText("Extracted Text", txt, "local_ocr", forceSensitive = false)
                                            onVaultChanged()
                                            onMessage("Saved extracted text to Library.")
                                        },
                                    ) { Text("Save Extracted Text") }
                                }
                            }
                        }
                    }
                }

                ToolKind.PDF -> item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (pdfItems.isNotEmpty()) {
                                Text("Choose PDF(s):", style = MaterialTheme.typography.labelMedium)
                                pdfItems.forEach { p ->
                                    val checked = p.id in selectedPdfIds
                                    FilterChip(
                                        selected = checked,
                                        onClick = {
                                            selectedPdfIds = if (checked) selectedPdfIds - p.id else selectedPdfIds + p.id
                                            pdfInfo = null
                                            extractedPdfText = null
                                        },
                                        label = { Text("${p.title} (${UchCoreUtils.formatBytes(p.activeVersion?.bytes ?: 0)})") },
                                    )
                                }

                                val primaryPdf = pdfItems.firstOrNull { it.id in selectedPdfIds }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        enabled = primaryPdf != null,
                                        onClick = {
                                            val item = primaryPdf ?: return@FilledTonalButton
                                            val ver = item.activeVersion ?: return@FilledTonalButton
                                            runCatching { MediaEngines.inspectPdfLocally(context, vault.readBlobBytes(ver)) }
                                                .onSuccess { pdfInfo = it }
                                                .onFailure { onMessage(it.message ?: "Inspect failed") }
                                        },
                                    ) { Text("Check Pages") }
                                    FilledTonalButton(
                                        enabled = primaryPdf != null,
                                        onClick = {
                                            val item = primaryPdf ?: return@FilledTonalButton
                                            val ver = item.activeVersion ?: return@FilledTonalButton
                                            runCatching { MediaEngines.extractPdfTextLocally(vault.readBlobBytes(ver)) }
                                                .onSuccess { extractedPdfText = it.ifBlank { "(No embedded text found)" } }
                                                .onFailure { onMessage(it.message ?: "Text extract failed") }
                                        },
                                    ) { Text("Extract Text") }
                                }

                                pdfInfo?.let { info ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        AssistChip(onClick = {}, label = { Text("${info.pageCount} page(s)") })
                                        if (info.hasSignatureMarkers) AssistChip(onClick = {}, label = { Text("Digitally Signed") })
                                        if (info.isEncrypted) AssistChip(onClick = {}, label = { Text("Password Locked") })
                                    }
                                    info.previewThumbnail?.let { bmp ->
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = "PDF Page 1",
                                            modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
                                            contentScale = ContentScale.Fit,
                                        )
                                    }
                                }

                                extractedPdfText?.let { txt ->
                                    Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                                        Text(txt.take(2500), modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            vault.ingestText("${primaryPdf?.title ?: "PDF"} Text", txt, "local_tool")
                                            onVaultChanged()
                                            onMessage("Saved extracted PDF text to Library.")
                                        },
                                    ) { Text("Save Text to Library") }
                                }

                                if (selectedPdfIds.size >= 2) {
                                    Button(
                                        onClick = {
                                            val selected = pdfItems.filter { it.id in selectedPdfIds }
                                            val bufs = selected.mapNotNull { it.activeVersion?.let { v -> vault.readBlobBytes(v) } }
                                            runCatching { MediaEngines.mergePdfsLocally(bufs, allowSigInvalidate) }
                                                .onSuccess { merged ->
                                                    vault.ingestBytes("Merged (${selected.size}).pdf", merged, "merged.pdf", "local_tool")
                                                    onVaultChanged()
                                                    onMessage("Merged ${selected.size} PDFs (${UchCoreUtils.formatBytes(merged.size.toLong())}).")
                                                }
                                                .onFailure { onMessage(it.message ?: "Merge failed") }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { Text("Merge ${selectedPdfIds.size} Selected PDFs") }
                                }

                                TextButton(onClick = { showAdvancedPdf = !showAdvancedPdf }) {
                                    Text(if (showAdvancedPdf) "Hide Page & Privacy Tools" else "Extract Pages, Rotate & Remove Metadata")
                                    Spacer(Modifier.size(4.dp))
                                    Icon(if (showAdvancedPdf) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
                                }

                                AnimatedVisibility(visible = showAdvancedPdf) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(
                                            value = pdfPagesSpec,
                                            onValueChange = { pdfPagesSpec = it },
                                            modifier = Modifier.fillMaxWidth(),
                                            label = { Text("Pages to keep (e.g. 1,3)") },
                                            singleLine = true,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf(0, 90, 180, 270).forEach { deg ->
                                                FilterChip(selected = pdfRotateDeg == deg, onClick = { pdfRotateDeg = deg }, label = { Text("${deg}°") })
                                            }
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(checked = pdfStripMeta, onCheckedChange = { pdfStripMeta = it })
                                            Text("Remove hidden author/app metadata", style = MaterialTheme.typography.bodySmall)
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(checked = allowSigInvalidate, onCheckedChange = { allowSigInvalidate = it })
                                            Text("Allow editing signed PDFs (breaks digital signature)", style = MaterialTheme.typography.bodySmall)
                                        }
                                        Button(
                                            enabled = primaryPdf != null,
                                            onClick = {
                                                val item = primaryPdf ?: return@Button
                                                val ver = item.activeVersion ?: return@Button
                                                val pages = pdfPagesSpec.split(",").mapNotNull { it.trim().toIntOrNull() }
                                                runCatching {
                                                    MediaEngines.extractAndRotatePdfLocally(
                                                        vault.readBlobBytes(ver),
                                                        pages,
                                                        pdfRotateDeg,
                                                        pdfStripMeta,
                                                        allowSigInvalidate,
                                                    )
                                                }.onSuccess { out ->
                                                    vault.addDerivedVersion(item.id, ver.id, out, "application/pdf", "Extract pages=$pdfPagesSpec rot=$pdfRotateDeg")
                                                    onVaultChanged()
                                                    onMessage("Saved edited PDF (${UchCoreUtils.formatBytes(out.size.toLong())}).")
                                                }.onFailure { onMessage(it.message ?: "Edit failed") }
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) { Text("Apply Page & Rotation Edits") }
                                        FilledTonalButton(
                                            enabled = primaryPdf != null,
                                            onClick = {
                                                val item = primaryPdf ?: return@FilledTonalButton
                                                val ver = item.activeVersion ?: return@FilledTonalButton
                                                runCatching { MediaEngines.stripPdfMetadataLocally(vault.readBlobBytes(ver), allowSigInvalidate) }
                                                    .onSuccess { out ->
                                                        vault.addDerivedVersion(item.id, ver.id, out, "application/pdf", "Removed hidden metadata")
                                                        onVaultChanged()
                                                        onMessage("Saved clean PDF version.")
                                                    }
                                                    .onFailure { onMessage(it.message ?: "Failed") }
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) { Text("Strip Hidden Metadata Only") }
                                    }
                                }
                            } else {
                                Text("Add a PDF in the Library tab first, or combine your saved images below.", style = MaterialTheme.typography.bodyMedium)
                            }

                            FilledTonalButton(
                                enabled = imageItems.isNotEmpty(),
                                onClick = {
                                    runCatching {
                                        val imgs = imageItems.mapNotNull { it.activeVersion?.let { v -> vault.readBlobBytes(v) } }
                                        val pdfBytes = MediaEngines.imagesToPdfLocally(imgs)
                                        vault.ingestBytes("Packaged Images.pdf", pdfBytes, "packaged-images.pdf", "local_tool")
                                        onVaultChanged()
                                        onMessage("Created ${imgs.size}-page PDF in Library.")
                                    }.onFailure { onMessage(it.message ?: "Images-to-PDF failed") }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Combine Library Images into 1 PDF") }
                        }
                    }
                }

                ToolKind.TEXT -> item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = textInput,
                                onValueChange = { textInput = it },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 5,
                                label = { Text("Paste text or spreadsheet rows") },
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { textOutput = UchCoreUtils.transformText(textInput, "normalize_whitespace") }) { Text("Tidy Text") }
                                FilledTonalButton(onClick = { textOutput = UchCoreUtils.convertTable(textInput, toJson = false) }) { Text("Safe CSV") }
                                FilledTonalButton(onClick = { textOutput = UchCoreUtils.convertTable(textInput, toJson = true) }) { Text("JSON") }
                            }
                            if (textOutput.isNotBlank()) {
                                Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                                    Text(textOutput, modifier = Modifier.padding(12.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                                }
                                FilledTonalButton(
                                    onClick = {
                                        vault.ingestText("Cleaned Output", textOutput, "local_tool")
                                        onVaultChanged()
                                        onMessage("Saved output to Library.")
                                    },
                                ) { Text("Save to Library") }
                            }
                        }
                    }
                }

                ToolKind.MEDIA -> item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (mediaItems.isEmpty()) {
                                Text("Add a video or audio clip in the Library tab first.", style = MaterialTheme.typography.bodyMedium)
                            } else {
                                mediaItems.forEach { m ->
                                    FilterChip(selected = selectedMediaId == m.id, onClick = { selectedMediaId = m.id }, label = { Text(m.title) })
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(value = trimStartSec, onValueChange = { trimStartSec = it }, modifier = Modifier.weight(1f), label = { Text("Start (seconds)") }, singleLine = true)
                                    OutlinedTextField(value = trimEndSec, onValueChange = { trimEndSec = it }, modifier = Modifier.weight(1f), label = { Text("End (optional)") }, singleLine = true)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            val item = mediaItems.find { it.id == selectedMediaId } ?: return@Button
                                            val ver = item.activeVersion ?: return@Button
                                            runCatching {
                                                MediaEngines.trimOrExtractAudioLocally(
                                                    context,
                                                    vault.readBlobBytes(ver),
                                                    trimStartSec.toDoubleOrNull() ?: 0.0,
                                                    trimEndSec.toDoubleOrNull(),
                                                    audioOnly = false,
                                                )
                                            }.onSuccess { out ->
                                                vault.addDerivedVersion(item.id, ver.id, out, "video/mp4", "Trimmed ${trimStartSec}s-${trimEndSec.ifBlank { "end" }}")
                                                onVaultChanged()
                                                onMessage("Saved trimmed clip (${UchCoreUtils.formatBytes(out.size.toLong())}).")
                                            }.onFailure { onMessage(it.message ?: "Media trim failed") }
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text("Trim Clip") }
                                    FilledTonalButton(
                                        onClick = {
                                            val item = mediaItems.find { it.id == selectedMediaId } ?: return@FilledTonalButton
                                            val ver = item.activeVersion ?: return@FilledTonalButton
                                            runCatching {
                                                MediaEngines.trimOrExtractAudioLocally(
                                                    context,
                                                    vault.readBlobBytes(ver),
                                                    trimStartSec.toDoubleOrNull() ?: 0.0,
                                                    trimEndSec.toDoubleOrNull(),
                                                    audioOnly = true,
                                                )
                                            }.onSuccess { out ->
                                                vault.ingestBytes("${item.title}.m4a", out, "${item.title}.m4a", "local_tool")
                                                onVaultChanged()
                                                onMessage("Saved audio track (${UchCoreUtils.formatBytes(out.size.toLong())}).")
                                            }.onFailure { onMessage(it.message ?: "Audio extract failed") }
                                        },
                                    ) { Text("Save Audio Only") }
                                }
                            }
                        }
                    }
                }

                ToolKind.ZIP -> item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Packages your latest Library items into a clean, safe ZIP file on your phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(
                                enabled = items.any { it.state == "ready" },
                                onClick = {
                                    val ready = items.filter { it.state == "ready" }.take(15)
                                    val entries = ready.mapNotNull { it.activeVersion?.let { v -> it.title to vault.readBlobBytes(v) } }
                                    val zipBytes = UchCoreUtils.createSafeZip(entries)
                                    vault.ingestBytes("UCH Bundle.zip", zipBytes, "uch-bundle.zip", "local_tool")
                                    onVaultChanged()
                                    onMessage("Created ZIP (${UchCoreUtils.formatBytes(zipBytes.size.toLong())}) with ${entries.size} files.")
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Create ZIP Bundle") }
                        }
                    }
                }
            }
        }
    }
}
