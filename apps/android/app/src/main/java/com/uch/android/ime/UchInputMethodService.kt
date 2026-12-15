package com.uch.android.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.net.Uri
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardCapslock
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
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
import com.uch.android.ui.theme.UchTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * UCH Android Keyboard & Clipboard Hub IME.
 * Full Gboard ergonomics + Swipe-to-Type (Glide), Suggestions/Auto-Correct,
 * Key Preview Popups, Long-Press Accents/Digits, Voice Dictation, Categorized Emoji,
 * One-Handed Mode, Adjustable Height, and Multi-Type UCH Clipboard/Templates.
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

    private var glideEngine by mutableStateOf(GlideWordEngine(emptyList()))
    private var languageMode by mutableStateOf(KeyboardLanguageMode.BILINGUAL)

    private var refreshTick by mutableIntStateOf(0)
    private var isSecureField by mutableStateOf(false)
    private var acceptedMimes by mutableStateOf<List<String>>(emptyList())
    private var imeActionType by mutableIntStateOf(EditorInfo.IME_ACTION_UNSPECIFIED)
    private var shouldAutoCap by mutableStateOf(true)
    private var composingWord by mutableStateOf("")
    private var previousWord by mutableStateOf<String?>(null)
    private var lastAutoSwipedLength by mutableIntStateOf(0)
    private var externalStatusNotice by mutableStateOf<String?>(null)
    private var clipListener: ClipboardManager.OnPrimaryClipChangedListener? = null

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        val prefs = getSharedPreferences("uch_ime_prefs", Context.MODE_PRIVATE)
        val savedLang = prefs.getString("language_mode", KeyboardLanguageMode.BILINGUAL.name)
        languageMode = runCatching { KeyboardLanguageMode.valueOf(savedLang!!) }.getOrDefault(KeyboardLanguageMode.BILINGUAL)
        glideEngine = GlideWordEngine.loadFromAssets(this, languageMode)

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
                if (res.anyChanged) refreshTick++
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
        composingWord = ""
        lastAutoSwipedLength = 0

        // Consume any pending speech dictation result from VoiceInputActivity
        UchVoiceBridge.consumeText()?.let { dictated ->
            val ic = currentInputConnection
            if (ic != null) {
                val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
                val needLeadSpace = before.isNotEmpty() && !before.last().isWhitespace()
                val prefix = if (needLeadSpace) " " else ""
                ic.commitText("$prefix$dictated ", 1)
                externalStatusNotice = "Voice text inserted"
            }
        }
        UchVoiceBridge.consumeStatus()?.let { msg -> externalStatusNotice = msg }

        updateAutoCapAndContext()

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

    private fun updateAutoCapAndContext() {
        if (isSecureField) {
            shouldAutoCap = false
            previousWord = null
            return
        }
        val ic = currentInputConnection
        val before = ic?.getTextBeforeCursor(40, 0)?.toString().orEmpty()
        shouldAutoCap = before.isEmpty() ||
            before.endsWith("\n") ||
            before.endsWith(". ") ||
            before.endsWith("! ") ||
            before.endsWith("? ")
        previousWord = before.trimEnd().substringAfterLast(' ').substringAfterLast('\n')
            .filter { it.isLetter() }.takeIf { it.isNotEmpty() }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        currentInputConnection?.finishComposingText()
        composingWord = ""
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
                    GboardKeyboardRoot(
                        app = app,
                        glideEngine = glideEngine,
                        languageMode = languageMode,
                        onLanguageModeChange = { nextLang ->
                            languageMode = nextLang
                            getSharedPreferences("uch_ime_prefs", Context.MODE_PRIVATE)
                                .edit()
                                .putString("language_mode", nextLang.name)
                                .apply()
                            glideEngine = GlideWordEngine.loadFromAssets(this@UchInputMethodService, nextLang)
                        },
                        refreshTick = refreshTick,
                        isSecureField = isSecureField,
                        acceptedMimes = acceptedMimes,
                        imeActionType = imeActionType,
                        initialAutoCap = shouldAutoCap,
                        composingWord = composingWord,
                        previousWord = previousWord,
                        lastAutoSwipedLength = lastAutoSwipedLength,
                        externalStatusNotice = externalStatusNotice,
                        onClearExternalStatus = { externalStatusNotice = null },
                        onTypeCharacter = { ch -> handleCharacterInput(ch) },
                        onCommitLiteral = { txt ->
                            val ic = currentInputConnection ?: return@GboardKeyboardRoot
                            ic.finishComposingText()
                            composingWord = ""
                            lastAutoSwipedLength = 0
                            ic.commitText(txt, 1)
                            updateAutoCapAndContext()
                        },
                        onCommitSuggestion = { word ->
                            val ic = currentInputConnection ?: return@GboardKeyboardRoot
                            if (!isSecureField) glideEngine.learnWord(word)
                            if (composingWord.isNotEmpty()) {
                                ic.commitText("$word ", 1)
                                composingWord = ""
                            } else {
                                val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
                                val needSpace = before.isNotEmpty() && !before.last().isWhitespace()
                                ic.commitText(if (needSpace) " $word " else "$word ", 1)
                            }
                            lastAutoSwipedLength = 0
                            updateAutoCapAndContext()
                        },
                        onCommitGlideWord = { word, capitalizeFirst ->
                            val ic = currentInputConnection ?: return@GboardKeyboardRoot
                            val finalWord = if (capitalizeFirst && word.isNotEmpty()) {
                                word.replaceFirstChar { it.uppercase() }
                            } else word
                            if (!isSecureField) glideEngine.learnWord(finalWord)
                            ic.finishComposingText()
                            composingWord = ""
                            val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
                            val needLeadingSpace = before.isNotEmpty() && !before.last().isWhitespace() && before.last() != '('
                            val insertText = if (needLeadingSpace) " $finalWord" else finalWord
                            ic.commitText(insertText, 1)
                            lastAutoSwipedLength = insertText.length
                            updateAutoCapAndContext()
                        },
                        onSpaceOrDoublePeriod = { isDoubleTap ->
                            val ic = currentInputConnection ?: return@GboardKeyboardRoot false
                            lastAutoSwipedLength = 0
                            if (composingWord.isNotEmpty()) {
                                val auto = if (!isSecureField) glideEngine.maybeAutoCorrectOnSpace(composingWord) else null
                                val finalWord = auto?.let {
                                    if (composingWord.first().isUpperCase()) it.replaceFirstChar { c -> c.uppercase() } else it
                                } ?: composingWord
                                ic.commitText("$finalWord ", 1)
                                if (!isSecureField) glideEngine.learnWord(finalWord)
                                composingWord = ""
                                updateAutoCapAndContext()
                                return@GboardKeyboardRoot false
                            }
                            if (isDoubleTap) {
                                val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
                                if (before.length >= 2 && before[1] == ' ' && !before[0].isWhitespace() && before[0] != '.') {
                                    ic.deleteSurroundingText(1, 0)
                                    ic.commitText(". ", 1)
                                    updateAutoCapAndContext()
                                    return@GboardKeyboardRoot true
                                }
                            }
                            ic.commitText(" ", 1)
                            updateAutoCapAndContext()
                            false
                        },
                        onBackspaceSingle = {
                            val ic = currentInputConnection ?: return@GboardKeyboardRoot
                            if (lastAutoSwipedLength > 0) {
                                ic.deleteSurroundingText(lastAutoSwipedLength, 0)
                                lastAutoSwipedLength = 0
                                updateAutoCapAndContext()
                                return@GboardKeyboardRoot
                            }
                            if (composingWord.isNotEmpty()) {
                                composingWord = composingWord.dropLast(1)
                                if (composingWord.isNotEmpty()) ic.setComposingText(composingWord, 1)
                                else ic.commitText("", 1)
                                return@GboardKeyboardRoot
                            }
                            val selected = ic.getSelectedText(0)
                            if (selected.isNullOrEmpty()) ic.deleteSurroundingText(1, 0)
                            else ic.commitText("", 1)
                            updateAutoCapAndContext()
                        },
                        onBackspaceWord = {
                            val ic = currentInputConnection ?: return@GboardKeyboardRoot
                            lastAutoSwipedLength = 0
                            if (composingWord.isNotEmpty()) {
                                composingWord = ""
                                ic.commitText("", 1)
                                updateAutoCapAndContext()
                                return@GboardKeyboardRoot
                            }
                            val before = ic.getTextBeforeCursor(48, 0)?.toString().orEmpty()
                            if (before.isEmpty()) return@GboardKeyboardRoot
                            var idx = before.length
                            while (idx > 0 && before[idx - 1].isWhitespace()) idx--
                            while (idx > 0 && !before[idx - 1].isWhitespace()) idx--
                            val delLen = (before.length - idx).coerceAtLeast(1)
                            ic.deleteSurroundingText(delLen, 0)
                            updateAutoCapAndContext()
                        },
                        onMoveCursor = { steps ->
                            val ic = currentInputConnection ?: return@GboardKeyboardRoot
                            if (composingWord.isNotEmpty()) {
                                ic.finishComposingText()
                                composingWord = ""
                            }
                            lastAutoSwipedLength = 0
                            val keyCode = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                            repeat(abs(steps)) { sendDownUpKeyEvents(keyCode) }
                        },
                        onEnter = {
                            val ic = currentInputConnection ?: return@GboardKeyboardRoot
                            ic.finishComposingText()
                            composingWord = ""
                            lastAutoSwipedLength = 0
                            if (imeActionType != EditorInfo.IME_ACTION_NONE &&
                                imeActionType != EditorInfo.IME_ACTION_UNSPECIFIED
                            ) {
                                ic.performEditorAction(imeActionType)
                            } else {
                                sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                            }
                            updateAutoCapAndContext()
                        },
                        onVoiceDictation = {
                            val voiceIntent = Intent(this@UchInputMethodService, VoiceInputActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching { startActivity(voiceIntent) }.onFailure {
                                externalStatusNotice = "Voice input unavailable"
                            }
                        },
                        onSwitchKeyboard = {
                            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                            imm.showInputMethodPicker()
                        },
                        onCommitRichItem = { item ->
                            currentInputConnection?.finishComposingText()
                            composingWord = ""
                            lastAutoSwipedLength = 0
                            tryInsertOrFallback(app, item)
                        },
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

    private fun handleCharacterInput(ch: String) {
        val ic = currentInputConnection ?: return
        lastAutoSwipedLength = 0
        if (ch.length == 1 && ch[0].isLetter() && !isSecureField) {
            val next = composingWord + ch
            composingWord = next
            ic.setComposingText(next, 1)
        } else {
            if (composingWord.isNotEmpty()) {
                ic.finishComposingText()
                composingWord = ""
            }
            ic.commitText(ch, 1)
            updateAutoCapAndContext()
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

private data class PressedKeyPopup(
    val label: String,
    val centerX: Float,
    val topY: Float,
    val variants: List<String> = emptyList(),
    val selectedVariantIdx: Int = 0,
    val showVariants: Boolean = false,
)

private class ActiveKeyTouch(
    val pointerId: PointerId,
    val downPos: Offset,
    var currentPos: Offset,
    val startKey: String,
    var glidingHere: Boolean = false,
    var longPressMode: Boolean = false,
    var chosenVariantIdx: Int = 0,
    val variants: List<String> = emptyList(),
    val swipeOffsets: MutableList<Offset> = mutableListOf(),
    var longPressJob: Job? = null,
)

private val KEY_VARIANTS: Map<String, List<String>> = mapOf(
    "q" to listOf("1"),
    "w" to listOf("2"),
    "e" to listOf("3", "è", "é", "ê", "ë"),
    "r" to listOf("4"),
    "t" to listOf("5"),
    "y" to listOf("6", "ÿ"),
    "u" to listOf("7", "ù", "ú", "û", "ü"),
    "i" to listOf("8", "ì", "í", "î", "ï"),
    "o" to listOf("9", "ò", "ó", "ô", "ö", "ø"),
    "p" to listOf("0"),
    "a" to listOf("à", "á", "â", "ä", "æ", "ã", "å"),
    "s" to listOf("ß", "ś", "š"),
    "c" to listOf("ç", "ć", "č"),
    "n" to listOf("ñ", "ń"),
    "z" to listOf("ž", "ź"),
)

private val PERIOD_VARIANTS = listOf(",", "?", "!", ":", ";", "/", "@", "#", "-", "(", ")")

@Composable
private fun GboardKeyboardRoot(
    app: UchApplication,
    glideEngine: GlideWordEngine,
    languageMode: KeyboardLanguageMode,
    onLanguageModeChange: (KeyboardLanguageMode) -> Unit,
    refreshTick: Int,
    isSecureField: Boolean,
    acceptedMimes: List<String>,
    imeActionType: Int,
    initialAutoCap: Boolean,
    composingWord: String,
    previousWord: String?,
    lastAutoSwipedLength: Int,
    externalStatusNotice: String?,
    onClearExternalStatus: () -> Unit,
    onTypeCharacter: (String) -> Unit,
    onCommitLiteral: (String) -> Unit,
    onCommitSuggestion: (String) -> Unit,
    onCommitGlideWord: (String, Boolean) -> Unit,
    onSpaceOrDoublePeriod: (Boolean) -> Boolean,
    onBackspaceSingle: () -> Unit,
    onBackspaceWord: () -> Unit,
    onMoveCursor: (Int) -> Unit,
    onEnter: () -> Unit,
    onVoiceDictation: () -> Unit,
    onSwitchKeyboard: () -> Unit,
    onCommitRichItem: (LocalItem) -> Boolean,
    onShareFallback: (LocalItem) -> Unit,
    onCopyTextFallback: (LocalItem) -> Unit,
    onOpenApp: () -> Unit,
) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val imePrefs = remember { app.getSharedPreferences("uch_ime_prefs", Context.MODE_PRIVATE) }

    var mode by remember { mutableStateOf("qwerty") } // qwerty | symbols | symbols2 | emoji | library | quick_menu
    var shiftState by remember(refreshTick, initialAutoCap) {
        mutableStateOf(if (initialAutoCap) ShiftState.ONCE else ShiftState.OFF)
    }
    var lastShiftTapMs by remember { mutableLongStateOf(0L) }
    var lastSpaceTapMs by remember { mutableLongStateOf(0L) }
    var backspaceHeld by remember { mutableStateOf(false) }
    var backspaceHoldStartMs by remember { mutableLongStateOf(0L) }

    // Persistent Gboard-style keyboard customization
    var heightPreset by remember {
        val saved = imePrefs.getString("height", KeyboardHeightPreset.NORMAL.name)
        mutableStateOf(runCatching { KeyboardHeightPreset.valueOf(saved!!) }.getOrDefault(KeyboardHeightPreset.NORMAL))
    }
    var oneHandedSide by remember {
        val saved = imePrefs.getString("one_handed", OneHandedSide.OFF.name)
        mutableStateOf(runCatching { OneHandedSide.valueOf(saved!!) }.getOrDefault(OneHandedSide.OFF))
    }
    var glideEnabled by remember { mutableStateOf(imePrefs.getBoolean("glide", true)) }
    var seamlessKeys by remember { mutableStateOf(imePrefs.getBoolean("seamless_keys", true)) }
    var showNumberRow by remember { mutableStateOf(imePrefs.getBoolean("number_row", false)) }
    var hapticsEnabled by remember { mutableStateOf(imePrefs.getBoolean("haptics", true)) }
    var keyPopupsEnabled by remember { mutableStateOf(imePrefs.getBoolean("popups", true)) }

    var capturePaused by remember(refreshTick) { mutableStateOf(app.vault.isCapturePaused) }
    var libFilter by remember { mutableStateOf("all") }
    var localItemsTick by remember { mutableIntStateOf(0) }
    var unsupportedFallbackItem by remember { mutableStateOf<LocalItem?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    // Live Glide & Suggestion state
    val glideTrail = remember { mutableStateListOf<Offset>() }
    var glideSuggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var isGliding by remember { mutableStateOf(false) }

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

    val typingSuggestions = remember(composingWord, previousWord, isSecureField, glideEngine) {
        if (isSecureField) emptyList()
        else if (composingWord.isNotEmpty()) glideEngine.suggestForTyping(composingWord, limit = 3)
        else glideEngine.suggestNextWord(previousWord, limit = 3)
    }
    val activeSuggestions = if (glideSuggestions.isNotEmpty()) glideSuggestions else typingSuggestions

    fun haptic() {
        if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    LaunchedEffect(externalStatusNotice) {
        if (externalStatusNotice != null) {
            statusNotice = externalStatusNotice
            onClearExternalStatus()
        }
    }

    LaunchedEffect(statusNotice) {
        if (statusNotice != null) {
            delay(2200)
            statusNotice = null
        }
    }

    // Accelerating Backspace hold (char-by-char -> word-by-word just like Gboard)
    LaunchedEffect(backspaceHeld) {
        if (backspaceHeld) {
            backspaceHoldStartMs = System.currentTimeMillis()
            delay(360)
            while (backspaceHeld) {
                haptic()
                if (System.currentTimeMillis() - backspaceHoldStartMs > 1100L) {
                    onBackspaceWord()
                    delay(95)
                } else {
                    onBackspaceSingle()
                    delay(50)
                }
            }
        }
    }

    val keyHeight = heightPreset.keyHeightDp.dp
    val panelHeight = heightPreset.panelHeightDp + (if (showNumberRow && mode == "qwerty") 46 else 0)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            val keyboardBodyModifier = when (oneHandedSide) {
                OneHandedSide.OFF -> Modifier.fillMaxWidth()
                OneHandedSide.LEFT -> Modifier.fillMaxWidth(0.84f).align(Alignment.BottomStart)
                OneHandedSide.RIGHT -> Modifier.fillMaxWidth(0.84f).align(Alignment.BottomEnd)
            }

            // One-Handed Side Collapse / Flip Rail (matches Gboard)
            if (oneHandedSide != OneHandedSide.OFF && (mode == "qwerty" || mode == "symbols" || mode == "symbols2")) {
                Column(
                    modifier = Modifier
                        .align(if (oneHandedSide == OneHandedSide.RIGHT) Alignment.CenterStart else Alignment.CenterEnd)
                        .padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    IconButton(
                        onClick = {
                            oneHandedSide = OneHandedSide.OFF
                            imePrefs.edit().putString("one_handed", OneHandedSide.OFF.name).apply()
                        },
                        modifier = Modifier.size(38.dp),
                    ) { Icon(Icons.Default.OpenInFull, contentDescription = "Full width keyboard") }
                    IconButton(
                        onClick = {
                            val flipped = if (oneHandedSide == OneHandedSide.LEFT) OneHandedSide.RIGHT else OneHandedSide.LEFT
                            oneHandedSide = flipped
                            imePrefs.edit().putString("one_handed", flipped.name).apply()
                        },
                        modifier = Modifier.size(38.dp),
                    ) { Icon(Icons.Default.SwapHoriz, contentDescription = "Flip side") }
                }
            }

            // Floating popup overlay state shared across Toolbar & Key Grid so Row 1 popups float freely over the toolbar
            var pressedPopup by remember { mutableStateOf<PressedKeyPopup?>(null) }
            var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
            val density = LocalDensity.current
            val popupLiftPx = remember(density) { with(density) { -52.dp.toPx() } }
            val popupWidthHalfPx = remember(density) { with(density) { 23.dp.toPx() } }
            val variantChipWidthPx = remember(density) { with(density) { 38.dp.toPx() } }

            Box(modifier = keyboardBodyModifier.onGloballyPositioned { rootCoords = it }) {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                // 1. Gboard 48dp Top Toolbar / Suggestion & Smart Clipboard Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = {
                            haptic()
                            mode = if (mode == "library") "qwerty" else "library"
                            unsupportedFallbackItem = null
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            if (mode == "library") Icons.Default.Keyboard else Icons.Default.ContentPaste,
                            contentDescription = if (mode == "library") "Keyboard" else "UCH Clipboard Library",
                            tint = if (mode == "library") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    IconButton(
                        onClick = {
                            haptic()
                            mode = if (mode == "quick_menu") "qwerty" else "quick_menu"
                        },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            Icons.Default.MoreHoriz,
                            contentDescription = "Keyboard Settings",
                            tint = if (mode == "quick_menu") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    // Center Strip: Clean 3-Slot Gboard Suggestion Bar (no duplicate clipboard pill)
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (statusNotice != null) {
                            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = CircleShape) {
                                Text(
                                    statusNotice!!,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                )
                            }
                        } else if (isSecureField) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Password field protected", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else if (activeSuggestions.isNotEmpty() && mode != "library") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                val ordered = when (activeSuggestions.size) {
                                    1 -> listOf(activeSuggestions[0])
                                    2 -> listOf(activeSuggestions[1], activeSuggestions[0])
                                    else -> listOf(activeSuggestions[1], activeSuggestions[0], activeSuggestions[2])
                                }
                                val showCenterCard = (composingWord.isNotEmpty() || isGliding)
                                val primaryIdx = if (ordered.size >= 2) 1 else 0
                                ordered.forEachIndexed { idx, word ->
                                    val isTop = idx == primaryIdx && showCenterCard
                                    val capitalize = shiftState != ShiftState.OFF || composingWord.firstOrNull()?.isUpperCase() == true
                                    val displayWord = if (capitalize && composingWord.isNotEmpty()) {
                                        word.replaceFirstChar { it.uppercase() }
                                    } else word
                                    Surface(
                                        onClick = {
                                            haptic()
                                            onCommitSuggestion(displayWord)
                                            glideSuggestions = emptyList()
                                            if (shiftState == ShiftState.ONCE) shiftState = ShiftState.OFF
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isTop) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
                                        modifier = Modifier.weight(1f).padding(horizontal = 2.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                displayWord,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontWeight = if (isTop) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (showCenterCard) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                style = MaterialTheme.typography.bodyMedium,
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Text(
                                if (mode == "library") "UCH Clipboard" else languageMode.spacebarText,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    // Voice Dictation Mic Button (bottom Android bar already has Globe switcher)
                    IconButton(
                        onClick = {
                            haptic()
                            onVoiceDictation()
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            Icons.Default.Mic,
                            contentDescription = "Voice typing",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }

                // 2. Main Interactive Surface
                when (mode) {
                    "library" -> GboardLibraryPanel(
                        heightDp = panelHeight,
                        app = app,
                        isSecureField = isSecureField,
                        vaultLocked = vaultLocked,
                        capturePaused = capturePaused,
                        items = filteredItems,
                        snippets = snippets,
                        libFilter = libFilter,
                        acceptedMimes = acceptedMimes,
                        unsupportedFallbackItem = unsupportedFallbackItem,
                        onFilterChange = { libFilter = it },
                        onDismissFallback = { unsupportedFallbackItem = null },
                        onReturnToKeyboard = { mode = "qwerty" },
                        onOpenApp = onOpenApp,
                        onPasteNow = {
                            haptic()
                            val res = ClipboardCaptureHelper.captureFromClipboard(
                                context = app,
                                vault = app.vault,
                                sourceTag = "ime_manual_grab",
                                manualTrigger = true,
                                onItemsEnriched = { localItemsTick++ },
                            )
                            if (res.anyChanged) localItemsTick++
                            statusNotice = res.skippedReason ?: "Saved from clipboard"
                        },
                        onToggleAutoSave = {
                            haptic()
                            capturePaused = !capturePaused
                            app.vault.isCapturePaused = capturePaused
                            statusNotice = if (capturePaused) "Auto-Save Off" else "Auto-Save On"
                        },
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
                        onSnippetInsertText = { resolved, title ->
                            haptic()
                            onCommitLiteral(resolved)
                            statusNotice = "Inserted \"$title\""
                        },
                        onShareFallback = onShareFallback,
                        onCopyTextFallback = { item ->
                            onCopyTextFallback(item)
                            statusNotice = "Copied to clipboard"
                            unsupportedFallbackItem = null
                        },
                    )

                    "emoji" -> GboardEmojiPanel(
                        heightDp = panelHeight,
                        onSelectEmoji = { glyph ->
                            haptic()
                            onCommitLiteral(glyph)
                        },
                        onBackspace = {
                            haptic()
                            onBackspaceSingle()
                        },
                        onReturnToKeyboard = { mode = "qwerty" },
                    )

                    "quick_menu" -> GboardQuickMenuPanel(
                        heightDp = panelHeight,
                        heightPreset = heightPreset,
                        oneHandedSide = oneHandedSide,
                        languageMode = languageMode,
                        seamlessKeys = seamlessKeys,
                        glideEnabled = glideEnabled,
                        showNumberRow = showNumberRow,
                        hapticsEnabled = hapticsEnabled,
                        keyPopupsEnabled = keyPopupsEnabled,
                        capturePaused = capturePaused,
                        onHeightChange = {
                            heightPreset = it
                            imePrefs.edit().putString("height", it.name).apply()
                        },
                        onOneHandedChange = {
                            oneHandedSide = it
                            imePrefs.edit().putString("one_handed", it.name).apply()
                        },
                        onLanguageChange = {
                            onLanguageModeChange(it)
                            statusNotice = it.spacebarText
                        },
                        onSeamlessKeysChange = {
                            seamlessKeys = it
                            imePrefs.edit().putBoolean("seamless_keys", it).apply()
                        },
                        onGlideChange = {
                            glideEnabled = it
                            imePrefs.edit().putBoolean("glide", it).apply()
                        },
                        onNumberRowChange = {
                            showNumberRow = it
                            imePrefs.edit().putBoolean("number_row", it).apply()
                        },
                        onHapticsChange = {
                            hapticsEnabled = it
                            imePrefs.edit().putBoolean("haptics", it).apply()
                        },
                        onKeyPopupsChange = {
                            keyPopupsEnabled = it
                            imePrefs.edit().putBoolean("popups", it).apply()
                        },
                        onToggleAutoSave = {
                            capturePaused = !capturePaused
                            app.vault.isCapturePaused = capturePaused
                            statusNotice = if (capturePaused) "Auto-Save Off" else "Auto-Save On"
                        },
                        onSwitchKeyboard = onSwitchKeyboard,
                        onOpenApp = onOpenApp,
                        onDone = { mode = "qwerty" },
                    )

                    else -> {
                        val topDigits = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
                        val row1 = when (mode) {
                            "symbols" -> topDigits
                            "symbols2" -> listOf("~", "`", "|", "•", "√", "π", "÷", "×", "¶", "△")
                            else -> listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p")
                        }
                        val row2 = when (mode) {
                            "symbols" -> listOf("@", "#", "$", "_", "&", "-", "+", "(", ")", "/")
                            "symbols2" -> listOf("£", "¢", "€", "¥", "^", "°", "=", "{", "}", "\\")
                            else -> listOf("a", "s", "d", "f", "g", "h", "j", "k", "l")
                        }
                        val row3 = when (mode) {
                            "symbols" -> listOf("*", "\"", "'", ":", ";", "!", "?")
                            "symbols2" -> listOf("%", "©", "®", "™", "✓", "[", "]")
                            else -> listOf("z", "x", "c", "v", "b", "n", "m")
                        }

                        var activePressedChar by remember { mutableStateOf<String?>(null) }
                        val keyBoundsMap = remember(mode) { mutableMapOf<String, Rect>() }
                        var periodRect by remember { mutableStateOf<Rect?>(null) }
                        var letterGridSize by remember { mutableStateOf(IntSize.Zero) }
                        var letterGridCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
                        var decodeJob by remember { mutableStateOf<Job?>(null) }

                        fun gridOffsetInRoot(): Offset {
                            val r = rootCoords ?: return Offset.Zero
                            val g = letterGridCoords ?: return Offset.Zero
                            return runCatching {
                                val b = r.localBoundingBoxOf(g, clipBounds = false)
                                Offset(b.left, b.top)
                            }.getOrDefault(Offset.Zero)
                        }

                        val keyGap = if (seamlessKeys) 0.dp else 4.dp
                        val rowGap = if (seamlessKeys) 3.dp else 7.dp

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = if (seamlessKeys) 2.dp else 4.dp),
                            verticalArrangement = Arrangement.spacedBy(rowGap),
                        ) {
                            if (showNumberRow && mode == "qwerty") {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                                    topDigits.forEach { d ->
                                        GboardInstantKey(
                                            label = d,
                                            isPressed = activePressedChar == d,
                                            neutral = false,
                                            seamless = seamlessKeys,
                                            modifier = Modifier.weight(1f).height(42.dp),
                                            onPressChanged = { down, rect ->
                                                activePressedChar = if (down) d else null
                                                if (down && keyPopupsEnabled && rect != null) {
                                                    haptic()
                                                    pressedPopup = PressedKeyPopup(d, rect.center.x, rect.top)
                                                } else if (!down) {
                                                    pressedPopup = null
                                                    onTypeCharacter(d)
                                                }
                                            },
                                        )
                                    }
                                }
                            }

                            // Unified Zero-Lag Multi-Touch Gesture Box (Two-Thumb Rolling + Swipe-to-Type Trail!)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onGloballyPositioned {
                                        letterGridCoords = it
                                        letterGridSize = it.size
                                    }
                                    .pointerInput(mode, shiftState, glideEnabled) {
                                        val touchSlop = viewConfiguration.touchSlop
                                        awaitEachGesture {
                                            val touches = LinkedHashMap<PointerId, ActiveKeyTouch>()
                                            val isLetterGrid = mode == "qwerty"
                                            var lastDecodeMs = 0L

                                            fun commitStationaryKey(keyCode: String, fallbackPos: Offset) {
                                                val k = if (isLetterGrid) keyCode else (findClosestKey(fallbackPos, keyBoundsMap) ?: keyCode)
                                                if (k != "SHIFT" && k != "BACKSPACE") {
                                                    glideSuggestions = emptyList()
                                                    onTypeCharacter(keyDisplayLabel(k, mode, shiftState))
                                                    if (isLetterGrid && shiftState == ShiftState.ONCE) {
                                                        shiftState = ShiftState.OFF
                                                    }
                                                }
                                            }

                                            // Process multi-touch stream seamlessly until all fingers lift
                                            while (true) {
                                                val event = awaitPointerEvent()
                                                var anyChange = false

                                                for (change in event.changes) {
                                                    if (change.changedToDownIgnoreConsumed()) {
                                                        val startKey = findClosestKey(change.position, keyBoundsMap)
                                                        if (startKey == null || startKey == "SHIFT" || startKey == "BACKSPACE") {
                                                            continue
                                                        }
                                                        change.consume()
                                                        anyChange = true

                                                        // Rolling two-thumb typing: commit any earlier held stationary key immediately!
                                                        if (touches.isNotEmpty()) {
                                                            val toFinish = touches.values.toList()
                                                            touches.clear()
                                                            glideTrail.clear()
                                                            isGliding = false
                                                            decodeJob?.cancel()
                                                            for (old in toFinish) {
                                                                old.longPressJob?.cancel()
                                                                if (!old.glidingHere && !old.longPressMode) {
                                                                    commitStationaryKey(old.startKey, old.currentPos)
                                                                }
                                                            }
                                                        }

                                                        val startRect = keyBoundsMap[startKey]
                                                        val baseLabel = keyDisplayLabel(startKey, mode, shiftState)
                                                        val variants = if (isLetterGrid) {
                                                            val rawVars = KEY_VARIANTS[startKey].orEmpty()
                                                            if (shiftState != ShiftState.OFF) rawVars.map { it.uppercase() } else rawVars
                                                        } else emptyList()

                                                        val gridOff = gridOffsetInRoot()
                                                        activePressedChar = startKey
                                                        haptic()
                                                        if (keyPopupsEnabled && startRect != null) {
                                                            pressedPopup = PressedKeyPopup(baseLabel, startRect.center.x + gridOff.x, startRect.top + gridOff.y, variants)
                                                        }

                                                        val touch = ActiveKeyTouch(
                                                            pointerId = change.id,
                                                            downPos = change.position,
                                                            currentPos = change.position,
                                                            startKey = startKey,
                                                            variants = variants,
                                                        )
                                                        touch.swipeOffsets.add(change.position)

                                                        if (variants.isNotEmpty()) {
                                                            touch.longPressJob = scope.launch {
                                                                delay(370L)
                                                                if (!touch.glidingHere && touches.containsKey(touch.pointerId)) {
                                                                    touch.longPressMode = true
                                                                    touch.chosenVariantIdx = 0
                                                                    haptic()
                                                                    if (startRect != null) {
                                                                        pressedPopup = PressedKeyPopup(
                                                                            label = baseLabel,
                                                                            centerX = startRect.center.x + gridOff.x,
                                                                            topY = startRect.top + gridOff.y,
                                                                            variants = variants,
                                                                            selectedVariantIdx = 0,
                                                                            showVariants = true,
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        }
                                                        touches[change.id] = touch
                                                    } else if (change.changedToUpIgnoreConsumed()) {
                                                        val touch = touches.remove(change.id) ?: continue
                                                        change.consume()
                                                        anyChange = true
                                                        touch.longPressJob?.cancel()
                                                        decodeJob?.cancel()
                                                        pressedPopup = null
                                                        activePressedChar = null
                                                        glideTrail.clear()
                                                        isGliding = false

                                                        if (touch.longPressMode && touch.variants.isNotEmpty()) {
                                                            val chosen = touch.variants.getOrElse(touch.chosenVariantIdx) { touch.variants.first() }
                                                            onTypeCharacter(chosen)
                                                            if (isLetterGrid && shiftState == ShiftState.ONCE) shiftState = ShiftState.OFF
                                                        } else if (touch.glidingHere && letterGridSize.width > 0 && letterGridSize.height > 0 && !isSecureField) {
                                                            val norm = touch.swipeOffsets.map {
                                                                KeyPoint(
                                                                    (it.x / letterGridSize.width).coerceIn(0f, 1f),
                                                                    (it.y / letterGridSize.height).coerceIn(0f, 1f),
                                                                )
                                                            }
                                                            val cands = glideEngine.decodeGlide(norm, limit = 3)
                                                            if (cands.isNotEmpty()) {
                                                                glideSuggestions = cands
                                                                onCommitGlideWord(cands.first(), shiftState != ShiftState.OFF)
                                                                if (shiftState == ShiftState.ONCE) shiftState = ShiftState.OFF
                                                            } else {
                                                                // Tiny wobble fallback: never swallow a letter tap
                                                                commitStationaryKey(touch.startKey, touch.currentPos)
                                                            }
                                                        } else {
                                                            commitStationaryKey(touch.startKey, touch.currentPos)
                                                        }
                                                    } else if (change.pressed) {
                                                        val touch = touches[change.id] ?: continue
                                                        anyChange = true
                                                        touch.currentPos = change.position
                                                        val distFromStart = hypot(change.position.x - touch.downPos.x, change.position.y - touch.downPos.y)
                                                        val gridOff = gridOffsetInRoot()

                                                        if (touch.longPressMode && touch.variants.isNotEmpty()) {
                                                            val dx = change.position.x - touch.downPos.x
                                                            touch.chosenVariantIdx = ((touch.variants.size / 2) + (dx / 52f).roundToInt()).coerceIn(0, touch.variants.lastIndex)
                                                            pressedPopup = pressedPopup?.copy(selectedVariantIdx = touch.chosenVariantIdx)
                                                            change.consume()
                                                            continue
                                                        }

                                                        if (distFromStart > touchSlop * 1.65f && touches.size == 1) {
                                                            if (isLetterGrid && glideEnabled && !touch.glidingHere) {
                                                                touch.glidingHere = true
                                                                isGliding = true
                                                                touch.longPressJob?.cancel()
                                                                pressedPopup = null
                                                                activePressedChar = null
                                                                glideTrail.clear()
                                                                glideTrail.addAll(touch.swipeOffsets)
                                                            } else if (!isLetterGrid) {
                                                                val hovered = findClosestKey(change.position, keyBoundsMap)
                                                                if (hovered != null && hovered != "SHIFT" && hovered != "BACKSPACE") {
                                                                    activePressedChar = hovered
                                                                    val r = keyBoundsMap[hovered]
                                                                    if (keyPopupsEnabled && r != null) {
                                                                        pressedPopup = PressedKeyPopup(hovered, r.center.x + gridOff.x, r.top + gridOff.y)
                                                                    }
                                                                }
                                                            }
                                                        }

                                                        if (touch.glidingHere) {
                                                            change.consume()
                                                            val prevPt = touch.swipeOffsets.lastOrNull()
                                                            if (prevPt == null || hypot(change.position.x - prevPt.x, change.position.y - prevPt.y) >= 8f) {
                                                                touch.swipeOffsets.add(change.position)
                                                                glideTrail.add(change.position)
                                                                val now = System.currentTimeMillis()
                                                                if (now - lastDecodeMs > 50L && letterGridSize.width > 0 && letterGridSize.height > 0 && !isSecureField) {
                                                                    lastDecodeMs = now
                                                                    val snapshot = touch.swipeOffsets.map {
                                                                        KeyPoint(
                                                                            (it.x / letterGridSize.width).coerceIn(0f, 1f),
                                                                            (it.y / letterGridSize.height).coerceIn(0f, 1f),
                                                                        )
                                                                    }
                                                                    decodeJob?.cancel()
                                                                    decodeJob = scope.launch {
                                                                        val res = withContext(Dispatchers.Default) {
                                                                            glideEngine.decodeGlide(snapshot, limit = 3)
                                                                        }
                                                                        glideSuggestions = res
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }

                                                if (touches.isEmpty() && (!anyChange || event.changes.none { it.pressed })) {
                                                    break
                                                }
                                            }
                                        }
                                    },
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(rowGap),
                                ) {
                                    // Row 1
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                                        row1.forEachIndexed { idx, key ->
                                            val display = keyDisplayLabel(key, mode, shiftState)
                                            val hint = if (mode == "qwerty" && !showNumberRow) topDigits[idx] else null
                                            GboardVisualKey(
                                                label = display,
                                                hint = hint,
                                                isPressed = activePressedChar == key,
                                                seamless = seamlessKeys,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(keyHeight)
                                                    .onGloballyPositioned { c ->
                                                        letterGridCoords?.let { grid ->
                                                            keyBoundsMap[key] = grid.localBoundingBoxOf(c, clipBounds = false)
                                                        }
                                                    },
                                            )
                                        }
                                    }

                                    // Row 2
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                                        if (mode == "qwerty") Spacer(Modifier.weight(0.5f))
                                        row2.forEach { key ->
                                            val display = keyDisplayLabel(key, mode, shiftState)
                                            val hint = if (mode == "qwerty") KEY_VARIANTS[key]?.firstOrNull()?.takeIf { !it.first().isLetter() } else null
                                            GboardVisualKey(
                                                label = display,
                                                hint = hint,
                                                isPressed = activePressedChar == key,
                                                seamless = seamlessKeys,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(keyHeight)
                                                    .onGloballyPositioned { c ->
                                                        letterGridCoords?.let { grid ->
                                                            keyBoundsMap[key] = grid.localBoundingBoxOf(c, clipBounds = false)
                                                        }
                                                    },
                                            )
                                        }
                                        if (mode == "qwerty") Spacer(Modifier.weight(0.5f))
                                    }

                                    // Row 3 (Shift / Alt + Letters + Hold & Swipe-Left Backspace)
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (seamlessKeys) 2.dp else keyGap)) {
                                        if (mode == "qwerty") {
                                            GboardActionKey(
                                                modifier = Modifier
                                                    .weight(1.5f)
                                                    .height(keyHeight)
                                                    .onGloballyPositioned { c ->
                                                        letterGridCoords?.let { grid -> keyBoundsMap["SHIFT"] = grid.localBoundingBoxOf(c, false) }
                                                    },
                                                highlighted = shiftState != ShiftState.OFF,
                                                seamless = seamlessKeys,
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
                                                    modifier = Modifier.size(23.dp),
                                                )
                                            }
                                        } else {
                                            GboardActionKey(
                                                modifier = Modifier
                                                    .weight(1.5f)
                                                    .height(keyHeight)
                                                    .onGloballyPositioned { c ->
                                                        letterGridCoords?.let { grid -> keyBoundsMap["SHIFT"] = grid.localBoundingBoxOf(c, false) }
                                                    },
                                                seamless = seamlessKeys,
                                                onClick = {
                                                    haptic()
                                                    mode = if (mode == "symbols") "symbols2" else "symbols"
                                                },
                                            ) {
                                                Text(if (mode == "symbols") "=\\<" else "?123", style = MaterialTheme.typography.labelLarge)
                                            }
                                        }

                                        row3.forEach { key ->
                                            val display = keyDisplayLabel(key, mode, shiftState)
                                            GboardVisualKey(
                                                label = display,
                                                isPressed = activePressedChar == key,
                                                seamless = seamlessKeys,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(keyHeight)
                                                    .onGloballyPositioned { c ->
                                                        letterGridCoords?.let { grid ->
                                                            keyBoundsMap[key] = grid.localBoundingBoxOf(c, clipBounds = false)
                                                        }
                                                    },
                                            )
                                        }

                                        // Backspace: Tap / Hold acceleration / Swipe-Left Word Delete
                                        var bsSwipeAccum by remember { mutableFloatStateOf(0f) }
                                        var bsSwiped by remember { mutableStateOf(false) }
                                        Surface(
                                            shape = RoundedCornerShape(if (seamlessKeys) 6.dp else 8.dp),
                                            color = if (seamlessKeys) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerHighest,
                                            modifier = Modifier
                                                .weight(1.5f)
                                                .height(keyHeight)
                                                .onGloballyPositioned { c ->
                                                    letterGridCoords?.let { grid -> keyBoundsMap["BACKSPACE"] = grid.localBoundingBoxOf(c, false) }
                                                }
                                                .clip(RoundedCornerShape(8.dp))
                                                .pointerInput(Unit) {
                                                    detectTapGestures(
                                                        onPress = {
                                                            haptic()
                                                            bsSwiped = false
                                                            onBackspaceSingle()
                                                            backspaceHeld = true
                                                            tryAwaitRelease()
                                                            backspaceHeld = false
                                                        }
                                                    )
                                                }
                                                .pointerInput(Unit) {
                                                    detectHorizontalDragGestures(
                                                        onDragStart = {
                                                            bsSwipeAccum = 0f
                                                            bsSwiped = true
                                                            backspaceHeld = false
                                                        },
                                                        onHorizontalDrag = { _, drag ->
                                                            bsSwipeAccum += drag
                                                            if (bsSwipeAccum <= -52f) {
                                                                bsSwipeAccum = 0f
                                                                haptic()
                                                                onBackspaceWord()
                                                            }
                                                        },
                                                    )
                                                },
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "Backspace", modifier = Modifier.size(22.dp))
                                            }
                                        }
                                    }
                                }

                                // Smooth Glowing Gboard Glide Trail Canvas
                                if (glideTrail.size >= 2) {
                                    val trailColor = MaterialTheme.colorScheme.primary
                                    val trailAccent = MaterialTheme.colorScheme.tertiary
                                    Canvas(modifier = Modifier.matchParentSize()) {
                                        val path = Path().apply {
                                            moveTo(glideTrail.first().x, glideTrail.first().y)
                                            for (i in 1 until glideTrail.size) {
                                                val p0 = glideTrail[i - 1]
                                                val p1 = glideTrail[i]
                                                quadraticTo(p0.x, p0.y, (p0.x + p1.x) / 2f, (p0.y + p1.y) / 2f)
                                            }
                                            lineTo(glideTrail.last().x, glideTrail.last().y)
                                        }
                                        drawPath(
                                            path = path,
                                            brush = Brush.horizontalGradient(
                                                colors = listOf(trailColor.copy(alpha = 0.35f), trailAccent.copy(alpha = 0.85f), trailColor),
                                            ),
                                            style = Stroke(width = 16f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                        )
                                    }
                                }
                            }

                            // Row 4: Full Pixel Gboard Bottom Row (?123 | Emoji | , | Spacebar | . | Action Pill)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (seamlessKeys) 2.dp else keyGap)) {
                                GboardActionKey(
                                    modifier = Modifier.weight(1.35f).height(keyHeight),
                                    seamless = seamlessKeys,
                                    onClick = {
                                        haptic()
                                        mode = if (mode == "qwerty") "symbols" else "qwerty"
                                    },
                                ) {
                                    Text(if (mode == "qwerty") "?123" else "ABC", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                                }

                                // Dedicated Emoji Button (matching Gboard)
                                GboardActionKey(
                                    modifier = Modifier.weight(1f).height(keyHeight),
                                    seamless = seamlessKeys,
                                    onClick = {
                                        haptic()
                                        mode = "emoji"
                                    },
                                ) {
                                    Icon(Icons.Default.EmojiEmotions, contentDescription = "Emoji picker", modifier = Modifier.size(21.dp))
                                }

                                GboardInstantKey(
                                    label = ",",
                                    isPressed = activePressedChar == ",",
                                    neutral = true,
                                    seamless = seamlessKeys,
                                    modifier = Modifier.weight(0.9f).height(keyHeight),
                                    onPressChanged = { down, _ ->
                                        activePressedChar = if (down) "," else null
                                        if (down) haptic() else onTypeCharacter(",")
                                    },
                                )

                                // Wide Gboard Spacebar (Double-space period + Smooth Cursor Glide + Long-press Switch Keyboard)
                                var dragAccum by remember { mutableFloatStateOf(0f) }
                                Surface(
                                    shape = RoundedCornerShape(if (seamlessKeys) 6.dp else 10.dp),
                                    color = if (seamlessKeys) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
                                    tonalElevation = 0.dp,
                                    shadowElevation = 0.dp,
                                    modifier = Modifier
                                        .weight(3.8f)
                                        .height(keyHeight)
                                        .clip(RoundedCornerShape(if (seamlessKeys) 6.dp else 10.dp))
                                        .pointerInput(Unit) {
                                            detectTapGestures(
                                                onLongPress = {
                                                    haptic()
                                                    onSwitchKeyboard()
                                                },
                                                onTap = {
                                                    haptic()
                                                    glideSuggestions = emptyList()
                                                    val now = System.currentTimeMillis()
                                                    val doubleTapped = now - lastSpaceTapMs < 320L
                                                    if (onSpaceOrDoublePeriod(doubleTapped)) {
                                                        if (shiftState == ShiftState.OFF) shiftState = ShiftState.ONCE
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
                                                    val stepPx = 20f
                                                    if (abs(dragAccum) >= stepPx) {
                                                        val steps = (dragAccum / stepPx).toInt()
                                                        dragAccum -= steps * stepPx
                                                        haptic()
                                                        onMoveCursor(steps)
                                                    }
                                                },
                                            )
                                        },
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            languageMode.spacebarText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                        )
                                    }
                                }

                                // Period with Gboard quick-punctuation long-press ribbon
                                Box(
                                    modifier = Modifier
                                        .weight(0.95f)
                                        .height(keyHeight)
                                        .onGloballyPositioned { c ->
                                            rootCoords?.let { root -> periodRect = root.localBoundingBoxOf(c, false) }
                                        }
                                        .clip(RoundedCornerShape(if (seamlessKeys) 6.dp else 8.dp))
                                        .background(if (seamlessKeys) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerHighest)
                                        .pointerInput(Unit) {
                                            awaitEachGesture {
                                                val down = awaitFirstDown(requireUnconsumed = false)
                                                down.consume()
                                                haptic()
                                                activePressedChar = "."
                                                var shownRibbon = false
                                                var selectedIdx = 0
                                                val pRect = periodRect
                                                val job = scope.launch {
                                                    delay(340L)
                                                    shownRibbon = true
                                                    haptic()
                                                    if (pRect != null) {
                                                        pressedPopup = PressedKeyPopup(".", pRect.center.x, pRect.top, PERIOD_VARIANTS, selectedIdx, showVariants = true)
                                                    }
                                                }
                                                while (true) {
                                                    val ev = awaitPointerEvent()
                                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                                    if (!ch.pressed) {
                                                        ch.consume()
                                                        break
                                                    }
                                                    if (shownRibbon) {
                                                        val dx = ch.position.x - down.position.x
                                                        selectedIdx = ((dx / -44f).roundToInt()).coerceIn(0, PERIOD_VARIANTS.lastIndex)
                                                        pressedPopup = pressedPopup?.copy(selectedVariantIdx = selectedIdx)
                                                        ch.consume()
                                                    }
                                                }
                                                job.cancel()
                                                activePressedChar = null
                                                pressedPopup = null
                                                if (shownRibbon) {
                                                    onTypeCharacter(PERIOD_VARIANTS[selectedIdx])
                                                } else {
                                                    onTypeCharacter(".")
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(".", fontSize = 22.sp)
                                }

                                val enterIcon = when (imeActionType) {
                                    EditorInfo.IME_ACTION_SEND -> Icons.AutoMirrored.Filled.Send
                                    EditorInfo.IME_ACTION_SEARCH -> Icons.Default.Search
                                    EditorInfo.IME_ACTION_DONE -> Icons.Default.Check
                                    else -> Icons.AutoMirrored.Filled.KeyboardReturn
                                }
                                Surface(
                                    onClick = {
                                        haptic()
                                        glideSuggestions = emptyList()
                                        onEnter()
                                    },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1.5f).height(keyHeight),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(enterIcon, contentDescription = "Action", modifier = Modifier.size(22.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Floating Gboard Key Preview Bubble & Long-Press Variant Ribbon Overlay (renders above Toolbar without clipping)
            pressedPopup?.let { pop ->
                val maxRightPx = (rootCoords?.size?.width ?: 1000).toFloat()
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shadowElevation = 6.dp,
                    tonalElevation = 4.dp,
                    modifier = Modifier
                        .zIndex(10f)
                        .offset {
                            val halfW = if (pop.showVariants) (pop.variants.size * variantChipWidthPx) / 2f else popupWidthHalfPx
                            val clampedX = (pop.centerX - halfW)
                                .coerceIn(8f, (maxRightPx - halfW * 2f - 8f).coerceAtLeast(8f))
                            IntOffset(
                                x = clampedX.roundToInt(),
                                y = (pop.topY + popupLiftPx).roundToInt().coerceAtLeast(2),
                            )
                        },
                ) {
                    if (pop.showVariants && pop.variants.isNotEmpty()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            pop.variants.forEachIndexed { idx, v ->
                                val sel = idx == pop.selectedVariantIdx
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (sel) MaterialTheme.colorScheme.primary else Color.Transparent,
                                ) {
                                    Text(
                                        v,
                                        fontSize = 20.sp,
                                        color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier.width(46.dp).height(52.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(pop.label, fontSize = 26.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
            } // End outer keyboardBodyModifier Box
        }
    }
}

private fun keyDisplayLabel(raw: String, mode: String, shiftState: ShiftState): String =
    if (mode == "qwerty" && shiftState != ShiftState.OFF) raw.uppercase() else raw

private fun findClosestKey(pos: Offset, boundsMap: Map<String, Rect>): String? {
    for ((k, r) in boundsMap) {
        if (r.contains(pos)) return k
    }
    var bestKey: String? = null
    var bestDist = Float.MAX_VALUE
    for ((k, r) in boundsMap) {
        if (k == "SHIFT" || k == "BACKSPACE") continue
        val d = hypot(pos.x - r.center.x, pos.y - r.center.y)
        if (d < bestDist) {
            bestDist = d
            bestKey = k
        }
    }
    return bestKey
}

@Composable
private fun GboardVisualKey(
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    isPressed: Boolean = false,
    seamless: Boolean = true,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = when {
            isPressed -> MaterialTheme.colorScheme.primaryContainer
            seamless -> Color.Transparent
            else -> MaterialTheme.colorScheme.surface
        },
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (hint != null) {
                Text(
                    hint,
                    fontSize = 9.sp,
                    lineHeight = 9.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 3.dp),
                )
            }
            Text(
                label,
                fontSize = 21.sp,
                fontWeight = FontWeight.Normal,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(top = if (hint != null) 4.dp else 0.dp),
            )
        }
    }
}

@Composable
private fun GboardInstantKey(
    label: String,
    isPressed: Boolean,
    neutral: Boolean,
    seamless: Boolean = true,
    modifier: Modifier = Modifier,
    onPressChanged: (Boolean, Rect?) -> Unit,
) {
    var rect by remember { mutableStateOf<Rect?>(null) }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = when {
            isPressed -> MaterialTheme.colorScheme.primaryContainer
            seamless && !neutral -> Color.Transparent
            neutral -> if (seamless) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerHighest
            else -> MaterialTheme.colorScheme.surface
        },
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier
            .onGloballyPositioned { rect = it.boundsInParent() }
            .clip(RoundedCornerShape(if (seamless) 4.dp else 8.dp))
            .pointerInput(label) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    onPressChanged(true, rect)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) {
                            ch.consume()
                            break
                        }
                    }
                    onPressChanged(false, rect)
                }
            },
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Text(label, fontSize = 20.sp)
        }
    }
}

@Composable
private fun GboardActionKey(
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    seamless: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(if (seamless) 6.dp else 8.dp),
        color = when {
            highlighted -> MaterialTheme.colorScheme.primaryContainer
            seamless -> MaterialTheme.colorScheme.surfaceContainerHigh
            else -> MaterialTheme.colorScheme.surfaceContainerHighest
        },
        contentColor = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}
