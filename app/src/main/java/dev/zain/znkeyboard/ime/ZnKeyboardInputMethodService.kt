package dev.zain.znkeyboard.ime

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import android.text.InputType
import android.util.Base64
import android.util.Log
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsetsController
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import dev.zain.znkeyboard.KeyboardSettings
import dev.zain.znkeyboard.R
import dev.zain.znkeyboard.ReadingState
import dev.zain.znkeyboard.SettingsActivity
import dev.zain.znkeyboard.isWorthReading
import dev.zain.znkeyboard.translateForReading
import dev.zain.znkeyboard.constants.AgentDefaults
import dev.zain.znkeyboard.constants.TranslateLanguage
import dev.zain.znkeyboard.constants.TranslateStyle
import dev.zain.znkeyboard.constants.KeyboardDefaults
import dev.zain.znkeyboard.constants.ImeColors
import dev.zain.znkeyboard.typing.AdaptiveTypingEngine
import dev.zain.znkeyboard.typing.TypingLearner
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import dev.zain.znkeyboard.pinyin.NineKeyEngine
import dev.zain.znkeyboard.pinyin.PinyinDictionary
import dev.zain.znkeyboard.pinyin.EnglishWords
import dev.zain.znkeyboard.pinyin.PinyinEngine
import dev.zain.znkeyboard.pinyin.SentenceDecoder
import dev.zain.znkeyboard.pinyin.PinyinLanguageModel
import dev.zain.znkeyboard.pinyin.PinyinLearner
import dev.zain.znkeyboard.pinyin.PinyinTapBuffer
import dev.zain.znkeyboard.pinyin.PinyinUserData
import dev.zain.znkeyboard.pinyin.StrokeIndex
import java.io.FileInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.channels.FileChannel
import java.util.Locale

