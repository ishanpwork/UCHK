package com.uch.android.ime

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uch.android.UchApplication
import com.uch.android.core.UchCoreUtils
import com.uch.android.data.LocalItem
import com.uch.android.data.LocalSnippet
import java.io.File

enum class KeyboardHeightPreset(val label: String, val keyHeightDp: Int, val panelHeightDp: Int) {
    COMPACT("Compact", 49, 220),
    NORMAL("Normal", 56, 248),
    TALL("Tall", 62, 272),
}

enum class OneHandedSide(val label: String) {
    OFF("Full"),
    LEFT("Left"),
    RIGHT("Right"),
}

@Composable
fun GboardEmojiPanel(
    heightDp: Int,
    onSelectEmoji: (String) -> Unit,
    onBackspace: () -> Unit,
    onReturnToKeyboard: () -> Unit,
) {
    val context = LocalContext.current
    var selectedCatId by remember { mutableStateOf("recent") }
    var query by remember { mutableStateOf("") }
    var recentEmojis by remember { mutableStateOf(EmojiCatalog.loadRecent(context)) }

    val displayedGlyphs: List<String> = remember(selectedCatId, query, recentEmojis) {
        if (query.isNotBlank()) {
            EmojiCatalog.search(query).map { it.glyph }
        } else if (selectedCatId == "recent") {
            recentEmojis
        } else {
            EmojiCatalog.categories.find { it.id == selectedCatId }?.items?.map { it.glyph }.orEmpty()
        }
    }

    Column(modifier = Modifier.fillMaxWidth().height(heightDp.dp).padding(horizontal = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Clear", modifier = Modifier.size(16.dp))
                        }
                    }
                },
                placeholder = { Text("Search emoji...", style = MaterialTheme.typography.bodySmall) },
            )
            IconButton(onClick = onBackspace, modifier = Modifier.size(40.dp)) {
                Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "Backspace")
            }
        }

        if (query.isBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = selectedCatId == "recent",
                    onClick = { selectedCatId = "recent" },
                    label = { Text("Recent") },
                )
                EmojiCatalog.categories.forEach { cat ->
                    FilterChip(
                        selected = selectedCatId == cat.id,
                        onClick = { selectedCatId = cat.id },
                        label = { Text("${cat.icon} ${cat.title}") },
                    )
                }
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(8),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(displayedGlyphs) { glyph ->
                Surface(
                    onClick = {
                        EmojiCatalog.recordRecent(context, glyph)
                        recentEmojis = EmojiCatalog.loadRecent(context)
                        onSelectEmoji(glyph)
                    },
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Box(modifier = Modifier.height(42.dp), contentAlignment = Alignment.Center) {
                        Text(glyph, fontSize = 24.sp)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(onClick = onReturnToKeyboard, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
                Text("ABC", fontWeight = FontWeight.SemiBold)
            }
            Text("Tap to insert emoji", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(48.dp))
        }
    }
}

@Composable
fun GboardQuickMenuPanel(
    heightDp: Int,
    heightPreset: KeyboardHeightPreset,
    oneHandedSide: OneHandedSide,
    languageMode: KeyboardLanguageMode,
    seamlessKeys: Boolean,
    glideEnabled: Boolean,
    showNumberRow: Boolean,
    hapticsEnabled: Boolean,
    keyPopupsEnabled: Boolean,
    capturePaused: Boolean,
    onHeightChange: (KeyboardHeightPreset) -> Unit,
    onOneHandedChange: (OneHandedSide) -> Unit,
    onLanguageChange: (KeyboardLanguageMode) -> Unit,
    onSeamlessKeysChange: (Boolean) -> Unit,
    onGlideChange: (Boolean) -> Unit,
    onNumberRowChange: (Boolean) -> Unit,
    onHapticsChange: (Boolean) -> Unit,
    onKeyPopupsChange: (Boolean) -> Unit,
    onToggleAutoSave: () -> Unit,
    onSwitchKeyboard: () -> Unit,
    onOpenApp: () -> Unit,
    onDone: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Keyboard Settings & Layout", style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = onDone) { Text("Back to Keys") }
        }

        Text("Typing Language", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyboardLanguageMode.entries.forEach { lang ->
                FilterChip(
                    selected = languageMode == lang,
                    onClick = { onLanguageChange(lang) },
                    label = { Text(lang.label) },
                )
            }
        }

        Text("Keyboard Height", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyboardHeightPreset.entries.forEach { preset ->
                FilterChip(
                    selected = heightPreset == preset,
                    onClick = { onHeightChange(preset) },
                    label = { Text(preset.label) },
                )
            }
        }

        Text("One-Handed Mode", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OneHandedSide.entries.forEach { side ->
                FilterChip(
                    selected = oneHandedSide == side,
                    onClick = { onOneHandedChange(side) },
                    label = { Text(side.label) },
                )
            }
        }

        QuickToggleRow("Seamless Keys (No Separation)", seamlessKeys, onSeamlessKeysChange)
        QuickToggleRow("Swipe-to-Type (Glide)", glideEnabled, onGlideChange)
        QuickToggleRow("Always Show Number Row", showNumberRow, onNumberRowChange)
        QuickToggleRow("Key Preview Popups", keyPopupsEnabled, onKeyPopupsChange)
        QuickToggleRow("Key Vibration (Haptics)", hapticsEnabled, onHapticsChange)
        QuickToggleRow("Auto-Save Copied Clips", !capturePaused) { onToggleAutoSave() }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onSwitchKeyboard, modifier = Modifier.weight(1f)) {
                Text("Switch Keyboard")
            }
            OutlinedButton(onClick = onOpenApp, modifier = Modifier.weight(1f)) {
                Text("Open UCH App")
            }
        }
    }
}

