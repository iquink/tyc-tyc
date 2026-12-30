package dev.tyctyc.ime

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
import dev.tyctyc.extensions.KeyboardExtensions
import dev.tyctyc.hardware.HardwareKeyMapper
import dev.tyctyc.hardware.HardwareProfileLoader
import dev.tyctyc.hardware.KeyMapResult
import dev.tyctyc.ime.ui.KeyboardView
import dev.tyctyc.layouts.KeyAction
import dev.tyctyc.layouts.LayoutId
import dev.tyctyc.layouts.TouchFeelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * MVP-0 InputMethodService hosting the Jetpack Compose keyboard and pure-JVM hardware mapper.
 *
 * ANTI-REGRESSION (AGENTS.md):
 * Do NOT alter [onComputeInsets] or [inputConnectionQueue] wiring incidentally when making
 * layout or styling adjustments.
 */
class TycInputMethodService :
    InputMethodService(),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    override val viewModelStore: ViewModelStore = ViewModelStore()
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    // Extension seam (MVP-0 uses no-op stubs only; zero hardcoded implementations in core).
    protected val extensions: KeyboardExtensions = KeyboardExtensions.NO_OP
    protected val touchFeelConfig: TouchFeelConfig = TouchFeelConfig.DEFAULT

    private val inputConnectionQueue = InputConnectionQueue(
        connectionProvider = { currentInputConnection?.let(::AndroidInputConnectionPort) },
    )
    private val scrubEchoGuard = ScrubEchoGuard()
    private val revisionCoordinator = DuplicateRevisionCoordinator()
    private val localEditBridge = LocalEditBridge(revisionCoordinator)

    private lateinit var hardwareKeyMapper: HardwareKeyMapper

    private var shifted by mutableStateOf(false)
    private var symbolsActive by mutableStateOf(false)
    private var isSensitiveInput by mutableStateOf(false)
    private var hasClipboardText by mutableStateOf(false)
    private var fieldDuplicateState by mutableStateOf(FieldDuplicateState.EMPTY)
    private var trackedSelStart: Int = -1
    private var trackedSelEnd: Int = -1
    private var trackedCandidatesStart: Int = -1
    private var trackedCandidatesEnd: Int = -1
    private var isLandscape by mutableStateOf(false)
    private var portraitBottomNavInsetPx by mutableIntStateOf(0)
    private var liveNavBarBottomInsetPx: Int = 0
    private var hasReceivedWindowInsets: Boolean = false
    private var inputComposeView: ComposeView? = null
    private var lastLoadedProfileJson: String? = null
    private var latestInsetsBounds: KeyboardInsetsBounds = KeyboardInsetsBounds()
    private val clipboardChangedListener = ClipboardManager.OnPrimaryClipChangedListener {
        refreshClipboardAvailability()
    }

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        ImeSettingsStore.init(this)
        val initialSettings = ImeSettingsStore.settings.value
        val loaded = HardwareProfileLoader.parseAndValidate(initialSettings.hardwareProfileJson)
        lastLoadedProfileJson = initialSettings.hardwareProfileJson
        hardwareKeyMapper = HardwareKeyMapper(
            profile = loaded.profile,
            initialLayout = initialSettings.activeLayout,
            immediateAltGrTilde = initialSettings.immediateAltGrTilde,
        )
        isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        refreshPortraitBottomNavInset()
        registerClipboardListener()
        refreshClipboardAvailability()

        // BUG-01 fix: observe autoHideOnHardwareKeyboard at service level so toggling it
        // immediately calls updateInputViewShown() even while the soft keyboard is hidden.
        serviceScope.launch {
            ImeSettingsStore.settings
                .map { it.autoHideOnHardwareKeyboard }
                .distinctUntilChanged()
                .collect {
                    updateInputViewShown()
                }
        }
    }

    override fun onCreateInputView(): View {
        val decorView = window?.window?.decorView
        if (decorView != null) {
            decorView.setViewTreeLifecycleOwner(this)
            decorView.setViewTreeViewModelStoreOwner(this)
            decorView.setViewTreeSavedStateRegistryOwner(this)
        }

        val composeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val settings by ImeSettingsStore.settings.collectAsState()
                val sensitiveNow = isSensitiveInput || settings.hostFlagSecureActive

                // Refresh real IME preview only on mode/limit/visibility/security/orientation changes
                // (never on verticalScroll frames or pure visual styling changes).
                LaunchedEffect(
                    settings.duplicateTextMode,
                    settings.duplicateVisibleCharsLimit,
                    settings.duplicateWindowLimitChars,
                    settings.fieldDuplicateEnabled,
                    settings.landscapeSplitEnabled,
                    settings.enableDirectDuplicateEdit,
                    settings.hostFlagSecureActive,
                    isLandscape,
                ) {
                    refreshFieldPreviewBestEffort()
                }

                KeyboardView(
                    layoutId = settings.activeLayout,
                    shifted = shifted,
                    symbolsActive = symbolsActive,
                    isLandscape = isLandscape,
                    splitEnabled = settings.landscapeSplitEnabled,
                    fieldDuplicateEnabled = settings.fieldDuplicateEnabled,
                    isSensitiveInput = sensitiveNow,
                    fieldPreviewText = if (sensitiveNow) "" else fieldDuplicateState.text,
                    fieldDuplicateState = if (sensitiveNow) FieldDuplicateState.EMPTY else fieldDuplicateState,
                    directDuplicateEditEnabled = !sensitiveNow && settings.enableDirectDuplicateEdit,
                    hasClipboardText = !sensitiveNow && hasClipboardText,
                    splitLayoutConfig = settings.splitLayoutConfig,
                    duplicateFontSizeSp = settings.duplicateFontSizeSp,
                    duplicateTextMode = settings.duplicateTextMode,
                    duplicateVisibleCharsLimit = settings.duplicateVisibleCharsLimit,
                    bottomNavInsetPx = portraitBottomNavInsetPx,
                    touchFeel = touchFeelConfig,
                    onKeyAction = ::handleSoftKeyAction,
                    onTapDuplicateOffset = ::handleTapInDuplicateSlot,
                    onSelectRange = ::handleSelectRangeInDuplicateSlot,
                    onSelectAll = ::handleSelectAll,
                    onPasteClipboard = ::handlePasteClipboard,
                    onCopySelection = ::handleCopySelection,
                    onCutSelection = ::handleCutSelection,
                    onClearAll = ::handleClearAll,
                    onInsetsBoundsChanged = { bounds ->
                        latestInsetsBounds = bounds
                        refreshPortraitBottomNavInset()
                    },
                )
            }
        }

        ViewCompat.setOnApplyWindowInsetsListener(composeView) { _, insets ->
            hasReceivedWindowInsets = true
            liveNavBarBottomInsetPx = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            refreshPortraitBottomNavInset()
            insets
        }
        composeView.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    refreshPortraitBottomNavInset()
                    ViewCompat.requestApplyInsets(v)
                }

                override fun onViewDetachedFromWindow(v: View) = Unit
            },
        )
        inputComposeView = composeView
        refreshPortraitBottomNavInset()
        return composeView
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        syncHardwareProfileIfChanged()
        trackedSelStart = attribute?.initialSelStart ?: -1
        trackedSelEnd = attribute?.initialSelEnd ?: -1
        trackedCandidatesStart = -1
        trackedCandidatesEnd = -1
        resetDuplicateSyncState()
        updateSensitivity(attribute)
    }

    override fun onStartInputView(editorInfo: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(editorInfo, restarting)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        refreshPortraitBottomNavInset()
        inputComposeView?.let(ViewCompat::requestApplyInsets)
        syncHardwareProfileIfChanged()
        // Reset echo guard and advance field generation on field view start.
        resetDuplicateSyncState()
        updateSensitivity(editorInfo)
        refreshClipboardAvailability()
        refreshFieldPreviewBestEffort(source = DuplicateSyncSource.PREVIEW_REFRESH)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        resetDuplicateSyncState()
    }

    override fun onFinishInput() {
        super.onFinishInput()
        inputConnectionQueue.clearPending()
        hardwareKeyMapper.resetTracking()
        resetDuplicateSyncState()
        trackedSelStart = -1
        trackedSelEnd = -1
        trackedCandidatesStart = -1
        trackedCandidatesEnd = -1
        isSensitiveInput = false
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(
            oldSelStart,
            oldSelEnd,
            newSelStart,
            newSelEnd,
            candidatesStart,
            candidatesEnd,
        )
        val sensitiveNow = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive
        if (sensitiveNow) {
            resetDuplicateSyncState()
            return
        }
        if (scrubEchoGuard.shouldIgnoreEcho(newSelStart, newSelEnd, SystemClock.uptimeMillis())) {
            return
        }
        trackedSelStart = newSelStart
        trackedSelEnd = newSelEnd
        trackedCandidatesStart = candidatesStart
        trackedCandidatesEnd = candidatesEnd
        refreshFieldPreviewBestEffort(source = DuplicateSyncSource.SELECTION_ECHO)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        hasReceivedWindowInsets = false
        liveNavBarBottomInsetPx = 0
        refreshPortraitBottomNavInset()
        inputComposeView?.let(ViewCompat::requestApplyInsets)
        updateInputViewShown()
    }

    /**
     * BUG-01 fix: delegates to [HardwareKeyboardVisibilityPolicy] so disabling
     * `autoHideOnHardwareKeyboard` keeps the soft keyboard available even when a physical
     * keyboard is connected (overriding AOSP's default `super.onEvaluateInputViewShown() == false`).
     */
    override fun onEvaluateInputViewShown(): Boolean {
        val settings = ImeSettingsStore.settings.value
        val config = resources.configuration
        val hasHardwareKeyboard = config.keyboard != Configuration.KEYBOARD_NOKEYS &&
            config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
        return HardwareKeyboardVisibilityPolicy.shouldShowInputView(
            autoHideOnHardwareKeyboard = settings.autoHideOnHardwareKeyboard,
            hasHardwareKeyboard = hasHardwareKeyboard,
            superResult = super.onEvaluateInputViewShown(),
        )
    }

    /**
     * ANTI-REGRESSION (AGENTS.md):
     * Delegated strictly to [ImeInsetsCalculator]; do not modify during layout edits.
     */
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val decorHeight = window?.window?.decorView?.height ?: 0
        ImeInsetsCalculator.apply(
            bounds = latestInsetsBounds,
            outInsets = outInsets,
            windowHeightPx = decorHeight,
        )
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (handleHardwareKeyEvent(event)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (handleHardwareKeyEvent(event)) return true
        return super.onKeyUp(keyCode, event)
    }

    override fun onDestroy() {
        unregisterClipboardListener()
        serviceScope.cancel()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        viewModelStore.clear()
        super.onDestroy()
    }

    private fun handleSoftKeyAction(action: KeyAction) {
        when (action) {
            is KeyAction.Character -> {
                val out = action.output(shifted)
                val appliedLocally = applyLocalCommitIfEnabled(out)
                inputConnectionQueue.commitText(out)
                if (shifted && !symbolsActive) {
                    shifted = false
                }
                if (!appliedLocally) {
                    refreshFieldPreviewBestEffort()
                }
            }

            KeyAction.Shift -> {
                shifted = !shifted
            }

            KeyAction.Backspace -> {
                val appliedLocally = applyLocalDeleteIfEnabled()
                inputConnectionQueue.deleteBackward()
                if (!appliedLocally) {
                    refreshFieldPreviewBestEffort()
                }
            }

            KeyAction.Enter -> {
                val isMultiLine = ((currentInputEditorInfo?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
                val appliedLocally = if (isMultiLine) applyLocalCommitIfEnabled("\n") else false
                inputConnectionQueue.performEnter(currentInputEditorInfo)
                if (!appliedLocally) {
                    refreshFieldPreviewBestEffort()
                }
            }

            KeyAction.Space -> {
                val appliedLocally = applyLocalCommitIfEnabled(" ")
                inputConnectionQueue.commitText(" ")
                if (!appliedLocally) {
                    refreshFieldPreviewBestEffort()
                }
            }

            KeyAction.SwitchLayout -> {
                val next = ImeSettingsStore.settings.value.activeLayout.next()
                switchActiveLayout(next)
            }

            KeyAction.ToggleSymbols -> {
                symbolsActive = !symbolsActive
                shifted = false
            }
        }
    }

    private fun handleHardwareKeyEvent(androidEvent: KeyEvent): Boolean {
        syncHardwareProfileIfChanged()
        val settings = ImeSettingsStore.settings.value
        hardwareKeyMapper.setLayout(settings.activeLayout)
        hardwareKeyMapper.setImmediateAltGrTilde(settings.immediateAltGrTilde)

        val hwEvent = AndroidKeyEventAdapter.fromAndroid(androidEvent)
        val result = hardwareKeyMapper.handle(hwEvent)

        val sensitiveNow = SecurityPolicy.isSensitiveInput(
            editorInfo = currentInputEditorInfo,
            isWindowSecure = SecurityPolicy.isWindowFlagSecure(window?.window),
            hostFlagSecureActive = settings.hostFlagSecureActive,
        )

        val outcomeLabel = when (result) {
            is KeyMapResult.CommitText -> "Commit('${result.text}')"
            is KeyMapResult.SwitchLayout -> "SwitchLayout(${result.newLayout.shortLabel})"
            KeyMapResult.ConsumeNoOp -> "ConsumeNoOp"
            KeyMapResult.PassThrough -> "PassThrough"
        }

        // Hard security rule (AGENTS.md): KeyEventLogBuffer drops everything when sensitiveNow == true.
        KeyEventLogBuffer.record(
            entry = KeyEventLogEntry(
                timestampMs = SystemClock.uptimeMillis(),
                source = "IME",
                action = hwEvent.action.name,
                keyName = hwEvent.keyCode.name,
                rawKeyCode = hwEvent.rawAndroidKeyCode,
                modifiersSummary = AndroidKeyEventAdapter.formatModifiers(hwEvent.modifiers),
                outcome = outcomeLabel,
            ),
            isSensitive = sensitiveNow,
        )

        return when (result) {
            is KeyMapResult.CommitText -> {
                val appliedLocally = if (!sensitiveNow) applyLocalCommitIfEnabled(result.text) else false
                inputConnectionQueue.commitText(result.text)
                if (!appliedLocally) {
                    refreshFieldPreviewBestEffort()
                }
                true
            }

            is KeyMapResult.SwitchLayout -> {
                switchActiveLayout(result.newLayout)
                true
            }

            KeyMapResult.ConsumeNoOp -> true
            KeyMapResult.PassThrough -> false
        }
    }

    private fun switchActiveLayout(next: LayoutId) {
        inputConnectionQueue.finishComposing()
        hardwareKeyMapper.setLayout(next)
        ImeSettingsStore.update { it.copy(activeLayout = next) }
        shifted = false
    }

    private fun refreshPortraitBottomNavInset() {
        val decorHeight = window?.window?.decorView?.height ?: 0
        val alreadyInsetByWindowPx = if (decorHeight > 0 && latestInsetsBounds.contentBottomPx > 0) {
            (decorHeight - latestInsetsBounds.contentBottomPx).coerceAtLeast(0)
        } else {
            0
        }
        val windowMetricsNavBottom = readWindowMetricsNavBarBottomPx()
        val resourceFallback = readSystemNavBarHeightFallbackPx()
        val resolved = ImeInsetsCalculator.resolvePortraitBottomNavInsetPx(
            isLandscape = isLandscape,
            windowInsetNavBottomPx = liveNavBarBottomInsetPx,
            windowMetricsNavBottomPx = windowMetricsNavBottom,
            hasReceivedWindowInsets = hasReceivedWindowInsets,
            resourceFallbackNavHeightPx = resourceFallback,
            alreadyInsetByWindowPx = alreadyInsetByWindowPx,
        )
        if (portraitBottomNavInsetPx != resolved) {
            portraitBottomNavInsetPx = resolved
        }
    }

    private fun readWindowMetricsNavBarBottomPx(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return 0
        return try {
            val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return 0
            wm.currentWindowMetrics.windowInsets
                .getInsets(WindowInsets.Type.navigationBars())
                .bottom
                .coerceAtLeast(0)
        } catch (_: Throwable) {
            0
        }
    }

    private fun readSystemNavBarHeightFallbackPx(): Int {
        return try {
            val resId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
            if (resId > 0) resources.getDimensionPixelSize(resId).coerceAtLeast(0) else 0
        } catch (_: Throwable) {
            0
        }
    }

    private fun syncHardwareProfileIfChanged() {
        val currentJson = ImeSettingsStore.settings.value.hardwareProfileJson
        if (currentJson != lastLoadedProfileJson) {
            val loaded = HardwareProfileLoader.parseAndValidate(currentJson)
            lastLoadedProfileJson = currentJson
            hardwareKeyMapper.updateProfile(loaded.profile)
        }
    }

    private fun updateSensitivity(editorInfo: EditorInfo?) {
        val settings = ImeSettingsStore.settings.value
        isSensitiveInput = SecurityPolicy.isSensitiveInput(
            editorInfo = editorInfo,
            isWindowSecure = SecurityPolicy.isWindowFlagSecure(window?.window),
            hostFlagSecureActive = settings.hostFlagSecureActive,
        )
        if (isSensitiveInput) {
            resetDuplicateSyncState()
        }
    }

    private fun resetDuplicateSyncState() {
        val sensitiveNow = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive
        if (sensitiveNow) {
            hasClipboardText = false
        }
        scrubEchoGuard.resetForFieldChange()
        fieldDuplicateState = localEditBridge.reset(isSensitive = sensitiveNow)
    }

    private fun isDirectDuplicateEditActive(): Boolean {
        val settings = ImeSettingsStore.settings.value
        val sensitiveNow = isSensitiveInput || settings.hostFlagSecureActive
        return !sensitiveNow &&
            settings.enableDirectDuplicateEdit &&
            isLandscape &&
            settings.landscapeSplitEnabled &&
            settings.fieldDuplicateEnabled
    }

    private fun applyLocalCommitIfEnabled(text: String): Boolean {
        if (!isDirectDuplicateEditActive()) return false
        val mutation = localEditBridge.applyLocalCommit(textToInsert = text, isSensitive = false) ?: return false
        fieldDuplicateState = mutation.state
        if (mutation.documentSelStart >= 0 && mutation.documentSelEnd >= 0) {
            trackedSelStart = mutation.documentSelStart
            trackedSelEnd = mutation.documentSelEnd
            scrubEchoGuard.onTargetDispatched(
                targetOffset = mutation.documentSelEnd,
                nowMs = SystemClock.uptimeMillis(),
                revision = mutation.revision,
            )
            return true
        }
        return false
    }

    private fun applyLocalDeleteIfEnabled(): Boolean {
        if (!isDirectDuplicateEditActive()) return false
        val mutation = localEditBridge.applyLocalDelete(backwardCodePoints = 1, isSensitive = false) ?: return false
        fieldDuplicateState = mutation.state
        if (mutation.documentSelStart >= 0 && mutation.documentSelEnd >= 0) {
            trackedSelStart = mutation.documentSelStart
            trackedSelEnd = mutation.documentSelEnd
            scrubEchoGuard.onTargetDispatched(
                targetOffset = mutation.documentSelEnd,
                nowMs = SystemClock.uptimeMillis(),
                revision = mutation.revision,
            )
            return true
        }
        return false
    }

    private fun handleTapInDuplicateSlot(localOffset: Int) {
        val settings = ImeSettingsStore.settings.value
        val sensitiveNow = isSensitiveInput || settings.hostFlagSecureActive
        if (sensitiveNow) return
        if (!isDirectDuplicateEditActive() && !fieldDuplicateState.hasSelectionRange) return
        val mutation = localEditBridge.applyLocalTapSelection(
            localOffset = localOffset,
            isSensitive = false,
        ) ?: return
        val setSelOp = mutation.operation as? LocalEditOp.SetSelection ?: return
        fieldDuplicateState = mutation.state

        val targetOffset = setSelOp.documentEnd
        scrubEchoGuard.onBatchEnqueued()
        inputConnectionQueue.enqueue { ic ->
            try {
                if (isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive) return@enqueue
                if (!revisionCoordinator.canApply(mutation.fieldGeneration, mutation.revision)) return@enqueue

                ic.finishComposingText()
                val rawIc = currentInputConnection
                if (rawIc != null && rawIc.setSelection(targetOffset, targetOffset)) {
                    trackedSelStart = targetOffset
                    trackedSelEnd = targetOffset
                    scrubEchoGuard.onTargetDispatched(
                        targetOffset = targetOffset,
                        nowMs = SystemClock.uptimeMillis(),
                        revision = mutation.revision,
                    )
                } else {
                    scrubEchoGuard.onFallbackDispatched(
                        nowMs = SystemClock.uptimeMillis(),
                        revision = mutation.revision,
                    )
                }
            } finally {
                scrubEchoGuard.onBatchCompleted()
            }
        }
    }

    private fun handleSelectRangeInDuplicateSlot(localStart: Int, localEnd: Int) {
        val settings = ImeSettingsStore.settings.value
        val sensitiveNow = isSensitiveInput || settings.hostFlagSecureActive
        if (sensitiveNow || !isLandscape || !settings.landscapeSplitEnabled || !settings.fieldDuplicateEnabled) {
            return
        }
        val mutation = localEditBridge.applyLocalSelectionRange(
            start = localStart,
            end = localEnd,
            isSensitive = false,
        ) ?: return
        val setSelOp = mutation.operation as? LocalEditOp.SetSelection ?: return
        fieldDuplicateState = mutation.state

        val docStart = setSelOp.documentStart
        val docEnd = setSelOp.documentEnd
        scrubEchoGuard.onBatchEnqueued()
        inputConnectionQueue.enqueue { ic ->
            try {
                if (isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive) return@enqueue
                if (!revisionCoordinator.canApply(mutation.fieldGeneration, mutation.revision)) return@enqueue

                ic.finishComposingText()
                val rawIc = currentInputConnection
                if (rawIc != null && rawIc.setSelection(docStart, docEnd)) {
                    trackedSelStart = docStart
                    trackedSelEnd = docEnd
                    scrubEchoGuard.onSelectionDispatched(
                        selStart = docStart,
                        selEnd = docEnd,
                        nowMs = SystemClock.uptimeMillis(),
                        revision = mutation.revision,
                    )
                } else {
                    scrubEchoGuard.onFallbackDispatched(
                        nowMs = SystemClock.uptimeMillis(),
                        revision = mutation.revision,
                    )
                }
            } finally {
                scrubEchoGuard.onBatchCompleted()
            }
        }
    }

    private fun handleSelectAll() {
        val sensitiveNow = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive
        if (sensitiveNow) return
        val stateSnapshot = fieldDuplicateState

        SelectionActionHelper.performSelectAll(
            state = stateSnapshot,
            isSensitive = false,
            selectAll = {
                if (isDirectDuplicateEditActive()) {
                    localEditBridge.applyLocalSelectAll(isSensitive = false)?.let { mutation ->
                        fieldDuplicateState = mutation.state
                    }
                }
                scrubEchoGuard.onBatchEnqueued()
                inputConnectionQueue.enqueue { ic ->
                    try {
                        if (isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive) return@enqueue
                        ic.finishComposingText()
                        val rawIc = currentInputConnection
                        val selectedByAction = rawIc?.performContextMenuAction(android.R.id.selectAll) == true
                        if (!selectedByAction && rawIc != null) {
                            val req = ExtractedTextRequest().apply {
                                hintMaxChars = FieldDuplicateSync.FULL_TEXT_MAX_CHARS
                                hintMaxLines = 500
                            }
                            val fullLen = rawIc.getExtractedText(req, 0)?.text?.length
                                ?: stateSnapshot.text.length
                            if (fullLen > 0) {
                                rawIc.setSelection(0, fullLen)
                                trackedSelStart = 0
                                trackedSelEnd = fullLen
                            }
                        }
                        scrubEchoGuard.onFallbackDispatched(SystemClock.uptimeMillis())
                    } finally {
                        scrubEchoGuard.onBatchCompleted()
                    }
                }
                refreshFieldPreviewBestEffort(source = DuplicateSyncSource.PREVIEW_REFRESH)
            },
        )
    }

    private fun handlePasteClipboard() {
        val sensitiveNow = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive
        if (sensitiveNow) return

        SelectionActionHelper.performPaste(
            isSensitive = false,
            readClipboardText = ::readClipboardPlainText,
            commitText = { pastedText ->
                val appliedLocally = applyLocalCommitIfEnabled(pastedText)
                inputConnectionQueue.commitText(pastedText)
                if (!appliedLocally) {
                    refreshFieldPreviewBestEffort()
                }
            },
        )
    }

    private fun handleCopySelection() {
        val sensitiveNow = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive
        if (sensitiveNow) return
        val stateSnapshot = fieldDuplicateState

        inputConnectionQueue.enqueue { ic ->
            if (isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive) return@enqueue
            val copied = SelectionActionHelper.performCopy(
                state = stateSnapshot,
                isSensitive = false,
                readFallbackSelected = { ic.getSelectedText(0) },
                writeToClipboard = ::writeClipboardPlainText,
            )
            if (copied) {
                refreshClipboardAvailability()
            }
        }
    }

    private fun handleCutSelection() {
        val sensitiveNow = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive
        if (sensitiveNow) return
        val stateSnapshot = fieldDuplicateState

        scrubEchoGuard.onBatchEnqueued()
        inputConnectionQueue.enqueue { ic ->
            try {
                if (isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive) return@enqueue
                val cutSucceeded = SelectionActionHelper.performCut(
                    state = stateSnapshot,
                    isSensitive = false,
                    readFallbackSelected = { ic.getSelectedText(0) },
                    writeToClipboard = ::writeClipboardPlainText,
                    deleteSelection = {
                        if (isDirectDuplicateEditActive()) {
                            localEditBridge.applyLocalDelete(isSensitive = false)?.let { mutation ->
                                fieldDuplicateState = mutation.state
                            }
                        }
                        deleteSelectedRangeInternal(ic)
                    },
                )
                if (cutSucceeded) {
                    refreshClipboardAvailability()
                }
            } finally {
                scrubEchoGuard.onBatchCompleted()
            }
        }
        refreshFieldPreviewBestEffort()
    }

    private fun handleClearAll() {
        val sensitiveNow = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive
        if (sensitiveNow) return
        val stateSnapshot = fieldDuplicateState

        SelectionActionHelper.performClear(
            state = stateSnapshot,
            isSensitive = false,
            confirmed = true,
            clearAll = {
                val appliedLocally = if (isDirectDuplicateEditActive()) {
                    localEditBridge.applyLocalClear(confirmed = true, isSensitive = false)?.let { mutation ->
                        fieldDuplicateState = mutation.state
                        trackedSelStart = 0
                        trackedSelEnd = 0
                        scrubEchoGuard.onTargetDispatched(
                            targetOffset = 0,
                            nowMs = SystemClock.uptimeMillis(),
                            revision = mutation.revision,
                        )
                        true
                    } ?: false
                } else {
                    false
                }

                scrubEchoGuard.onBatchEnqueued()
                inputConnectionQueue.enqueue { ic ->
                    try {
                        if (isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive) return@enqueue
                        ic.beginBatchEdit()
                        try {
                            ic.finishComposingText()
                            val rawIc = currentInputConnection
                            val selectedAll = rawIc?.performContextMenuAction(android.R.id.selectAll) == true
                            if (selectedAll) {
                                ic.commitText("", 1)
                            } else {
                                val req = ExtractedTextRequest().apply {
                                    hintMaxChars = FieldDuplicateSync.FULL_TEXT_MAX_CHARS
                                    hintMaxLines = 500
                                }
                                val extractedLen = rawIc?.getExtractedText(req, 0)?.text?.length
                                if (rawIc != null && extractedLen != null && extractedLen > 0 && rawIc.setSelection(0, extractedLen)) {
                                    ic.commitText("", 1)
                                } else {
                                    val beforeLen = ic.getTextBeforeCursor(FieldDuplicateSync.FULL_TEXT_MAX_CHARS, 0)?.length ?: 0
                                    val afterLen = ic.getTextAfterCursor(FieldDuplicateSync.FULL_TEXT_MAX_CHARS, 0)?.length ?: 0
                                    if (beforeLen > 0 || afterLen > 0) {
                                        ic.deleteSurroundingText(beforeLen, afterLen)
                                    }
                                }
                            }
                            trackedSelStart = 0
                            trackedSelEnd = 0
                            scrubEchoGuard.onTargetDispatched(0, SystemClock.uptimeMillis())
                        } finally {
                            ic.endBatchEdit()
                        }
                    } finally {
                        scrubEchoGuard.onBatchCompleted()
                    }
                }
                if (!appliedLocally) {
                    refreshFieldPreviewBestEffort()
                }
            },
        )
    }

    private fun deleteSelectedRangeInternal(ic: InputConnectionPort) {
        ic.beginBatchEdit()
        try {
            ic.finishComposingText()
            val collapsedPos = if (trackedSelStart >= 0 && trackedSelEnd >= 0) {
                minOf(trackedSelStart, trackedSelEnd)
            } else {
                -1
            }
            if (!ic.commitText("", 1)) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            }
            if (collapsedPos >= 0) {
                trackedSelStart = collapsedPos
                trackedSelEnd = collapsedPos
                scrubEchoGuard.onTargetDispatched(collapsedPos, SystemClock.uptimeMillis())
            } else {
                scrubEchoGuard.onFallbackDispatched(SystemClock.uptimeMillis())
            }
        } finally {
            ic.endBatchEdit()
        }
    }

    private fun registerClipboardListener() {
        try {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            clipboard.addPrimaryClipChangedListener(clipboardChangedListener)
        } catch (_: Throwable) {
            // Ignore restricted clipboard access.
        }
    }

    private fun unregisterClipboardListener() {
        try {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            clipboard.removePrimaryClipChangedListener(clipboardChangedListener)
        } catch (_: Throwable) {
            // Ignore cleanup failures.
        }
    }

    /**
     * Checks clipboard metadata (`hasPrimaryClip` / MIME type) without reading clipboard content.
     * Strictly forced to `false` when sensitive input (password / FLAG_SECURE) is active.
     */
    private fun refreshClipboardAvailability() {
        val sensitiveNow = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive
        if (sensitiveNow) {
            hasClipboardText = false
            return
        }
        hasClipboardText = try {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
            val desc = clipboard?.primaryClipDescription
            clipboard != null && clipboard.hasPrimaryClip() && desc != null && (
                desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
                    desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
                )
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Reads plain text from system ClipboardManager without logging any text content.
     * Strictly blocked when sensitive input (password / FLAG_SECURE) is active.
     */
    private fun readClipboardPlainText(): String? {
        if (isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive) return null
        return try {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
            if (!clipboard.hasPrimaryClip()) return null
            clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Writes plain text to system ClipboardManager without logging any text content.
     * Strictly blocked when sensitive input (password / FLAG_SECURE) is active.
     */
    private fun writeClipboardPlainText(text: String): Boolean {
        if (text.isEmpty()) return false
        if (isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive) return false
        return try {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            clipboard.setPrimaryClip(ClipData.newPlainText("tyc-tyc", text))
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun refreshFieldPreviewBestEffort(
        source: DuplicateSyncSource = DuplicateSyncSource.PREVIEW_REFRESH,
    ) {
        val settings = ImeSettingsStore.settings.value
        val sensitiveNow = isSensitiveInput || settings.hostFlagSecureActive
        if (sensitiveNow || !isLandscape || !settings.landscapeSplitEnabled || !settings.fieldDuplicateEnabled) {
            if (sensitiveNow) {
                resetDuplicateSyncState()
            } else {
                fieldDuplicateState = localEditBridge.reset(isSensitive = false)
            }
            return
        }

        val modeSnapshot = settings.duplicateTextMode
        val limitSnapshot = settings.duplicateWindowLimitChars
        val visibleLimitSnapshot = settings.duplicateVisibleCharsLimit
        val refreshGen = revisionCoordinator.fieldGeneration
        val refreshRev = revisionCoordinator.nextRevision(source)

        inputConnectionQueue.enqueue { ic ->
            if (isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive) {
                resetDuplicateSyncState()
                return@enqueue
            }
            if (!revisionCoordinator.canApply(refreshGen, refreshRev)) {
                return@enqueue
            }

            // Snapshot selection/composing/windowOrigin inside FIFO queue so preview never lags
            // behind setSelection and keeps the active windowOrigin anchored across syncs.
            val selStartSnapshot = trackedSelStart
            val selEndSnapshot = trackedSelEnd
            val compStartSnapshot = trackedCandidatesStart
            val compEndSnapshot = trackedCandidatesEnd
            val currentOriginSnapshot = localEditBridge.windowOrigin
            val preserveOriginSnapshot = ImeSettingsStore.settings.value.enableDirectDuplicateEdit

            val nextState = FieldDuplicateSync.loadSnapshot(
                mode = modeSnapshot,
                windowLimitChars = limitSnapshot,
                rawSelStart = selStartSnapshot,
                rawSelEnd = selEndSnapshot,
                composingStart = compStartSnapshot,
                composingEnd = compEndSnapshot,
                isSensitive = false,
                visibleCharsLimit = visibleLimitSnapshot,
                previousWindowOrigin = currentOriginSnapshot,
                preserveWindowOrigin = preserveOriginSnapshot,
                readExtractedFullText = {
                    val req = ExtractedTextRequest().apply {
                        hintMaxChars = FieldDuplicateSync.FULL_TEXT_MAX_CHARS
                        hintMaxLines = 500
                    }
                    currentInputConnection?.getExtractedText(req, 0)?.text?.toString()
                        ?: ic.getExtractedTextText()
                },
                readSurrounding = { beforeChars, afterChars ->
                    Triple(
                        ic.getTextBeforeCursor(beforeChars, 0),
                        ic.getSelectedText(0),
                        ic.getTextAfterCursor(afterChars, 0),
                    )
                },
            )

            val sensitiveNowInside = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive
            val reconciled = localEditBridge.reconcileRemoteSnapshot(
                remoteState = nextState,
                candidateGeneration = refreshGen,
                candidateRevision = refreshRev,
                source = source,
                isSensitive = sensitiveNowInside,
            )
            if (reconciled.accepted) {
                fieldDuplicateState = reconciled.state
            } else if (sensitiveNowInside) {
                fieldDuplicateState = reconciled.state
            }
        }
    }
}
