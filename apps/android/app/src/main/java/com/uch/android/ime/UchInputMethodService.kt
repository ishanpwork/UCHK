package com.uch.android.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.net.Uri
import android.os.Build
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardCapslock
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LibraryBooks
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.uch.android.MainActivity
import com.uch.android.UchApplication
import com.uch.android.core.UchCoreUtils
import com.uch.android.data.LocalItem
import com.uch.android.ui.theme.UchTheme
import java.io.File

/**
 * UCH Android Keyboard & Library IME (UX-04..UX-07, NFR-14).
 * - Never persists typed keystrokes or makes network calls during ordinary typing.
 * - Hides library previews when focused on password/secure fields or when vault is locked.
 * - Uses negotiated CommitContent MIME grants when target accepts rich content,
 *   or shows explicit Share Sheet / Copy fallback when target rejects a file (E2E-04).
 */
class UchInputMethodService :
    InputMethodService(),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private var refreshTick by mutableIntStateOf(0)
    private var isSecureField by mutableStateOf(false)
    private var acceptedMimes by mutableStateOf<List<String>>(emptyList())

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        isSecureField = isPasswordInput(info)
        acceptedMimes = if (info != null) EditorInfoCompat.getContentMimeTypes(info).toList() else emptyList()
        refreshTick++
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
    }

    override fun onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        window?.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeViewModelStoreOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
        }

        val app = application as UchApplication
        return object : AbstractComposeView(this) {
            @Composable
            override fun Content() {
                UchTheme {
                    ImeKeyboardSurface(
                        app = app,
                        refreshTick = refreshTick,
                        isSecureField = isSecureField,
                        acceptedMimes = acceptedMimes,
                        onCommitText = { txt -> currentInputConnection?.commitText(txt, 1) },
                        onBackspace = {
                            val ic = currentInputConnection ?: return@ImeKeyboardSurface
                            val selected = ic.getSelectedText(0)
                            if (selected.isNullOrEmpty()) ic.deleteSurroundingText(1, 0)
                            else ic.commitText("", 1)
                        },
                        onEnter = {
                            val ic = currentInputConnection ?: return@ImeKeyboardSurface
                            val imeAction = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
                                ?: EditorInfo.IME_ACTION_UNSPECIFIED
                            if (imeAction != EditorInfo.IME_ACTION_NONE && imeAction != EditorInfo.IME_ACTION_UNSPECIFIED) {
                                ic.performEditorAction(imeAction)
                            } else {
                                sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                            }
                        },
                        onSwitchKeyboard = {
                            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                            imm.showInputMethodPicker()
                        },
                        onCommitRichItem = { item -> tryInsertOrFallback(app, item) },
                        onShareFallback = { item -> launchShareSheetFallback(app, item) },
                        onCopyTextFallback = { item -> copyItemTextFallback(app, item) },
                        onOpenApp = {
                            val intent = Intent(this@UchInputMethodService, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            startActivity(intent)
                        },
                    )
                }
            }
        }
    }

    private fun isPasswordInput(info: EditorInfo?): Boolean {
        if (info == null) return false
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_CLASS_TEXT) {
            return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        }
        if (cls == InputType.TYPE_CLASS_NUMBER) {
            return variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        return false
    }

    private fun tryInsertOrFallback(app: UchApplication, item: LocalItem): Boolean {
        val ver = item.activeVersion ?: return false
        val ic = currentInputConnection ?: return false
        val info = currentInputEditorInfo ?: return false

        if (ver.mime.startsWith("text/") || ver.mime == "application/json") {
            val text = app.vault.readBlobBytes(ver).toString(Charsets.UTF_8)
            ic.commitText(text, 1)
            return true
        }

        val mimeAccepted = acceptedMimes.any { accepted ->
            accepted == "*/*" || accepted == ver.mime ||
                (accepted.endsWith("/*") && ver.mime.startsWith(accepted.removeSuffix("*")))
        }
        if (!mimeAccepted) {
            return false // Trigger explicit fallback card inside keyboard (UX-06, E2E-04)
        }

        val file = copyToShareCache(app, item) ?: return false
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val desc = android.content.ClipDescription(item.title, arrayOf(ver.mime))
        val contentInfo = InputContentInfoCompat(uri, desc, null)
        val flags = InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION
        return InputConnectionCompat.commitContent(ic, info, contentInfo, flags, null)
    }

    private fun copyToShareCache(app: UchApplication, item: LocalItem): File? {
        val ver = item.activeVersion ?: return null
        val src = app.vault.getBlobFile(ver)
        if (!src.exists()) return null
        val dir = File(cacheDir, "shared").apply { mkdirs() }
        val dst = File(dir, UchCoreUtils.sanitizeFilename(item.title))
        src.copyTo(dst, overwrite = true)
        return dst
    }

    private fun launchShareSheetFallback(app: UchApplication, item: LocalItem) {
        val ver = item.activeVersion ?: return
        val file = copyToShareCache(app, item) ?: return
        val uri: Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = ver.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(sendIntent, "Share ${item.title}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(chooser)
    }

    private fun copyItemTextFallback(app: UchApplication, item: LocalItem) {
        val ver = item.activeVersion ?: return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = if (ver.mime.startsWith("text/") || ver.mime == "application/json") {
            app.vault.readBlobBytes(ver).toString(Charsets.UTF_8)
        } else {
            item.title
        }
        app.vault.markInternalClipboardWrite(text)
        cm.setPrimaryClip(ClipData.newPlainText(item.title, text))
    }
}