@Composable
private fun QuickToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun GboardLibraryPanel(
    heightDp: Int,
    app: UchApplication,
    isSecureField: Boolean,
    vaultLocked: Boolean,
    capturePaused: Boolean,
    items: List<LocalItem>,
    snippets: List<LocalSnippet>,
    libFilter: String,
    acceptedMimes: List<String>,
    unsupportedFallbackItem: LocalItem?,
    onFilterChange: (String) -> Unit,
    onDismissFallback: () -> Unit,
    onReturnToKeyboard: () -> Unit,
    onOpenApp: () -> Unit,
    onPasteNow: () -> Unit,
    onToggleAutoSave: () -> Unit,
    onItemTap: (LocalItem) -> Unit,
    onTogglePin: (LocalItem) -> Unit,
    onSnippetInsertText: (String, String) -> Unit,
    onShareFallback: (LocalItem) -> Unit,
    onCopyTextFallback: (LocalItem) -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var activeSnippet by remember { mutableStateOf<LocalSnippet?>(null) }
    var placeholderValues by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    val visibleItems = remember(items, search) {
        if (search.isBlank()) items
        else items.filter {
            it.title.contains(search, ignoreCase = true) ||
                (it.linkPreview?.title?.contains(search, ignoreCase = true) == true) ||
                (it.linkPreview?.domain?.contains(search, ignoreCase = true) == true)
        }
    }

    Column(modifier = Modifier.fillMaxWidth().height(heightDp.dp).padding(horizontal = 8.dp)) {
        if (isSecureField || vaultLocked) {
            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (isSecureField) "Password field protected — Library hidden."
                    else "Keyboard Library hidden in Settings.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(10.dp))
                FilledTonalButton(onClick = onReturnToKeyboard) { Text("Back to Keyboard") }
            }
            return
        }

        if (unsupportedFallbackItem != null) {
            ElevatedCard(modifier = Modifier.fillMaxWidth().padding(4.dp)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "This app doesn't accept ${unsupportedFallbackItem.activeVersion?.mime ?: "this file"} directly from the keyboard.",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        "Accepted here: ${if (acceptedMimes.isEmpty()) "Plain text only" else acceptedMimes.joinToString()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            onShareFallback(unsupportedFallbackItem)
                            onDismissFallback()
                        }) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Share Sheet")
                        }
                        FilledTonalButton(onClick = { onCopyTextFallback(unsupportedFallbackItem) }) { Text("Copy") }
                        TextButton(onClick = onDismissFallback) { Text("Back") }
                    }
                }
            }
            return
        }

        activeSnippet?.let { sn ->
            val fields = remember(sn.id) { app.vault.extractSnippetPlaceholders(sn.bodyTemplate) }
            ElevatedCard(modifier = Modifier.fillMaxWidth().padding(4.dp)) {
                Column(
                    modifier = Modifier.padding(12.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Fill Template: ${sn.title}", style = MaterialTheme.typography.titleSmall)
                    fields.forEach { ph ->
                        OutlinedTextField(
                            value = placeholderValues[ph] ?: "",
                            onValueChange = { v -> placeholderValues = placeholderValues + (ph to v) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(ph) },
                            singleLine = true,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val resolved = runCatching { app.vault.resolveSnippet(sn.bodyTemplate, placeholderValues) }
                                    .getOrElse { sn.bodyTemplate }
                                onSnippetInsertText(resolved, sn.title)
                                activeSnippet = null
                            },
                        ) { Text("Insert Text") }
                        TextButton(onClick = { activeSnippet = null }) { Text("Cancel") }
                    }
                }
            }
            return
        }

        // Top Search & Quick Actions Bar inside Keyboard Library
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp)) },
                placeholder = { Text("Search clips, links, files...", style = MaterialTheme.typography.bodySmall) },
            )
            Surface(
                onClick = onPasteNow,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Default.ContentPaste, contentDescription = "Save clipboard now", modifier = Modifier.size(15.dp))
                    Text("Grab", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(
                "all" to "All",
                "pinned" to "Pinned",
                "url" to "Links",
                "text" to "Text",
                "image" to "Images/GIF",
                "media" to "Audio/Video",
                "files" to "Files",
                "snippets" to "Templates",
            ).forEach { (key, label) ->
                FilterChip(selected = libFilter == key, onClick = { onFilterChange(key) }, label = { Text(label) })
            }
            FilterChip(
                selected = !capturePaused,
                onClick = onToggleAutoSave,
                label = { Text(if (capturePaused) "Auto-Save Off" else "Auto-Save On") },
            )
            TextButton(onClick = onOpenApp) { Text("Open App") }
        }

        if (libFilter == "snippets") {
            if (snippets.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TextButton(onClick = onOpenApp) { Text("Create templates in UCH (+ Add → Templates)") }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(snippets, key = { it.id }) { sn ->
                        ElevatedCard(
                            onClick = {
                                val ph = app.vault.extractSnippetPlaceholders(sn.bodyTemplate)
                                if (ph.isEmpty()) onSnippetInsertText(sn.bodyTemplate, sn.title)
                                else {
                                    placeholderValues = emptyMap()
                                    activeSnippet = sn
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(sn.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                Text(sn.bodyTemplate, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        } else if (visibleItems.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No saved clips match", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onOpenApp) { Text("Open Universal Content Hub") }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(visibleItems.take(32), key = { it.id }) { item ->
                    val ver = item.activeVersion
                    val mime = ver?.mime.orEmpty()
                    val isImage = mime.startsWith("image/") && mime != "image/svg+xml"
                    val isVideo = mime.startsWith("video/")
                    val isAudio = mime.startsWith("audio/")
                    ElevatedCard(onClick = { onItemTap(item) }, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    item.linkPreview?.title ?: item.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { onTogglePin(item) }, modifier = Modifier.size(22.dp)) {
                                    Icon(
                                        Icons.Default.PushPin,
                                        contentDescription = if (item.isPinned) "Unpin" else "Pin",
                                        tint = if (item.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }

                            if (item.logicalType == "url" && item.linkPreview != null) {
                                Text(item.linkPreview.domain, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text(
                                    item.linkPreview.description ?: item.linkPreview.url,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else if (isImage && ver != null) {
                                val thumb = remember(ver.id) {
                                    val b = app.vault.readBlobBytes(ver)
                                    BitmapFactory.decodeByteArray(b, 0, b.size)
                                }
                                if (thumb != null) {
                                    Box {
                                        Image(
                                            bitmap = thumb.asImageBitmap(),
                                            contentDescription = item.title,
                                            modifier = Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(6.dp)),
                                            contentScale = ContentScale.Crop,
                                        )
                                        if (mime == "image/gif") {
                                            Surface(
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                shape = RoundedCornerShape(4.dp),
                                                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
                                            ) {
                                                Text("GIF", fontSize = 9.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                                            }
                                        }
                                    }
                                }
                            } else if (isVideo && ver != null) {
                                val thumb = remember(ver.id) { extractImeVideoThumb(app.vault.getBlobFile(ver)) }
                                if (thumb != null) {
                                    Image(
                                        bitmap = thumb.asImageBitmap(),
                                        contentDescription = item.title,
                                        modifier = Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(6.dp)),
                                        contentScale = ContentScale.Crop,
                                    )
                                } else {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Icon(Icons.Default.VideoFile, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                        Text("Video • ${UchCoreUtils.formatBytes(ver.bytes)}", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            } else if (isAudio && ver != null) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(Icons.Default.AudioFile, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                    Text("Audio • ${UchCoreUtils.formatBytes(ver.bytes)}", style = MaterialTheme.typography.bodySmall)
                                }
                            } else if (ver != null && (mime.startsWith("text/") || mime == "application/json")) {
                                val snippetPreview = remember(ver.id) { app.vault.readBlobBytes(ver).toString(Charsets.UTF_8).take(80) }
                                Text(
                                    snippetPreview,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                    Text("${item.logicalType} • ${UchCoreUtils.formatBytes(ver?.bytes ?: 0)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun extractImeVideoThumb(file: File): Bitmap? {
    if (!file.exists()) return null
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(file.absolutePath)
        r.getFrameAtTime(0)
    } catch (_: Exception) {
        null
    } finally {
        runCatching { r.release() }
    }
}
