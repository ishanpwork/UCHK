package com.uch.android.ui.screens

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PhonelinkSetup
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.uch.android.core.UchCoreUtils
import com.uch.android.data.LocalItem
import com.uch.android.data.RemoteAnalytics
import com.uch.android.data.RemoteShare
import com.uch.android.data.UchApiClient
import com.uch.android.data.UchVaultDb
import kotlinx.coroutines.launch

private enum class ShareSection { TRANSFER, BUNDLE, WEB_LINK }

@Composable
fun SharesScreen(
    items: List<LocalItem>,
    vault: UchVaultDb,
    api: UchApiClient,
    isSignedIn: Boolean,
    onVaultChanged: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeSection by remember { mutableStateOf<ShareSection?>(null) }
    var shares by remember { mutableStateOf<List<RemoteShare>>(emptyList()) }
    var qrUrl by remember { mutableStateOf<String?>(null) }
    var analytics by remember { mutableStateOf<Pair<String, RemoteAnalytics>?>(null) }

    // Create share form
    val readyItems = remember(items) { items.filter { it.state == "ready" } }
    var selectedItemId by remember(readyItems) { mutableStateOf(readyItems.firstOrNull()?.id) }
    var shareMode by remember { mutableStateOf("anyone_with_link") }
    var password by remember { mutableStateOf("") }
    var downloadAllowed by remember { mutableStateOf(true) }

    // One-Time Transfer state
    var generatedTransferCode by remember { mutableStateOf<String?>(null) }
    var claimCode by remember { mutableStateOf("") }

    // Multi-Item Bundle state
    var collectionTitle by remember { mutableStateOf("Deliverable Bundle") }
    var collectionNote by remember { mutableStateOf("") }
    var collectionSelectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    fun refreshShares() {
        if (!isSignedIn) return
        scope.launch {
            try {
                shares = api.listShares()
            } catch (e: Exception) {
                onMessage(e.message ?: "Could not load shares")
            }
        }
    }

    LaunchedEffect(isSignedIn) {
        refreshShares()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (activeSection == null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Share & Send", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Choose how you want to send your items:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                ElevatedCard(onClick = { activeSection = ShareSection.TRANSFER }, modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        leadingContent = { Icon(Icons.Default.PhonelinkSetup, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        headlineContent = { Text("Send with a 1-Time Code") },
                        supportingContent = { Text("Move an item to another phone using a 15-minute pairing code") },
                        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    )
                }
            }

            item {
                ElevatedCard(onClick = { activeSection = ShareSection.BUNDLE }, modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        leadingContent = { Icon(Icons.Default.FolderCopy, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        headlineContent = { Text("Bundle Multiple Items") },
                        supportingContent = { Text("Combine clips, photos, and PDFs into a ZIP or shareable collection") },
                        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    )
                }
            }

            item {
                ElevatedCard(onClick = { activeSection = ShareSection.WEB_LINK }, modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        leadingContent = { Icon(Icons.Default.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        headlineContent = { Text("Web Links, QR Codes & View Tracking") },
                        supportingContent = {
                            Text(
                                if (isSignedIn) "Create trackable links, add passwords, or revoke access anytime (${shares.size} active)"
                                else "Optional: sign in under Settings to publish hosted web links",
                            )
                        },
                        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    )
                }
            }
        } else {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = { activeSection = null }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Share menu")
                    }
                    Text(
                        when (activeSection!!) {
                            ShareSection.TRANSFER -> "Send with a 1-Time Code"
                            ShareSection.BUNDLE -> "Bundle Multiple Items"
                            ShareSection.WEB_LINK -> "Web Links & Analytics"
                        },
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
            }

            when (activeSection!!) {
                ShareSection.TRANSFER -> item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Enter a code from another device to receive a file, or send one of your items.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = claimCode,
                                onValueChange = { claimCode = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Enter 1-time code to receive") },
                                singleLine = true,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = claimCode.isNotBlank(),
                                    onClick = {
                                        scope.launch {
                                            try {
                                                val received = api.claimTransferCode(claimCode)
                                                claimCode = ""
                                                onVaultChanged()
                                                onMessage("Received \"${received.title}\" into Library.")
                                            } catch (e: Exception) {
                                                onMessage(e.message ?: "Claim failed")
                                            }
                                        }
                                    },
                                ) { Text("Receive File") }

                                if (isSignedIn && selectedItemId != null) {
                                    FilledTonalButton(
                                        onClick = {
                                            val item = readyItems.find { it.id == selectedItemId } ?: return@FilledTonalButton
                                            scope.launch {
                                                try {
                                                    generatedTransferCode = api.createTransferCode(item)
                                                    onVaultChanged()
                                                } catch (e: Exception) {
                                                    onMessage(e.message ?: "Transfer creation failed")
                                                }
                                            }
                                        },
                                    ) { Text("Create Send Code") }
                                }
                            }
                            generatedTransferCode?.let { code ->
                                Text("Single-use code (valid 15 min): $code", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }

                ShareSection.BUNDLE -> item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = collectionTitle,
                                onValueChange = { collectionTitle = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Bundle Name") },
                                singleLine = true,
                            )
                            OutlinedTextField(
                                value = collectionNote,
                                onValueChange = { collectionNote = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Cover note (optional)") },
                                singleLine = true,
                            )
                            Text("Choose items to include:", style = MaterialTheme.typography.labelMedium)
                            readyItems.take(10).forEach { it ->
                                val checked = it.id in collectionSelectedIds
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { on ->
                                            collectionSelectedIds = if (on) collectionSelectedIds + it.id else collectionSelectedIds - it.id
                                        },
                                    )
                                    Text(it.title, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(
                                    enabled = collectionSelectedIds.isNotEmpty(),
                                    onClick = {
                                        val chosen = readyItems.filter { it.id in collectionSelectedIds }
                                        val entries = chosen.mapNotNull { it.activeVersion?.let { v -> it.title to vault.readBlobBytes(v) } }.toMutableList()
                                        val manifest = buildString {
                                            appendLine("Collection: $collectionTitle")
                                            if (collectionNote.isNotBlank()) appendLine("Note: $collectionNote")
                                            chosen.forEachIndexed { idx, x -> appendLine("${idx + 1}. ${x.title}") }
                                        }
                                        entries.add("MANIFEST.txt" to manifest.toByteArray())
                                        val zip = UchCoreUtils.createSafeZip(entries)
                                        vault.ingestBytes("$collectionTitle.zip", zip, "${UchCoreUtils.sanitizeFilename(collectionTitle)}.zip", "collection")
                                        onVaultChanged()
                                        onMessage("Saved ZIP bundle (${UchCoreUtils.formatBytes(zip.size.toLong())}) into Library.")
                                    },
                                ) { Text("Save as ZIP") }

                                Button(
                                    enabled = isSignedIn && collectionSelectedIds.isNotEmpty(),
                                    onClick = {
                                        val chosen = readyItems.filter { it.id in collectionSelectedIds }
                                        scope.launch {
                                            runCatching {
                                                api.createAndPublishCollectionShare(
                                                    title = collectionTitle.ifBlank { "Shared Collection" },
                                                    items = chosen,
                                                    notes = if (collectionNote.isNotBlank()) listOf(collectionNote) else emptyList(),
                                                )
                                            }.onSuccess { res ->
                                                onVaultChanged()
                                                refreshShares()
                                                onMessage("Published web collection: ${res.viewerUrl}")
                                            }.onFailure { onMessage(it.message ?: "Collection publish failed") }
                                        }
                                    },
                                ) { Text("Publish Web Link") }
                            }
                        }
                    }
                }

                ShareSection.WEB_LINK -> {
                    if (!isSignedIn) {
                        item {
                            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Sign in under Settings → Cloud Sync", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Hosted web links, QR codes, passwords, and open analytics require connecting to a UCH server. Local Library & Tools always work offline without an account.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    } else {
                        item {
                            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text("Publish a Web Link", style = MaterialTheme.typography.titleMedium)
                                        FilledTonalButton(onClick = { refreshShares() }) {
                                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.size(4.dp))
                                            Text("Refresh")
                                        }
                                    }

                                    if (readyItems.isEmpty()) {
                                        Text("Add an item in Library first.", style = MaterialTheme.typography.bodySmall)
                                    } else {
                                        readyItems.take(6).forEach { it ->
                                            FilterChip(
                                                selected = selectedItemId == it.id,
                                                onClick = { selectedItemId = it.id },
                                                label = { Text(it.title) },
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            FilterChip(
                                                selected = shareMode == "anyone_with_link",
                                                onClick = { shareMode = "anyone_with_link" },
                                                label = { Text("Anyone with Link") },
                                            )
                                            FilterChip(
                                                selected = shareMode == "password_gated",
                                                onClick = { shareMode = "password_gated" },
                                                label = { Text("Password Required") },
                                            )
                                        }
                                        if (shareMode == "password_gated") {
                                            OutlinedTextField(
                                                value = password,
                                                onValueChange = { password = it },
                                                modifier = Modifier.fillMaxWidth(),
                                                label = { Text("Link password (4+ chars)") },
                                                singleLine = true,
                                            )
                                        }
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Text("Allow downloads")
                                            Switch(checked = downloadAllowed, onCheckedChange = { downloadAllowed = it })
                                        }
                                        Button(
                                            enabled = selectedItemId != null && (shareMode != "password_gated" || password.length >= 4),
                                            onClick = {
                                                val item = readyItems.find { it.id == selectedItemId } ?: return@Button
                                                scope.launch {
                                                    try {
                                                        val created = api.createAndPublishShare(
                                                            item = item,
                                                            mode = shareMode,
                                                            password = password.takeIf { shareMode == "password_gated" },
                                                            downloadAllowed = downloadAllowed,
                                                        )
                                                        password = ""
                                                        onVaultChanged()
                                                        refreshShares()
                                                        onMessage("Created link: ${created.viewerUrl}")
                                                    } catch (e: Exception) {
                                                        onMessage(e.message ?: "Publish failed")
                                                    }
                                                }
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) { Text("Create Web Link") }
                                    }
                                }
                            }
                        }

                        items(shares, key = { it.id }) { s ->
                            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(s.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                        AssistChip(onClick = {}, label = { Text(s.status) })
                                    }
                                    Text("${s.viewCount} views • ${s.downloadCount} downloads", style = MaterialTheme.typography.bodySmall)
                                    Text(s.viewerUrl, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilledTonalButton(onClick = { onCopyText(s.viewerUrl, "Share URL") }) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.size(4.dp))
                                            Text("Copy")
                                        }
                                        FilledTonalButton(onClick = { qrUrl = s.viewerUrl }) {
                                            Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.size(4.dp))
                                            Text("QR")
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                val send = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, s.viewerUrl)
                                                }
                                                context.startActivity(Intent.createChooser(send, "Share link"))
                                            },
                                        ) { Text("Send") }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    try {
                                                        analytics = s.title to api.fetchAnalytics(s.id)
                                                    } catch (e: Exception) {
                                                        onMessage(e.message ?: "Analytics unavailable")
                                                    }
                                                }
                                            },
                                        ) { Text("Analytics") }
                                        if (s.status == "active") {
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        api.revokeShare(s.id)
                                                        refreshShares()
                                                        onMessage("Link revoked.")
                                                    }
                                                },
                                            ) { Text("Revoke", color = MaterialTheme.colorScheme.error) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    qrUrl?.let { url ->
        val qrBmp = remember(url) { UchCoreUtils.generateQrBitmap(url, 512) }
        AlertDialog(
            onDismissRequest = { qrUrl = null },
            title = { Text("Share QR Code") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Image(bitmap = qrBmp.asImageBitmap(), contentDescription = "Share QR Code", modifier = Modifier.size(220.dp))
                    Text(url, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { qrUrl = null }) { Text("Close") } },
        )
    }

    analytics?.let { (title, stats) ->
        AlertDialog(
            onDismissRequest = { analytics = null },
            title = { Text("Analytics: $title") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Human Opens: ${stats.qualifiedOpens}")
                    Text("Estimated Visitors: ${stats.estimatedVisitors}")
                    Text("Downloads (Started / Finished): ${stats.downloadStarts} / ${stats.downloadCompletions}")
                    Text("Link Preview Bots Ignored: ${stats.botsExcluded}")
                }
            },
            confirmButton = { TextButton(onClick = { analytics = null }) { Text("Close") } },
        )
    }
}