class ZnKeyboardInputMethodService : InputMethodService(),
    ZnKeyboardView.Callback,
    ClipboardPanelView.Callback,
    ClipboardSearchView.Callback,
    AgentReviewView.Callback,
    PinyinCandidateBar.Callback,
    ReadingCardView.Callback,
    SavedTextPanel.Callback,
    PhrasesPanelView.Callback,
    HelpPanelView.Callback {
    private var keyboardView: ZnKeyboardView? = null
    private var pinyinBar: PinyinCandidateBar? = null
    private var pinyinModeEnabled = false
    /** 中/英 tapped in a field that types English by default (email, web address, password); null otherwise. */
    private var fieldPinyinOverride: Boolean? = null
    // Loaded off the main thread; null until ready, and pinyin input passes through until then.
    @Volatile private var pinyinDictionary: PinyinDictionary? = null
    private var pinyinDictionaryLoading = false
    /**
     * What is being composed: letters on the 26-key keyboard, locked syllables and digits on the
     * 9-key pinyin grid ("ni'4426"), stroke letters on the stroke grid ("szh").
     */
    private var pinyinComposing = ""
    // Where letters go while editing the pinyin of a long sentence; -1 when not editing it.
    private var pinyinEditCaret = -1
    private var pinyinHint: String? = null
    private val pinyinHintExpiry = Runnable {
        pinyinHint = null
        renderPinyinBar()
    }
    /** Learning is also written a few seconds after typing stops: the system may end the process
     * without onFinishInputView or onDestroy, and what was learned since would be lost. */
    private val pinyinLearningSave = Runnable { savePinyinLearning() }
    /** How each composing letter's tap fitted the keys, so the decoder can weigh near misses. */
    private val pinyinTaps = PinyinTapBuffer()
    private var chineseKeyboard = KeyboardSettings.ChineseKeyboard.Qwerty
    /** The spellings shown beside the 9-key grid, in the order NineKeySpelling indexes them. */
    private var nineKeySpellingOptions: List<String> = emptyList()
    @Volatile private var strokeIndex: StrokeIndex? = null
    private var strokeIndexLoading = false
    private var pinyinCandidates: List<PinyinEngine.Candidate> = emptyList()
    private val baseDecodeQueue = LatestWinsDecodeQueue()
    private var pinyinSession = 0L
    private var pinyinLifecycle = 0L
    private var pinyinGeneration = 0L
    private var pinyinCandidateGeneration = -1L
    private var pinyinDeliveredGeneration = -1L
    private fun advancePinyinGeneration(): Long {
        sentenceScorer?.revoke()
        return ++pinyinGeneration
    }

    private fun advancePinyinLifecycle() {
        sentenceScorer?.revoke()
        pinyinLifecycle++
    }
    private var englishWords: EnglishWords? = null

    /** The field's text before the caret, until the keyboard edits it itself. */
    private var fieldTextBeforeCaret: CharSequence? = null

    private var pinyinPanel: PinyinCandidatePanel? = null
    private var pinyinExpanded = false
    private var candidateStripBottom = 0

    /** The last commit was an English word, so another one right after it needs a space. */
    private var englishWordJustCommitted = false

    /** English words in a row; from two on it is an English phrase, which takes English marks. */
    private var englishWordsInARow = 0

    /** This composition follows Latin text, so an English word picked from it starts with a space. */
    private var composingAfterLatin = false

    /** Swapping a word of the sentence: which one is being chosen ([part] -1), and its options. */
    private class PinyinFix(val part: Int, val options: List<PinyinDictionary.Word> = emptyList())

    private var pinyinFix: PinyinFix? = null

    /** The sentence a fix produced: picking it counts as picked by hand, so the fix is learned. */
    private var pinyinFixedSentence: PinyinEngine.Candidate? = null

    /** The word in the field before this composition, for when the keyboard has none of its own. */
    private var pinyinFieldContext: SentenceDecoder.Context? = null
    // Shown in the candidate bar after a commit, while nothing is composing.
    private var pinyinPredictions: List<PinyinLearner.Prediction> = emptyList()
    private var pinyinPredictionsEnabled = true
    private val pinyinLearner = PinyinLearner(PinyinUserData())
    private lateinit var pinyinLearningStore: PinyinLearningStore
    // Generation of the learned data in memory; -1 until the first load.
    private var pinyinLearningGeneration = -1
    private var pinyinSavedClock = 0L
    // Whether the rewrite in flight should also translate (翻译) or only polish (润色).
    private var rewriteTranslates = true
    private var inputRoot: LinearLayout? = null
    private var keyboardContainer: FrameLayout? = null
    private var clipboardPanelView: ClipboardPanelView? = null
    /** AI 整句排序 (experimental): set once the model has loaded while the setting is on. */
    private var sentenceScorer: AsyncSentenceScorer? = null
    private var sentenceScorerLoading = false
    private var sentenceScorerClosing = false

    /** The leaf menu's keyboard choice, over the keys below the candidate strip while open. */
    private var keyboardPicker: KeyboardPickerView? = null
    private var languagePanel: LanguagePanelView? = null
    /** The tall key left of the 9-key letters: spellings while composing, marks otherwise. */
    private var sideColumn: NineKeySideColumn? = null
    private var sideColumnBounds: android.graphics.Rect? = null
    private var phrasesPanelView: PhrasesPanelView? = null
    private var helpPanelView: HelpPanelView? = null
    private var clipboardSearchView: ClipboardSearchView? = null
    private var agentReviewView: AgentReviewView? = null
    private var currentEditorInfo: EditorInfo? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var voiceRecorder: VoiceRecorder? = null
    private var voiceProcessing = false
    private var voiceGeneration = 0
    private var voiceHintRunnable: Runnable? = null
    private lateinit var typingEngine: AdaptiveTypingEngine
    private var appliedThemeSignature: String? = null
    private var autoCapitalizeEnabled = true
    private var doubleSpacePeriodEnabled = true
    private var lastSpaceCommitAt = 0L
    // Edits we issued whose onUpdateSelection callbacks have not arrived yet. Any other selection
    // update means the caret moved underneath us and typing context must be resynced.
    private var pendingOwnSelectionUpdates = 0
    private var lastOwnEditAt = 0L
    private var activeSurface = KeyboardSurface.Keyboard
    private var activeRequestTarget: AgentEditTarget? = null
    private var activeReview: AgentReview? = null
    private var agentError: String? = null
    private var agentLoading = false
    /** Set in onDestroy; work finishing on other threads then cleans up after itself. */
    private var destroyed = false
    /** After a capital typed in pinyin: letters go in as English until a space or a mark. */
    private var englishRun = false
    private var subtypeSynced = false
    private var requestGeneration = 0
    private var backspaceGestureDeleteState: BackspaceGestureDeleteState? = null
    private var spaceCursorDragState: SpaceCursorDragState? = null
    private var lastCapturedClipboardSnapshot: ClipboardSnapshot? = null
    private val clipboardChangeListener = ClipboardManager.OnPrimaryClipChangedListener {
        capturePrimaryClipboardText(inferSourceApp = true)
        renderReadingOffer()
    }
    // Text just copied that the bar offers to translate, and whether this field may offer it.
    private var readingOffer: String? = null
    private var readingOfferAllowed = false
    private val readingOfferExpiry = Runnable { dismissReadingOffer() }
    private var readingCard: ReadingCardView? = null
    private var readingSource: String? = null
    private var readingNeedsSettings = false
    private var readingGeneration = 0
    // What the clipboard's clear button removed, for its moment of undo.
    private var clearedClipboardEntries: List<ClipboardHistoryStore.Entry>? = null
    private val clipboardUndoExpiry = Runnable { endClipboardUndo() }
    private var clipboardListenerRegistered = false
    private val clipboardManager: ClipboardManager by lazy(LazyThreadSafetyMode.NONE) {
        getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    }

    override fun onCreate() {
        super.onCreate()
        typingEngine = AdaptiveTypingEngine(this).also { engine ->
            engine.load(KeyboardSettings.readTypingModelGeneration(this))
        }
        pinyinLearningStore = PinyinLearningStore(this)
        ClipboardHistoryStore.deleteLegacyRewriteHistory(this)
        ClipboardHistoryStore.warm(this)
        KeyboardSettings.deleteLegacySnippetData(this)
        KeyboardSettings.deleteLegacyMacroData(this)
        KeyboardSettings.migrateAgentProviders(this)
        KeyboardSettings.migrateSecondRowClipboard(this)
        KeyboardSettings.migrateSecondRowTools(this)
        ClipboardLinkPreviewRepository.loadPersistedPreviews(this)
        registerClipboardListener()
        capturePrimaryClipboardText()
        // Only schedules the settings app's daily check and usage ping; the keyboard itself never goes online for them.
        dev.zain.znkeyboard.UpdateCheckJob.sync(this)
    }

    override fun onCreateInputView(): View {
        appliedThemeSignature = ImeColors.apply(this, KeyboardSettings.readKeyboardTheme(this))
        // Cached panels hold colors from the previous theme; rebuild them lazily.
        clipboardPanelView = null
        agentReviewView = null
        activeSurface = KeyboardSurface.Keyboard
        val keyboard = ZnKeyboardView(this).also { view ->
            keyboardView = view
            view.callback = this
            view.typingEngine = typingEngine
            view.setPhonePadMode(shouldUsePhonePadMode(currentEditorInfo))
            view.setFieldKind(fieldKindFor(currentEditorInfo))
            view.setPinyinMode(pinyinWanted())
        }
        val clipboardSearch = ClipboardSearchView(this).also { view ->
            clipboardSearchView = view
            view.callback = this
        }
        val candidateBar = PinyinCandidateBar(this).also { bar ->
            pinyinBar = bar
            bar.callback = this
            renderPinyinBar()
        }
        val candidatePanel = PinyinCandidatePanel(this).also { panel ->
            pinyinPanel = panel
            panel.callback = object : PinyinCandidatePanel.Callback {
                override fun onPinyinCandidateSelected(index: Int) = this@ZnKeyboardInputMethodService.onPinyinCandidateSelected(index)
                override fun onPinyinCandidateLongPressed(index: Int) = this@ZnKeyboardInputMethodService.onPinyinCandidateLongPressed(index)
            }
        }
        val keyboardSlot = FrameLayout(this).also { container ->
            keyboardContainer = container
            container.addView(
                keyboard,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        // Candidates cover the toolbar row instead of adding a row, so typing never resizes the keyboard.
        val keyboardStack = FrameLayout(this).apply {
            addView(
                keyboardSlot,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                NineKeySideColumn(this@ZnKeyboardInputMethodService).also { column ->
                    sideColumn = column
                    column.visibility = View.GONE
                    column.onPick = ::onSideColumnPicked
                },
                FrameLayout.LayoutParams(0, 0),
            )
            addView(candidateBar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 0))
            addView(candidatePanel, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 0))
            addView(
                KeyboardPickerView(this@ZnKeyboardInputMethodService).also { picker ->
                    keyboardPicker = picker
                    picker.visibility = View.GONE
                    picker.onPick = { index -> onChineseKeyboardSelected(index) }
                },
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 0),
            )
            addView(
                LanguagePanelView(this@ZnKeyboardInputMethodService).also { panel ->
                    languagePanel = panel
                    panel.visibility = View.GONE
                },
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 0),
            )
        }
        keyboard.onCandidateStripChanged = { top, bottom ->
            val params = candidateBar.layoutParams as FrameLayout.LayoutParams
            if (params.topMargin != top || params.height != bottom - top) {
                params.topMargin = top
                params.height = bottom - top
                // Reported from the keyboard's own layout pass; apply on the next frame.
                candidateBar.post { candidateBar.layoutParams = params }
            }
            candidateStripBottom = bottom
        }
        keyboard.onSideColumnChanged = { bounds ->
            sideColumnBounds = bounds
            // Reported from the keyboard's own layout pass; apply on the next frame.
            keyboard.post(::refreshSideColumn)
        }
        return LinearLayout(this).apply {
            inputRoot = this
            orientation = LinearLayout.VERTICAL
            addView(
                clipboardSearch,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                ReadingCardView(this@ZnKeyboardInputMethodService).also { card ->
                    readingCard = card
                    card.callback = this@ZnKeyboardInputMethodService
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                keyboardStack,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            applyKeyboardSettings()
            keyboard.setEnterLabel(resolveEnterLabel(currentEditorInfo))
            renderSecondRow()
        }
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        pinyinSession++
        advancePinyinLifecycle()
        // A new field: whatever was composing belonged to the old one.
        clearPinyinComposition()
        englishRun = false
        currentEditorInfo = attribute
        keyboardView?.setPhonePadMode(shouldUsePhonePadMode(attribute))
        resetAgentState(returnToKeyboard = true)
        applyKeyboardSettings()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        advancePinyinLifecycle()
        advancePinyinGeneration()
        currentEditorInfo = info
        info?.let { refreshTranslateState(it.initialSelStart, it.initialSelEnd) }
        // Local only, at most one write a day; the daily job sends the anonymous ping.
        dev.zain.znkeyboard.UsageStats.markUsed(this)
        val themeSignature = ImeColors.apply(this, KeyboardSettings.readKeyboardTheme(this))
        if (appliedThemeSignature != null && themeSignature != appliedThemeSignature) {
            setInputView(onCreateInputView())
        }
        // The system's own buttons under the keys: dark on a light keyboard, or they can't be seen.
        window?.window?.insetsController?.setSystemBarsAppearance(
            if (ImeColors.IS_DARK) 0 else WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
        )
        typingEngine.resetIfGenerationChanged(KeyboardSettings.readTypingModelGeneration(this))
        typingEngine.personalizationAllowed = isPersonalizationAllowed(info)
        pendingOwnSelectionUpdates = 0
        noteTextBeforeCaret(currentInputConnection?.getTextBeforeCursor(TYPING_CONTEXT_CHARS, 0))
        pinyinLearner.learningEnabled = KeyboardSettings.readPinyinLearningEnabled(this) && isPersonalizationAllowed(info)
        reloadPinyinLearningIfReset()
        keyboardView?.setPhonePadMode(shouldUsePhonePadMode(info))
        keyboardView?.setFieldKind(fieldKindFor(info))
        fieldPinyinOverride = null
        resetAgentState(returnToKeyboard = true)
        applyKeyboardSettings()
        keyboardView?.setEnterLabel(resolveEnterLabel(info))
        if (!subtypeSynced) {
            // Versions before 1.7.2 had only an English subtype; line the system up with the saved mode once.
            subtypeSynced = true
            syncSystemSubtype()
        }
        renderSecondRow()
        capturePrimaryClipboardText()
        readingOfferAllowed = isRewriteAvailable() && !shouldUsePhonePadMode(info) &&
            KeyboardSettings.readAgentProviderSettings(this).isConfigured
        if (pinyinComposing.isNotEmpty() && chineseKeyboard == KeyboardSettings.ChineseKeyboard.Qwerty) {
            pinyinDictionary?.let { scheduleFullKeyCandidates(pinyinComposing, it) }
        }
        if (activeSurface == KeyboardSurface.Keyboard) renderPinyinBar()
        updateAutoShift()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        advancePinyinLifecycle()
        closeReadingCard()
        cancelVoiceInput()
        commitPinyinRaw()
        dismissPinyinPredictions()
        typingEngine.save()
        savePinyinLearning()
        saveSentenceScorerStats()
        keyboardView?.clearLatchedModifiers()
        keyboardView?.resetToLetters()
        resetAgentState(returnToKeyboard = true)
        super.onFinishInputView(finishingInput)
    }

    override fun onFinishInput() {
        advancePinyinLifecycle()
        advancePinyinGeneration()
        pinyinCandidateGeneration = -1L
        super.onFinishInput()
    }

    override fun onDestroy() {
        destroyed = true
        advancePinyinLifecycle()
        advancePinyinGeneration()
        baseDecodeQueue.close()
        saveSentenceScorerStats()
        sentenceScorer?.close()
        sentenceScorer = null
        cancelVoiceInput()
        requestGeneration++
        mainHandler.removeCallbacks(readingOfferExpiry)
        mainHandler.removeCallbacks(clipboardUndoExpiry)
        mainHandler.removeCallbacks(pinyinHintExpiry)
        unregisterClipboardListener()
        typingEngine.shutdown()
        savePinyinLearning()
        pinyinLearningStore.shutdown()
        super.onDestroy()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        refreshTranslateState(newSelStart, newSelEnd)
        if (SystemClock.uptimeMillis() - lastOwnEditAt > OWN_EDIT_SETTLE_MS) pendingOwnSelectionUpdates = 0
        if (pendingOwnSelectionUpdates > 0) {
            // Our own edit; a late report from an earlier commit must not drop a newer composition.
            pendingOwnSelectionUpdates--
            return
        }
        if (pinyinComposing.isNotEmpty() && candidatesStart < 0) {
            // The editor dropped our composing span (tap elsewhere, app cleared the field).
            clearPinyinComposition()
        }
        if (!isRawKeyEventEditor(currentEditorInfo) && (oldSelStart != newSelStart || oldSelEnd != newSelEnd)) {
            // The user tapped elsewhere in the text, or the app edited it: accept and resync.
            dismissPinyinPredictions()
            englishRun = false
            noteTextBeforeCaret(
                if (newSelStart == newSelEnd) currentInputConnection?.getTextBeforeCursor(TYPING_CONTEXT_CHARS, 0) else null,
            )
            updateAutoShift()
        }
    }

    override fun onKeyboardAction(action: KeyboardAction, modifiers: ModifierState) {
        if (pinyinBar?.isChoosing == true) renderPinyinBar()
        if (readingOffer != null) dismissReadingOffer()
        if (activeSurface == KeyboardSurface.ClipboardSearch && handleClipboardSearchKeyboardAction(action, modifiers)) {
            return
        }
        // The field is selected while a rewrite runs; a key (pinyin too) must not replace all of it.
        if (agentLoading) cancelActiveAgentForEditorChange()
        // Predictions follow the last commit; any key but a letter starting the next word ends that.
        if (pinyinComposing.isEmpty() && !isLetterAction(action)) dismissPinyinPredictions()
        if (activeSurface == KeyboardSurface.Keyboard && handlePinyinAction(action, modifiers)) {
            return
        }
        when (action) {
            KeyboardAction.Backspace -> handleBackspace(modifiers)
            KeyboardAction.Enter -> handleEnter(modifiers)
            is KeyboardAction.KeyCode -> {
                cancelActiveAgentForEditorChange()
                if (modifiers.shift) {
                    sendShiftedKeys(action.keyCode, 1, modifiers)
                } else {
                    sendKey(action.keyCode, modifiers)
                }
            }
            is KeyboardAction.Text -> handleText(action.value, modifiers)
            // 9-key keys outside pinyin (a password field, say): nothing to compose.
            else -> Unit
        }
    }

    override fun onBackspaceGestureDeleteStarted(): Boolean {
        return startBackspaceGestureDelete()
    }

    override fun onBackspaceGestureDeleteChanged(wordCount: Int) {
        updateBackspaceGestureDeleteSelection(wordCount)
    }

    override fun onBackspaceGestureDeleteFinished() {
        finishBackspaceGestureDelete()
    }

    override fun onBackspaceGestureDeleteCancelled() {
        cancelBackspaceGestureDelete()
    }

    override fun onSpaceCursorDragStarted(extendSelection: Boolean): Boolean {
        return startSpaceCursorDrag(extendSelection)
    }

    override fun onSpaceCursorDragChanged(characterDelta: Int) {
        updateSpaceCursorDrag(characterDelta)
    }

    override fun onSpaceCursorDragFinished() {
        finishSpaceCursorDrag()
    }

    override fun onSpaceCursorDragCancelled() {
        finishSpaceCursorDrag()
    }

    override fun onClipboardPanelRequested() {
        showClipboardPanel()
    }

    override fun onClipboardPanelClosed() {
        showKeyboardPanel()
    }

    override fun onPhrasesPanelRequested() = showPhrasesPanel()

    override fun onHelpPanelRequested() = showHelpPanel()

    override fun onSavedTextPanelClosed() = showKeyboardPanel()

    override fun onSavedTextTabSelected(tab: SavedTextTab) {
        when (tab) {
            SavedTextTab.Clipboard -> showClipboardPanel()
            SavedTextTab.Phrases -> showPhrasesPanel()
            SavedTextTab.Help -> showHelpPanel()
        }
    }

    override fun onPhraseSelected(text: String) {
        showKeyboardPanel()
        currentInputConnection?.let { inputConnection ->
            noteOwnEdit()
            inputConnection.commitText(text, 1)
        }
    }

    override fun onPhraseDeleted(text: String) {
        dev.zain.znkeyboard.PhrasesStore.remove(this, text)
        phrasesPanelView?.submitPhrases(dev.zain.znkeyboard.PhrasesStore.read(this))
    }

    override fun onClipboardHistoryItemKept(text: String) {
        val added = dev.zain.znkeyboard.PhrasesStore.add(this, text)
        Toast.makeText(this, if (added) R.string.ime_phrase_saved else R.string.ime_phrase_exists, Toast.LENGTH_SHORT).show()
    }

    /** Help's button: translates what is on the clipboard now, or says how to copy something first. */
    override fun onTranslateClipboardRequested() {
        showKeyboardPanel()
        val text = readPrimaryPlainClipboardText(inferSourceApp = false)?.text?.trim()
        when {
            text.isNullOrEmpty() -> showPinyinHint(getString(R.string.ime_read_clipboard_empty))
            !isWorthReading(text, KeyboardSettings.readReadingTarget(this)) -> showPinyinHint(getString(R.string.ime_read_clipboard_not_needed))
            else -> {
                dismissReadingOffer()
                readingSource = text
                startReading()
            }
        }
    }

    /**
     * How tall the keys stand, so a panel in their place keeps the keyboard's height: the keys as
     * laid out last (they keep their size while a panel is shown), else what they would measure.
     */
    private fun keysHeightPx(): Int {
        val keyboard = keyboardView ?: return 0
        if (keyboard.height > 0) return keyboard.height
        val width = keyboardContainer?.width?.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        keyboard.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        return keyboard.measuredHeight
    }

    private fun showPhrasesPanel() {
        hideClipboardSearchView()
        val panel = phrasesPanelView ?: PhrasesPanelView(this).also { view ->
            phrasesPanelView = view
            view.panelCallback = this
            view.callback = this
        }
        panel.setHeightScale(KeyboardSettings.readHeightScale(this))
        panel.fixedHeightPx = keysHeightPx()
        panel.submitPhrases(dev.zain.znkeyboard.PhrasesStore.read(this))
        activeSurface = KeyboardSurface.Phrases
        swapKeyboardSurface(panel)
        renderSecondRow()
    }

    private fun showHelpPanel() {
        hideClipboardSearchView()
        val panel = helpPanelView ?: HelpPanelView(this).also { view ->
            helpPanelView = view
            view.panelCallback = this
            view.callback = this
        }
        panel.setHeightScale(KeyboardSettings.readHeightScale(this))
        panel.fixedHeightPx = keysHeightPx()
        activeSurface = KeyboardSurface.Help
        swapKeyboardSurface(panel)
        renderSecondRow()
    }

    override fun onClipboardSearchRequested() {
        showClipboardSearchPanel()
    }

    override fun onClipboardSearchClosed() {
        showClipboardPanel()
    }

    override fun onClipboardSearchItemSelected(text: String) {
        pasteClipboardHistoryText(text)
    }

    override fun onClipboardSearchItemDeleted(text: String) {
        deleteClipboardHistoryText(text)
    }

    override fun onAgentRewriteRequested() = startRewrite(translates = true)

    /** 润色: the same text put right in its own language. */
    override fun onAgentPolishRequested() = startRewrite(translates = false)

    private fun startRewrite(translates: Boolean) {
        if (openAiSettingsIfUnset()) return
        rewriteTranslates = translates
        // Rewrite reads the field, so turn pending pinyin into characters first.
        commitPinyinWholeTop()
        startRewriteFromCurrentEditor()
    }


    private fun openAiSettingsIfUnset(): Boolean {
        if (KeyboardSettings.readAgentProviderSettings(this).isConfigured) return false
        openSettings(ai = true)
        return true
    }

    private fun openSettings(ai: Boolean) {
        startActivity(
            Intent(this, SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_OPEN_AI, ai)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
    }

    override fun onKeyboardSettingsRequested() = openSettings(ai = false)

    override fun onToolsSettingsRequested() = openSettings(ai = false)

    override fun onToolsMenuRequested() {
        pinyinBar?.renderToolsMenu()
    }

    override fun onToolsMenuClosed() = renderPinyinBar()

    override fun onShareRequested() {
        currentInputConnection?.let { inputConnection ->
            noteOwnEdit()
            inputConnection.commitText(t(KeyboardDefaults.SHARE_TEXT, KeyboardDefaults.SHARE_TEXT_EN), 1)
        }
        renderPinyinBar()
    }

    override fun onChineseKeyboardMenuRequested() {
        val picker = keyboardPicker ?: return
        if (!placeOverKeys(picker)) return
        pinyinBar?.renderPanelHeader(t("选择键盘", "Choose keyboard"))
        picker.show(
            listOf(t("全键", "26-key"), t("九键", "9-key"), t("笔画", "Stroke")),
            KeyboardSettings.ChineseKeyboard.entries.indexOf(chineseKeyboard),
            t("英文始终用全键盘", "English always uses the full keyboard"),
        )
    }

    override fun onChineseKeyboardSelected(index: Int) {
        val keyboard = KeyboardSettings.ChineseKeyboard.entries.getOrNull(index) ?: return
        setChineseKeyboard(keyboard, save = true)
        // These are Chinese keyboards, so picking one from English goes to Chinese.
        if (!pinyinWanted()) onPinyinModeToggled()
        renderPinyinBar()
    }

    override fun onVoiceInputStarted(): Boolean {
        if (!KeyboardSettings.isVoiceInputAvailable(this) || voiceProcessing) return false
        voiceInputProblem()?.let { problem ->
            showVoiceHint(problem)
            return false
        }
        val recorder = VoiceRecorder(
            maxDurationMs = AgentDefaults.MAX_VOICE_CLIP_MS,
            onLevel = { level, elapsedMs ->
                if (voiceRecorder != null) {
                    keyboardView?.setVoiceIndicator(ZnKeyboardView.VoiceIndicator.Recording(level, elapsedMs))
                }
            },
            onLimitReached = { finishVoiceInput(cancelled = false) },
        )
        if (!recorder.start()) {
            showVoiceHint(if (pinyinModeEnabled) "麦克风正被占用。" else "The microphone is busy.")
            return false
        }
        // The spoken text lands at the cursor, so settle any pending pinyin first.
        commitPinyinWholeTop()
        voiceRecorder = recorder
        keyboardView?.setVoiceIndicator(ZnKeyboardView.VoiceIndicator.Recording(0f, 0L))
        syncVoiceBack()
        return true
    }

    override fun onVoiceInputFinished(cancelled: Boolean) {
        finishVoiceInput(cancelled)
    }

    override fun onVoiceInputCancelled() {
        cancelVoiceInput()
    }

    override fun onVoiceTipShown() {
        KeyboardSettings.saveVoiceTipShown(this)
    }

    /** Back while recording or transcribing drops the voice input and keeps the keyboard up. */
    private val voiceBackCallback = android.window.OnBackInvokedCallback { cancelVoiceInput() }
    private var voiceBackRegistered = false

    private fun syncVoiceBack() {
        val busy = voiceRecorder != null || voiceProcessing
        if (busy == voiceBackRegistered) return
        val dispatcher = window?.window?.onBackInvokedDispatcher ?: return
        runCatching {
            if (busy) {
                dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, voiceBackCallback)
            } else {
                dispatcher.unregisterOnBackInvokedCallback(voiceBackCallback)
            }
            voiceBackRegistered = busy
        }
    }

    override fun onAgentReviewApply() {
        applyAgentReview()
    }

    override fun onAgentErrorCopy() {
        copyAgentError()
    }

    override fun onAgentReviewCancel() {
        cancelAgentReview()
    }

    override fun onClipboardHistoryItemSelected(text: String) {
        pasteClipboardHistoryText(text)
    }

    override fun onClipboardHistoryItemDeleted(text: String) {
        deleteClipboardHistoryText(text)
    }

    /** One tap clears the history and what is on the clipboard; the history can come back for a moment. */
    override fun onClipboardClearRequested() {
        val entries = ClipboardHistoryStore.read(this)
        ClipboardHistoryStore.clear(this)
        runCatching { clipboardManager.clearPrimaryClip() }
        clearedClipboardEntries = entries
        readingOffer = null
        refreshClipboardHistoryViews()
        clipboardPanelView?.showClearUndo(t("已清空 ${entries.size} 条", "Cleared ${entries.size}"))
        mainHandler.removeCallbacks(clipboardUndoExpiry)
        mainHandler.postDelayed(clipboardUndoExpiry, CLIPBOARD_UNDO_DURATION_MS)
    }

    override fun onClipboardClearUndone() {
        clearedClipboardEntries?.let { ClipboardHistoryStore.replace(this, it) }
        endClipboardUndo()
        refreshClipboardHistoryViews()
    }

    private fun endClipboardUndo() {
        mainHandler.removeCallbacks(clipboardUndoExpiry)
        clearedClipboardEntries = null
        clipboardPanelView?.hideClearUndo()
    }

    private fun applyKeyboardSettings() {
        pinyinModeEnabled = KeyboardSettings.readPinyinModeEnabled(this) ?: firstPinyinMode()
        keyboardView?.setPinyinMode(pinyinWanted())
        if (activeSurface != KeyboardSurface.ClipboardSearch) keyboardView?.setEnterLabel(resolveEnterLabel(currentEditorInfo))
        refreshRewriteLabel()
        setChineseKeyboard(KeyboardSettings.readChineseKeyboard(this), save = false)
        if (pinyinWanted()) ensurePinyinDictionary()
        syncSentenceScorer()
        pinyinPredictionsEnabled = KeyboardSettings.readPinyinPredictionsEnabled(this)
        val heightScale = KeyboardSettings.readHeightScale(this)
        typingEngine.adaptiveEnabled = KeyboardSettings.readAdaptiveTouchEnabled(this)
        autoCapitalizeEnabled = KeyboardSettings.readAutoCapitalizeEnabled(this)
        doubleSpacePeriodEnabled = KeyboardSettings.readDoubleSpacePeriodEnabled(this)
        val bottomPaddingDp = KeyboardSettings.readBottomPaddingDp(this)
        keyboardView?.let { view ->
            view.setHeightScale(heightScale)
            view.setBottomPaddingDp(bottomPaddingDp)
            view.setFunctionKeyBackgroundsEnabled(KeyboardSettings.readFunctionKeyBackgroundsEnabled(this))
            view.setKeyHapticsEnabled(KeyboardSettings.readKeyHapticsEnabled(this))
            view.setKeyPreviewEnabled(KeyboardSettings.readKeyPreviewEnabled(this))
            view.setLayoutTipVisible(!KeyboardSettings.readLayoutTipShown(this))
            view.setVoiceInputEnabled(KeyboardSettings.isVoiceInputAvailable(this))
            view.setVoiceTipVisible(KeyboardSettings.isVoiceInputAvailable(this) && !KeyboardSettings.readVoiceTipShown(this))
            view.setUpperRowKeyIds(KeyboardSettings.readUpperRowKeyIds(this))
            view.setSecondRowButtonIds(KeyboardSettings.readSecondRowButtonIds(this))
            view.setKeyboardRowOrder(KeyboardSettings.readKeyboardRowOrder(this))
        }
        clipboardPanelView?.let { view ->
            view.setHeightScale(heightScale)
            view.submitClipboardHistory(ClipboardHistoryStore.read(this))
        }
        clipboardSearchView?.let { view ->
            view.setClipboardEntries(ClipboardHistoryStore.read(this))
        }
        agentReviewView?.setHeightScale(heightScale)
        renderSecondRow()
    }

    private fun showClipboardPanel() {
        hideClipboardSearchView()
        capturePrimaryClipboardText()
        val panel = clipboardPanelView ?: ClipboardPanelView(this).also { view ->
            clipboardPanelView = view
            view.callback = this
            view.onTabSelected = ::onSavedTextTabSelected
        }
        panel.setHeightScale(KeyboardSettings.readHeightScale(this))
        panel.fixedHeightPx = keysHeightPx()
        panel.submitClipboardHistory(ClipboardHistoryStore.read(this))
        activeSurface = KeyboardSurface.Clipboard
        swapKeyboardSurface(panel)
        renderSecondRow()
    }

    private fun showClipboardSearchPanel() {
        val keyboard = keyboardView ?: return
        val search = clipboardSearchView ?: return
        capturePrimaryClipboardText()
        search.setClipboardEntries(ClipboardHistoryStore.read(this))
        search.clearSearch()
        search.visibility = View.VISIBLE
        keyboard.setEnterLabel("Search")
        activeSurface = KeyboardSurface.ClipboardSearch
        swapKeyboardSurface(keyboard)
        renderSecondRow()
    }

    private fun showKeyboardPanel() {
        hideClipboardSearchView()
        activeSurface = KeyboardSurface.Keyboard
        val keyboard = keyboardView ?: run {
            renderSecondRow()
            return
        }
        keyboard.setEnterLabel(resolveEnterLabel(currentEditorInfo))
        swapKeyboardSurface(keyboard)
        renderSecondRow()
        noteTextBeforeCaret(currentInputConnection?.getTextBeforeCursor(TYPING_CONTEXT_CHARS, 0))
        updateAutoShift()
    }

    private fun showAgentReviewPanel(review: AgentReview) {
        hideClipboardSearchView()
        val reviewView = agentReviewView ?: AgentReviewView(this).also { view ->
            agentReviewView = view
            view.callback = this
        }
        reviewView.setHeightScale(KeyboardSettings.readHeightScale(this))
        val language = KeyboardSettings.readAgentTranslateTarget(this)
        reviewView.renderReview(
            review.replacementText,
            chinese = pinyinModeEnabled,
            title = if (rewriteTranslates) {
                val style = KeyboardSettings.readTranslateStyle(this)
                t("✓ 翻译 → ${language.chineseName}", "✓ Translated → ${language.name}") +
                    if (style == TranslateStyle.Auto) "" else " · ${t(style.chineseName, style.englishName)}"
            } else {
                t("✓ 润色", "✓ Polished")
            },
        )
        activeSurface = KeyboardSurface.Review
        swapKeyboardSurface(reviewView)
        renderSecondRow()
    }

    private fun showAgentErrorPanel(message: String) {
        hideClipboardSearchView()
        val reviewView = agentReviewView ?: AgentReviewView(this).also { view ->
            agentReviewView = view
            view.callback = this
        }
        reviewView.setHeightScale(KeyboardSettings.readHeightScale(this))
        reviewView.renderError(
            if (pinyinModeEnabled) AgentDefaults.CHINESE_ERROR_MESSAGES[message] ?: message else message,
            chinese = pinyinModeEnabled,
        )
        activeSurface = KeyboardSurface.Review
        swapKeyboardSurface(reviewView)
        renderSecondRow()
    }

    private fun swapKeyboardSurface(surface: View) {
        val container = keyboardContainer ?: return
        if (surface !== keyboardView) commitPinyinRaw()
        keyboardPicker?.hide()
        languagePanel?.hide()
        refreshSideColumn()
        if (surface === keyboardView) {
            renderPinyinBar()
        } else {
            pinyinBar?.visibility = View.GONE
            closePinyinPanel()
        }
        (surface.parent as? ViewGroup)?.removeView(surface)
        container.removeAllViews()
        container.addView(
            surface,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
    }

    private fun attachAboveKeyboard(surface: View) {
        val root = inputRoot ?: return
        val container = keyboardContainer ?: return
        (surface.parent as? ViewGroup)?.removeView(surface)
        val keyboardIndex = root.indexOfChild(container).takeIf { it >= 0 } ?: root.childCount
        root.addView(
            surface,
            keyboardIndex,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
    }

    private fun hideClipboardSearchView() {
        clipboardSearchView?.let { view ->
            if (view.visibility != View.GONE) {
                view.visibility = View.GONE
            }
            view.clearSearch()
        }
    }

    private fun handleClipboardSearchKeyboardAction(action: KeyboardAction, modifiers: ModifierState): Boolean {
        if (modifiers.hasHardwareMeta) {
            return true
        }
        val searchView = clipboardSearchView ?: return true
        when (action) {
            KeyboardAction.Backspace -> searchView.deleteQueryCharacter()
            KeyboardAction.Enter -> Unit
            is KeyboardAction.KeyCode -> {
                if (action.keyCode == KeyEvent.KEYCODE_DEL) {
                    searchView.deleteQueryCharacter()
                }
            }
            is KeyboardAction.Text -> searchView.appendQueryText(action.value)
            else -> Unit
        }
        return true
    }

    private fun handleText(value: String, modifiers: ModifierState) {
        val inputConnection = currentInputConnection ?: return
        cancelActiveAgentForEditorChange()
        if (modifiers.hasHardwareMeta && value.length == 1) {
            val keyCode = keyCodeFor(value[0])
            if (keyCode != null) {
                sendKey(keyCode, modifiers)
                return
            }
        }
        noteOwnEdit()
        if (wrapSelectedText(inputConnection, value)) {
            updateAutoShift()
            return
        }
        if (value == " " && applyDoubleSpacePeriod(inputConnection)) {
            updateAutoShift()
            return
        }
        if (inputConnection.commitText(value, 1)) {
            lastSpaceCommitAt = if (value == " ") SystemClock.uptimeMillis() else 0L
            updateAutoShift()
        }
    }

    /** "word␣" + quick second space → "word.␣", like Gboard and iOS. */
    private fun applyDoubleSpacePeriod(inputConnection: InputConnection): Boolean {
        if (!doubleSpacePeriodEnabled || isRawKeyEventEditor(currentEditorInfo)) return false
        if (SystemClock.uptimeMillis() - lastSpaceCommitAt > DOUBLE_SPACE_PERIOD_WINDOW_MS) return false
        val before = inputConnection.getTextBeforeCursor(3, 0) ?: return false
        if (before.length < 2 || before[before.length - 1] != ' ' || !before[before.length - 2].isLetterOrDigit()) {
            return false
        }
        if (!inputConnection.getSelectedText(0).isNullOrEmpty()) return false
        inputConnection.beginBatchEdit()
        inputConnection.deleteSurroundingText(1, 0)
        inputConnection.commitText(". ", 1)
        inputConnection.endBatchEdit()
        lastSpaceCommitAt = 0L
        noteTextBeforeCaret(inputConnection.getTextBeforeCursor(TYPING_CONTEXT_CHARS, 0))
        return true
    }

    override fun onPinyinModeToggled() {
        if (isLatinField(currentEditorInfo)) {
            // These fields type English unless asked: switch this field only, not the saved mode.
            switchFieldLanguage(!pinyinWanted())
            return
        }
        setPinyinMode(!pinyinModeEnabled)
        syncSystemSubtype()
    }

    private fun switchFieldLanguage(pinyin: Boolean) {
        englishRun = false
        commitPinyinRaw()
        dismissPinyinPredictions()
        fieldPinyinOverride = pinyin
        keyboardView?.setPinyinMode(pinyin)
        refreshRewriteLabel()
        if (pinyin) ensurePinyinDictionary()
        updateAutoShift()
    }

    /** Whether this field types pinyin: the saved 中/英 mode, but English in email, web and password fields. */
    private fun pinyinWanted(): Boolean = fieldPinyinOverride ?: (pinyinModeEnabled && !isLatinField(currentEditorInfo))

    private fun isLatinField(info: EditorInfo?): Boolean {
        val kind = fieldKindFor(info)
        return kind == ZnKeyboardView.FieldKind.Email || kind == ZnKeyboardView.FieldKind.Url || isSensitiveEditor(info)
    }

    private fun fieldKindFor(info: EditorInfo?): ZnKeyboardView.FieldKind {
        val inputType = info?.inputType ?: return ZnKeyboardView.FieldKind.Text
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_PHONE -> ZnKeyboardView.FieldKind.Phone
            InputType.TYPE_CLASS_NUMBER -> ZnKeyboardView.FieldKind.Number
            InputType.TYPE_CLASS_TEXT -> when (variation) {
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> ZnKeyboardView.FieldKind.Email
                InputType.TYPE_TEXT_VARIATION_URI -> ZnKeyboardView.FieldKind.Url
                else -> ZnKeyboardView.FieldKind.Text
            }
            else -> ZnKeyboardView.FieldKind.Text
        }
    }

    /** Holding 中/英: the full keyboard and 九宫格 swap places. */
    override fun onChineseLayoutSwitchRequested() {
        KeyboardSettings.saveLayoutTipShown(this)
        keyboardView?.setLayoutTipVisible(false)
        if (pinyinComposing.isNotEmpty()) updatePinyinComposition("")
        setChineseKeyboard(
            if (chineseKeyboard.isNineKey) KeyboardSettings.ChineseKeyboard.Qwerty else KeyboardSettings.ChineseKeyboard.NineKeyPinyin,
            save = true,
        )
        // Both are Chinese keyboards, so holding it while typing English goes to Chinese.
        if (!pinyinWanted()) onPinyinModeToggled()
        renderPinyinBar()
    }

    override fun onLayoutTipShown() = KeyboardSettings.saveLayoutTipShown(this)

    /** The English typed with Caps Lock is finished: letters are pinyin again. */
    override fun onCapsLockReleased() {
        englishRun = false
    }

    /** The system's language switcher picked one of our subtypes: follow it. */
    override fun onCurrentInputMethodSubtypeChanged(newSubtype: InputMethodSubtype?) {
        super.onCurrentInputMethodSubtypeChanged(newSubtype)
        val pinyin = newSubtype?.isPinyin() ?: return
        if (pinyin != pinyinModeEnabled) setPinyinMode(pinyin)
    }

    /** A new user's first keyboard is the one picked in the system's list, or else the phone's language. */
    private fun firstPinyinMode(): Boolean {
        val picked = runCatching { getSystemService(InputMethodManager::class.java)?.currentInputMethodSubtype }.getOrNull()
        val pinyin = picked?.isPinyin() ?: (resources.configuration.locales[0]?.language == "zh")
        KeyboardSettings.savePinyinModeEnabled(this, pinyin)
        return pinyin
    }

    private fun InputMethodSubtype.isPinyin(): Boolean = languageTag.startsWith("zh") || locale.startsWith("zh")

    /** Makes the system's current subtype (shown in its language switcher) match the 中 / EN mode. */
    private fun syncSystemSubtype() {
        runCatching {
            val manager = getSystemService(InputMethodManager::class.java) ?: return
            val ours = manager.inputMethodList.firstOrNull { it.packageName == packageName } ?: return
            val wanted = (0 until ours.subtypeCount).map(ours::getSubtypeAt).firstOrNull { it.isPinyin() == pinyinModeEnabled } ?: return
            val current = manager.currentInputMethodSubtype
            if (current == null || current.isPinyin() != pinyinModeEnabled) switchInputMethod(ours.id, wanted)
        }
    }

    private fun setPinyinMode(enabled: Boolean) {
        englishRun = false
        commitPinyinRaw()
        dismissPinyinPredictions()
        pinyinModeEnabled = enabled
        KeyboardSettings.savePinyinModeEnabled(this, pinyinModeEnabled)
        keyboardView?.setPinyinMode(pinyinWanted())
        if (activeSurface != KeyboardSurface.ClipboardSearch) keyboardView?.setEnterLabel(resolveEnterLabel(currentEditorInfo))
        refreshRewriteLabel()
        if (pinyinWanted()) ensurePinyinDictionary()
        updateAutoShift()
    }

    /** Both modes show polish | translate | the round target-language key, labelled in the mode's language. */
    /** In the field's language, like 润色 / Polish beside it. */
    private fun refreshRewriteLabel() {
        keyboardView?.setRewriteMode(
            if (pinyinWanted()) AgentDefaults.TRANSLATE_REWRITE_LABEL else AgentDefaults.TRANSLATE_REWRITE_LABEL_EN,
            languageLabel(KeyboardSettings.readAgentTranslateTarget(this)),
        )
    }

    /** On keys, short: 英 on the Chinese keyboard, EN on the English one. */
    private fun languageLabel(language: TranslateLanguage): String =
        if (pinyinWanted()) language.shortName else language.code

    /** In lists, in full. */
    private fun languageName(language: TranslateLanguage): String =
        if (pinyinWanted()) language.chineseName else language.name

    override fun onTranslateLanguageMenuRequested() {
        val bar = pinyinBar ?: return
        if (bar.isChoosing) {
            renderPinyinBar()
            return
        }
        showLanguagePanel(
            t("翻译成", "Translate to"),
            KeyboardSettings.readAgentTranslateTarget(this),
            KeyboardSettings.readTranslateStyle(this),
            onPick = ::onTranslateLanguagePicked,
        )
    }

    /** The languages over the keys, with the styles above them when [style] is given. */
    private fun showLanguagePanel(title: String, current: TranslateLanguage, style: TranslateStyle?, onPick: (TranslateLanguage) -> Unit) {
        val panel = languagePanel ?: return
        if (!placeOverKeys(panel)) return
        pinyinBar?.renderPanelHeader(title)
        panel.onPick = { index -> AgentDefaults.TRANSLATE_LANGUAGES.getOrNull(index)?.let(onPick) }
        panel.onStyle = { index ->
            TranslateStyle.entries.getOrNull(index)?.let { KeyboardSettings.saveTranslateStyle(this, it) }
        }
        panel.show(
            languages = AgentDefaults.TRANSLATE_LANGUAGES.map(::languageName),
            selected = AgentDefaults.TRANSLATE_LANGUAGES.indexOf(current),
            styleTitle = t("风格", "Style"),
            styles = if (style == null) emptyList() else TranslateStyle.entries.map { t(it.chineseName, it.englishName) },
            selectedStyle = style?.ordinal ?: -1,
        )
    }

    /** Puts [view] over the keys, under the toolbar; false before the keyboard is laid out. */
    private fun placeOverKeys(view: View): Boolean {
        val height = (keyboardView?.height ?: 0) - candidateStripBottom
        if (height <= 0) return false
        val params = view.layoutParams as FrameLayout.LayoutParams
        if (params.topMargin != candidateStripBottom || params.height != height) {
            params.topMargin = candidateStripBottom
            params.height = height
            view.layoutParams = params
        }
        return true
    }

    private fun onTranslateLanguagePicked(language: TranslateLanguage) {
        KeyboardSettings.saveAgentTranslateTarget(this, language.code)
        refreshRewriteLabel()
        renderPinyinBar()
    }

    /**
     * Long press on a candidate forgets what was learned about it (a sentence: about its words),
     * so a wrong pick stops coming first. Dictionary words stay, at their own rank.
     */
    override fun onPinyinCandidateLongPressed(index: Int) {
        if (pinyinFix != null) return
        val dictionary = pinyinDictionary ?: return
        val english = pinyinCandidates.getOrNull(index)?.takeIf { it.id == EnglishWords.CANDIDATE_ID }
        if (pinyinComposing.isNotEmpty() && english != null) {
            val words = englishWords
            if (words == null || !words.forget(english.text)) {
                showPinyinHint(t("这个词没有学习记录，不用删除。", "Nothing learned about this one."))
                return
            }
            KeyboardSettings.saveEnglishWordUses(this, words.saved())
            showPinyinHint(t("已删除学习记录：${english.text}", "Forgot: ${english.text}"))
            updatePinyinComposition(pinyinComposing)
            return
        }
        val texts = if (pinyinComposing.isEmpty()) {
            listOfNotNull(pinyinPredictions.getOrNull(index)?.text)
        } else {
            pinyinCandidates.getOrNull(index)?.let { candidate -> candidate.parts?.map { it.text } ?: listOf(candidate.text) }.orEmpty()
        }
        val learned = if (pinyinComposing.isEmpty()) texts else texts.filter { dictionary.isLearned(it) }
        if (learned.isEmpty()) {
            showPinyinHint(t("这个词没有学习记录，不用删除。", "Nothing learned about this one."))
            return
        }
        learned.forEach(pinyinLearner::forget)
        savePinyinLearning()
        showPinyinHint(t("已删除学习记录：${learned.joinToString("、")}", "Forgot: ${learned.joinToString(", ")}"))
        if (pinyinComposing.isNotEmpty()) updatePinyinComposition(pinyinComposing) else showPinyinPredictions()
    }

    override fun onPinyinFixRequested() {
        if (pinyinEditCaret >= 0) {
            endPinyinEdit()
            return
        }
        pinyinFix = if (pinyinFix == null) PinyinFix(part = -1) else null
        renderPinyinBar()
    }

    override fun onPinyinExpandRequested() {
        pinyinExpanded = !pinyinExpanded
        renderPinyinBar()
    }

    private fun closePinyinPanel() {
        pinyinExpanded = false
        pinyinPanel?.hide()
    }

    /** Going through the sentence's words, then the options for the one picked. */
    private fun pickPinyinFix(fix: PinyinFix, index: Int) {
        val sentence = pinyinCandidates.firstOrNull() ?: return
        val parts = sentence.parts.orEmpty()
        if (fix.part < 0) {
            val dictionary = pinyinDictionary ?: return
            val options = parts.getOrNull(index)?.let { PinyinEngine.alternatives(it, dictionary) }.orEmpty()
            if (options.isEmpty()) {
                showPinyinHint(t("这个词没有其他读法相同的词。", "No other word reads the same."))
                return
            }
            pinyinFix = PinyinFix(index, options)
        } else {
            val fixed = PinyinEngine.withPart(sentence, fix.part, fix.options.getOrNull(index) ?: return)
            pinyinCandidates = listOf(fixed) + pinyinCandidates.drop(1).filter { it.text != fixed.text }
            pinyinFixedSentence = fixed
            pinyinFix = null
        }
        renderPinyinBar()
    }

    override fun onPinyinCandidateSelected(index: Int) {
        pinyinFix?.let { fix ->
            pickPinyinFix(fix, index)
            return
        }
        if (pinyinComposing.isEmpty()) pickPinyinPrediction(index) else selectPinyinCandidate(index, byHand = true)
    }

    private fun isPinyinActive(): Boolean {
        val info = currentEditorInfo
        return pinyinWanted() && pinyinDictionary != null &&
            !isRawKeyEventEditor(info) && !shouldUsePhonePadMode(info)
    }

    /**
     * Loads the dictionary, or rebuilds its index when the fuzzy rules changed, off the main
     * thread, with the learned words applied. The first load also reads the learned data.
     */
    private fun ensurePinyinDictionary() {
        if (pinyinDictionaryLoading) return
        val rules = KeyboardSettings.readPinyinFuzzyRules(this)
        val current = pinyinDictionary
        if (current != null && current.fuzzy.rules == rules) return
        pinyinDictionaryLoading = true
        val appContext = applicationContext
        val generation = KeyboardSettings.readPinyinLearningGeneration(this)
        // Learning keeps going on the main thread meanwhile, so hand the loader a copy.
        val inMemory = pinyinLearner.data.takeIf { pinyinLearningGeneration == generation }
        val snapshot = inMemory?.words()?.map { PinyinUserData.Word(it.text, it.syllables, it.uses, it.lastUsed) }
        val snapshotClock = inMemory?.clock ?: 0L
        val english = englishWords
        Thread {
            val loadedEnglish = english ?: loadEnglishWords(appContext)
            val saved = if (inMemory == null) PinyinLearningStore.read(appContext) ?: PinyinUserData() else null
            val loaded = runCatching {
                val dictionary = current?.withFuzzy(rules) ?: appContext.assets.open(PINYIN_DICTIONARY_ASSET)
                    .bufferedReader(Charsets.UTF_8)
                    .use { PinyinDictionary.load(it, rules) }
                        .also { dictionary ->
                            dictionary.languageModel = loadPinyinLanguageModel(appContext)
                            runCatching {
                                appContext.assets.open(TRADE_WORDS_ASSET).bufferedReader(Charsets.UTF_8).use { dictionary.addWords(it) }
                                appContext.assets.open(EVERYDAY_WORDS_ASSET).bufferedReader(Charsets.UTF_8)
                                    .use { dictionary.addWords(it, PinyinDictionary.WordList.Everyday) }
                            }
                        }
                for (word in saved?.words() ?: snapshot.orEmpty()) dictionary.learn(word.text, word.syllables, word.uses)
                // Pairs from data in memory are applied on the main thread below, with the newest words.
                saved?.pairs()?.forEach { (previous, next, uses) -> dictionary.learnPair(previous, next, uses) }
                // Build the 9-key index here rather than on the first key press.
                if (chineseKeyboard.isNineKey) dictionary.nineKeySpellings("2")
                dictionary
            }.getOrNull()
            mainHandler.post {
                pinyinDictionaryLoading = false
                englishWords = loadedEnglish
                if (saved != null) {
                    pinyinLearner.data = saved
                    pinyinLearningGeneration = generation
                    pinyinSavedClock = saved.clock
                }
                if (loaded != null) {
                    if (saved == null) pinyinLearner.applyTo(loaded, pinyinLearner.data.wordsChangedSince(snapshotClock))
                    pinyinLearner.dictionary = loaded
                    pinyinDictionary = loaded
                    advancePinyinGeneration()
                    pinyinCandidateGeneration = -1L
                    if (pinyinComposing.isNotEmpty() && chineseKeyboard == KeyboardSettings.ChineseKeyboard.Qwerty) {
                        scheduleFullKeyCandidates(pinyinComposing, loaded)
                        renderPinyinBar()
                    }
                }
                updateAutoShift()
            }
        }.start()
    }

    /** Loads the character model off the main thread while AI 整句排序 is on; drops it once off. */
    private fun syncSentenceScorer() {
        if (!KeyboardSettings.readNeuralRerankEnabled(this)) {
            sentenceScorer?.let { scorer ->
                sentenceScorerClosing = true
                scorer.close {
                    sentenceScorerClosing = false
                    if (!destroyed) syncSentenceScorer()
                }
            }
            sentenceScorer = null
            return
        }
        if (sentenceScorerClosing) return
        if (sentenceScorer != null || sentenceScorerLoading) return
        sentenceScorerLoading = true
        val appContext = applicationContext
        Thread {
            val started = SystemClock.elapsedRealtime()
            val loaded = NeuralSentenceScorer.load(appContext)
            Log.i(TAG, "sentence scorer ${if (loaded == null) "unavailable" else "loaded"} in ${SystemClock.elapsedRealtime() - started} ms")
            mainHandler.post {
                sentenceScorerLoading = false
                // The keyboard closed while the model loaded: nothing will close it later.
                if (!destroyed && KeyboardSettings.readNeuralRerankEnabled(appContext) && loaded != null) {
                    sentenceScorer = AsyncSentenceScorer(loaded)
                } else {
                    loaded?.close()
                }
            }
        }.start()
    }

    private fun applyAiCandidates(
        identity: PinyinEngine.AiSnapshotIdentity,
        scorer: AsyncSentenceScorer,
        found: List<PinyinEngine.Candidate>,
    ) {
        val dictionary = pinyinDictionary ?: return
        val state = PinyinEngine.AiApplyState(
            pinyinSession, pinyinLifecycle, pinyinGeneration, pinyinComposing, dictionary.version,
            pinyinDeliveredGeneration == identity.generation, pinyinCandidateGeneration == identity.generation,
            sentenceScorer === scorer, chineseKeyboard == KeyboardSettings.ChineseKeyboard.Qwerty,
            pinyinBar?.isChoosing == true || pinyinExpanded, pinyinFix != null || pinyinFixedSentence != null,
            pinyinEditCaret >= 0, isPinyinActive(), destroyed,
        )
        if (!PinyinEngine.mayApplyAi(identity, state)) return
        val merged = englishWords?.merge(identity.composing, found, dictionary) ?: found
        val changed = PinyinEngine.visibleOrderChanged(pinyinCandidates, merged)
        pinyinCandidates = merged
        if (changed) renderPinyinBar()
    }

    private fun requestAiCandidates(
        identity: PinyinEngine.AiSnapshotIdentity,
        scorer: AsyncSentenceScorer?,
        snapshot: PinyinEngine.PreparedCandidates,
    ) {
        scorer?.request(identity, snapshot) { found -> applyAiCandidates(identity, scorer, found) }
    }

    /** Captures every mutable decode input on the IME thread; only the sealed view reaches the worker. */
    private fun scheduleFullKeyCandidates(composing: String, dictionary: PinyinDictionary) {
        val generation = advancePinyinGeneration()
        val ticket = BaseDecodeTicket(pinyinSession, pinyinLifecycle, generation)
        val view = dictionary.snapshotView()
        val aiIdentity = PinyinEngine.AiSnapshotIdentity(ticket.session, ticket.lifecycle, generation, composing, view.version)
        val taps = pinyinTaps.snapshot()
        val before = pinyinLearner.context ?: pinyinFieldContext
        val scorer = sentenceScorer
        pinyinCandidates = emptyList()
        pinyinCandidateGeneration = -1L
        baseDecodeQueue.submit(Runnable {
            val prepared = runCatching { PinyinEngine.prepareCandidates(composing, view, taps, before, scorer != null) }
                .onFailure { Log.e(TAG, "background pinyin decode failed", it) }.getOrNull()
            val cached = prepared?.let { scorer?.cachedScores(it.texts) }
            val found = prepared?.candidates(cached)
            mainHandler.post {
                if (found != null && !destroyed && ticket.isCurrent(pinyinSession, pinyinLifecycle, pinyinGeneration) &&
                    pinyinDeliveredGeneration != generation &&
                    pinyinDictionary === dictionary && dictionary.version == view.version && pinyinComposing == composing && isPinyinActive() &&
                    chineseKeyboard == KeyboardSettings.ChineseKeyboard.Qwerty && pinyinFix == null && pinyinEditCaret < 0
                ) {
                    val merged = englishWords?.merge(composing, found, dictionary) ?: found
                    val changed = PinyinEngine.visibleOrderChanged(pinyinCandidates, merged)
                    pinyinCandidates = merged
                    pinyinCandidateGeneration = generation
                    pinyinDeliveredGeneration = generation
                    if (changed) renderPinyinBar()
                    if (cached == null) requestAiCandidates(aiIdentity, scorer, prepared)
                }
            }
        })
    }

    /** Immediate commits use the exact current input without waiting for the background queue. */
    private fun settleFullKeyCandidates() {
        if (pinyinComposing.isEmpty() || chineseKeyboard != KeyboardSettings.ChineseKeyboard.Qwerty ||
            pinyinCandidateGeneration == pinyinGeneration) return
        val dictionary = pinyinDictionary ?: return
        val composing = pinyinComposing
        val scorer = sentenceScorer
        val prepared = PinyinEngine.prepareCandidates(composing, dictionary, pinyinTaps, pinyinLearner.context ?: pinyinFieldContext, scorer != null)
        val cached = scorer?.cachedScores(prepared.texts)
        val found = prepared.candidates(cached)
        pinyinCandidates = englishWords?.merge(composing, found, dictionary) ?: found
        pinyinCandidateGeneration = pinyinGeneration
        pinyinDeliveredGeneration = pinyinGeneration
        if (cached == null) requestAiCandidates(PinyinEngine.AiSnapshotIdentity(pinyinSession, pinyinLifecycle, pinyinGeneration, composing, dictionary.version), scorer, prepared)
    }

    /** Adds the scorer's timings since the last time to the setting's summary. */
    private fun saveSentenceScorerStats() {
        val (calls, millis) = sentenceScorer?.takeStats() ?: return
        KeyboardSettings.addNeuralRerankStats(this, calls, millis)
    }

    /**
     * The sentence model, memory-mapped from the APK (stored uncompressed, see build.gradle.kts)
     * so it costs no heap; null if it is missing or unreadable, and sentences rank as before.
     */
    private fun loadPinyinLanguageModel(context: Context): PinyinLanguageModel? = runCatching {
        context.assets.openFd(PINYIN_LANGUAGE_MODEL_ASSET).use { fd ->
            FileInputStream(fd.fileDescriptor).channel.use { channel ->
                PinyinLanguageModel.load(channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length))
            }
        }
    }.onFailure { Log.w(TAG, "pinyin language model unavailable", it) }.getOrNull()

    /** Settings cleared or restored learned pinyin while the keyboard was away: drop ours and reread. */
    private fun loadEnglishWords(context: Context): EnglishWords? = runCatching {
        val words = context.assets.open(ENGLISH_WORDS_ASSET).bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.filter(String::isNotBlank).toList()
        }
        EnglishWords(words).also { it.restore(KeyboardSettings.readEnglishWordUses(context)) }
    }.getOrNull()

    private fun reloadPinyinLearningIfReset() {
        val generation = KeyboardSettings.readPinyinLearningGeneration(this)
        if (pinyinLearningGeneration == -1 || generation == pinyinLearningGeneration) return
        pinyinLearningGeneration = generation
        pinyinDictionary?.forgetLearned()
        advancePinyinGeneration()
        pinyinCandidateGeneration = -1L
        englishWords?.restore(KeyboardSettings.readEnglishWordUses(this))
        pinyinLearner.data = PinyinUserData()
        pinyinLearner.breakChain()
        pinyinSavedClock = 0L
        if (pinyinComposing.isNotEmpty() && chineseKeyboard == KeyboardSettings.ChineseKeyboard.Qwerty) {
            pinyinDictionary?.let { scheduleFullKeyCandidates(pinyinComposing, it) }
        }
        val appContext = applicationContext
        Thread {
            val saved = PinyinLearningStore.read(appContext)
            mainHandler.post {
                if (saved == null || generation != pinyinLearningGeneration) return@post
                pinyinLearner.data = saved
                pinyinSavedClock = saved.clock
                pinyinDictionary?.let { pinyinLearner.applyTo(it) }
                if (pinyinComposing.isNotEmpty() && chineseKeyboard == KeyboardSettings.ChineseKeyboard.Qwerty) {
                    pinyinDictionary?.let { scheduleFullKeyCandidates(pinyinComposing, it) }
                }
            }
        }.start()
    }

    private fun schedulePinyinLearningSave() {
        mainHandler.removeCallbacks(pinyinLearningSave)
        mainHandler.postDelayed(pinyinLearningSave, PINYIN_LEARNING_SAVE_DELAY_MS)
    }

    private fun savePinyinLearning() {
        mainHandler.removeCallbacks(pinyinLearningSave)
        if (pinyinLearningGeneration == -1) return
        val generation = KeyboardSettings.readPinyinLearningGeneration(this)
        if (generation != pinyinLearningGeneration) {
            reloadPinyinLearningIfReset()
            return
        }
        val data = pinyinLearner.data
        if (data.clock == pinyinSavedClock) return
        pinyinSavedClock = data.clock
        pinyinLearningStore.save(data, generation)
    }

    /** Routes keys to the pinyin composer. Returns false to let normal handling run. */
    private fun handlePinyinAction(action: KeyboardAction, modifiers: ModifierState): Boolean {
        if (!isPinyinActive() || modifiers.ctrl || modifiers.alt || modifiers.hasHardwareMeta) {
            return false
        }
        val composing = pinyinComposing.isNotEmpty()
        when (action) {
            is KeyboardAction.NineKeyDigit -> {
                if (action.digit == '1') {
                    // 分词: a syllable boundary, only inside a composition.
                    if (composing && !pinyinComposing.endsWith(NineKeyEngine.SEPARATOR)) {
                        updatePinyinComposition(pinyinComposing + NineKeyEngine.SEPARATOR)
                    }
                } else {
                    updatePinyinComposition(pinyinComposing + action.digit)
                }
                return true
            }
            is KeyboardAction.NineKeySpelling -> {
                val spelling = nineKeySpellingOptions.getOrNull(action.index) ?: return true
                updatePinyinComposition(NineKeyEngine.lock(pinyinComposing, spelling))
                return true
            }
            is KeyboardAction.Stroke -> {
                updatePinyinComposition(pinyinComposing + action.stroke)
                return true
            }
            KeyboardAction.ClearComposition -> {
                if (composing) updatePinyinComposition("")
                return true
            }
            KeyboardAction.ToggleNineKeyInput -> {
                if (composing) updatePinyinComposition("")
                setChineseKeyboard(
                    if (chineseKeyboard == KeyboardSettings.ChineseKeyboard.NineKeyStroke) KeyboardSettings.ChineseKeyboard.NineKeyPinyin
                    else KeyboardSettings.ChineseKeyboard.NineKeyStroke,
                    save = true,
                )
                return true
            }
            is KeyboardAction.Text -> {
                val value = action.value
                val char = value.singleOrNull()
                if (char == null || char.lowercaseChar() !in 'a'..'z') englishRun = false
                when {
                    // Shift in pinyin types English: a capital goes in as it is, and the letters after
                    // it too (iPhone, McDonald), until a space or a mark ends the word.
                    char != null && char in 'A'..'Z' -> {
                        if (composing) commitPinyinWholeTop()
                        englishRun = true
                        return false
                    }
                    char != null && char in 'a'..'z' && englishRun && !composing -> return false
                    char != null && char.lowercaseChar() in 'a'..'z' && composing && pinyinEditCaret >= 0 -> {
                        val at = pinyinEditCaret
                        pinyinEditCaret = at + 1
                        updatePinyinComposition(pinyinComposing.replaceRange(at, at, char.lowercaseChar().toString()))
                        return true
                    }
                    char != null && char.lowercaseChar() in 'a'..'z' -> {
                        updatePinyinComposition(pinyinComposing + char.lowercaseChar(), keyboardView?.letterTapCosts, keyboardView?.letterTapSample)
                        return true
                    }
                    !composing -> {
                        val punctuation = char?.let { chinesePunctuationFor(it) } ?: return false
                        handleText(punctuation, modifiers)
                        return true
                    }
                    char == PinyinEngine.SEPARATOR -> {
                        if (!pinyinComposing.endsWith(PinyinEngine.SEPARATOR)) {
                            updatePinyinComposition(pinyinComposing + PinyinEngine.SEPARATOR)
                        }
                        return true
                    }
                    value == " " && pinyinEditCaret >= 0 -> {
                        endPinyinEdit()
                        return true
                    }
                    value == " " -> {
                        settleFullKeyCandidates()
                        if (pinyinCandidates.isEmpty()) commitPinyinRaw() else selectPinyinCandidate(0, byHand = false)
                        return true
                    }
                    char != null && char in '1'..'9' -> {
                        settleFullKeyCandidates()
                        CandidateInputTransition.selectedNumber(char, pinyinCandidates.size)?.let {
                            selectPinyinCandidate(it, byHand = true)
                        }
                        return true
                    }
                    else -> {
                        // Punctuation ends the phrase: take the top candidate, then type the mark.
                        commitPinyinWholeTop()
                        val punctuation = char?.let { chinesePunctuationFor(it) } ?: return false
                        handleText(punctuation, modifiers)
                        return true
                    }
                }
            }
            KeyboardAction.Backspace -> {
                if (!composing) return false
                if (pinyinEditCaret >= 0) {
                    val at = pinyinEditCaret
                    if (at > 0) {
                        pinyinEditCaret = at - 1
                        updatePinyinComposition(pinyinComposing.removeRange(at - 1, at))
                    }
                    return true
                }
                updatePinyinComposition(
                    if (chineseKeyboard == KeyboardSettings.ChineseKeyboard.NineKeyPinyin) NineKeyEngine.backspace(pinyinComposing)
                    else pinyinComposing.dropLast(1),
                )
                return true
            }
            KeyboardAction.Enter -> {
                englishRun = false
                if (!composing) return false
                commitPinyinRaw()
                return true
            }
            else -> {
                commitPinyinRaw()
                return false
            }
        }
    }

    /**
     * Full-width marks for Chinese text; a period right after a digit stays a decimal point, and
     * an English phrase keeps English marks. A single English word sits in a Chinese sentence.
     */
    private fun chinesePunctuationFor(char: Char): String? {
        englishWordJustCommitted = false
        if (char == ' ') return null
        val inEnglishPhrase = englishWordsInARow >= 2
        englishWordsInARow = 0
        if (inEnglishPhrase) return null
        if (char == '.') {
            val before = currentInputConnection?.getTextBeforeCursor(1, 0)
            if (!before.isNullOrEmpty() && before.last().isDigit()) return null
        }
        return CHINESE_PUNCTUATION[char]
    }

    /**
     * [tap]: how the tap that typed the one letter added fitted each key, if it came from a tap;
     * [sample] is the touch learner's record of it.
     */
    private fun updatePinyinComposition(composing: String, tap: FloatArray? = null, sample: TypingLearner.Sample? = null) {
        val inputConnection = currentInputConnection ?: return
        val dictionary = pinyinDictionary ?: return
        pinyinTaps.follow(pinyinComposing, composing, tap, sample)
        pinyinFix = null
        pinyinFixedSentence = null
        pinyinExpanded = false
        if (pinyinComposing.isEmpty() || composing.isEmpty()) pinyinEditCaret = -1
        if (pinyinComposing.isEmpty()) {
            pinyinFieldContext = fieldTextBeforeCaret?.let(dictionary::contextBefore)
            composingAfterLatin = englishWordJustCommitted ||
                fieldTextBeforeCaret?.lastOrNull()?.let { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' } == true
        }
        pinyinComposing = composing
        pinyinCandidates = when {
            composing.isEmpty() -> { advancePinyinGeneration(); pinyinCandidateGeneration = -1L; emptyList() }
            chineseKeyboard == KeyboardSettings.ChineseKeyboard.NineKeyPinyin -> NineKeyEngine.candidates(composing, dictionary)
            chineseKeyboard == KeyboardSettings.ChineseKeyboard.NineKeyStroke -> strokeIndex?.candidates(composing, dictionary).orEmpty()
            else -> { scheduleFullKeyCandidates(composing, dictionary); emptyList() }
        }
        if (composing.isNotEmpty() && chineseKeyboard.isNineKey) {
            advancePinyinGeneration()
            pinyinCandidateGeneration = pinyinGeneration
        }
        pinyinPredictions = emptyList()
        noteOwnEdit()
        if (composing.isEmpty()) {
            inputConnection.setComposingText("", 1)
            inputConnection.finishComposingText()
        } else {
            // 26-key letters stay as typed in the field; the bar shows them as read, slips corrected.
            inputConnection.setComposingText(if (chineseKeyboard.isNineKey) composingDisplay() else composing, 1)
        }
        renderPinyinBar()
    }

    /** The composition as the field and the bar show it: pinyin for digits, stroke marks for strokes. */
    private fun composingDisplay(): String {
        val dictionary = pinyinDictionary
        return when {
            pinyinComposing.isEmpty() -> ""
            chineseKeyboard == KeyboardSettings.ChineseKeyboard.NineKeyPinyin && dictionary != null ->
                NineKeyEngine.display(pinyinComposing, dictionary, pinyinCandidates.firstOrNull())
            chineseKeyboard == KeyboardSettings.ChineseKeyboard.NineKeyStroke -> StrokeIndex.display(pinyinComposing)
            else -> pinyinCandidates.firstOrNull()?.spelling?.replace(' ', PinyinEngine.SEPARATOR) ?: pinyinComposing
        }
    }

    /** The column sits where the keyboard left room for it, and only while the keys show. */
    private fun refreshSideColumn() {
        val column = sideColumn ?: return
        val bounds = sideColumnBounds?.takeIf { activeSurface == KeyboardSurface.Keyboard || activeSurface == KeyboardSurface.ClipboardSearch }
        if (bounds == null) {
            column.visibility = View.GONE
            return
        }
        val params = column.layoutParams as FrameLayout.LayoutParams
        if (params.leftMargin != bounds.left || params.topMargin != bounds.top || params.width != bounds.width() || params.height != bounds.height()) {
            params.leftMargin = bounds.left
            params.topMargin = bounds.top
            params.width = bounds.width()
            params.height = bounds.height()
            column.layoutParams = params
        }
        column.hapticsEnabled = KeyboardSettings.readKeyHapticsEnabled(this)
        column.visibility = View.VISIBLE
    }

    private fun onSideColumnPicked(index: Int) {
        if (nineKeySpellingOptions.isNotEmpty()) {
            onKeyboardAction(KeyboardAction.NineKeySpelling(index), ModifierState(ctrl = false, alt = false))
        } else {
            NineKeySideColumn.MARKS.getOrNull(index)?.let {
                onKeyboardAction(KeyboardAction.Text(it), ModifierState(ctrl = false, alt = false))
            }
        }
    }

    /** The spelling list beside the 9-key grid follows the digits not yet locked. */
    private fun refreshNineKeySpellings() {
        val dictionary = pinyinDictionary
        nineKeySpellingOptions = if (
            chineseKeyboard == KeyboardSettings.ChineseKeyboard.NineKeyPinyin && pinyinComposing.isNotEmpty() && dictionary != null
        ) {
            NineKeyEngine.spellings(pinyinComposing, dictionary)
        } else {
            emptyList()
        }
        sideColumn?.show(nineKeySpellingOptions.ifEmpty { NineKeySideColumn.MARKS })
    }

    /** Switches between 26-key, 9-key pinyin and stroke input; [save] remembers it as the setting. */
    private fun setChineseKeyboard(keyboard: KeyboardSettings.ChineseKeyboard, save: Boolean) {
        if (save) KeyboardSettings.saveChineseKeyboard(this, keyboard)
        val route = CandidateInputTransition.route(chineseKeyboard.id, keyboard.id)
        if (route != null) {
            advancePinyinGeneration()
            pinyinCandidateGeneration = -1L
            pinyinCandidates = emptyList()
        }
        chineseKeyboard = keyboard
        // Password, number and terminal fields type no Chinese; they get the letters instead.
        val info = currentEditorInfo
        val chineseHere = !isRawKeyEventEditor(info) && !isSensitiveEditor(info) && !shouldUsePhonePadMode(info)
        keyboardView?.setChineseKeyboard(if (chineseHere) keyboard else KeyboardSettings.ChineseKeyboard.Qwerty)
        if (keyboard == KeyboardSettings.ChineseKeyboard.NineKeyStroke) ensureStrokeIndex()
        refreshNineKeySpellings()
        if (route != null && pinyinComposing.isNotEmpty()) {
            pinyinDictionary?.let { dictionary ->
                val synchronous = CandidateInputTransition.synchronousCandidates(route, pinyinComposing, dictionary, strokeIndex)
                if (synchronous == null) scheduleFullKeyCandidates(pinyinComposing, dictionary) else {
                    pinyinCandidates = synchronous
                    pinyinCandidateGeneration = pinyinGeneration
                }
            }
            renderPinyinBar()
        }
    }

    private fun ensureStrokeIndex() {
        if (strokeIndex != null || strokeIndexLoading) return
        strokeIndexLoading = true
        val appContext = applicationContext
        Thread {
            val loaded = runCatching {
                appContext.assets.open(STROKE_ASSET).bufferedReader(Charsets.UTF_8).use { StrokeIndex.load(it) }
            }.getOrNull()
            mainHandler.post {
                strokeIndexLoading = false
                strokeIndex = loaded
            }
        }.apply {
            name = "ZnKeyboardStrokeLoad"
            start()
        }
    }

    /** [byHand]: tapped or picked by number, as opposed to space taking the first candidate. */
    private fun selectPinyinCandidate(index: Int, byHand: Boolean) {
        if (pinyinCandidateGeneration != pinyinGeneration) {
            if (byHand) return
            settleFullKeyCandidates()
        }
        val candidate = pinyinCandidates.getOrNull(index) ?: return
        advancePinyinGeneration()
        pinyinCandidateGeneration = -1L
        val learnedByHand = byHand || candidate === pinyinFixedSentence
        pinyinFix = null
        pinyinEditCaret = -1
        pinyinExpanded = false
        val inputConnection = currentInputConnection ?: return
        val remaining = pinyinComposing.substring(candidate.consumed.coerceAtMost(pinyinComposing.length))
            .trimStart(PinyinEngine.SEPARATOR)
        // A reading that took a tap as another key teaches the touch model that key (wl → wo).
        candidate.spelling?.let { spelling ->
            for ((at, letter) in PinyinTapBuffer.substitutions(pinyinComposing.substring(0, candidate.consumed.coerceAtMost(pinyinComposing.length)), spelling)) {
                (pinyinTaps.token(at) as? TypingLearner.Sample)?.let { typingEngine.learner.correct(it, letter - 'a') }
            }
        }
        noteOwnEdit()
        inputConnection.beginBatchEdit()
        val english = candidate.id == EnglishWords.CANDIDATE_ID
        inputConnection.commitText(if (english && composingAfterLatin) " ${candidate.text}" else candidate.text, 1)
        englishWordJustCommitted = english
        englishWordsInARow = if (english) englishWordsInARow + 1 else 0
        if (english) {
            pinyinLearner.breakChain()
            if (learnedByHand && isPersonalizationAllowed(currentEditorInfo)) {
                englishWords?.let { words ->
                    words.picked(candidate.text)
                    KeyboardSettings.saveEnglishWordUses(this, words.saved())
                }
            }
        } else {
            // A whole sentence teaches its words one by one (and which follows which), not itself.
            candidate.parts?.forEach { part -> pinyinLearner.onPick(part.text, part.syllables, learnedByHand, part.id) }
                ?: pinyinLearner.onPick(candidate.text, candidate.syllables, learnedByHand, candidate.id)
        }
        schedulePinyinLearningSave()
        if (remaining.isEmpty()) {
            pinyinLearner.onCompositionDone()
            pinyinComposing = ""
            pinyinCandidates = emptyList()
            showPinyinPredictions()
        } else {
            updatePinyinComposition(remaining)
        }
        inputConnection.endBatchEdit()
    }

    /**
     * Commits the best candidate for each remaining piece until nothing is left composing.
     * Callers type or insert something else next, so no predictions follow.
     */
    private fun commitPinyinWholeTop() {
        var guard = pinyinComposing.length
        while (pinyinComposing.isNotEmpty() && guard-- > 0) {
            settleFullKeyCandidates()
            if (pinyinCandidates.isEmpty()) {
                commitPinyinRaw()
                return
            }
            selectPinyinCandidate(0, byHand = false)
        }
        dismissPinyinPredictions()
    }

    private fun showPinyinPredictions() {
        pinyinPredictions = if (pinyinPredictionsEnabled && isPinyinActive()) {
            pinyinLearner.predictions(MAX_PINYIN_PREDICTIONS)
        } else {
            emptyList()
        }
        renderPinyinBar()
    }

    /** Hides predictions and forgets the word they followed. */
    private fun dismissPinyinPredictions() {
        pinyinLearner.breakChain()
        if (pinyinPredictions.isEmpty()) return
        pinyinPredictions = emptyList()
        renderPinyinBar()
    }

    private fun pickPinyinPrediction(index: Int) {
        val prediction = pinyinPredictions.getOrNull(index) ?: return
        val inputConnection = currentInputConnection ?: return
        noteOwnEdit()
        inputConnection.commitText(prediction.text, 1)
        pinyinLearner.onPredictionPicked(prediction)
        schedulePinyinLearningSave()
        showPinyinPredictions()
    }

    private fun renderPinyinPanel(allowed: Boolean) {
        val panel = pinyinPanel ?: return
        val height = (keyboardView?.height ?: 0) - candidateStripBottom
        if (!allowed || !pinyinExpanded || pinyinComposing.isEmpty() || height <= 0) {
            pinyinExpanded = false
            panel.hide()
            return
        }
        val params = panel.layoutParams as FrameLayout.LayoutParams
        if (params.topMargin != candidateStripBottom || params.height != height) {
            params.topMargin = candidateStripBottom
            params.height = height
            panel.layoutParams = params
        }
        panel.show(pinyinCandidates.map { it.text })
    }

    private fun renderPinyinBar() {
        // Whatever the bar shows next, a panel of choices is over: back to the keys.
        keyboardPicker?.hide()
        languagePanel?.hide()
        // Every change to the composition ends here, so the spelling list follows it too.
        refreshNineKeySpellings()
        val bar = pinyinBar ?: return
        val fix = pinyinFix?.takeIf { pinyinComposing.isNotEmpty() }
        val editCaret = pinyinEditCaret.takeIf { it >= 0 && pinyinComposing.isNotEmpty() }
        renderPinyinPanel(fix == null)
        val parts = pinyinCandidates.firstOrNull()?.parts.orEmpty()
        val hint = pinyinHint
        val offer = readingOffer?.takeIf {
            readingOfferAllowed && pinyinComposing.isEmpty() && activeSurface == KeyboardSurface.Keyboard
        }
        when {
            editCaret != null -> bar.renderPinyinEdit(
                pinyinCandidates.firstOrNull()?.text.orEmpty(),
                pinyinComposing,
                editCaret.coerceAtMost(pinyinComposing.length),
                t("完成", "Done"),
            )
            offer != null -> bar.renderReadingOffer("${t("翻译", "Translate")}  ${offer.take(READING_OFFER_PREVIEW_CHARS).replace('\n', ' ')}")
            pinyinComposing.isEmpty() && pinyinPredictions.isNotEmpty() ->
                bar.render(hint.orEmpty(), pinyinPredictions.map { it.text }, pinyinBarTools())
            fix != null && fix.part < 0 ->
                bar.render(
                    hint ?: t("点要改的词", "Tap the word to change"),
                    parts.map { it.text },
                    fixLabel = t("取消", "Cancel"),
                    editLabel = t("改拼音", "Pinyin"),
                    highlighted = -1,
                )
            fix != null ->
                bar.render(t("把「${parts[fix.part].text}」换成", "Change “${parts[fix.part].text}” to"), fix.options.map { it.text }, fixLabel = t("取消", "Cancel"), highlighted = -1)
            // The pinyin shows in the text as it is typed; the bar lists only the candidates.
            else -> bar.render(
                hint.orEmpty(),
                pinyinCandidates.map { it.text },
                fixLabel = t("改词", "Fix").takeIf { parts.size >= 2 && !chineseKeyboard.isNineKey },
                expanded = pinyinExpanded.takeIf { pinyinCandidates.size > 1 },
            )
        }
    }

    private fun renderReadingOffer() {
        if (activeSurface == KeyboardSurface.Keyboard && pinyinBar?.isChoosing == false) renderPinyinBar()
    }

    private fun dismissReadingOffer() {
        mainHandler.removeCallbacks(readingOfferExpiry)
        readingOffer = null
        renderReadingOffer()
    }

    override fun onReadingOfferDismissed() = dismissReadingOffer()

    override fun onReadingOfferAccepted() {
        val text = readingOffer ?: return
        dismissReadingOffer()
        readingSource = text
        startReading()
    }

    override fun onPinyinEditRequested() {
        if (pinyinComposing.isEmpty() || chineseKeyboard != KeyboardSettings.ChineseKeyboard.Qwerty) return
        pinyinFix = null
        pinyinExpanded = false
        pinyinEditCaret = pinyinComposing.length
        renderPinyinBar()
    }

    override fun onPinyinCaretMoved(offset: Int) {
        if (pinyinEditCaret < 0) return
        pinyinEditCaret = offset.coerceIn(0, pinyinComposing.length)
        renderPinyinBar()
    }

    /** A short note in the bar, where it covers nothing the way a toast over the keys would. */
    private fun showPinyinHint(text: String) {
        mainHandler.removeCallbacks(pinyinHintExpiry)
        pinyinHint = text
        renderPinyinBar()
        mainHandler.postDelayed(pinyinHintExpiry, PINYIN_HINT_DURATION_MS)
    }

    private fun endPinyinEdit() {
        pinyinEditCaret = -1
        renderPinyinBar()
    }

    private fun readingHeader(): String =
        t("译文 · ${KeyboardSettings.readReadingTarget(this).chineseName} ▾", "Translation · ${KeyboardSettings.readReadingTarget(this).code} ▾")

    private fun startReading() {
        val text = readingSource ?: return
        val target = KeyboardSettings.readReadingTarget(this)
        val generation = ++readingGeneration
        readingCard?.showWorking(readingHeader())
        Thread({
            val state = translateForReading(this, text, target)
            mainHandler.post {
                if (generation == readingGeneration) showReadingResult(state)
            }
        }, "ZnKeyboardReading").start()
    }

    private fun showReadingResult(state: ReadingState) {
        readingNeedsSettings = state is ReadingState.Failed && state.needsSettings
        when (state) {
            ReadingState.Working -> Unit
            is ReadingState.Done -> {
                KeyboardSettings.noteReading(this)
                readingCard?.showResult(readingHeader(), state.translation)
            }
            is ReadingState.Failed -> readingCard?.showResult(
                readingHeader(),
                state.message,
                actionLabel = if (state.needsSettings) t("打开设置", "Open settings") else t("重试", "Retry"),
                failed = true,
            )
        }
    }

    private fun closeReadingCard() {
        readingGeneration++
        readingSource = null
        readingCard?.hide()
    }

    override fun onReadingCardClosed() = closeReadingCard()

    override fun onReadingCardActionRequested() {
        if (readingNeedsSettings) openSettings(ai = true) else startReading()
    }

    override fun onReadingLanguageRequested() {
        val bar = pinyinBar ?: return
        if (bar.isChoosing) {
            renderPinyinBar()
            return
        }
        showLanguagePanel(
            t("译文语言", "Translate to"),
            KeyboardSettings.readReadingTarget(this),
            style = null,
            onPick = ::onReadingLanguagePicked,
        )
    }

    private fun onReadingLanguagePicked(language: TranslateLanguage) {
        KeyboardSettings.saveReadingTarget(this, language.code)
        renderPinyinBar()
        startReading()
    }

    /** 翻译 for the prediction bar when it hides the toolbar's own; predictions only follow pinyin. */
    private fun pinyinBarTools(): PinyinCandidateBar.Tools? {
        val keyboard = keyboardView ?: return null
        if (!keyboard.candidateStripHidesRewrite) return null
        return PinyinCandidateBar.Tools(
            polishLabel = t(AgentDefaults.POLISH_LABEL, AgentDefaults.POLISH_LABEL_EN),
            enabled = keyboard.rewriteAvailable,
        )
    }

    /** A key that starts or continues a composition: a letter, a 9-key digit or a stroke. */
    private fun isLetterAction(action: KeyboardAction): Boolean =
        action is KeyboardAction.Text && action.value.singleOrNull()?.lowercaseChar() in 'a'..'z' ||
            action is KeyboardAction.NineKeyDigit && action.digit != '1' ||
            action is KeyboardAction.Stroke

    /**
     * Puts the typed letters into the field as-is, e.g. for Enter or leaving the keyboard: 9-key
     * digits as their likeliest pinyin; strokes have no text of their own, so they just go.
     */
    private fun commitPinyinRaw() {
        if (pinyinComposing.isEmpty()) return
        advancePinyinGeneration()
        pinyinCandidateGeneration = -1L
        val dictionary = pinyinDictionary
        val raw = when {
            chineseKeyboard == KeyboardSettings.ChineseKeyboard.NineKeyPinyin && dictionary != null ->
                NineKeyEngine.raw(pinyinComposing, dictionary, pinyinCandidates.firstOrNull())
            chineseKeyboard == KeyboardSettings.ChineseKeyboard.NineKeyStroke -> ""
            else -> pinyinComposing.replace(PinyinEngine.SEPARATOR.toString(), "")
        }
        currentInputConnection?.let { inputConnection ->
            noteOwnEdit()
            inputConnection.commitText(raw, 1)
        }
        pinyinLearner.onCompositionAbandoned()
        pinyinComposing = ""
        pinyinCandidates = emptyList()
        pinyinPredictions = emptyList()
        renderPinyinBar()
    }

    /** Forgets the composition without touching the editor, which already let it go. */
    private fun clearPinyinComposition() {
        advancePinyinGeneration()
        pinyinCandidateGeneration = -1L
        pinyinExpanded = false
        pinyinLearner.onCompositionAbandoned()
        pinyinComposing = ""
        pinyinCandidates = emptyList()
        pinyinPredictions = emptyList()
        renderPinyinBar()
    }

    /** Read when the caret moves, not per key: what sits there is the context for the next input. */
    private fun noteTextBeforeCaret(text: CharSequence?) {
        typingEngine.learner.onContextChanged(text)
        fieldTextBeforeCaret = text
        englishWordJustCommitted = false
        englishWordsInARow = 0
    }

    private fun noteOwnEdit() {
        fieldTextBeforeCaret = null
        if (isRawKeyEventEditor(currentEditorInfo)) return
        pendingOwnSelectionUpdates++
        lastOwnEditAt = SystemClock.uptimeMillis()
    }

    /** Sentence-start capitalization, honoring the editor's own TYPE_TEXT_FLAG_CAP_* request. */
    private fun updateAutoShift() {
        val view = keyboardView ?: return
        val info = currentEditorInfo
        // Pinyin is lowercase; a sentence-start shift would only get in the way.
        if (!autoCapitalizeEnabled || info == null || isRawKeyEventEditor(info) || isSensitiveEditor(info) ||
            isPinyinActive() ||
            activeSurface != KeyboardSurface.Keyboard
        ) {
            view.setAutoShift(false)
            return
        }
        val capsMode = currentInputConnection?.getCursorCapsMode(info.inputType) ?: 0
        view.setAutoShift(capsMode != 0)
    }

    private fun wrapSelectedText(inputConnection: InputConnection, value: String): Boolean {
        val pair = SELECTION_WRAP_SYMBOLS[value] ?: return false
        val selectedText = inputConnection.getSelectedText(0)?.toString()
        if (selectedText.isNullOrEmpty()) return false

        return inputConnection.commitText("${pair.open}$selectedText${pair.close}", 1)
    }

    private fun handleBackspace(modifiers: ModifierState) {
        val inputConnection = currentInputConnection ?: return
        cancelActiveAgentForEditorChange()
        lastSpaceCommitAt = 0L
        noteOwnEdit()
        // TYPE_NULL editors such as terminals expect raw key events, not surrounding-text edits.
        if (isRawKeyEventEditor(currentEditorInfo)) {
            sendKey(KeyEvent.KEYCODE_DEL, modifiers)
            return
        }

        val selectedText = inputConnection.getSelectedText(0)
        if (!selectedText.isNullOrEmpty()) {
            inputConnection.commitText("", 1)
        } else {
            if (!inputConnection.deleteSurroundingTextInCodePoints(1, 0)) {
                if (!inputConnection.deleteSurroundingText(1, 0)) {
                    sendKey(KeyEvent.KEYCODE_DEL, modifiers)
                }
            }
        }
        updateAutoShift()
    }

    private fun startBackspaceGestureDelete(): Boolean {
        val inputConnection = currentInputConnection ?: return false
        val info = currentEditorInfo
        if (
            activeSurface != KeyboardSurface.Keyboard ||
            isRawKeyEventEditor(info) ||
            isSensitiveEditor(info)
        ) {
            return false
        }

        val snapshot = captureEditorSnapshot(GESTURE_DELETE_CONTEXT_CHARS + 1) ?: return false
        val cursorOffset = snapshot.selectionStart
        if (cursorOffset != snapshot.selectionEnd) return false

        val localCursorOffset = cursorOffset - snapshot.textStartOffset
        if (localCursorOffset !in 0..snapshot.text.length) return false

        val beforeCursor = snapshot.text
            .substring(0, localCursorOffset)
            .takeLast(GESTURE_DELETE_CONTEXT_CHARS)
        val wordSelectionStarts = previousGestureDeleteWordStarts(
            beforeCursor = beforeCursor,
            cursorOffset = cursorOffset,
        )
        if (wordSelectionStarts.isEmpty()) return false
        val wordSelectionTexts = wordSelectionStarts.map { selectionStart ->
            beforeCursor.takeLast(cursorOffset - selectionStart)
        }

        cancelActiveAgentForEditorChange()
        inputConnection.finishComposingText()
        backspaceGestureDeleteState = BackspaceGestureDeleteState(
            anchorOffset = cursorOffset,
            originalSelectionStart = snapshot.selectionStart,
            originalSelectionEnd = snapshot.selectionEnd,
            wordSelectionStarts = wordSelectionStarts,
            wordSelectionTexts = wordSelectionTexts,
        )
        return true
    }

    private fun updateBackspaceGestureDeleteSelection(wordCount: Int) {
        val state = backspaceGestureDeleteState ?: return
        val inputConnection = currentInputConnection ?: return
        val coercedWordCount = wordCount.coerceIn(0, state.wordSelectionStarts.size)
        if (coercedWordCount == state.currentWordCount) return

        val selectionStart = if (coercedWordCount == 0) {
            state.anchorOffset
        } else {
            state.wordSelectionStarts[coercedWordCount - 1]
        }
        var selectionUpdated = false
        inputConnection.beginBatchEdit()
        try {
            selectionUpdated = inputConnection.setSelection(selectionStart, state.anchorOffset)
        } finally {
            inputConnection.endBatchEdit()
        }
        if (selectionUpdated) {
            state.currentWordCount = coercedWordCount
        } else {
            cancelBackspaceGestureDelete()
        }
    }

    private fun finishBackspaceGestureDelete() {
        val state = backspaceGestureDeleteState ?: return
        backspaceGestureDeleteState = null
        val inputConnection = currentInputConnection ?: return
        val selectedWordCount = state.currentWordCount.coerceIn(0, state.wordSelectionStarts.size)
        if (selectedWordCount == 0) {
            restoreBackspaceGestureDeleteSelection(inputConnection, state)
            return
        }

        val selectionStart = state.wordSelectionStarts[selectedWordCount - 1]
        val expectedText = state.wordSelectionTexts[selectedWordCount - 1]
        if (!isBackspaceGestureDeleteTargetCurrent(state, selectionStart, expectedText)) {
            restoreBackspaceGestureDeleteSelection(inputConnection, state)
            return
        }

        var committed = false
        inputConnection.beginBatchEdit()
        try {
            if (inputConnection.setSelection(selectionStart, state.anchorOffset)) {
                committed = inputConnection.commitText("", 1)
            }
        } finally {
            inputConnection.endBatchEdit()
        }

        if (committed) {
        } else {
            restoreBackspaceGestureDeleteSelection(inputConnection, state)
        }
    }

    private fun cancelBackspaceGestureDelete() {
        val state = backspaceGestureDeleteState ?: return
        backspaceGestureDeleteState = null
        currentInputConnection?.let { inputConnection ->
            restoreBackspaceGestureDeleteSelection(inputConnection, state)
        }
    }

    private fun startSpaceCursorDrag(extendSelection: Boolean): Boolean {
        val inputConnection = currentInputConnection ?: return false
        if (activeSurface != KeyboardSurface.Keyboard) return false

        cancelActiveAgentForEditorChange()
        if (isRawKeyEventEditor(currentEditorInfo) || isSensitiveEditor(currentEditorInfo)) {
            spaceCursorDragState = SpaceCursorDragState.KeyEvents(extendSelection = extendSelection)
            return true
        }

        val snapshot = captureEditorSnapshot(CURSOR_DRAG_CONTEXT_CHARS) ?: run {
            spaceCursorDragState = SpaceCursorDragState.KeyEvents(extendSelection = extendSelection)
            return true
        }
        val minOffset = snapshot.textStartOffset
        val maxOffset = snapshot.textStartOffset + snapshot.text.length
        // TextView reports selectionStart as the anchor, so a backwards selection keeps its direction.
        val selectionAnchor = if (extendSelection) snapshot.selectionStart.coerceIn(minOffset, maxOffset) else null
        val anchorOffset = if (extendSelection) {
            snapshot.selectionEnd
        } else {
            maxOf(snapshot.selectionStart, snapshot.selectionEnd)
        }.coerceIn(minOffset, maxOffset)
        inputConnection.finishComposingText()
        spaceCursorDragState = SpaceCursorDragState.Selection(
            anchorOffset = anchorOffset,
            minOffset = minOffset,
            maxOffset = maxOffset,
            currentOffset = anchorOffset,
            selectionAnchor = selectionAnchor,
        )
        return true
    }

    private fun updateSpaceCursorDrag(characterDelta: Int) {
        val state = spaceCursorDragState ?: return
        val coercedDelta = characterDelta.coerceIn(-CURSOR_DRAG_MAX_CHARS, CURSOR_DRAG_MAX_CHARS)
        when (state) {
            is SpaceCursorDragState.Selection -> updateSelectionSpaceCursorDrag(state, coercedDelta)
            is SpaceCursorDragState.KeyEvents -> updateKeyEventSpaceCursorDrag(state, coercedDelta)
        }
    }

    private fun updateSelectionSpaceCursorDrag(
        state: SpaceCursorDragState.Selection,
        characterDelta: Int,
    ) {
        val inputConnection = currentInputConnection ?: return
        val desiredOffset = state.anchorOffset + characterDelta
        val targetOffset = desiredOffset.coerceIn(state.minOffset, state.maxOffset)
        if (targetOffset == state.currentOffset) {
            if (desiredOffset < state.minOffset || desiredOffset > state.maxOffset) {
                val fallbackState = state.toKeyEvents()
                spaceCursorDragState = fallbackState
                updateKeyEventSpaceCursorDrag(fallbackState, characterDelta)
                return
            }
            state.lastCharacterDelta = characterDelta
            return
        }

        var selectionUpdated = false
        inputConnection.beginBatchEdit()
        try {
            selectionUpdated = inputConnection.setSelection(state.selectionAnchor ?: targetOffset, targetOffset)
        } finally {
            inputConnection.endBatchEdit()
        }

        if (selectionUpdated) {
            state.currentOffset = targetOffset
            state.lastCharacterDelta = characterDelta
        } else {
            val fallbackState = state.toKeyEvents()
            spaceCursorDragState = fallbackState
            updateKeyEventSpaceCursorDrag(fallbackState, characterDelta)
        }
    }

    private fun updateKeyEventSpaceCursorDrag(
        state: SpaceCursorDragState.KeyEvents,
        characterDelta: Int,
    ) {
        val stepDelta = characterDelta - state.lastCharacterDelta
        if (stepDelta == 0) return

        sendCursorKeyEvents(stepDelta, state.extendSelection)
        state.lastCharacterDelta = characterDelta
    }

    private fun finishSpaceCursorDrag() {
        spaceCursorDragState = null
    }

    private fun sendCursorKeyEvents(characterDelta: Int, extendSelection: Boolean) {
        val keyCode = if (characterDelta > 0) {
            KeyEvent.KEYCODE_DPAD_RIGHT
        } else {
            KeyEvent.KEYCODE_DPAD_LEFT
        }
        val eventCount = if (characterDelta > 0) characterDelta else -characterDelta
        if (extendSelection) {
            sendShiftedKeys(keyCode, eventCount.coerceAtMost(CURSOR_DRAG_MAX_CHARS), ModifierState(ctrl = false, alt = false))
        } else {
            repeat(eventCount.coerceAtMost(CURSOR_DRAG_MAX_CHARS)) {
                sendKey(keyCode, ModifierState(ctrl = false, alt = false))
            }
        }
    }

    /**
     * TextView extends a selection only after seeing Shift go down (its buffer meta state), not from
     * the arrow event's meta flags alone, so wrap the keys in a Shift press.
     */
    private fun sendShiftedKeys(keyCode: Int, count: Int, modifiers: ModifierState) {
        val inputConnection = currentInputConnection ?: return
        val shifted = modifiers.copy(shift = true)
        sendModifierEvent(inputConnection, KeyEvent.ACTION_DOWN, shifted.toMetaState())
        repeat(count) { sendKey(keyCode, shifted) }
        sendModifierEvent(inputConnection, KeyEvent.ACTION_UP, modifiers.copy(shift = false).toMetaState())
    }

    private fun sendModifierEvent(inputConnection: InputConnection, action: Int, metaState: Int) {
        val time = SystemClock.uptimeMillis()
        inputConnection.sendKeyEvent(
            KeyEvent(
                time,
                time,
                action,
                KeyEvent.KEYCODE_SHIFT_LEFT,
                0,
                metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE,
            ),
        )
    }

    private fun isBackspaceGestureDeleteTargetCurrent(
        state: BackspaceGestureDeleteState,
        selectionStart: Int,
        expectedText: String,
    ): Boolean {
        val snapshot = captureEditorSnapshot(GESTURE_DELETE_CONTEXT_CHARS + 1) ?: return false
        val localStart = selectionStart - snapshot.textStartOffset
        val localEnd = state.anchorOffset - snapshot.textStartOffset
        if (localStart < 0 || localEnd > snapshot.text.length || localStart > localEnd) {
            return false
        }
        return snapshot.text.substring(localStart, localEnd) == expectedText
    }

    private fun restoreBackspaceGestureDeleteSelection(
        inputConnection: InputConnection,
        state: BackspaceGestureDeleteState,
    ) {
        val maxOffset = captureEditorSnapshot(GESTURE_DELETE_CONTEXT_CHARS + 1)
            ?.let { snapshot -> snapshot.textStartOffset + snapshot.text.length }
            ?: state.originalSelectionEnd
        val selectionStart = state.originalSelectionStart.coerceIn(0, maxOffset)
        val selectionEnd = state.originalSelectionEnd.coerceIn(0, maxOffset)
        inputConnection.beginBatchEdit()
        try {
            inputConnection.setSelection(selectionStart, selectionEnd)
        } finally {
            inputConnection.endBatchEdit()
        }
    }

    private fun previousGestureDeleteWordStarts(
        beforeCursor: String,
        cursorOffset: Int,
    ): List<Int> {
        val starts = mutableListOf<Int>()
        var scanOffset = beforeCursor.length
        while (scanOffset > 0 && starts.size < MAX_GESTURE_DELETE_WORDS) {
            while (scanOffset > 0 && beforeCursor[scanOffset - 1].isWhitespace()) {
                scanOffset--
            }
            if (scanOffset == 0) break

            while (scanOffset > 0 && !beforeCursor[scanOffset - 1].isWhitespace()) {
                scanOffset--
            }

            val selectedCharCount = beforeCursor.length - scanOffset
            val absoluteStart = cursorOffset - selectedCharCount
            if (absoluteStart < 0) break
            starts += absoluteStart
        }
        return starts
    }

    private fun handleEnter(modifiers: ModifierState) {
        val inputConnection = currentInputConnection ?: return
        cancelActiveAgentForEditorChange()
        val info = currentEditorInfo
        val imeOptions = info?.imeOptions ?: 0
        val action = imeOptions and EditorInfo.IME_MASK_ACTION
        val forceEnter = imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0

        if (!forceEnter && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            inputConnection.performEditorAction(action)
        } else {
            sendKey(KeyEvent.KEYCODE_ENTER, modifiers)
        }
    }

    private fun registerClipboardListener() {
        if (clipboardListenerRegistered) return
        clipboardManager.addPrimaryClipChangedListener(clipboardChangeListener)
        clipboardListenerRegistered = true
    }

    private fun unregisterClipboardListener() {
        if (!clipboardListenerRegistered) return
        clipboardManager.removePrimaryClipChangedListener(clipboardChangeListener)
        clipboardListenerRegistered = false
    }

    private fun capturePrimaryClipboardText(inferSourceApp: Boolean = false) {
        val snapshot = readPrimaryPlainClipboardText(inferSourceApp = inferSourceApp) ?: return
        if (snapshot.matchesClip(lastCapturedClipboardSnapshot)) return
        lastCapturedClipboardSnapshot = snapshot
        noteReadingOffer(snapshot)

        // Encrypting the history takes a moment: off the main thread, so copying never stalls typing.
        ClipboardHistoryStore.recordTextAsync(
            context = this,
            text = snapshot.text,
            sourcePackageName = snapshot.sourcePackageName,
            sourceAppLabel = snapshot.sourceAppLabel,
        ) {
            if (activeSurface == KeyboardSurface.Clipboard || activeSurface == KeyboardSurface.ClipboardSearch) {
                refreshClipboardHistoryViews()
            }
        }
    }

    /** Only text copied a moment ago: an older clip was not copied to be read now. */
    private fun noteReadingOffer(snapshot: ClipboardSnapshot) {
        mainHandler.removeCallbacks(readingOfferExpiry)
        val left = READING_OFFER_DURATION_MS - (System.currentTimeMillis() - snapshot.timestampMillis)
        val fresh = left in 1..READING_OFFER_DURATION_MS
        readingOffer = snapshot.text.trim().takeIf { fresh && isWorthReading(it, KeyboardSettings.readReadingTarget(this)) }
        if (readingOffer != null) mainHandler.postDelayed(readingOfferExpiry, left)
    }

    private fun readPrimaryPlainClipboardText(inferSourceApp: Boolean): ClipboardSnapshot? {
        return runCatching {
            val description = clipboardManager.primaryClipDescription ?: return@runCatching null
            if (description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true) {
                return@runCatching null
            }
            val hasTextMimeType = description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
                description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
            if (!hasTextMimeType) return@runCatching null

            val clip = clipboardManager.primaryClip ?: return@runCatching null
            if (clip.itemCount <= 0) return@runCatching null
            val text = clip.getItemAt(0)
                ?.text
                ?.toString()
                ?.takeIf { it.isNotBlank() && it.length <= ClipboardHistoryStore.MAX_ENTRY_CHARS }
                ?: return@runCatching null
            val sourceApp = if (inferSourceApp) resolveClipboardSourceApp() else null
            ClipboardSnapshot(
                text = text,
                timestampMillis = description.timestamp,
                sourcePackageName = sourceApp?.packageName,
                sourceAppLabel = sourceApp?.label,
            )
        }.getOrNull()
    }

    private fun resolveClipboardSourceApp(): ClipboardSourceApp? {
        val sourcePackageName = currentEditorInfo
            ?.packageName
            ?.takeIf { it.isNotBlank() && it != packageName }
            ?: return null
        val appInfo = runCatching {
            packageManager.getApplicationInfo(
                sourcePackageName,
                PackageManager.ApplicationInfoFlags.of(0),
            )
        }.getOrNull()
        val label = appInfo
            ?.loadLabel(packageManager)
            ?.toString()
            ?.takeIf { it.isNotBlank() }
            ?: sourcePackageName
        return ClipboardSourceApp(packageName = sourcePackageName, label = label)
    }

    private fun sendKey(keyCode: Int, modifiers: ModifierState) {
        val inputConnection = currentInputConnection ?: return
        val downTime = SystemClock.uptimeMillis()
        val metaState = modifiers.toMetaState()
        val flags = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        inputConnection.sendKeyEvent(
            KeyEvent(
                downTime,
                downTime,
                KeyEvent.ACTION_DOWN,
                keyCode,
                0,
                metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                flags,
            ),
        )
        inputConnection.sendKeyEvent(
            KeyEvent(
                downTime,
                SystemClock.uptimeMillis(),
                KeyEvent.ACTION_UP,
                keyCode,
                0,
                metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                flags,
            ),
        )
    }

    private fun pasteClipboardHistoryText(text: String) {
        val inputConnection = currentInputConnection ?: return
        cancelActiveAgentForEditorChange()

        var committed = false
        inputConnection.beginBatchEdit()
        try {
            if (pinyinComposing.isNotEmpty()) {
                // Unpicked pinyin would otherwise stay in the text as letters before the paste.
                noteOwnEdit()
                inputConnection.setComposingText("", 1)
                clearPinyinComposition()
            }
            inputConnection.finishComposingText()
            committed = inputConnection.commitText(text, 1)
        } finally {
            inputConnection.endBatchEdit()
        }

        if (committed) {
            showKeyboardPanel()
        } else {
            Toast.makeText(this, t("粘贴没有成功。", "Couldn't paste that item."), Toast.LENGTH_SHORT).show()
        }
    }

    private fun deleteClipboardHistoryText(text: String) {
        ClipboardHistoryStore.deleteText(this, text)
        refreshClipboardHistoryViews()
    }

    private fun refreshClipboardHistoryViews() {
        val entries = ClipboardHistoryStore.read(this)
        clipboardPanelView?.submitClipboardHistory(entries)
        clipboardSearchView?.setClipboardEntries(entries)
    }

    /** Why voice input can't start in this field right now, or null when it can. */
    private fun voiceInputProblem(): String? {
        val chinese = pinyinModeEnabled
        val gemini = KeyboardSettings.readAgentProviderSettings(this, KeyboardSettings.AgentProviderType.Gemini)
        return when {
            isSensitiveEditor(currentEditorInfo) ->
                if (chinese) "密码框里不能用 AI 语音输入。" else "AI voice input is off in password fields."
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                if (chinese) "请先在 设置 → AI 与语音 里开启 AI 语音输入。" else "Turn on AI voice input in Settings → AI & voice."
            !gemini.isConfigured ->
                if (chinese) "请先在设置里填写 Gemini API Key。" else "Add your Gemini API key in Settings first."
            else -> null
        }
    }

    private fun finishVoiceInput(cancelled: Boolean) {
        val recorder = voiceRecorder ?: return
        voiceRecorder = null
        if (cancelled) {
            recorder.cancel()
            keyboardView?.setVoiceIndicator(null)
            syncVoiceBack()
            return
        }
        val clip = recorder.stop()
        if (clip.durationMs < AgentDefaults.MIN_VOICE_CLIP_MS) {
            keyboardView?.setVoiceIndicator(null)
            syncVoiceBack()
            return
        }

        val providerSettings = KeyboardSettings.readAgentProviderSettings(this, KeyboardSettings.AgentProviderType.Gemini)
        val systemPrompt = voiceSystemPrompt()
        val generation = ++voiceGeneration
        voiceProcessing = true
        keyboardView?.setVoiceIndicator(ZnKeyboardView.VoiceIndicator.Processing)
        Log.d(TAG, "Starting voice request for ${clip.durationMs} ms of audio")

        Thread {
            val result = runCatching {
                // Trimming and encoding a long clip takes a moment, so it happens here, not on the UI thread.
                val wav = VoiceRecorder.encodeSpeech(clip.pcm) ?: throw NoSpeechException()
                val userContent = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", "Here is my recording."))
                    .put(
                        JSONObject()
                            .put("type", "input_audio")
                            .put(
                                "input_audio",
                                JSONObject()
                                    .put("data", Base64.encodeToString(wav, Base64.NO_WRAP))
                                    .put("format", "wav"),
                            ),
                    )
                AgentChatClient.request(
                    providerSettings = providerSettings,
                    systemPrompt = systemPrompt,
                    userContent = userContent,
                    maxTokens = AgentDefaults.MAX_VOICE_LLM_TOKENS,
                )
            }
            mainHandler.post {
                if (generation != voiceGeneration) return@post
                voiceProcessing = false
                keyboardView?.setVoiceIndicator(null)
                syncVoiceBack()
                result
                    .onSuccess { text ->
                        dev.zain.znkeyboard.UsageStats.recordUse(this)
                        commitVoiceText(text)
                    }
                    .onFailure { error ->
                        if (error is NoSpeechException) {
                            showVoiceHint(if (pinyinModeEnabled) "没有听到声音。" else "Didn't hear anything.")
                        } else if (error is EmptyModelTextException) {
                            showVoiceHint(if (pinyinModeEnabled) "没听清，请再说一次。" else "Didn't catch that. Try again.")
                        } else {
                            showAgentError(AgentChatClient.friendlyError(error, pinyinModeEnabled))
                        }
                    }
            }
        }.apply {
            name = "ZnKeyboardVoiceRequest"
            start()
        }
    }

    private fun cancelVoiceInput() {
        voiceRecorder?.cancel()
        voiceRecorder = null
        voiceGeneration++
        voiceProcessing = false
        voiceHintRunnable?.let(mainHandler::removeCallbacks)
        voiceHintRunnable = null
        keyboardView?.setVoiceIndicator(null)
        syncVoiceBack()
    }

    private fun commitVoiceText(text: String) {
        val inputConnection = currentInputConnection ?: return
        // Pinyin typed while waiting is composing text, which commitText would overwrite.
        commitPinyinWholeTop()
        val before = inputConnection.getTextBeforeCursor(1, 0)?.toString().orEmpty()
        // Dictated English after a word needs a separating space; CJK text never does.
        val needsSpace = before.isNotEmpty() &&
            before.last().let { it.isLetterOrDigit() && it.code < CJK_START } &&
            text.first().let { it.isLetterOrDigit() && it.code < CJK_START }
        inputConnection.commitText(if (needsSpace) " $text" else text, 1)
    }

    private fun showVoiceHint(message: String) {
        voiceHintRunnable?.let(mainHandler::removeCallbacks)
        keyboardView?.setVoiceIndicator(ZnKeyboardView.VoiceIndicator.Message(message))
        voiceHintRunnable = Runnable {
            voiceHintRunnable = null
            if (voiceRecorder == null && !voiceProcessing) keyboardView?.setVoiceIndicator(null)
        }.also { mainHandler.postDelayed(it, VOICE_HINT_DURATION_MS) }
    }

    /** 中 mode writes down what was said; EN mode also translates it, like 翻译. */
    private fun voiceSystemPrompt(): String {
        return buildList {
            add(loadPromptAsset(VOICE_PROMPT_ASSET, fallback = ""))
            if (!pinyinModeEnabled) {
                val translateTarget = KeyboardSettings.readAgentTranslateTarget(this@ZnKeyboardInputMethodService)
                add(
                    loadPromptAsset(TRANSLATE_PROMPT_ASSET, fallback = "")
                        .replace(AgentDefaults.TRANSLATE_LANGUAGE_PLACEHOLDER, translateTarget.name),
                )
                add(KeyboardSettings.readTranslateStyle(this@ZnKeyboardInputMethodService).prompt)
            }
        }
            .filter { it.isNotBlank() }
            .joinToString(separator = "\n\n---\n\n")
    }

    private fun startRewriteFromCurrentEditor() {
        val target = captureRewriteTarget() ?: return
        startLlmRequest(
            target = target,
            requestText = target.originalText,
            selectTargetForRequest = true,
        )
    }

    private fun applyAgentReview() {
        val review = activeReview ?: return
        val inputConnection = currentInputConnection ?: return

        if (!isTargetStillCurrent(review.target)) {
            activeReview = null
            showKeyboardPanel()
            showAgentError(t("文字已经改动，请重新翻译。", "The text changed. Run it again."))
            return
        }

        var committed = false
        inputConnection.beginBatchEdit()
        try {
            if (!inputConnection.setSelection(review.target.replaceStart, review.target.replaceEnd)) {
                showAgentError(t("找不到原来的文字，没有替换。", "Couldn't find the original text."))
                return
            }
            committed = inputConnection.commitText(review.replacementText, 1)
        } finally {
            inputConnection.endBatchEdit()
        }

        if (!committed) {
            showAgentError(t("替换没有成功。", "Couldn't apply the result."))
            return
        }

        requestGeneration++
        agentError = null
        agentLoading = false
        activeRequestTarget = null
        activeReview = null
        showKeyboardPanel()
    }

    private fun cancelAgentReview() {
        activeReview?.target?.let(::restoreSelectionIfNeeded)
        activeReview = null
        activeRequestTarget = null
        agentError = null
        agentLoading = false
        showKeyboardPanel()
    }

    private fun copyAgentError() {
        val error = agentError?.takeIf { it.isNotBlank() } ?: return
        val clip = ClipData.newPlainText(getString(R.string.agent_error_clip_label), error).apply {
            description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        clipboardManager.setPrimaryClip(clip)
    }

    /** The selected text when there is a selection (as on Mac and Windows), otherwise the whole field. */
    private fun captureRewriteTarget(): AgentEditTarget? {
        val snapshot = captureEditorSnapshot(MAX_REWRITE_SOURCE_CHARS + 1) ?: run {
            showAgentError(t("读取不到这个输入框的文字。", "Couldn't read this field."))
            return null
        }
        val selectionStart = minOf(snapshot.selectionStart, snapshot.selectionEnd)
        val selectionEnd = maxOf(snapshot.selectionStart, snapshot.selectionEnd)
        val localStart = selectionStart - snapshot.textStartOffset
        val localEnd = selectionEnd - snapshot.textStartOffset
        if (selectionEnd > selectionStart && localStart >= 0 && localEnd <= snapshot.text.length) {
            val selected = snapshot.text.substring(localStart, localEnd)
            if (selected.length > MAX_REWRITE_SOURCE_CHARS) {
                showAgentError(t("文字太长，请分段处理（最多 5000 字）。", "Too long; do it in parts (5,000 characters max)."))
                return null
            }
            if (selected.isNotBlank()) {
                return AgentEditTarget(
                    originalText = selected,
                    replaceStart = selectionStart,
                    replaceEnd = selectionEnd,
                    restoreSelectionStart = selectionStart,
                    restoreSelectionEnd = selectionEnd,
                    // Already selected by the user; nothing to put back.
                    selectionWasChangedForRequest = false,
                )
            }
        }
        if (snapshot.textStartOffset != 0) {
            showAgentError(t("这个输入框的文字太长，请先选中一部分。", "This field is too long; select part of it first."))
            return null
        }
        if (snapshot.text.length > MAX_REWRITE_SOURCE_CHARS) {
            showAgentError(t("文字太长，请分段处理（最多 5000 字）。", "Too long; do it in parts (5,000 characters max)."))
            return null
        }
        if (snapshot.text.isBlank()) {
            showAgentError(t("输入框里还没有文字。", "There's no text yet."))
            return null
        }

        return AgentEditTarget(
            originalText = snapshot.text,
            replaceStart = snapshot.textStartOffset,
            replaceEnd = snapshot.textStartOffset + snapshot.text.length,
            restoreSelectionStart = snapshot.selectionStart,
            restoreSelectionEnd = snapshot.selectionEnd,
            selectionWasChangedForRequest = true,
        )
    }

    private fun captureEditorSnapshot(maxChars: Int): EditorSnapshot? {
        val inputConnection = currentInputConnection ?: return null
        val extracted = inputConnection.getExtractedText(
            ExtractedTextRequest().apply {
                hintMaxChars = maxChars
            },
            0,
        ) ?: return null
        val text = extracted.text?.toString() ?: return null
        val textStartOffset = extracted.startOffset.coerceAtLeast(0)
        return EditorSnapshot(
            text = text,
            textStartOffset = textStartOffset,
            selectionStart = absoluteExtractedOffset(extracted.selectionStart, textStartOffset, text.length),
            selectionEnd = absoluteExtractedOffset(extracted.selectionEnd, textStartOffset, text.length),
        )
    }

    private fun absoluteExtractedOffset(offset: Int, textStartOffset: Int, textLength: Int): Int {
        if (offset < 0) return textStartOffset + textLength
        val textEndOffset = textStartOffset + textLength
        return when (offset) {
            in textStartOffset..textEndOffset -> offset
            else -> textStartOffset + offset.coerceIn(0, textLength)
        }
    }

    private fun selectTargetText(target: AgentEditTarget): Boolean {
        val inputConnection = currentInputConnection ?: return false
        return inputConnection.setSelection(target.replaceStart, target.replaceEnd)
    }

    private fun restoreSelectionIfNeeded(target: AgentEditTarget) {
        if (!target.selectionWasChangedForRequest) return
        val inputConnection = currentInputConnection ?: return
        val snapshot = captureEditorSnapshot(MAX_REWRITE_SOURCE_CHARS + 1)
        val maxOffset = snapshot?.let { it.textStartOffset + it.text.length } ?: target.replaceEnd
        val start = target.restoreSelectionStart.coerceIn(0, maxOffset)
        val end = target.restoreSelectionEnd.coerceIn(0, maxOffset)
        inputConnection.setSelection(start, end)
    }

    private fun isTargetStillCurrent(target: AgentEditTarget): Boolean {
        val snapshot = captureEditorSnapshot(MAX_REWRITE_SOURCE_CHARS + 1) ?: return true
        val localStart = target.replaceStart - snapshot.textStartOffset
        val localEnd = target.replaceEnd - snapshot.textStartOffset
        if (localStart < 0 || localEnd > snapshot.text.length || localStart > localEnd) {
            return false
        }
        return snapshot.text.substring(localStart, localEnd) == target.originalText
    }

    private fun cancelActiveAgentForEditorChange() {
        if (!agentLoading && activeRequestTarget == null && activeReview == null) {
            if (agentError != null) {
                agentError = null
                if (activeSurface == KeyboardSurface.Review) {
                    showKeyboardPanel()
                } else {
                    renderSecondRow()
                }
            }
            return
        }
        // A running request selected the whole field: give the cursor back before the edit lands,
        // or a key or paste would replace (and backspace delete) everything.
        if (agentLoading) activeRequestTarget?.let(::restoreSelectionIfNeeded)
        requestGeneration++
        activeRequestTarget = null
        activeReview = null
        agentError = null
        agentLoading = false
        if (activeSurface == KeyboardSurface.Review) {
            showKeyboardPanel()
        } else {
            renderSecondRow()
        }
    }

    private fun startLlmRequest(
        target: AgentEditTarget,
        requestText: String,
        selectTargetForRequest: Boolean,
    ) {
        if (!isRewriteAvailable()) return
        val providerSettings = KeyboardSettings.readAgentProviderSettings(this)
        if (!providerSettings.isConfigured) {
            showAgentError(t("请先在设置里填写 API Key 和模型。", "Add your API key and model in Settings first."))
            return
        }
        if (selectTargetForRequest && !selectTargetText(target)) {
            showAgentError(t("选不中这个输入框的文字。", "Couldn't select the text in this field."))
            return
        }

        val generation = ++requestGeneration
        agentError = null
        agentLoading = true
        activeRequestTarget = target
        Log.d(TAG, "Starting rewrite request for ${requestText.length} chars")
        renderSecondRow()
        val systemPrompt = rewriteSystemPrompt()

        Thread {
            val result = runCatching {
                AgentChatClient.request(
                    providerSettings = providerSettings,
                    systemPrompt = systemPrompt,
                    userContent = requestText,
                    maxTokens = AgentChatClient.maxTokensFor(requestText),
                )
            }

            mainHandler.post {
                if (generation != requestGeneration || !isRewriteAvailable()) return@post
                agentLoading = false
                activeRequestTarget = null
                result
                    .onSuccess { content ->
                        applyLlmResult(target, content)
                    }
                    .onFailure { error ->
                        restoreSelectionIfNeeded(target)
                        showAgentError(AgentChatClient.friendlyError(error, pinyinModeEnabled))
                    }
                renderSecondRow()
            }
        }.apply {
            name = "ZnKeyboardAgentRequest"
            start()
        }
    }















    private fun rewriteSystemPrompt(): String {
        return buildList {
            add(loadPromptAsset(REWRITE_BASE_PROMPT_ASSET, FALLBACK_REWRITE_PROMPT))
            appPromptAssetFor(currentEditorInfo?.packageName)?.let { assetPath ->
                add(loadPromptAsset(assetPath, fallback = ""))
            }
            // 翻译 translates in either input mode; 润色 just polishes.
            // Last, so it overrides the language-matching rules above.
            if (rewriteTranslates) {
                val translateTarget = KeyboardSettings.readAgentTranslateTarget(this@ZnKeyboardInputMethodService)
                add(
                    loadPromptAsset(TRANSLATE_PROMPT_ASSET, fallback = "")
                        .replace(AgentDefaults.TRANSLATE_LANGUAGE_PLACEHOLDER, translateTarget.name),
                )
                add(KeyboardSettings.readTranslateStyle(this@ZnKeyboardInputMethodService).prompt)
            } else {
                add(loadPromptAsset(AgentDefaults.POLISH_PROMPT_ASSET, fallback = ""))
            }
        }
            .filter { it.isNotBlank() }
            .joinToString(separator = "\n\n---\n\n")
    }

    private fun appPromptAssetFor(packageName: String?): String? {
        val normalizedPackageName = packageName?.lowercase(Locale.US) ?: return null
        return when {
            normalizedPackageName == WHATSAPP_PACKAGE_NAME ||
                normalizedPackageName == WHATSAPP_BUSINESS_PACKAGE_NAME -> WHATSAPP_PROMPT_ASSET
            else -> null
        }
    }

    private fun loadPromptAsset(path: String, fallback: String): String {
        return runCatching {
            assets.open(path).bufferedReader(Charsets.UTF_8).use { reader ->
                reader.readText().trim()
            }
        }.getOrElse {
            fallback
        }.trim()
    }

    private fun applyLlmResult(target: AgentEditTarget, content: String) {
        val normalized = AsciiTextSanitizer.clean(content).trim()
        if (normalized.isBlank() || normalized.equals("null", ignoreCase = true)) {
            showAgentError(t("AI 没有返回结果，请再试一次。", "The AI returned nothing. Try again."))
            return
        }

        if (normalized == target.originalText.trim()) {
            restoreSelectionIfNeeded(target)
            showAgentError(
                if (rewriteTranslates) t("没有需要修改的地方。", "Nothing to change.")
                else t("这段文字已经通顺，不用修改。", "This already reads well. Nothing to change."),
            )
            return
        }

        dev.zain.znkeyboard.UsageStats.recordUse(this)
        // The model drops surrounding spaces and line breaks; keep the original's so the text fits back in.
        val leading = target.originalText.takeWhile { it.isWhitespace() }
        val trailing = target.originalText.takeLastWhile { it.isWhitespace() }
        agentError = null
        activeReview = AgentReview(
            target = target,
            replacementText = leading + normalized + trailing,
        )
        activeReview?.let(::showAgentReviewPanel)
    }

    /** Keyboard text follows the 中 / EN key, like the voice hints. */
    private fun t(chinese: String, english: String): String = if (pinyinModeEnabled) chinese else english


    private fun showAgentError(message: String) {
        agentLoading = false
        agentError = message
        Log.w(TAG, message)
        showAgentErrorPanel(message)
    }

    private fun resetAgentState(returnToKeyboard: Boolean = false) {
        requestGeneration++
        activeRequestTarget = null
        activeReview = null
        agentError = null
        agentLoading = false
        if (returnToKeyboard) {
            showKeyboardPanel()
        } else {
            renderSecondRow()
        }
    }

    private fun renderSecondRow() {
        val visible = activeSurface == KeyboardSurface.Keyboard

        keyboardView?.renderShortcutRows(
            ZnKeyboardView.ShortcutRowState(
                // Numbers and phone numbers have nothing to polish or translate, nor use for @ & % ?.
                secondRowVisible = visible && !shouldUsePhonePadMode(currentEditorInfo),
                loading = agentLoading,
                polishing = agentLoading && !rewriteTranslates,
                // Without an API key these stay tappable: a tap opens the page to add one.
                rewriteEnabled = visible && isRewriteAvailable(),
                // A password field keeps the clipboard (pasting is common) but never offers AI.
                aiVisible = !isSensitiveEditor(currentEditorInfo),
                hasText = fieldHasText,
                selection = fieldHasSelection,
            ),
        )
    }

    // What 翻译 shows: grey over an empty field, 翻译选中 over a selection. Read from the editor's
    // selection reports; a running request selects the whole field itself, so it is left out.
    private var fieldHasText = true
    private var fieldHasSelection = false

    private fun refreshTranslateState(selStart: Int, selEnd: Int) {
        if (agentLoading) return
        val ic = currentInputConnection ?: return
        val selection = selStart != selEnd
        val text = selection || pinyinComposing.isNotEmpty() ||
            !ic.getTextBeforeCursor(1, 0).isNullOrEmpty() || !ic.getTextAfterCursor(1, 0).isNullOrEmpty()
        if (text != fieldHasText || selection != fieldHasSelection) {
            fieldHasText = text
            fieldHasSelection = selection
            renderSecondRow()
        }
    }

    private fun isRewriteAvailable(): Boolean {
        return KeyboardSettings.readAgentModeEnabled(this) && !isSensitiveEditor(currentEditorInfo)
    }

    private fun isRawKeyEventEditor(info: EditorInfo?): Boolean {
        val inputType = info?.inputType ?: return false
        return (inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_NULL
    }

    private fun shouldUsePhonePadMode(info: EditorInfo?): Boolean {
        val inputType = info?.inputType ?: return false
        return when (inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_NUMBER,
            InputType.TYPE_CLASS_PHONE -> true
            else -> false
        }
    }

    /** Never learn from passwords or from fields that ask IMEs not to (e.g. incognito browsing). */
    private fun isPersonalizationAllowed(info: EditorInfo?): Boolean {
        if (isSensitiveEditor(info)) return false
        val imeOptions = info?.imeOptions ?: return true
        return imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0
    }

    private fun isSensitiveEditor(info: EditorInfo?): Boolean {
        val inputType = info?.inputType ?: return false
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (inputClass) {
            InputType.TYPE_CLASS_TEXT -> variation in setOf(
                InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            )
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    private fun resolveEnterLabel(info: EditorInfo?): String {
        val imeOptions = info?.imeOptions ?: return "Enter"
        if (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return "Enter"

        return when (imeOptions and EditorInfo.IME_MASK_ACTION) {
            // Enter and Search are icons; the rest are words, in the 中 / EN mode's language.
            EditorInfo.IME_ACTION_DONE -> t("完成", "Done")
            EditorInfo.IME_ACTION_GO -> t("前往", "Go")
            EditorInfo.IME_ACTION_NEXT -> t("下一项", "Next")
            EditorInfo.IME_ACTION_PREVIOUS -> t("上一项", "Prev")
            EditorInfo.IME_ACTION_SEARCH -> "Search"
            EditorInfo.IME_ACTION_SEND -> t("发送", "Send")
            else -> "Enter"
        }
    }

    private fun keyCodeFor(char: Char): Int? {
        return when (char.lowercaseChar()) {
            in 'a'..'z' -> KeyEvent.KEYCODE_A + (char.lowercaseChar() - 'a')
            in '0'..'9' -> KeyEvent.KEYCODE_0 + (char - '0')
            ' ' -> KeyEvent.KEYCODE_SPACE
            '\t' -> KeyEvent.KEYCODE_TAB
            '\n' -> KeyEvent.KEYCODE_ENTER
            '/' -> KeyEvent.KEYCODE_SLASH
            '\\' -> KeyEvent.KEYCODE_BACKSLASH
            ',' -> KeyEvent.KEYCODE_COMMA
            '.' -> KeyEvent.KEYCODE_PERIOD
            '-' -> KeyEvent.KEYCODE_MINUS
            '=' -> KeyEvent.KEYCODE_EQUALS
            '\'' -> KeyEvent.KEYCODE_APOSTROPHE
            ';' -> KeyEvent.KEYCODE_SEMICOLON
            '[' -> KeyEvent.KEYCODE_LEFT_BRACKET
            ']' -> KeyEvent.KEYCODE_RIGHT_BRACKET
            else -> null
        }
    }

    private fun ModifierState.toMetaState(): Int {
        var state = 0
        if (ctrl) state = state or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        if (alt) state = state or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        if (shift) state = state or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        return state
    }

    private val ModifierState.hasHardwareMeta: Boolean
        get() = ctrl || alt

    private data class EditorSnapshot(
        val text: String,
        val textStartOffset: Int,
        val selectionStart: Int,
        val selectionEnd: Int,
    )

    private data class AgentEditTarget(
        val originalText: String,
        val replaceStart: Int,
        val replaceEnd: Int,
        val restoreSelectionStart: Int,
        val restoreSelectionEnd: Int,
        val selectionWasChangedForRequest: Boolean,
    )

    private data class AgentReview(
        val target: AgentEditTarget,
        val replacementText: String,
    )

    private data class BackspaceGestureDeleteState(
        val anchorOffset: Int,
        val originalSelectionStart: Int,
        val originalSelectionEnd: Int,
        val wordSelectionStarts: List<Int>,
        val wordSelectionTexts: List<String>,
        var currentWordCount: Int = 0,
    )

    private sealed class SpaceCursorDragState {
        data class Selection(
            val anchorOffset: Int,
            val minOffset: Int,
            val maxOffset: Int,
            var currentOffset: Int,
            var lastCharacterDelta: Int = 0,
            /** Fixed end of the selection when Shift is held; null moves a plain cursor. */
            val selectionAnchor: Int? = null,
        ) : SpaceCursorDragState() {
            fun toKeyEvents() = KeyEvents(lastCharacterDelta, extendSelection = selectionAnchor != null)
        }

        data class KeyEvents(
            var lastCharacterDelta: Int = 0,
            val extendSelection: Boolean = false,
        ) : SpaceCursorDragState()
    }

    private data class ClipboardSnapshot(
        val text: String,
        val timestampMillis: Long,
        val sourcePackageName: String?,
        val sourceAppLabel: String?,
    ) {
        fun matchesClip(other: ClipboardSnapshot?): Boolean {
            return other != null &&
                text == other.text &&
                timestampMillis == other.timestampMillis
        }
    }

    private data class ClipboardSourceApp(
        val packageName: String,
        val label: String,
    )

    private data class SelectionWrapPair(
        val open: String,
        val close: String,
    )

    private enum class KeyboardSurface {
        Keyboard,
        Clipboard,
        Phrases,
        Help,
        ClipboardSearch,
        Review,
    }




    /** The clip held nothing loud enough to be speech, so it was never sent. */
    private class NoSpeechException : IOException("No speech in the recording.")





    private companion object {
        const val TAG = "ZnKeyboardAgent"
        const val READING_OFFER_DURATION_MS = 120_000L
        const val PINYIN_HINT_DURATION_MS = 2_500L
        const val CLIPBOARD_UNDO_DURATION_MS = 5_000L
        const val READING_OFFER_PREVIEW_CHARS = 60
        const val MAX_REWRITE_SOURCE_CHARS = AgentDefaults.MAX_REWRITE_SOURCE_CHARS
        const val GESTURE_DELETE_CONTEXT_CHARS = 4_096
        const val MAX_GESTURE_DELETE_WORDS = 80
        const val CURSOR_DRAG_CONTEXT_CHARS = 8_192
        const val CURSOR_DRAG_MAX_CHARS = 120
        const val TYPING_CONTEXT_CHARS = 16
        const val PINYIN_DICTIONARY_ASSET = "pinyin/dict.tsv"
        const val ENGLISH_WORDS_ASSET = "pinyin/english.txt"
        const val TRADE_WORDS_ASSET = "pinyin/trade.tsv"
        const val EVERYDAY_WORDS_ASSET = "pinyin/everyday.tsv"
        private const val PINYIN_LEARNING_SAVE_DELAY_MS = 3_000L
        const val PINYIN_LANGUAGE_MODEL_ASSET = "pinyin/lm.bin"
        const val MAX_PINYIN_PREDICTIONS = 16
        val CHINESE_PUNCTUATION = mapOf(
            ',' to "，",
            '.' to "。",
            '?' to "？",
            '!' to "！",
            ':' to "：",
            ';' to "；",
            '(' to "（",
            ')' to "）",
        )
        const val OWN_EDIT_SETTLE_MS = 1_000L
        const val DOUBLE_SPACE_PERIOD_WINDOW_MS = 700L
        const val REQUEST_TIMEOUT_MS = AgentDefaults.REQUEST_TIMEOUT_MS
        const val STROKE_ASSET = "stroke/strokes.tsv"
        const val CONNECT_TIMEOUT_MS = AgentDefaults.CONNECT_TIMEOUT_MS
        const val MIN_REWRITE_LLM_TOKENS = AgentDefaults.MIN_REWRITE_LLM_TOKENS
        const val MAX_REWRITE_LLM_TOKENS = AgentDefaults.MAX_REWRITE_LLM_TOKENS
        const val CHARS_PER_OUTPUT_TOKEN_ESTIMATE = AgentDefaults.CHARS_PER_OUTPUT_TOKEN_ESTIMATE
        const val REWRITE_TOKEN_MARGIN = AgentDefaults.REWRITE_TOKEN_MARGIN
        const val ERROR_PREVIEW_CHARS = AgentDefaults.ERROR_PREVIEW_CHARS
        const val STRUCTURED_OUTPUT_TEXT_FIELD = AgentDefaults.STRUCTURED_OUTPUT_TEXT_FIELD
        const val REWRITE_BASE_PROMPT_ASSET = AgentDefaults.REWRITE_BASE_PROMPT_ASSET
        const val WHATSAPP_PROMPT_ASSET = AgentDefaults.WHATSAPP_PROMPT_ASSET
        const val TRANSLATE_PROMPT_ASSET = AgentDefaults.TRANSLATE_PROMPT_ASSET
        const val VOICE_PROMPT_ASSET = AgentDefaults.VOICE_PROMPT_ASSET
        const val VOICE_HINT_DURATION_MS = 2_500L
        // CJK scripts start at U+2E80; text from there on is written without word spaces.
        const val CJK_START = 0x2E80
        const val WHATSAPP_PACKAGE_NAME = "com.whatsapp"
        const val WHATSAPP_BUSINESS_PACKAGE_NAME = "com.whatsapp.w4b"
        val SELECTION_WRAP_SYMBOLS = mapOf(
            "(" to SelectionWrapPair("(", ")"),
            ")" to SelectionWrapPair("(", ")"),
            "[" to SelectionWrapPair("[", "]"),
            "]" to SelectionWrapPair("[", "]"),
            "{" to SelectionWrapPair("{", "}"),
            "}" to SelectionWrapPair("{", "}"),
            "<" to SelectionWrapPair("<", ">"),
            ">" to SelectionWrapPair("<", ">"),
            "\"" to SelectionWrapPair("\"", "\""),
            "'" to SelectionWrapPair("'", "'"),
            "`" to SelectionWrapPair("`", "`"),
        )
        val FALLBACK_REWRITE_PROMPT = """
            Improve or rewrite the user's text while preserving the original meaning and tone.
            Return a valid JSON object with exactly one field, text, containing only the rewritten text. Do not include labels, explanations, or prefaces in text.
        """.trimIndent()
    }
}
