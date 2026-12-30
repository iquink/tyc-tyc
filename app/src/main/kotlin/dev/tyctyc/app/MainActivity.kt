package dev.tyctyc.app

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.tyctyc.ime.AndroidKeyEventAdapter
import dev.tyctyc.ime.ImeSettingsStore
import dev.tyctyc.ime.KeyEventLogBuffer
import dev.tyctyc.ime.KeyEventLogEntry
import dev.tyctyc.ime.SecurityPolicy

class MainActivity : ComponentActivity() {

    private var imeEnabled by mutableStateOf(false)
    private var imeSelected by mutableStateOf(false)
    private var passwordFieldFocused by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ImeSettingsStore.init(this)
        refreshImeStatus()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                SandboxScreen(
                    imeEnabled = imeEnabled,
                    imeSelected = imeSelected,
                    onRefreshImeStatus = ::refreshImeStatus,
                    onOpenImeSettings = ::openInputMethodSettings,
                    onShowImePicker = ::showInputMethodPicker,
                    onToggleFlagSecure = ::applyFlagSecure,
                    onPasswordFocusChanged = { focused -> passwordFieldFocused = focused },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshImeStatus()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val hwEvent = AndroidKeyEventAdapter.fromAndroid(event)
        val isSensitive = passwordFieldFocused ||
            SecurityPolicy.isWindowFlagSecure(window) ||
            ImeSettingsStore.settings.value.hostFlagSecureActive

        // Hard security rule (AGENTS.md): never record KeyEvents while password or FLAG_SECURE is active.
        KeyEventLogBuffer.record(
            entry = KeyEventLogEntry(
                timestampMs = SystemClock.uptimeMillis(),
                source = "APP",
                action = hwEvent.action.name,
                keyName = hwEvent.keyCode.name,
                rawKeyCode = hwEvent.rawAndroidKeyCode,
                modifiersSummary = AndroidKeyEventAdapter.formatModifiers(hwEvent.modifiers),
                outcome = "ActivityDispatch",
            ),
            isSensitive = isSensitive,
        )
        return super.dispatchKeyEvent(event)
    }

    private fun refreshImeStatus() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        val enabledList = imm?.enabledInputMethodList.orEmpty()
        imeEnabled = enabledList.any { it.packageName == packageName }

        val defaultIme = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        imeSelected = defaultIme?.startsWith("$packageName/") == true
    }

    private fun openInputMethodSettings() {
        startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
    }

    private fun showInputMethodPicker() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showInputMethodPicker()
    }

    private fun applyFlagSecure(enabled: Boolean) {
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        ImeSettingsStore.setHostFlagSecure(enabled)
    }
}