@Composable
private fun ImeKeyboardSurface(
    app: UchApplication,
    refreshTick: Int,
    isSecureField: Boolean,
    acceptedMimes: List<String>,
    onCommitText: (String) -> Unit,
    onBackspace: () -> Unit,
    onEnter: () -> Unit,
    onSwitchKeyboard: () -> Unit,
    onCommitRichItem: (LocalItem) -> Boolean,
    onShareFallback: (LocalItem) -> Unit,
    onCopyTextFallback: (LocalItem) -> Unit,
    onOpenApp: () -> Unit,
) {
    var mode by remember { mutableStateOf("qwerty") } // qwerty | symbols | library
    var shift by remember { mutableStateOf(false) }
    var capturePaused by remember(refreshTick) { mutableStateOf(app.vault.isCapturePaused) }
    var filter by remember { mutableStateOf("all") }
    var unsupportedFallbackItem by remember { mutableStateOf<LocalItem?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    val vaultLocked = remember(refreshTick) { app.vault.isVaultLocked }
    val items = remember(refreshTick, mode, filter) {
        if (isSecureField || vaultLocked) emptyList()
        else app.vault.listItems(includeTrashed = false).filter {
            when (filter) {
                "pinned" -> it.isPinned
                "text" -> it.logicalType == "text" || it.logicalType == "url"
                "files" -> it.logicalType != "text" && it.logicalType != "url"
                else -> true
            }
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp)) {
            // Top Utility Strip (Type / UCH Library / Pause / Switch Keyboard)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = mode != "library",
                    onClick = { mode = "qwerty"; unsupportedFallbackItem = null },
                    leadingIcon = { Icon(Icons.Default.Keyboard, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Type") },
                )
                FilterChip(
                    selected = mode == "library",
                    onClick = { mode = "library"; unsupportedFallbackItem = null },
                    leadingIcon = { Icon(Icons.Default.LibraryBooks, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("UCH Library") },
                )
                AssistChip(
                    onClick = {
                        capturePaused = !capturePaused
                        app.vault.isCapturePaused = capturePaused
                    },
                    leadingIcon = {
                        Icon(
                            if (capturePaused) Icons.Default.PlayCircle else Icons.Default.PauseCircle,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = { Text(if (capturePaused) "Paused" else "Capture On") },
                )
                IconButton(onClick = onSwitchKeyboard, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Language, contentDescription = "Switch keyboard")
                }
            }

            if (statusNotice != null) {
                Text(
                    statusNotice!!,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }

            if (mode == "library") {
                if (isSecureField || vaultLocked) {
                    Column(
                        modifier = Modifier.fillMaxWidth().height(210.dp).padding(16.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            if (isSecureField) "Password / secure field detected — UCH Library hidden (UX-07)."
                            else "Keyboard Library locked in UCH Settings.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(8.dp))
                        FilledTonalButton(onClick = { mode = "qwerty" }) { Text("Return to Typing") }
                    }
                } else if (unsupportedFallbackItem != null) {
                    val fb = unsupportedFallbackItem!!
                    ElevatedCard(modifier = Modifier.fillMaxWidth().padding(6.dp)) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "This app does not accept ${fb.activeVersion?.mime ?: "this file"} directly from the keyboard (UX-06).",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                "Accepted here: ${if (acceptedMimes.isEmpty()) "Plain text only" else acceptedMimes.joinToString()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    onShareFallback(fb)
                                    unsupportedFallbackItem = null
                                }) {
                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text("Share Sheet")
                                }
                                FilledTonalButton(onClick = {
                                    onCopyTextFallback(fb)
                                    statusNotice = "Copied label/text to clipboard."
                                    unsupportedFallbackItem = null
                                }) { Text("Copy") }
                                TextButton(onClick = { unsupportedFallbackItem = null }) { Text("Back") }
                            }
                        }
                    }
                } else {
                    Column(modifier = Modifier.fillMaxWidth().height(230.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("all" to "All", "pinned" to "Pinned", "text" to "Text/Links", "files" to "Files").forEach { (k, lbl) ->
                                FilterChip(selected = filter == k, onClick = { filter = k }, label = { Text(lbl) })
                            }
                            TextButton(onClick = onOpenApp) { Text("Open UCH") }
                        }

                        if (items.isEmpty()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text("No saved clips yet.", style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = onOpenApp) { Text("Capture or Import in UCH") }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentPadding = PaddingValues(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                items(items.take(25), key = { it.id }) { item ->
                                    ElevatedCard(
                                        onClick = {
                                            val ok = onCommitRichItem(item)
                                            if (ok) {
                                                statusNotice = "Inserted \"${item.title}\""
                                            } else {
                                                unsupportedFallbackItem = item
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                                Text(
                                                    "${item.logicalType} • ${UchCoreUtils.formatBytes(item.activeVersion?.bytes ?: 0)}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Text("Insert", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // Full Material 3 QWERTY & Symbol Keyboard (zero keystroke logging)
                val rows = if (mode == "symbols") {
                    listOf(
                        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
                        listOf("@", "#", "$", "_", "&", "-", "+", "(", ")", "/"),
                        listOf("*", "\"", "'", ":", ";", "!", "?", ".", ","),
                    )
                } else {
                    listOf(
                        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
                        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
                        listOf("z", "x", "c", "v", "b", "n", "m"),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp, bottom = 4.dp)) {
                    rows.forEachIndexed { rIdx, keys ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (rIdx == 2 && mode == "qwerty") {
                                KeyCap(
                                    onClick = { shift = !shift },
                                    modifier = Modifier.weight(1.4f),
                                    highlighted = shift,
                                ) {
                                    Icon(Icons.Default.KeyboardCapslock, contentDescription = "Shift", modifier = Modifier.size(18.dp))
                                }
                            }
                            keys.forEach { k ->
                                val label = if (shift && mode == "qwerty") k.uppercase() else k
                                KeyCap(
                                    onClick = {
                                        onCommitText(label)
                                        if (shift) shift = false
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(label, style = MaterialTheme.typography.titleMedium)
                                }
                            }
                            if (rIdx == 2) {
                                KeyCap(
                                    onClick = onBackspace,
                                    modifier = Modifier.weight(1.4f),
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "Backspace", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }

                    // Bottom Space / Symbols / Return row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        KeyCap(
                            onClick = { mode = if (mode == "symbols") "qwerty" else "symbols" },
                            modifier = Modifier.weight(1.6f),
                        ) {
                            Text(if (mode == "symbols") "ABC" else "?123", style = MaterialTheme.typography.labelLarge)
                        }
                        KeyCap(
                            onClick = { onCommitText(",") },
                            modifier = Modifier.weight(1f),
                        ) { Text(",", style = MaterialTheme.typography.titleMedium) }
                        KeyCap(
                            onClick = { onCommitText(" ") },
                            modifier = Modifier.weight(4.4f),
                        ) { Text("space", style = MaterialTheme.typography.labelMedium) }
                        KeyCap(
                            onClick = { onCommitText(".") },
                            modifier = Modifier.weight(1f),
                        ) { Text(".", style = MaterialTheme.typography.titleMedium) }
                        KeyCap(
                            onClick = onEnter,
                            modifier = Modifier.weight(1.8f),
                            highlighted = true,
                        ) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardReturn, contentDescription = "Enter", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyCap(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(46.dp),
        shape = RoundedCornerShape(8.dp),
        color = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        shadowElevation = 1.dp,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 4.dp),
        ) {
            content()
        }
    }
}
