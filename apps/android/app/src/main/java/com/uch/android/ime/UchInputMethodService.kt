package com.uch.android.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.inputmethodservice.InputMethodService
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardCapslock
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.uch.android.data.ClipboardCaptureHelper
import com.uch.android.data.LocalItem
import com.uch.android.data.LocalSnippet
import com.uch.android.ui.theme.UchTheme
import kotlinx.coroutines.delay
import java.io.File

/**
 * UCH Android Keyboard & Library IME (UX-04..UX-07, NFR-14).
 * Designed with Material You / Gboard ergonomics:
 * - Centered home row, superscript digit long-press hints, optional number row,
 *   double-tap Shift for Caps Lock, double-space period, hold-to-delete Backspace,
 *   Spacebar cursor glide, and 1-tap recent clip suggestion chip.
 * - Zero keystroke logging and zero network calls during typing.
 * - Hides clipboard previews on password/secure fields or locked vault.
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
    private var imeActionType by mutableIntStateOf(EditorInfo.IME_ACTION_UNSPECIFIED)
    private var shouldAutoCap by mutableStateOf(true)
    private var clipListener: ClipboardManager.OnPrimaryClipChangedListener? = null

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        val app = application as UchApplication
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipListener = ClipboardManager.OnPrimaryClipChangedListener {
            if (!isSecureField && !app.vault.isCapturePaused) {
                val res = ClipboardCaptureHelper.captureFromClipboard(
                    context = this,
                    vault = app.vault,
                    sourceTag = "ime_clipboard_auto",
                    manualTrigger = false,
                    onItemsEnriched = { android.os.Handler(mainLooper).post { refreshTick++ } },
                )
                if (res.capturedItems.isNotEmpty()) refreshTick++
            }
        }
        cm.addPrimaryClipChangedListener(clipListener)
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        isSecureField = isPasswordInput(info)
        acceptedMimes = if (info != null) EditorInfoCompat.getContentMimeTypes(info).toList() else emptyList()
        imeActionType = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val before = currentInputConnection?.getTextBeforeCursor(4, 0)?.toString().orEmpty()
        shouldAutoCap = !isSecureField && (before.isEmpty() || before.endsWith(". ") || before.endsWith("\n"))

        val app = application as UchApplication
        if (!isSecureField && !app.vault.isCapturePaused) {
            ClipboardCaptureHelper.captureFromClipboard(
                context = this,
                vault = app.vault,
                sourceTag = "ime_clipboard_open",
                manualTrigger = false,
                onItemsEnriched = { android.os.Handler(mainLooper).post { refreshTick++ } },
            )
        }
        refreshTick++
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
    }

    override fun onDestroy() {
        clipListener?.let {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.removePrimaryClipChangedListener(it)
        }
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
                    GboardStyleImeSurface(
                        app = app,
                        refreshTick = refreshTick,
                        isSecureField = isSecureField,
                        acceptedMimes = acceptedMimes,
                        imeActionType = imeActionType,
                        initialAutoCap = shouldAutoCap,
                        onCommitText = { txt -> currentInputConnection?.commitText(txt, 1) },
                        onDoubleSpacePeriod = {
                            val ic = currentInputConnection ?: return@GboardStyleImeSurface false
                            val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
                            if (before.length >= 2 && before[1] == ' ' && !before[0].isWhitespace() && before[0] != '.') {
                                ic.deleteSurroundingText(1, 0)
                                ic.commitText(". ", 1)
                                true
                            } else {
                                false
                            }
                        },
                        onBackspace = {
                            val ic = currentInputConnection ?: return@GboardStyleImeSurface
                            val selected = ic.getSelectedText(0)
                            if (selected.isNullOrEmpty()) ic.deleteSurroundingText(1, 0)
                            else ic.commitText("", 1)
                        },
                        onMoveCursor = { steps ->
                            val keyCode = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                            repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(keyCode) }
                        },
                        onEnter = {
                            val ic = currentInputConnection ?: return@GboardStyleImeSurface
                            if (imeActionType != EditorInfo.IME_ACTION_NONE &&
                                imeActionType != EditorInfo.IME_ACTION_UNSPECIFIED
                            ) {
                                ic.performEditorAction(imeActionType)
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
        if (!mimeAccepted) return false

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

private enum class ShiftState { OFF, ONCE, CAPS_LOCK }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GboardStyleImeSurface(
    app: UchApplication,
    refreshTick: Int,
    isSecureField: Boolean,
    acceptedMimes: List<String>,
    imeActionType: Int,
    initialAutoCap: Boolean,
    onCommitText: (String) -> Unit,
    onDoubleSpacePeriod: () -> Boolean,
    onBackspace: () -> Unit,
    onMoveCursor: (Int) -> Unit,
    onEnter: () -> Unit,
    onSwitchKeyboard: () -> Unit,
    onCommitRichItem: (LocalItem) -> Boolean,
    onShareFallback: (LocalItem) -> Unit,
    onCopyTextFallback: (LocalItem) -> Unit,
    onOpenApp: () -> Unit,
) {
    val view = LocalView.current
    var mode by remember { mutableStateOf("qwerty") } // qwerty | symbols | symbols2 | library
    var shiftState by remember(refreshTick, initialAutoCap) {
        mutableStateOf(if (initialAutoCap) ShiftState.ONCE else ShiftState.OFF)
    }
    var lastShiftTapMs by remember { mutableLongStateOf(0L) }
    var lastSpaceTapMs by remember { mutableLongStateOf(0L) }
    var showNumberRow by remember { mutableStateOf(false) }
    var backspaceHeld by remember { mutableStateOf(false) }

    var capturePaused by remember(refreshTick) { mutableStateOf(app.vault.isCapturePaused) }
    var libFilter by remember { mutableStateOf("all") }
    var localItemsTick by remember { mutableIntStateOf(0) }
    var unsupportedFallbackItem by remember { mutableStateOf<LocalItem?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    val vaultLocked = remember(refreshTick) { app.vault.isVaultLocked }
    val allItems = remember(refreshTick, localItemsTick, isSecureField, vaultLocked) {
        if (isSecureField || vaultLocked) emptyList() else app.vault.listItems(includeTrashed = false)
    }
    val snippets = remember(refreshTick, localItemsTick, isSecureField, vaultLocked) {
        if (isSecureField || vaultLocked) emptyList() else app.vault.listSnippets()
    }
    val filteredItems = remember(allItems, libFilter) {
        allItems.filter {
            when (libFilter) {
                "pinned" -> it.isPinned
                "text" -> it.logicalType == "text" || it.logicalType == "rich_text" || it.logicalType == "table"
                "url" -> it.logicalType == "url"
                "image" -> it.logicalType == "image"
                "media" -> it.logicalType == "audio" || it.logicalType == "video"
                "files" -> it.logicalType == "pdf" || it.logicalType == "archive" || it.logicalType == "binary"
                else -> true
            }
        }
    }

    val latestQuickClip = remember(allItems) {
        allItems.firstOrNull { it.logicalType == "text" || it.logicalType == "url" || it.logicalType == "rich_text" }
    }

    // Smooth hold-to-delete Backspace (Gboard behavior)
    LaunchedEffect(backspaceHeld) {
        if (backspaceHeld) {
            delay(360)
            while (backspaceHeld) {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onBackspace()
                delay(55)
            }
        }
    }

    // Auto-clear transient status banner
    LaunchedEffect(statusNotice) {
        if (statusNotice != null) {
            delay(2200)
            statusNotice = null
        }
    }

    fun haptic() = view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            // 1. Gboard-grade 46dp Suggestion & Quick-Action Toolbar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilledTonalIconButton(
                    onClick = {
                        haptic()
                        mode = if (mode == "library") "qwerty" else "library"
                        unsupportedFallbackItem = null
                    },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        if (mode == "library") Icons.Default.Keyboard else Icons.Default.Apps,
                        contentDescription = if (mode == "library") "Back to Keyboard" else "Open UCH Library",
                        modifier = Modifier.size(20.dp),
                    )
                }

                // Center Strip: Quick-Paste latest clip chip OR status notice OR secure-field badge
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (statusNotice != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = CircleShape,
                        ) {
                            Text(
                                statusNotice!!,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                            )
                        }
                    } else if (isSecureField || vaultLocked) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 8.dp),
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                if (isSecureField) "Password field protected" else "Library locked",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else if (latestQuickClip != null && mode != "library") {
                        // 1-tap Gboard-style Clipboard Quick-Paste Pill
                        Surface(
                            onClick = {
                                haptic()
                                if (onCommitRichItem(latestQuickClip)) {
                                    statusNotice = "Pasted \"${latestQuickClip.title}\""
                                }
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 1.dp,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(
                                    latestQuickClip.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.width(150.dp),
                                )
                            }
                        }
                    } else {
                        Text(
                            if (mode == "library") "UCH Clipboard & Library" else "UCH Keyboard",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }

                // Number Row Toggle
                if (mode == "qwerty") {
                    IconButton(
                        onClick = { haptic(); showNumberRow = !showNumberRow },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Text(
                            "123",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (showNumberRow) FontWeight.Bold else FontWeight.Medium,
                            color = if (showNumberRow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Capture Pause Toggle
                IconButton(
                    onClick = {
                        haptic()
                        capturePaused = !capturePaused
                        app.vault.isCapturePaused = capturePaused
                        statusNotice = if (capturePaused) "Capture paused" else "Capture active"
                    },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        if (capturePaused) Icons.Default.PauseCircle else Icons.Default.PlayCircle,
                        contentDescription = if (capturePaused) "Resume capture" else "Pause capture",
                        tint = if (capturePaused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                }

                // Switch System Keyboard
                IconButton(onClick = { haptic(); onSwitchKeyboard() }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Default.Language,
                        contentDescription = "Switch keyboard",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }

            // 2. Main Surface: Library Grid OR Gboard QWERTY/Symbols
            if (mode == "library") {
                GboardLibraryPanel(
                    app = app,
                    isSecureField = isSecureField,
                    vaultLocked = vaultLocked,
                    items = filteredItems,
                    snippets = snippets,
                    libFilter = libFilter,
                    acceptedMimes = acceptedMimes,
                    unsupportedFallbackItem = unsupportedFallbackItem,
                    onFilterChange = { libFilter = it },
                    onDismissFallback = { unsupportedFallbackItem = null },
                    onReturnToKeyboard = { mode = "qwerty" },
                    onOpenApp = onOpenApp,
                    onItemTap = { item ->
                        haptic()
                        if (onCommitRichItem(item)) {
                            statusNotice = "Inserted \"${item.title}\""
                        } else {
                            unsupportedFallbackItem = item
                        }
                    },
                    onTogglePin = { item ->
                        haptic()
                        app.vault.togglePin(item.id, !item.isPinned)
                        localItemsTick++
                    },
                    onSnippetInsert = { sn ->
                        haptic()
                        val placeholders = app.vault.extractSnippetPlaceholders(sn.bodyTemplate)
                        if (placeholders.isEmpty()) {
                            onCommitText(sn.bodyTemplate)
                            statusNotice = "Inserted \"${sn.title}\""
                        } else {
                            onCommitText(sn.bodyTemplate)
                            statusNotice = "Inserted template (edit placeholders)"
                        }
                    },
                    onShareFallback = onShareFallback,
                    onCopyTextFallback = { item ->
                        onCopyTextFallback(item)
                        statusNotice = "Copied to clipboard"
                        unsupportedFallbackItem = null
                    },
                )
            } else {
                val topDigits = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
                val row1 = if (mode == "symbols") {
                    listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
                } else if (mode == "symbols2") {
                    listOf("~", "`", "|", "•", "√", "π", "÷", "×", "¶", "△")
                } else {
                    listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p")
                }

                val row2 = if (mode == "symbols") {
                    listOf("@", "#", "$", "_", "&", "-", "+", "(", ")", "/")
                } else if (mode == "symbols2") {
                    listOf("£", "¢", "€", "¥", "^", "°", "=", "{", "}", "\\")
                } else {
                    listOf("a", "s", "d", "f", "g", "h", "j", "k", "l")
                }

                val row3 = if (mode == "symbols") {
                    listOf("*", "\"", "'", ":", ";", "!", "?")
                } else if (mode == "symbols2") {
                    listOf("%", "©", "®", "™", "✓", "[", "]")
                } else {
                    listOf("z", "x", "c", "v", "b", "n", "m")
                }

                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if (showNumberRow && mode == "qwerty") {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            topDigits.forEach { d ->
                                GboardKeyCap(
                                    label = d,
                                    modifier = Modifier.weight(1f).height(40.dp),
                                    onTap = { haptic(); onCommitText(d) },
                                )
                            }
                        }
                    }

                    // Row 1 (with superscript digit long-press hints on QWERTY)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        row1.forEachIndexed { idx, key ->
                            val uppercase = mode == "qwerty" && shiftState != ShiftState.OFF
                            val display = if (uppercase) key.uppercase() else key
                            val hint = if (mode == "qwerty" && !showNumberRow) topDigits[idx] else null
                            GboardKeyCap(
                                label = display,
                                hint = hint,
                                modifier = Modifier.weight(1f).height(49.dp),
                                onTap = {
                                    haptic()
                                    onCommitText(display)
                                    if (shiftState == ShiftState.ONCE) shiftState = ShiftState.OFF
                                },
                                onLongPress = hint?.let { digit ->
                                    { haptic(); onCommitText(digit) }
                                },
                            )
                        }
                    }

                    // Row 2 (centered home row on QWERTY, full 10 keys on symbols)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (mode == "qwerty") Spacer(Modifier.weight(0.5f))
                        row2.forEach { key ->
                            val uppercase = mode == "qwerty" && shiftState != ShiftState.OFF
                            val display = if (uppercase) key.uppercase() else key
                            GboardKeyCap(
                                label = display,
                                modifier = Modifier.weight(1f).height(49.dp),
                                onTap = {
                                    haptic()
                                    onCommitText(display)
                                    if (shiftState == ShiftState.ONCE) shiftState = ShiftState.OFF
                                },
                            )
                        }
                        if (mode == "qwerty") Spacer(Modifier.weight(0.5f))
                    }

                    // Row 3 (Shift / Alt + 7 keys + Holdable Backspace)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (mode == "qwerty") {
                            GboardActionKey(
                                modifier = Modifier.weight(1.5f).height(49.dp),
                                highlighted = shiftState != ShiftState.OFF,
                                onClick = {
                                    haptic()
                                    val now = System.currentTimeMillis()
                                    shiftState = when {
                                        shiftState == ShiftState.CAPS_LOCK -> ShiftState.OFF
                                        now - lastShiftTapMs < 350L -> ShiftState.CAPS_LOCK
                                        shiftState == ShiftState.ONCE -> ShiftState.OFF
                                        else -> ShiftState.ONCE
                                    }
                                    lastShiftTapMs = now
                                },
                            ) {
                                Icon(
                                    Icons.Default.KeyboardCapslock,
                                    contentDescription = "Shift",
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        } else {
                            GboardActionKey(
                                modifier = Modifier.weight(1.5f).height(49.dp),
                                onClick = {
                                    haptic()
                                    mode = if (mode == "symbols") "symbols2" else "symbols"
                                },
                            ) {
                                Text(if (mode == "symbols") "=\\<" else "?123", style = MaterialTheme.typography.labelLarge)
                            }
                        }

                        row3.forEach { key ->
                            val uppercase = mode == "qwerty" && shiftState != ShiftState.OFF
                            val display = if (uppercase) key.uppercase() else key
                            GboardKeyCap(
                                label = display,
                                modifier = Modifier.weight(1f).height(49.dp),
                                onTap = {
                                    haptic()
                                    onCommitText(display)
                                    if (shiftState == ShiftState.ONCE) shiftState = ShiftState.OFF
                                },
                            )
                        }

                        // Backspace with press-and-hold repeat
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier
                                .weight(1.5f)
                                .height(49.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onPress = {
                                            haptic()
                                            onBackspace()
                                            backspaceHeld = true
                                            tryAwaitRelease()
                                            backspaceHeld = false
                                        }
                                    )
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Backspace,
                                    contentDescription = "Backspace",
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    // Row 4: ?123 | , | Spacebar (with cursor glide & double-space period) | . | Action Pill
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        GboardActionKey(
                            modifier = Modifier.weight(1.45f).height(49.dp),
                            onClick = {
                                haptic()
                                mode = if (mode == "qwerty") "symbols" else "qwerty"
                            },
                        ) {
                            Text(if (mode == "qwerty") "?123" else "ABC", style = MaterialTheme.typography.labelLarge)
                        }

                        GboardKeyCap(
                            label = ",",
                            modifier = Modifier.weight(1f).height(49.dp),
                            neutral = true,
                            onTap = { haptic(); onCommitText(",") },
                        )

                        // Gboard-style Spacebar with Cursor Glide
                        var dragAccum by remember { mutableFloatStateOf(0f) }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 1.dp,
                            shadowElevation = 1.dp,
                            modifier = Modifier
                                .weight(4.5f)
                                .height(49.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onTap = {
                                            haptic()
                                            val now = System.currentTimeMillis()
                                            if (now - lastSpaceTapMs < 320L && onDoubleSpacePeriod()) {
                                                if (shiftState == ShiftState.OFF) shiftState = ShiftState.ONCE
                                            } else {
                                                onCommitText(" ")
                                            }
                                            lastSpaceTapMs = now
                                        }
                                    )
                                }
                                .pointerInput(Unit) {
                                    detectHorizontalDragGestures(
                                        onDragStart = { dragAccum = 0f },
                                        onHorizontalDrag = { _, dragAmount ->
                                            dragAccum += dragAmount
                                            val stepPx = 22f
                                            if (kotlin.math.abs(dragAccum) >= stepPx) {
                                                val steps = (dragAccum / stepPx).toInt()
                                                dragAccum -= steps * stepPx
                                                onMoveCursor(steps)
                                            }
                                        },
                                    )
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    "English • UCH",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                )
                            }
                        }

                        GboardKeyCap(
                            label = ".",
                            modifier = Modifier.weight(1f).height(49.dp),
                            neutral = true,
                            onTap = {
                                haptic()
                                onCommitText(".")
                            },
                            onLongPress = {
                                haptic()
                                onCommitText("?")
                            },
                        )

                        // Expressive Primary Pill for Enter / Send / Search / Done
                        val enterIcon = when (imeActionType) {
                            EditorInfo.IME_ACTION_SEND -> Icons.AutoMirrored.Filled.Send
                            EditorInfo.IME_ACTION_SEARCH -> Icons.Default.Search
                            EditorInfo.IME_ACTION_DONE -> Icons.Default.Check
                            else -> Icons.AutoMirrored.Filled.KeyboardReturn
                        }
                        Surface(
                            onClick = { haptic(); onEnter() },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1.55f).height(49.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(enterIcon, contentDescription = "Action", modifier = Modifier.size(21.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GboardKeyCap(
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    neutral: Boolean = false,
    onTap: () -> Unit,
    onLongPress: (() -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = if (neutral) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surface,
        tonalElevation = if (neutral) 0.dp else 1.dp,
        shadowElevation = if (neutral) 0.dp else 1.dp,
        modifier = modifier
            .clip(RoundedCornerShape(7.dp))
            .combinedClickable(onClick = onTap, onLongClick = onLongPress),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (hint != null) {
                Text(
                    hint,
                    fontSize = 9.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 4.dp),
                )
            }
            Text(
                label,
                fontSize = 20.sp,
                fontWeight = FontWeight.Normal,
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

@Composable
private fun GboardActionKey(
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun GboardLibraryPanel(
    app: UchApplication,
    isSecureField: Boolean,
    vaultLocked: Boolean,
    items: List<LocalItem>,
    snippets: List<LocalSnippet>,
    libFilter: String,
    acceptedMimes: List<String>,
    unsupportedFallbackItem: LocalItem?,
    onFilterChange: (String) -> Unit,
    onDismissFallback: () -> Unit,
    onReturnToKeyboard: () -> Unit,
    onOpenApp: () -> Unit,
    onItemTap: (LocalItem) -> Unit,
    onTogglePin: (LocalItem) -> Unit,
    onSnippetInsert: (LocalSnippet) -> Unit,
    onShareFallback: (LocalItem) -> Unit,
    onCopyTextFallback: (LocalItem) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().height(268.dp).padding(horizontal = 8.dp)) {
        if (isSecureField || vaultLocked) {
            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (isSecureField) "Password / secure field detected — UCH Library hidden (UX-07)."
                    else "Keyboard Library locked in UCH Settings.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(10.dp))
                FilledTonalButton(onClick = onReturnToKeyboard) { Text("Return to Typing") }
            }
            return
        }

        if (unsupportedFallbackItem != null) {
            ElevatedCard(modifier = Modifier.fillMaxWidth().padding(4.dp)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "This app does not accept ${unsupportedFallbackItem.activeVersion?.mime ?: "this file"} directly from the keyboard (UX-06).",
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

        // Gboard-style Filter Chips Row
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(
                "all" to "All",
                "pinned" to "Pinned",
                "text" to "Text",
                "url" to "Links",
                "image" to "Images/GIF",
                "media" to "Audio/Video",
                "files" to "Files",
                "snippets" to "Snippets",
            ).forEach { (key, label) ->
                FilterChip(selected = libFilter == key, onClick = { onFilterChange(key) }, label = { Text(label) })
            }
            TextButton(onClick = onOpenApp) { Text("Open UCH") }
        }

        if (libFilter == "snippets") {
            if (snippets.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TextButton(onClick = onOpenApp) { Text("Create reusable snippets in UCH Library") }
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
                        ElevatedCard(onClick = { onSnippetInsert(sn) }, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(sn.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                Text(sn.bodyTemplate, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        } else if (items.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No saved items yet", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onOpenApp) { Text("Capture or Import in UCH") }
                }
            }
        } else {
            // Gboard-style 2-Column Clipboard Masonry Grid
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(items.take(30), key = { it.id }) { item ->
                    val ver = item.activeVersion
                    val isImage = ver?.mime?.startsWith("image/") == true && ver.mime != "image/svg+xml"
                    val isVideo = ver?.mime?.startsWith("video/") == true
                    val isAudio = ver?.mime?.startsWith("audio/") == true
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
                                Text(
                                    item.linkPreview.domain,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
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
                                            modifier = Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(6.dp)),
                                            contentScale = ContentScale.Crop,
                                        )
                                        if (ver.mime == "image/gif") {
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
                                        modifier = Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(6.dp)),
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
                            } else if (ver != null && (ver.mime.startsWith("text/") || ver.mime == "application/json")) {
                                val snippetPreview = remember(ver.id) {
                                    app.vault.readBlobBytes(ver).toString(Charsets.UTF_8).take(80)
                                }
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
                                    Text(
                                        "${item.logicalType} • ${UchCoreUtils.formatBytes(ver?.bytes ?: 0)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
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
