package com.uch.android

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.uch.android.core.UchCoreUtils
import com.uch.android.data.LocalItem
import com.uch.android.ui.screens.LibraryScreen
import com.uch.android.ui.screens.SettingsScreen
import com.uch.android.ui.screens.SharesScreen
import com.uch.android.ui.screens.ToolsScreen
import com.uch.android.ui.theme.UchTheme
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    private val incomingItemsTick = mutableIntStateOf(0)
    private var pendingToastMessage by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingShareIntent(intent)

        val app = application as UchApplication

        setContent {
            UchTheme {
                UchMainApp(
                    app = app,
                    externalRefreshTick = incomingItemsTick.intValue,
                    initialMessage = pendingToastMessage,
                    onConsumeInitialMessage = { pendingToastMessage = null },
                    onImportUri = { uri -> importUriIntoVault(app, uri, "file_picker") },
                    onShareItem = { item -> shareItemViaAndroid(app, item) },
                    onExportManifest = { exportManifestViaAndroid(app) },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null) return
        val app = application as UchApplication
        if (app.vault.isCapturePaused) {
            if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
                pendingToastMessage = "Capture is paused — resume in Settings to import shared content."
            }
            return
        }

        when (intent.action) {
            Intent.ACTION_SEND -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                val streamUri = getParcelableUri(intent)
                if (streamUri != null) {
                    val item = importUriIntoVault(app, streamUri, "share_intent")
                    if (item != null) {
                        pendingToastMessage = "Imported \"${item.title}\" via Android Share (IN-07)."
                        incomingItemsTick.intValue++
                    }
                } else if (!sharedText.isNullOrBlank()) {
                    try {
                        val item = app.vault.ingestText(null, sharedText, "share_intent")
                        pendingToastMessage = "Saved shared text \"${item.title}\"."
                        incomingItemsTick.intValue++
                    } catch (e: SecurityException) {
                        pendingToastMessage = "Sensitive clip suppressed: ${e.message}"
                    }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = getParcelableUriList(intent)
                var count = 0
                uris.forEach { uri ->
                    if (importUriIntoVault(app, uri, "share_intent") != null) count++
                }
                if (count > 0) {
                    pendingToastMessage = "Imported $count shared file(s) into Library."
                    incomingItemsTick.intValue++
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUri(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

    @Suppress("DEPRECATION")
    private fun getParcelableUriList(intent: Intent): List<Uri> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }

    private fun importUriIntoVault(app: UchApplication, uri: Uri, sourceType: String): LocalItem? {
        return try {
            val filename = resolveDisplayName(uri) ?: "imported_file"
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            app.vault.ingestBytes(filename, bytes, filename, sourceType)
        } catch (_: Exception) {
            pendingToastMessage = "Selected URI could not be read; please reselect the file (IN-07)."
            null
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
        return uri.lastPathSegment
    }

    private fun shareItemViaAndroid(app: UchApplication, item: LocalItem) {
        val ver = item.activeVersion ?: return
        val src = app.vault.getBlobFile(ver)
        if (!src.exists()) return
        val dir = File(cacheDir, "shared").apply { mkdirs() }
        val dst = File(dir, UchCoreUtils.sanitizeFilename(item.title))
        src.copyTo(dst, overwrite = true)
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", dst)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = ver.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share ${item.title}"))
    }

    private fun exportManifestViaAndroid(app: UchApplication) {
        val dir = File(cacheDir, "shared").apply { mkdirs() }
        val dst = File(dir, "uch-android-export-manifest.json")
        dst.writeText(app.vault.exportManifestJson())
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", dst)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Export Library Manifest"))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UchMainApp(
    app: UchApplication,
    externalRefreshTick: Int,
    initialMessage: String?,
    onConsumeInitialMessage: () -> Unit,
    onImportUri: (Uri) -> LocalItem?,
    onShareItem: (LocalItem) -> Unit,
    onExportManifest: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var navIndex by remember { mutableIntStateOf(0) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var capturePaused by remember { mutableStateOf(app.vault.isCapturePaused) }
    var vaultLocked by remember { mutableStateOf(app.vault.isVaultLocked) }
    var accountEmail by remember { mutableStateOf(app.vault.accountEmail) }
    var toolsInitialItem by remember { mutableStateOf<LocalItem?>(null) }

    val items = remember(refreshTick, externalRefreshTick) {
        app.vault.listItems(includeTrashed = true)
    }
    val snippets = remember(refreshTick, externalRefreshTick) {
        app.vault.listSnippets()
    }

    fun showMessage(msg: String) {
        scope.launch { snackbarHostState.showSnackbar(msg) }
    }

    LaunchedEffect(initialMessage) {
        if (initialMessage != null) {
            snackbarHostState.showSnackbar(initialMessage)
            onConsumeInitialMessage()
        }
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val imported = onImportUri(uri)
            if (imported != null) {
                refreshTick++
                showMessage("Imported \"${imported.title}\" to Private Library.")
            }
        }
    }

    fun copyTextToClipboard(text: String, label: String) {
        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        app.vault.markInternalClipboardWrite(text)
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        showMessage("Copied $label to clipboard (OUT-01).")
    }

    fun pasteFromAndroidClipboard() {
        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        if (clip == null || clip.itemCount == 0) {
            showMessage("Clipboard is empty.")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val isSensitive = clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
            if (isSensitive) {
                showMessage("OS marked clipboard content as sensitive; skipped capture (IN-03).")
                return
            }
        }
        val text = clip.getItemAt(0).coerceToText(app).toString()
        if (text.isBlank() || app.vault.isSelfGeneratedClipboardWrite(text)) {
            showMessage("Nothing new to capture.")
            return
        }
        try {
            val saved = app.vault.ingestText(null, text, "clipboard")
            refreshTick++
            showMessage("Captured \"${saved.title}\" from clipboard.")
        } catch (e: SecurityException) {
            showMessage("Sensitive pattern suppressed: ${e.message}")
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Universal Content Hub") },
                actions = {
                    AssistChip(
                        onClick = {
                            capturePaused = !capturePaused
                            app.vault.isCapturePaused = capturePaused
                            showMessage(if (capturePaused) "Capture paused." else "Capture active.")
                        },
                        leadingIcon = {
                            Icon(
                                if (capturePaused) Icons.Default.PlayCircle else Icons.Default.PauseCircle,
                                contentDescription = null,
                            )
                        },
                        label = { Text(if (capturePaused) "Paused" else "Active") },
                        modifier = Modifier.padding(end = 8.dp),
                    )
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = navIndex == 0,
                    onClick = { navIndex = 0 },
                    icon = { Icon(Icons.Default.FolderCopy, contentDescription = "Library") },
                    label = { Text("Library") },
                )
                NavigationBarItem(
                    selected = navIndex == 1,
                    onClick = { navIndex = 1 },
                    icon = { Icon(Icons.Default.Build, contentDescription = "Tools") },
                    label = { Text("Tools") },
                )
                NavigationBarItem(
                    selected = navIndex == 2,
                    onClick = { navIndex = 2 },
                    icon = { Icon(Icons.Default.Share, contentDescription = "Shares") },
                    label = { Text("Shares") },
                )
                NavigationBarItem(
                    selected = navIndex == 3,
                    onClick = { navIndex = 3 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                    label = { Text("Keyboard") },
                )
            }
        },
    ) { innerPadding ->
        androidx.compose.foundation.layout.Box(modifier = Modifier.padding(innerPadding)) {
            when (navIndex) {
                0 -> LibraryScreen(
                    items = items,
                    snippets = snippets,
                    vault = app.vault,
                    capturePaused = capturePaused,
                    isSignedIn = accountEmail != null,
                    onPasteFromClipboard = { pasteFromAndroidClipboard() },
                    onImportFile = { openDocumentLauncher.launch(arrayOf("*/*")) },
                    onSaveTextClip = { title, body, force ->
                        val saved = app.vault.ingestText(title.ifBlank { null }, body, "manual_paste", force)
                        refreshTick++
                        showMessage("Saved \"${saved.title}\" locally.")
                    },
                    onSaveSnippet = { title, template ->
                        app.vault.saveSnippet(title, template)
                        refreshTick++
                        showMessage("Saved snippet \"$title\".")
                    },
                    onResolveSnippetAndCopy = { sn, vals ->
                        try {
                            val resolved = app.vault.resolveSnippet(sn.bodyTemplate, vals)
                            copyTextToClipboard(resolved, sn.title)
                        } catch (e: Exception) {
                            showMessage(e.message ?: "Fill all placeholders first")
                        }
                    },
                    onCopyItem = { item ->
                        val ver = item.activeVersion ?: return@LibraryScreen
                        copyTextToClipboard(app.vault.readBlobBytes(ver).toString(Charsets.UTF_8), item.title)
                    },
                    onShareViaAndroid = onShareItem,
                    onSyncItem = { item ->
                        scope.launch {
                            try {
                                app.api.syncItem(item)
                                if (app.vault.e2eeEnabled) {
                                    app.api.pushEncryptedSyncSnapshot(item)
                                }
                                refreshTick++
                                showMessage("Synced \"${item.title}\" to cloud.")
                            } catch (e: Exception) {
                                showMessage(e.message ?: "Sync failed")
                            }
                        }
                    },
                    onPublishShare = { item ->
                        scope.launch {
                            try {
                                val res = app.api.createAndPublishShare(item)
                                refreshTick++
                                navIndex = 2
                                showMessage("Published link: ${res.viewerUrl}")
                            } catch (e: Exception) {
                                showMessage(e.message ?: "Share publish failed")
                            }
                        }
                    },
                    onTogglePin = { item ->
                        app.vault.togglePin(item.id, !item.isPinned)
                        refreshTick++
                    },
                    onTrashOrDelete = { item ->
                        val nextState = if (item.state == "trashed") "deleted" else "trashed"
                        app.vault.setState(item.id, nextState)
                        refreshTick++
                        showMessage(if (nextState == "deleted") "Erased permanently." else "Moved to Trash.")
                    },
                    onRestore = { item ->
                        app.vault.setState(item.id, "ready")
                        refreshTick++
                    },
                    onOpenInTools = { item ->
                        toolsInitialItem = item
                        navIndex = 1
                    },
                )

                1 -> ToolsScreen(
                    items = items.filter { it.state == "ready" },
                    initialItem = toolsInitialItem,
                    vault = app.vault,
                    onVaultChanged = { refreshTick++ },
                    onMessage = { showMessage(it) },
                )

                2 -> SharesScreen(
                    items = items,
                    vault = app.vault,
                    api = app.api,
                    isSignedIn = accountEmail != null,
                    onVaultChanged = { refreshTick++ },
                    onCopyText = { txt, lbl -> copyTextToClipboard(txt, lbl) },
                    onMessage = { showMessage(it) },
                )

                3 -> SettingsScreen(
                    vault = app.vault,
                    api = app.api,
                    capturePaused = capturePaused,
                    vaultLocked = vaultLocked,
                    accountEmail = accountEmail,
                    onToggleCapturePaused = {
                        capturePaused = it
                        app.vault.isCapturePaused = it
                    },
                    onToggleVaultLocked = {
                        vaultLocked = it
                        app.vault.isVaultLocked = it
                    },
                    onAuthChanged = { accountEmail = app.vault.accountEmail },
                    onCopyText = { txt, lbl -> copyTextToClipboard(txt, lbl) },
                    onExportManifest = onExportManifest,
                    onMessage = { showMessage(it) },
                )
            }
        }
    }
}
