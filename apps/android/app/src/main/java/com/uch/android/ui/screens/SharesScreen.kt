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
import androidx.compose.material.icons.filled.ContentCopy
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

    // Multi-Item Collection Composer state (COL-01..COL-08)
    var collectionTitle by remember { mutableStateOf("Deliverable Collection") }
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
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("One-Time Code Transfer (OUT-06)", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = claimCode,
                        onValueChange = { claimCode = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Claim incoming pairing code") },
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
                            ) { Text("Send Selected Item") }
                        }
                    }
                    generatedTransferCode?.let { code ->
                        Text("Single-use code (15m): $code", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // Multi-Item Collection Composer & Packaging (COL-01..COL-08)
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Deliverable Composer & Collections (COL-01)", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = collectionTitle,
                        onValueChange = { collectionTitle = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Collection Title") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = collectionNote,
                        onValueChange = { collectionNote = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Section note (optional)") },
                        singleLine = true,
                    )
                    readyItems.take(8).forEach { it ->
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
                                onMessage("Packaged collection ZIP (${UchCoreUtils.formatBytes(zip.size.toLong())}) into Library.")
                            },
                        ) { Text("Export ZIP") }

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
                                        onMessage("Published collection: ${res.viewerUrl}")
                                    }.onFailure { onMessage(it.message ?: "Collection publish failed") }
                                }
                            },
                        ) { Text("Publish Collection") }
                    }
                }
            }
        }

        if (!isSignedIn) {
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Hosted Shares & Analytics", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Sign in under Settings to publish hosted links, password gates, QR codes, and view engagement analytics.",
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
                            Text("Publish Hosted Share", style = MaterialTheme.typography.titleMedium)
                            FilledTonalButton(onClick = { refreshShares() }) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Refresh")
                            }
                        }

                        if (readyItems.isEmpty()) {
                            Text("Add an item to your Library first.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            readyItems.take(5).forEach { it ->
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
                                    label = { Text("Public Link") },
                                )
                                FilterChip(
                                    selected = shareMode == "password_gated",
                                    onClick = { shareMode = "password_gated" },
                                    label = { Text("Password") },
                                )
                            }
                            if (shareMode == "password_gated") {
                                OutlinedTextField(
                                    value = password,
                                    onValueChange = { password = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Share password") },
                                    singleLine = true,
                                )
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Allow recipient downloads")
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
                                            onMessage("Published hosted link: ${created.viewerUrl}")
                                        } catch (e: Exception) {
                                            onMessage(e.message ?: "Publish failed")
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Create & Publish Link") }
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
                        Text("${s.mode} • ${s.viewCount} views • ${s.downloadCount} downloads", style = MaterialTheme.typography.bodySmall)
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
                                            onMessage("Share revoked.")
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
                    Text("Qualified Opens (human): ${stats.qualifiedOpens}")
                    Text("Estimated Visitors: ${stats.estimatedVisitors}")
                    Text("Downloads (Start / Complete): ${stats.downloadStarts} / ${stats.downloadCompletions}")
                    Text("Preview Bots Excluded: ${stats.botsExcluded}")
                }
            },
            confirmButton = { TextButton(onClick = { analytics = null }) { Text("Close") } },
        )
    }
}
