package com.uch.android.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.uch.android.core.UchCoreUtils
import com.uch.android.data.LocalItem
import com.uch.android.data.LocalSnippet
import com.uch.android.data.UchVaultDb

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
    onSaveSnippet: (title: String, bodyTemplate: String) -> Unit,
    onResolveSnippetAndCopy: (LocalSnippet, Map<String, String>) -> Unit,
    onCopyItem: (LocalItem) -> Unit,
    onShareViaAndroid: (LocalItem) -> Unit,
    onSyncItem: (LocalItem) -> Unit,
    onPublishShare: (LocalItem) -> Unit,
    onTogglePin: (LocalItem) -> Unit,
    onTrashOrDelete: (LocalItem) -> Unit,
    onRestore: (LocalItem) -> Unit,
    onOpenInTools: (LocalItem) -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var selectedItem by remember { mutableStateOf<LocalItem?>(null) }
    var quickNote by remember { mutableStateOf("") }
    var sensitiveWarning by remember { mutableStateOf<String?>(null) }

    // Reusable Snippets state (LIB-18)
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
                else -> item.logicalType == filter && item.state != "trashed"
            }
            val matchQuery = search.isBlank() ||
                item.title.contains(search, ignoreCase = true) ||
                item.logicalType.contains(search, ignoreCase = true)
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
                    Text("Quick Capture", style = MaterialTheme.typography.titleMedium)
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
                        FilledTonalButton(
                            onClick = onPasteFromClipboard,
                            enabled = !capturePaused,
                        ) {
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
                        ) {
                            Text("Save")
                        }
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
                placeholder = { Text("Search private library...") },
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
                    "image" to "Images",
                    "pdf" to "PDF",
                    "url" to "Links",
                    "trash" to "Trash",
                ).forEach { (key, label) ->
                    FilterChip(
                        selected = filter == key,
                        onClick = { filter = key },
                        label = { Text(label) },
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                Surface(
                    tonalElevation = 1.dp,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "No items yet. Paste from clipboard, import a file, or share content from another app into UCH.",
                        modifier = Modifier.padding(20.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(filtered, key = { it.id }) { item ->
                val ver = item.activeVersion
                ElevatedCard(
                    onClick = { selectedItem = item },
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.elevatedCardColors(),
                ) {
                    ListItem(
                        headlineContent = {
                            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        supportingContent = {
                            Text(
                                "${item.logicalType} • ${UchCoreUtils.formatBytes(ver?.bytes ?: 0)} • ${item.versions.size} ver(s)",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (item.isPinned) {
                                    Icon(
                                        Icons.Default.PushPin,
                                        contentDescription = "Pinned",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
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
                        },
                    )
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
                            FilledTonalButton(onClick = { activeSnippet = sn; snippetValues = emptyMap() }) {
                                Text("Use")
                            }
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
                    Text(latest.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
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

                    val rawBytes = remember(ver.id) { vault.readBlobBytes(ver) }
                    if (ver.mime.startsWith("text/") || ver.mime == "application/json") {
                        Surface(
                            tonalElevation = 2.dp,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                rawBytes.toString(Charsets.UTF_8).take(2000),
                                modifier = Modifier.padding(12.dp),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    } else if (ver.mime.startsWith("image/") && ver.mime != "image/svg+xml") {
                        val bmp = remember(ver.id) { BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = latest.title,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 220.dp),
                                contentScale = ContentScale.Fit,
                            )
                        }
                    }

                    // Destination Size Check (TR-26, OUT-08)
                    val emailCap = 10_000_000L
                    Text(
                        if (ver.bytes <= emailCap) {
                            "Destination check: Fits 10 MB Email attachment cap (${UchCoreUtils.formatBytes(ver.bytes)})."
                        } else {
                            "Destination check: Exceeds 10 MB Email cap — compress in Tools or share a Hosted Link."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (ver?.mime?.startsWith("text/") == true || ver?.mime == "application/json") {
                        FilledTonalButton(onClick = { onCopyItem(latest) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Copy")
                        }
                    }
                    FilledTonalButton(onClick = { onShareViaAndroid(latest) }) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Android Share")
                    }
                    if (ver?.mime?.startsWith("image/") == true || ver?.mime?.startsWith("text/") == true || ver?.mime == "application/pdf") {
                        FilledTonalButton(onClick = { selectedItem = null; onOpenInTools(latest) }) {
                            Text("Transform")
                        }
                    }
                    if (isSignedIn) {
                        FilledTonalButton(onClick = { onSyncItem(latest) }) {
                            Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(if (latest.cloudObjectId != null) "Synced" else "Sync")
                        }
                        Button(onClick = { onPublishShare(latest); selectedItem = null }) {
                            Text("Hosted Link")
                        }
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
