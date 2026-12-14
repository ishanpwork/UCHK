package com.uch.android.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.widget.ImageView
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.uch.android.core.UchCoreUtils
import com.uch.android.data.LocalItem
import com.uch.android.data.LocalSnippet
import com.uch.android.data.UchVaultDb
import java.io.File

private fun formatDuration(ms: Long?): String {
    if (ms == null || ms <= 0) return ""
    val sec = ms / 1000
    val m = sec / 60
    val s = sec % 60
    return "%d:%02d".format(m, s)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    items: List<LocalItem>,
    snippets: List<LocalSnippet>,
    vault: UchVaultDb,
    capturePaused: Boolean,
    isSignedIn: Boolean,
    onPasteFromClipboard: () -> Unit,
    onImportFile: () -> Unit,
    onSaveTextClip: (title: String, body: String, forceSensitive: Boolean) -> Unit,
    onRefreshLinkPreview: (LocalItem) -> Unit,
    onSaveSnippet: (title: String, bodyTemplate: String) -> Unit,
    onResolveSnippetAndCopy: (LocalSnippet, Map<String, String>) -> Unit,
    onCopyItem: (LocalItem, preferPlain: Boolean) -> Unit,
    onShareViaAndroid: (LocalItem) -> Unit,
    onSyncItem: (LocalItem) -> Unit,
    onPublishShare: (LocalItem) -> Unit,
    onTogglePin: (LocalItem) -> Unit,
    onTrashOrDelete: (LocalItem) -> Unit,
    onRestore: (LocalItem) -> Unit,
    onOpenInTools: (LocalItem) -> Unit,
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var selectedItem by remember { mutableStateOf<LocalItem?>(null) }
    var quickNote by remember { mutableStateOf("") }
    var sensitiveWarning by remember { mutableStateOf<String?>(null) }

    var snippetTitle by remember { mutableStateOf("") }
    var snippetBody by remember { mutableStateOf("Hi {{client}}, please review {{document}}.") }
    var activeSnippet by remember { mutableStateOf<LocalSnippet?>(null) }
    var snippetValues by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    val filtered = remember(items, search, filter) {
        items.filter { item ->
            val matchType = when (filter) {
                "all" -> item.state != "trashed"
                "pinned" -> item.isPinned && item.state != "trashed"
                "trash" -> item.state == "trashed"
                "text" -> (item.logicalType == "text" || item.logicalType == "rich_text" || item.logicalType == "table") && item.state != "trashed"
                "media" -> (item.logicalType == "audio" || item.logicalType == "video") && item.state != "trashed"
                "files" -> (item.logicalType == "pdf" || item.logicalType == "archive" || item.logicalType == "binary") && item.state != "trashed"
                else -> item.logicalType == filter && item.state != "trashed"
            }
            val ver = item.activeVersion
            val bodySample = if (ver != null && (ver.mime.startsWith("text/") || ver.mime == "application/json")) {
                vault.readBlobBytes(ver).toString(Charsets.UTF_8).take(1500)
            } else ""
            val matchQuery = search.isBlank() ||
                item.title.contains(search, ignoreCase = true) ||
                item.logicalType.contains(search, ignoreCase = true) ||
                (item.linkPreview?.description?.contains(search, ignoreCase = true) == true) ||
                (item.linkPreview?.url?.contains(search, ignoreCase = true) == true) ||
                bodySample.contains(search, ignoreCase = true)
            matchType && matchQuery
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Quick Capture & Auto-Clipboard", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = quickNote,
                        onValueChange = { quickNote = it; sensitiveWarning = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Paste text, link, or table rows") },
                        minLines = 2,
                        maxLines = 4,
                    )
                    if (sensitiveWarning != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    "Sensitive pattern suppressed (IN-03): $sensitiveWarning",
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { sensitiveWarning = null; quickNote = "" }) { Text("Discard") }
                                    Button(onClick = {
                                        onSaveTextClip("", quickNote, true)
                                        quickNote = ""
                                        sensitiveWarning = null
                                    }) { Text("Save Anyway") }
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(onClick = onPasteFromClipboard, enabled = !capturePaused) {
                            Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Clipboard")
                        }
                        FilledTonalButton(onClick = onImportFile, enabled = !capturePaused) {
                            Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("File")
                        }
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                try {
                                    onSaveTextClip("", quickNote, false)
                                    quickNote = ""
                                } catch (e: SecurityException) {
                                    sensitiveWarning = e.message
                                }
                            },
                            enabled = quickNote.isNotBlank() && !capturePaused,
                        ) { Text("Save") }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                placeholder = { Text("Search clips, links, files, text...") },
            )
        }

        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    "all" to "All",
                    "pinned" to "Pinned",
                    "text" to "Text",
                    "url" to "Links",
                    "image" to "Images & GIFs",
                    "media" to "Audio & Video",
                    "files" to "PDF & Files",
                    "trash" to "Trash",
                ).forEach { (key, label) ->
                    FilterChip(selected = filter == key, onClick = { filter = key }, label = { Text(label) })
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                Surface(tonalElevation = 1.dp, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "No items yet. Copy anything while using UCH Keyboard (text, links, images, GIFs, audio, video) or import a file.",
                        modifier = Modifier.padding(20.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(filtered, key = { it.id }) { item ->
                val ver = item.activeVersion
                ElevatedCard(onClick = { selectedItem = item }, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (item.isPinned) {
                                    Icon(Icons.Default.PushPin, contentDescription = "Pinned", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                }
                                Text(
                                    item.linkPreview?.title ?: item.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (ver?.mime == "image/gif") {
                                    AssistChip(onClick = { selectedItem = item }, label = { Text("GIF") })
                                } else if (!item.htmlText.isNullOrBlank()) {
                                    AssistChip(onClick = { selectedItem = item }, label = { Text("HTML") })
                                }
                                AssistChip(
                                    onClick = { selectedItem = item },
                                    label = {
                                        Text(
                                            when {
                                                item.state == "quarantined" -> "Quarantined"
                                                item.storageLocation == "synced" -> "Synced"
                                                else -> "Local"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    },
                                )
                            }
                        }

                        // Rich Card Previews by Type (Raycast / Maccy style)
                        if (item.logicalType == "url" && item.linkPreview != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                        Text(item.linkPreview.domain, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                    }
                                    item.linkPreview.description?.let { desc ->
                                        Text(desc, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text(
                                        item.linkPreview.url,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        } else if (ver != null && ver.mime.startsWith("image/") && ver.mime != "image/svg+xml") {
                            val bmp = remember(ver.id) {
                                val bytes = vault.readBlobBytes(ver)
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            }
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = item.title,
                                    modifier = Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(8.dp)),
                                    contentScale = ContentScale.Crop,
                                )
                            }
                        } else if (ver != null && ver.mime.startsWith("video/")) {
                            val thumb = remember(ver.id) { extractVideoFrame(vault.getBlobFile(ver)) }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (thumb != null) {
                                    Image(
                                        bitmap = thumb.asImageBitmap(),
                                        contentDescription = item.title,
                                        modifier = Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)),
                                        contentScale = ContentScale.Crop,
                                    )
                                } else {
                                    Icon(Icons.Default.VideoFile, contentDescription = null, modifier = Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                                }
                                Text(
                                    "Video • ${formatDuration(item.mediaDurationMs)} • ${UchCoreUtils.formatBytes(ver.bytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else if (ver != null && ver.mime.startsWith("audio/")) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Default.AudioFile, contentDescription = null, modifier = Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(
                                    "Audio • ${formatDuration(item.mediaDurationMs)} • ${UchCoreUtils.formatBytes(ver.bytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else if (ver != null && (ver.mime.startsWith("text/") || ver.mime == "application/json")) {
                            val preview = remember(ver.id) { vault.readBlobBytes(ver).toString(Charsets.UTF_8).take(140) }
                            Text(
                                preview,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Text(
                            "${ver?.mime ?: item.logicalType} • ${UchCoreUtils.formatBytes(ver?.bytes ?: 0)} • ${item.versions.size} ver(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Reusable Snippets with Placeholders (LIB-18)
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Reusable Snippets ({{placeholders}})", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = snippetTitle,
                        onValueChange = { snippetTitle = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Snippet name") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = snippetBody,
                        onValueChange = { snippetBody = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Template with {{placeholder}}") },
                        minLines = 2,
                    )
                    Button(
                        enabled = snippetTitle.isNotBlank() && snippetBody.isNotBlank(),
                        onClick = {
                            onSaveSnippet(snippetTitle, snippetBody)
                            snippetTitle = ""
                        },
                    ) { Text("Save Snippet") }

                    snippets.forEach { sn ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(sn.title, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Fields: ${vault.extractSnippetPlaceholders(sn.bodyTemplate).joinToString().ifBlank { "none" }}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            FilledTonalButton(onClick = { activeSnippet = sn; snippetValues = emptyMap() }) { Text("Use") }
                        }
                    }

                    activeSnippet?.let { sn ->
                        HorizontalDivider()
                        Text("Fill values for \"${sn.title}\"", style = MaterialTheme.typography.titleSmall)
                        vault.extractSnippetPlaceholders(sn.bodyTemplate).forEach { ph ->
                            OutlinedTextField(
                                value = snippetValues[ph] ?: "",
                                onValueChange = { v -> snippetValues = snippetValues + (ph to v) },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(ph) },
                                singleLine = true,
                            )
                        }
                        Button(onClick = {
                            onResolveSnippetAndCopy(sn, snippetValues)
                            activeSnippet = null
                        }) { Text("Resolve & Copy Text") }
                    }
                }
            }
        }
    }

    selectedItem?.let { current ->
        val latest = items.find { it.id == current.id } ?: current
        val ver = latest.activeVersion
        ModalBottomSheet(onDismissRequest = { selectedItem = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(latest.linkPreview?.title ?: latest.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = { onTogglePin(latest) }) {
                        Icon(
                            Icons.Default.PushPin,
                            contentDescription = if (latest.isPinned) "Unpin" else "Pin",
                            tint = if (latest.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (latest.state == "trashed") {
                        IconButton(onClick = { onRestore(latest); selectedItem = null }) {
                            Icon(Icons.Default.RestoreFromTrash, contentDescription = "Restore")
                        }
                    }
                    IconButton(onClick = { onTrashOrDelete(latest); selectedItem = null }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                    }
                }

                if (ver != null) {
                    Text(
                        "${ver.mime} • ${UchCoreUtils.formatBytes(ver.bytes)} • SHA-256 ${ver.hashSha256.take(12)}…",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )

                    val blobFile = remember(ver.id) { vault.getBlobFile(ver) }
                    val rawBytes = remember(ver.id) { vault.readBlobBytes(ver) }

                    // Rich Link Preview inside Sheet
                    if (latest.logicalType == "url" && latest.linkPreview != null) {
                        Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(latest.linkPreview.domain, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                latest.linkPreview.title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                                latest.linkPreview.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                Text(latest.linkPreview.url, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(onClick = {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(latest.linkPreview.url)))
                                        }
                                    }) {
                                        Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text("Open Link")
                                    }
                                    OutlinedButton(onClick = { onRefreshLinkPreview(latest) }) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text("Fetch Preview")
                                    }
                                }
                            }
                        }
                    } else if (ver.mime == "image/gif" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && blobFile.exists()) {
                        // Animated GIF playback (API 28+)
                        AndroidView(
                            factory = { ctx ->
                                ImageView(ctx).apply {
                                    adjustViewBounds = true
                                    scaleType = ImageView.ScaleType.FIT_CENTER
                                    runCatching {
                                        val source = ImageDecoder.createSource(blobFile)
                                        val drawable = ImageDecoder.decodeDrawable(source)
                                        setImageDrawable(drawable)
                                        if (drawable is AnimatedImageDrawable) drawable.start()
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                        )
                    } else if (ver.mime.startsWith("image/") && ver.mime != "image/svg+xml") {
                        val bmp = remember(ver.id) { BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = latest.title,
                                modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                                contentScale = ContentScale.Fit,
                            )
                        }
                    } else if (ver.mime.startsWith("video/") && blobFile.exists()) {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    val mc = MediaController(ctx)
                                    mc.setAnchorView(this)
                                    setMediaController(mc)
                                    setVideoPath(blobFile.absolutePath)
                                    setOnPreparedListener { mp -> mp.isLooping = false }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(220.dp),
                        )
                    } else if (ver.mime.startsWith("audio/") && blobFile.exists()) {
                        InlineAudioPlayer(blobFile, latest.mediaDurationMs)
                    } else if (ver.mime.startsWith("text/") || ver.mime == "application/json") {
                        Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                rawBytes.toString(Charsets.UTF_8).take(2500),
                                modifier = Modifier.padding(12.dp),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(onClick = { onCopyItem(latest, true) }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(if (!latest.htmlText.isNullOrBlank()) "Copy Plain" else "Copy")
                    }
                    if (!latest.htmlText.isNullOrBlank()) {
                        FilledTonalButton(onClick = { onCopyItem(latest, false) }) {
                            Text("Copy Rich HTML")
                        }
                    }
                    FilledTonalButton(onClick = { onShareViaAndroid(latest) }) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Android Share")
                    }
                    if (ver?.mime?.startsWith("image/") == true || ver?.mime?.startsWith("text/") == true || ver?.mime == "application/pdf" || ver?.mime?.startsWith("video/") == true || ver?.mime?.startsWith("audio/") == true) {
                        FilledTonalButton(onClick = { selectedItem = null; onOpenInTools(latest) }) { Text("Transform") }
                    }
                    if (isSignedIn) {
                        FilledTonalButton(onClick = { onSyncItem(latest) }) {
                            Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(if (latest.cloudObjectId != null) "Synced" else "Sync")
                        }
                        Button(onClick = { onPublishShare(latest); selectedItem = null }) { Text("Hosted Link") }
                    }
                }

                HorizontalDivider()
                Text("Version Lineage (${latest.versions.size})", style = MaterialTheme.typography.titleSmall)
                latest.versions.forEach { v ->
                    Text(
                        "• ${v.kind.uppercase()} (${UchCoreUtils.formatBytes(v.bytes)}) ${if (v.id == latest.currentVersionId) "[Active]" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun InlineAudioPlayer(file: File, durationMs: Long?) {
    var playing by remember { mutableStateOf(false) }
    val player = remember(file.absolutePath) {
        MediaPlayer().apply {
            runCatching {
                setDataSource(file.absolutePath)
                prepare()
            }
        }
    }
    DisposableEffect(file.absolutePath) {
        player.setOnCompletionListener { playing = false }
        onDispose {
            runCatching {
                if (player.isPlaying) player.stop()
                player.release()
            }
        }
    }
    Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilledTonalButton(onClick = {
                if (playing) {
                    player.pause()
                    playing = false
                } else {
                    player.start()
                    playing = true
                }
            }) {
                Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null)
                Spacer(Modifier.size(6.dp))
                Text(if (playing) "Pause" else "Play Audio")
            }
            Text("Duration: ${formatDuration(durationMs).ifBlank { "Audio" }}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun extractVideoFrame(file: File): Bitmap? {
    if (!file.exists()) return null
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        retriever.getFrameAtTime(0)
    } catch (_: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}
