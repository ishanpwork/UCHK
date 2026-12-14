package com.uch.android.ui.screens

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.uch.android.core.AppReleaseInfo
import com.uch.android.core.AppUpdater
import com.uch.android.core.UpdateCheckResult
import com.uch.android.data.UchApiClient
import com.uch.android.data.UchVaultDb
import com.uch.android.ime.UchInputMethodService
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun SettingsScreen(
    vault: UchVaultDb,
    api: UchApiClient,
    capturePaused: Boolean,
    vaultLocked: Boolean,
    accountEmail: String?,
    onToggleCapturePaused: (Boolean) -> Unit,
    onToggleVaultLocked: (Boolean) -> Unit,
    onAuthChanged: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onExportManifest: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val imm = remember { context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager }
    val expectedImeId = remember { ComponentName(context, UchInputMethodService::class.java).flattenToShortString() }

    val pkgInfo = remember { context.packageManager.getPackageInfo(context.packageName, 0) }
    val currentVersionName = pkgInfo.versionName ?: "0.3.2"
    @Suppress("DEPRECATION")
    val currentVersionCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
        pkgInfo.longVersionCode.toInt()
    } else {
        pkgInfo.versionCode
    }

    var imeRefreshTick by remember { mutableIntStateOf(0) }
    val isEnabled = remember(imeRefreshTick) {
        imm.enabledInputMethodList.any { it.id == expectedImeId || it.packageName == context.packageName }
    }
    val isDefault = remember(imeRefreshTick) {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) == expectedImeId
    }

    var showKeyboardSandbox by remember { mutableStateOf(false) }
    var testSandboxText by remember { mutableStateOf("") }
    var showAdvancedCloud by remember { mutableStateOf(accountEmail != null) }

    var serverUrl by remember { mutableStateOf(vault.apiOrigin) }
    var email by remember { mutableStateOf(accountEmail ?: "") }
    var e2eeEnabled by remember { mutableStateOf(vault.e2eeEnabled) }
    var autoLinkPreviews by remember { mutableStateOf(vault.autoFetchLinkPreviews) }
    var showRecoveryKey by remember { mutableStateOf(false) }

    // Workspaces state
    var workspaces by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var newWorkspaceName by remember { mutableStateOf("") }

    // App Updater state
    var checkingUpdate by remember { mutableStateOf(false) }
    var downloadingUpdate by remember { mutableStateOf(false) }
    var downloadProgressPct by remember { mutableIntStateOf(0) }
    var availableUpdate by remember { mutableStateOf<AppReleaseInfo?>(null) }
    var downloadedApkFile by remember { mutableStateOf<File?>(null) }
    var updateStatusText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(accountEmail) {
        if (accountEmail != null) {
            runCatching { api.listWorkspaces() }.onSuccess { workspaces = it }
        } else {
            workspaces = emptyList()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Phone Keyboard Setup
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Phone Keyboard Setup", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Turn on UCH Keyboard to paste saved clips, links, and images inside WhatsApp, Slack, or Gmail — or keep your current keyboard and share files into UCH anytime.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistChip(onClick = { imeRefreshTick++ }, label = { Text(if (isEnabled) "Added to Android" else "Not Added Yet") })
                        AssistChip(onClick = { imeRefreshTick++ }, label = { Text(if (isDefault) "Active Keyboard" else "Not Active") })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                            imeRefreshTick++
                        }) { Text("1. Enable Keyboard") }
                        FilledTonalButton(onClick = {
                            imm.showInputMethodPicker()
                            imeRefreshTick++
                        }) { Text("2. Switch Keyboard") }
                    }
                    TextButton(onClick = { showKeyboardSandbox = !showKeyboardSandbox }) {
                        Text(if (showKeyboardSandbox) "Hide Keyboard Test Box" else "Test UCH Keyboard Here")
                        Spacer(Modifier.size(4.dp))
                        Icon(if (showKeyboardSandbox) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
                    }
                    AnimatedVisibility(visible = showKeyboardSandbox) {
                        OutlinedTextField(
                            value = testSandboxText,
                            onValueChange = { testSandboxText = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Tap here to type or paste from Library") },
                            minLines = 2,
                        )
                    }
                }
            }
        }

        // 2. App Updates
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("App Updates (v$currentVersionName • code $currentVersionCode)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Checks GitHub Releases (ishanpwork/UCHK) and your connected UCH server for newer app versions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        enabled = !checkingUpdate && !downloadingUpdate,
                        onClick = {
                            checkingUpdate = true
                            updateStatusText = null
                            downloadedApkFile = null
                            scope.launch {
                                when (val res = AppUpdater.checkForUpdate(vault.apiOrigin, currentVersionCode)) {
                                    is UpdateCheckResult.UpdateAvailable -> {
                                        availableUpdate = res.release
                                        updateStatusText = "Update available: v${res.release.versionName} via ${res.release.source}"
                                    }
                                    is UpdateCheckResult.UpToDate -> {
                                        availableUpdate = null
                                        updateStatusText = "You are on the latest version (v$currentVersionName)."
                                    }
                                    is UpdateCheckResult.Error -> {
                                        availableUpdate = null
                                        updateStatusText = "Update check failed: ${res.message}"
                                    }
                                }
                                checkingUpdate = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (checkingUpdate) "Checking..." else "Check for Updates") }

                    updateStatusText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

                    availableUpdate?.let { rel ->
                        Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("v${rel.versionName} (${rel.source})", style = MaterialTheme.typography.titleSmall)
                                Text(rel.releaseNotes, style = MaterialTheme.typography.bodySmall)
                                if (downloadedApkFile != null) {
                                    Button(
                                        onClick = {
                                            val launched = AppUpdater.launchApkInstaller(context, downloadedApkFile!!)
                                            if (!launched) {
                                                onMessage("Allow 'Install unknown apps' for UCH, then return and tap Install Downloaded Update.")
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { Text("Install Downloaded Update (v${rel.versionName})") }
                                } else {
                                    Button(
                                        enabled = !downloadingUpdate,
                                        onClick = {
                                            downloadingUpdate = true
                                            downloadProgressPct = 0
                                            scope.launch {
                                                runCatching {
                                                    AppUpdater.downloadAndVerifyApk(context, rel) { pct ->
                                                        downloadProgressPct = pct
                                                    }
                                                }.onSuccess { apkFile ->
                                                    downloadedApkFile = apkFile
                                                    val launched = AppUpdater.launchApkInstaller(context, apkFile)
                                                    if (!launched) {
                                                        onMessage("Enable 'Allow from this source' in Android Settings, then return and tap Install.")
                                                    }
                                                }.onFailure {
                                                    onMessage(it.message ?: "Update download failed")
                                                }
                                                downloadingUpdate = false
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            if (downloadingUpdate) "Downloading & Verifying (${downloadProgressPct}%)..."
                                            else "Download & Install Update"
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Auto-Save Clipboard & Privacy
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Auto-Save & Privacy", style = MaterialTheme.typography.titleMedium)

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Auto-Save Clipboard (${if (!capturePaused) "On" else "Off"})")
                            Text(
                                "When On, anything you copy while using UCH or UCH Keyboard is saved automatically (duplicates are merged). Turn Off to pause saving without deleting anything.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = !capturePaused, onCheckedChange = { enabled -> onToggleCapturePaused(!enabled) })
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Hide Clips in Keyboard")
                            Text(
                                "Masks saved clips inside the phone keyboard until you unlock this switch",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = vaultLocked, onCheckedChange = onToggleVaultLocked)
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Website Link Previews")
                            Text(
                                "Fetches page titles & summaries for public links (local/private URLs skipped)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = autoLinkPreviews, onCheckedChange = { autoLinkPreviews = it; vault.autoFetchLinkPreviews = it })
                    }
                }
            }
        }

        // 4. Progressive Disclosure: Optional Cloud Sync, E2EE & Backups
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Cloud Sync, Encryption & Backup", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (accountEmail != null) "Connected as $accountEmail" else "Optional • Everything stays on your phone by default",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { showAdvancedCloud = !showAdvancedCloud }) {
                            Text(if (showAdvancedCloud) "Hide" else "Configure")
                            Icon(if (showAdvancedCloud) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
                        }
                    }

                    AnimatedVisibility(visible = showAdvancedCloud) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            HorizontalDivider()
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text("Encrypt Cloud Backups (E2EE)")
                                    Text("Encrypts synced items on your phone before upload", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = e2eeEnabled, onCheckedChange = { e2eeEnabled = it; vault.e2eeEnabled = it })
                            }

                            FilledTonalButton(onClick = { showRecoveryKey = !showRecoveryKey }) {
                                Text(if (showRecoveryKey) "Hide Recovery Key" else "Show Offline Recovery Key")
                            }
                            if (showRecoveryKey) {
                                val recKey = remember { vault.getFormattedRecoveryKey() }
                                Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(recKey, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleSmall)
                                        Text("Keep this key safe offline; our server cannot read encrypted items.", style = MaterialTheme.typography.bodySmall)
                                        OutlinedButton(onClick = { onCopyText(recKey, "Recovery Key") }) { Text("Copy Recovery Key") }
                                    }
                                }
                            }

                            HorizontalDivider()
                            OutlinedTextField(
                                value = serverUrl,
                                onValueChange = { serverUrl = it; vault.apiOrigin = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("UCH Server Address (optional)") },
                                singleLine = true,
                            )
                            if (accountEmail == null) {
                                OutlinedTextField(
                                    value = email,
                                    onValueChange = { email = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Email address") },
                                    singleLine = true,
                                )
                                Button(
                                    enabled = email.contains("@"),
                                    onClick = {
                                        scope.launch {
                                            runCatching { api.signIn(email, android.os.Build.MODEL ?: "Android Phone") }
                                                .onSuccess {
                                                    onAuthChanged()
                                                    onMessage("Signed in as $email")
                                                }
                                                .onFailure { onMessage(it.message ?: "Sign-in failed (check server URL)") }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("Sign In for Sync & Web Links") }
                            } else {
                                Text("Signed in as $accountEmail", style = MaterialTheme.typography.bodyMedium)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = newWorkspaceName,
                                        onValueChange = { newWorkspaceName = it },
                                        modifier = Modifier.weight(1f),
                                        label = { Text("New Team Workspace") },
                                        singleLine = true,
                                    )
                                    Button(
                                        enabled = newWorkspaceName.isNotBlank(),
                                        onClick = {
                                            scope.launch {
                                                runCatching { api.createWorkspace(newWorkspaceName) }
                                                    .onSuccess {
                                                        newWorkspaceName = ""
                                                        workspaces = api.listWorkspaces()
                                                        onMessage("Workspace created.")
                                                    }
                                                    .onFailure { onMessage(it.message ?: "Workspace failed") }
                                            }
                                        },
                                    ) { Text("Create") }
                                }
                                workspaces.forEach { (wName, role) ->
                                    Text("• $wName ($role)", style = MaterialTheme.typography.bodySmall)
                                }
                                OutlinedButton(onClick = {
                                    vault.sessionToken = null
                                    vault.accountEmail = null
                                    onAuthChanged()
                                    onMessage("Signed out; saved items stay on your phone.")
                                }) { Text("Sign Out") }
                            }

                            OutlinedButton(onClick = onExportManifest, modifier = Modifier.fillMaxWidth()) {
                                Text("Export Portable Backup (JSON)")
                            }
                        }
                    }
                }
            }
        }
    }
}
