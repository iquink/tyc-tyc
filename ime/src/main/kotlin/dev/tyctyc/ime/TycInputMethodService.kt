package dev.tyctyc.ime

import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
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
    override val viewModelStore: ViewModelStore = ViewModelStore()
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    // Extension seam (MVP-0 uses no-op stubs only; zero hardcoded implementations in core).
    protected val extensions: KeyboardExtensions = KeyboardExtensions.NO_OP
    protected val touchFeelConfig: TouchFeelConfig = TouchFeelConfig.DEFAULT

    private val inputConnectionQueue = InputConnectionQueue(
        connectionProvider = { currentInputConnection?.let(::AndroidInputConnectionPort) },
    )

    private lateinit var hardwareKeyMapper: HardwareKeyMapper

    private var shifted by mutableStateOf(false)
    private var symbolsActive by mutableStateOf(false)
    private var isSensitiveInput by mutableStateOf(false)
    private var fieldPreviewText by mutableStateOf("")
    private var isLandscape by mutableStateOf(false)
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
        )
        isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    override fun onCreateInputView(): View {
        val decorView = window?.window?.decorView
        if (decorView != null) {
            decorView.setViewTreeLifecycleOwner(this)
            decorView.setViewTreeViewModelStoreOwner(this)
            decorView.setViewTreeSavedStateRegistryOwner(this)
        }

        return ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val settings by ImeSettingsStore.settings.collectAsState()
                val sensitiveNow = isSensitiveInput || settings.hostFlagSecureActive

                KeyboardView(
                    layoutId = settings.activeLayout,
                    shifted = shifted,
                    symbolsActive = symbolsActive,
                    isLandscape = isLandscape,
                    splitEnabled = settings.landscapeSplitEnabled,
                    fieldDuplicateEnabled = settings.fieldDuplicateEnabled,
                    isSensitiveInput = sensitiveNow,
                    fieldPreviewText = if (sensitiveNow) "" else fieldPreviewText,
                    splitGapFraction = settings.splitGapFraction,
                    touchFeel = touchFeelConfig,
                    onKeyAction = ::handleSoftKeyAction,
                    onInsetsBoundsChanged = { bounds ->
                        latestInsetsBounds = bounds
                    },
                )
            }
        }
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        syncHardwareProfileIfChanged()
        updateSensitivity(attribute)
        if (isSensitiveInput) {
            fieldPreviewText = ""
        }
    }

    override fun onStartInputView(editorInfo: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(editorInfo, restarting)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        syncHardwareProfileIfChanged()
        updateSensitivity(editorInfo)
        refreshFieldPreviewBestEffort()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        fieldPreviewText = ""
    }

    override fun onFinishInput() {
        super.onFinishInput()
        inputConnectionQueue.clearPending()
        hardwareKeyMapper.resetTracking()
        fieldPreviewText = ""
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
        refreshFieldPreviewBestEffort()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        updateInputViewShown()
    }

    /**
     * Supports auto-hiding the soft keyboard when an external hardware keyboard is connected.
     */
    override fun onEvaluateInputViewShown(): Boolean {
        val settings = ImeSettingsStore.settings.value
        val hardwareConnected =
            resources.configuration.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
        if (settings.autoHideOnHardwareKeyboard && hardwareConnected) {
            return false
        }
        return super.onEvaluateInputViewShown()
    }

    /**
     * ANTI-REGRESSION (AGENTS.md):
     * Delegated strictly to [ImeInsetsCalculator]; do not modify during layout edits.
     */
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        ImeInsetsCalculator.apply(latestInsetsBounds, outInsets)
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
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        viewModelStore.clear()
        super.onDestroy()
    }

    private fun handleSoftKeyAction(action: KeyAction) {
        when (action) {
            is KeyAction.Character -> {
                val out = action.output(shifted)
                inputConnectionQueue.commitText(out)
                if (shifted && !symbolsActive) {
                    shifted = false
                }
                refreshFieldPreviewBestEffort()
            }

            KeyAction.Shift -> {
                shifted = !shifted
            }

            KeyAction.Backspace -> {
                inputConnectionQueue.deleteBackward()
                refreshFieldPreviewBestEffort()
            }

            KeyAction.Enter -> {
                inputConnectionQueue.performEnter(currentInputEditorInfo)
                refreshFieldPreviewBestEffort()
            }

            KeyAction.Space -> {
                inputConnectionQueue.commitText(" ")
                refreshFieldPreviewBestEffort()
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
                inputConnectionQueue.commitText(result.text)
                refreshFieldPreviewBestEffort()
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
            fieldPreviewText = ""
        }
    }

    private fun refreshFieldPreviewBestEffort() {
        val settings = ImeSettingsStore.settings.value
        val sensitiveNow = isSensitiveInput || settings.hostFlagSecureActive
        if (sensitiveNow || !isLandscape || !settings.landscapeSplitEnabled || !settings.fieldDuplicateEnabled) {
            fieldPreviewText = ""
            return
        }
        inputConnectionQueue.readFieldPreviewBestEffort(
            maxCodeUnits = 120,
            isSensitive = false,
        ) { preview ->
            if (!isSensitiveInput && !ImeSettingsStore.settings.value.hostFlagSecureActive) {
                fieldPreviewText = preview.orEmpty()
            } else {
                fieldPreviewText = ""
            }
        }
    }
}
