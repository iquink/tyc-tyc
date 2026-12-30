package dev.tyctyc.ime

import android.content.ClipData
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
    private var selectionModeActive by mutableStateOf(false)
    private var selectionAnchor: Int? = null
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
                    selectionModeActive = !sensitiveNow && selectionModeActive,
                    directDuplicateEditEnabled = !sensitiveNow && settings.enableDirectDuplicateEdit,
                    splitLayoutConfig = settings.splitLayoutConfig,
                    duplicateFontSizeSp = settings.duplicateFontSizeSp,
                    duplicateTextMode = settings.duplicateTextMode,
                    duplicateVisibleCharsLimit = settings.duplicateVisibleCharsLimit,
                    bottomNavInsetPx = portraitBottomNavInsetPx,
                    touchFeel = touchFeelConfig,
                    onKeyAction = ::handleSoftKeyAction,
                    onMoveCursorLeft = { handleDuplicateNavigationSteps(-1) },
                    onMoveCursorRight = { handleDuplicateNavigationSteps(1) },
                    onScrubCursorSteps = ::handleDuplicateNavigationSteps,
                    onScrubStateChanged = ::handleScrubStateChanged,
                    onTapDuplicateOffset = ::handleTapInDuplicateSlot,
                    onToggleSelectionMode = ::toggleSelectionMode,
                    onCopySelection = ::handleCopySelection,
                    onCutSelection = ::handleCutSelection,
                    onDeleteSelection = ::handleDeleteSelection,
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
        // Preserve directed anchor/activeEnd if host editor normalized a backward or forward selection.
        val anchor = selectionAnchor
        if (selectionModeActive && anchor != null) {
            val minSel = minOf(newSelStart, newSelEnd)
            val maxSel = maxOf(newSelStart, newSelEnd)
            when {
                anchor == maxSel && minSel < maxSel -> {
                    trackedSelStart = maxSel
                    trackedSelEnd = minSel
                }
                anchor == minSel && minSel < maxSel -> {
                    trackedSelStart = minSel
                    trackedSelEnd = maxSel
                }
                else -> {
                    trackedSelStart = newSelStart
                    trackedSelEnd = newSelEnd
                }
            }
        } else {
            if (newSelStart == newSelEnd) {
                selectionAnchor = null
            }
            trackedSelStart = newSelStart
            trackedSelEnd = newSelEnd
        }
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
        serviceScope.cancel()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        viewModelStore.clear()
        super.onDestroy()
    }

    private fun handleSoftKeyAction(action: KeyAction) {
        when (action) {
            is KeyAction.Character -> {
                clearSelectionMode()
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
                clearSelectionMode()
                val appliedLocally = applyLocalDeleteIfEnabled()
                inputConnectionQueue.deleteBackward()
                if (!appliedLocally) {
                    refreshFieldPreviewBestEffort()
                }
            }

            KeyAction.Enter -> {
                clearSelectionMode()
                val isMultiLine = ((currentInputEditorInfo?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
                val appliedLocally = if (isMultiLine) applyLocalCommitIfEnabled("\n") else false
                inputConnectionQueue.performEnter(currentInputEditorInfo)
                if (!appliedLocally) {
                    refreshFieldPreviewBestEffort()
                }
            }

            KeyAction.Space -> {
                clearSelectionMode()
                val appliedLocally = applyLocalCommitIfEnabled(" ")
                inputConnectionQueue.commitText(" ")
                if (!appliedLocally) {
                    refreshFieldPreviewBestEffort()
                }
            }

            KeyAction.SwitchLayout -> {
                clearSelectionMode()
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
                clearSelectionMode()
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
        clearSelectionMode()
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
        if (!isDirectDuplicateEditActive()) return
        clearSelectionMode()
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

    private fun clearSelectionMode() {
        selectionModeActive = false
        selectionAnchor = null
    }

    private fun toggleSelectionMode() {
        val sensitiveNow = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive
        if (sensitiveNow) {
            clearSelectionMode()
            return
        }
        if (selectionModeActive) {
            clearSelectionMode()
        } else {
            selectionModeActive = true
            selectionAnchor = if (trackedSelStart >= 0) trackedSelStart else null
        }
    }

    private fun handleCopySelection() {
        val sensitiveNow = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive
        if (sensitiveNow) return
        val stateSnapshot = fieldDuplicateState

        inputConnectionQueue.enqueue { ic ->
            if (isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive) return@enqueue
            SelectionActionHelper.performCopy(
                state = stateSnapshot,
                isSensitive = false,
                readFallbackSelected = { ic.getSelectedText(0) },
                writeToClipboard = ::writeClipboardPlainText,
            )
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
                    deleteSelection = { deleteSelectedRangeInternal(ic) },
                )
                if (cutSucceeded) {
                    clearSelectionMode()
                }
            } finally {
                scrubEchoGuard.onBatchCompleted()
            }
        }
        refreshFieldPreviewBestEffort()
    }

    private fun handleDeleteSelection() {
        val sensitiveNow = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive
        if (sensitiveNow) return
        val stateSnapshot = fieldDuplicateState
        val hasTrackedRange = trackedSelStart >= 0 && trackedSelEnd >= 0 && trackedSelStart != trackedSelEnd

        scrubEchoGuard.onBatchEnqueued()
        inputConnectionQueue.enqueue { ic ->
            try {
                if (isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive) return@enqueue
                val deleted = SelectionActionHelper.performDelete(
                    state = stateSnapshot,
                    hasTrackedSelectionRange = hasTrackedRange,
                    isSensitive = false,
                    deleteSelection = { deleteSelectedRangeInternal(ic) },
                )
                if (deleted) {
                    clearSelectionMode()
                }
            } finally {
                scrubEchoGuard.onBatchCompleted()
            }
        }
        refreshFieldPreviewBestEffort()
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

    private fun handleDuplicateNavigationSteps(steps: Int) {
        if (steps == 0) return
        val sensitiveNow = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive
        if (sensitiveNow) return

        // Extend selection from current anchor when SEL mode is active OR Shift + ←/→ is held/toggled.
        if (selectionModeActive || shifted) {
            extendSelectionBySteps(steps)
        } else {
            scrubCursorBySteps(steps)
        }
    }

    private fun extendSelectionBySteps(steps: Int) {
        if (steps == 0) return
        val settings = ImeSettingsStore.settings.value
        val sensitiveNow = isSensitiveInput || settings.hostFlagSecureActive
        if (sensitiveNow) return

        val batchGen = revisionCoordinator.fieldGeneration
        val batchRev = revisionCoordinator.nextRevision(DuplicateSyncSource.LOCAL_SCRUB)
        scrubEchoGuard.onBatchEnqueued()
        inputConnectionQueue.enqueue { ic ->
            try {
                if (isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive) return@enqueue
                if (!revisionCoordinator.canApply(batchGen, batchRev)) return@enqueue

                ic.finishComposingText()
                val rawIc = currentInputConnection
                val updated = if (rawIc != null && trackedSelStart >= 0 && trackedSelEnd >= 0) {
                    val anchor = if (selectionModeActive) {
                        selectionAnchor ?: trackedSelStart
                    } else {
                        trackedSelStart
                    }
                    val activeEnd = trackedSelEnd
                    if (selectionModeActive) {
                        selectionAnchor = anchor
                    }

                    val expectedSelLen = kotlin.math.abs(activeEnd - anchor)
                    val readCount = (kotlin.math.abs(steps) * 2 + expectedSelLen + 8).coerceAtLeast(16)
                    val before = ic.getTextBeforeCursor(readCount, 0)
                    val selected = ic.getSelectedText(0)
                    val after = ic.getTextAfterCursor(readCount, 0)

                    val range = FieldDuplicateSync.extendSelectionWithSurrounding(
                        anchor = anchor,
                        activeEnd = activeEnd,
                        beforeMinSelection = before,
                        selectedText = selected,
                        afterMaxSelection = after,
                        steps = steps,
                    )
                    if (range != null && rawIc.setSelection(range.start, range.end)) {
                        trackedSelStart = range.start
                        trackedSelEnd = range.end
                        scrubEchoGuard.onSelectionDispatched(
                            selStart = range.start,
                            selEnd = range.end,
                            nowMs = SystemClock.uptimeMillis(),
                            revision = batchRev,
                        )
                        val locked = FieldDuplicateSync.updateCaretInLockedWindow(
                            current = fieldDuplicateState,
                            newSelStart = range.start,
                            newSelEnd = range.end,
                        )
                        if (locked != null) {
                            val synced = localEditBridge.syncLocalState(
                                updatedState = locked,
                                candidateGeneration = batchGen,
                                candidateRevision = batchRev,
                                source = DuplicateSyncSource.LOCAL_SCRUB,
                                isSensitive = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive,
                            )
                            if (synced != null) {
                                fieldDuplicateState = synced
                            }
                        }
                        true
                    } else {
                        false
                    }
                } else {
                    false
                }

                if (!updated) {
                    val dpadCode = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                    val now = SystemClock.uptimeMillis()
                    repeat(kotlin.math.abs(steps)) {
                        rawIc?.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, dpadCode, 0, KeyEvent.META_SHIFT_ON))
                        rawIc?.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, dpadCode, 0, KeyEvent.META_SHIFT_ON))
                    }
                    scrubEchoGuard.onFallbackDispatched(SystemClock.uptimeMillis(), revision = batchRev)
                }
            } finally {
                scrubEchoGuard.onBatchCompleted()
            }
        }
        if (!scrubEchoGuard.isScrubbing || fieldDuplicateState.text.isEmpty()) {
            refreshFieldPreviewBestEffort(source = DuplicateSyncSource.PREVIEW_REFRESH)
        }
    }

    private fun handleScrubStateChanged(active: Boolean) {
        val sensitiveNow = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive
        if (sensitiveNow) {
            resetDuplicateSyncState()
            return
        }
        scrubEchoGuard.setScrubbing(active)
        if (!active) {
            refreshFieldPreviewBestEffort(source = DuplicateSyncSource.PREVIEW_REFRESH)
        }
    }

    /**
     * Moves the target editor caret by [steps] signed UTF-16 code points through the existing
     * [inputConnectionQueue] without modifying [InputConnectionQueue] itself.
     * Uses UTF-16-safe `setSelection` via [CursorScrubMath] when selection offsets are known,
     * falling back to `KEYCODE_DPAD_LEFT` / `KEYCODE_DPAD_RIGHT`, and guards against stale
     * `onUpdateSelection` rollback echoes via [scrubEchoGuard].
     */
    private fun scrubCursorBySteps(steps: Int) {
        if (steps == 0) return
        val settings = ImeSettingsStore.settings.value
        val sensitiveNow = isSensitiveInput || settings.hostFlagSecureActive
        if (sensitiveNow) return
        selectionAnchor = null

        val batchGen = revisionCoordinator.fieldGeneration
        val batchRev = revisionCoordinator.nextRevision(DuplicateSyncSource.LOCAL_SCRUB)
        scrubEchoGuard.onBatchEnqueued()
        inputConnectionQueue.enqueue { ic ->
            try {
                if (isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive) return@enqueue
                if (!revisionCoordinator.canApply(batchGen, batchRev)) return@enqueue

                ic.finishComposingText()
                val rawIc = currentInputConnection
                val movedBySelection = if (rawIc != null && trackedSelStart >= 0 && trackedSelEnd >= 0) {
                    val readCount = (kotlin.math.abs(steps) * 2).coerceAtLeast(4)
                    val target: Int? = if (steps > 0) {
                        val after = ic.getTextAfterCursor(readCount, 0)
                        if (after == null) {
                            null
                        } else {
                            CursorScrubMath.advanceForward(
                                selStart = trackedSelStart,
                                selEnd = trackedSelEnd,
                                textAfterCursor = after,
                                steps = steps,
                            )
                        }
                    } else {
                        val before = ic.getTextBeforeCursor(readCount, 0)
                        if (before == null) {
                            null
                        } else {
                            CursorScrubMath.advanceBackward(
                                selStart = trackedSelStart,
                                selEnd = trackedSelEnd,
                                textBeforeCursor = before,
                                steps = -steps,
                            )
                        }
                    }

                    if (target != null && rawIc.setSelection(target, target)) {
                        trackedSelStart = target
                        trackedSelEnd = target
                        scrubEchoGuard.onTargetDispatched(
                            targetOffset = target,
                            nowMs = SystemClock.uptimeMillis(),
                            revision = batchRev,
                        )
                        val locked = FieldDuplicateSync.updateCaretInLockedWindow(
                            current = fieldDuplicateState,
                            newSelStart = target,
                            newSelEnd = target,
                        )
                        if (locked != null) {
                            val synced = localEditBridge.syncLocalState(
                                updatedState = locked,
                                candidateGeneration = batchGen,
                                candidateRevision = batchRev,
                                source = DuplicateSyncSource.LOCAL_SCRUB,
                                isSensitive = isSensitiveInput || ImeSettingsStore.settings.value.hostFlagSecureActive,
                            )
                            if (synced != null) {
                                fieldDuplicateState = synced
                            }
                        } else {
                            refreshFieldPreviewBestEffort(source = DuplicateSyncSource.PREVIEW_REFRESH)
                        }
                        true
                    } else {
                        false
                    }
                } else {
                    false
                }

                if (!movedBySelection) {
                    val dpadCode = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                    repeat(kotlin.math.abs(steps)) {
                        sendDownUpKeyEvents(dpadCode)
                    }
                    scrubEchoGuard.onFallbackDispatched(SystemClock.uptimeMillis(), revision = batchRev)
                    refreshFieldPreviewBestEffort(source = DuplicateSyncSource.PREVIEW_REFRESH)
                }
            } finally {
                scrubEchoGuard.onBatchCompleted()
            }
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
