package dev.tyctyc.ime

import android.view.KeyEvent
import dev.tyctyc.hardware.HardwareKeyCode
import dev.tyctyc.hardware.HardwareKeyEvent
import dev.tyctyc.hardware.KeyActionType
import dev.tyctyc.hardware.KeyModifiers

/**
 * Thin Android boundary translating [android.view.KeyEvent] to pure-JVM [HardwareKeyEvent].
 */
object AndroidKeyEventAdapter {

    fun fromAndroid(event: KeyEvent): HardwareKeyEvent {
        val meta = event.metaState
        val altGr = (meta and KeyEvent.META_ALT_RIGHT_ON) != 0
        val alt = (meta and KeyEvent.META_ALT_LEFT_ON) != 0 ||
            ((meta and KeyEvent.META_ALT_ON) != 0 && !altGr)

        val modifiers = KeyModifiers(
            shift = event.isShiftPressed,
            ctrl = event.isCtrlPressed,
            alt = alt,
            altGr = altGr,
            meta = event.isMetaPressed,
            capsLock = event.isCapsLockOn,
        )

        val action = when (event.action) {
            KeyEvent.ACTION_UP -> KeyActionType.UP
            else -> KeyActionType.DOWN
        }

        return HardwareKeyEvent(
            keyCode = HardwareKeyCode.fromAndroidOrScanCode(event.keyCode, event.scanCode),
            action = action,
            modifiers = modifiers,
            repeatCount = event.repeatCount,
            rawAndroidKeyCode = event.keyCode,
            scanCode = event.scanCode,
        )
    }

    fun formatModifiers(m: KeyModifiers): String {
        val parts = buildList {
            if (m.ctrl) add("Ctrl")
            if (m.alt) add("Alt")
            if (m.altGr) add("AltGr")
            if (m.shift) add("Shift")
            if (m.meta) add("Meta")
            if (m.capsLock) add("Caps")
        }
        return if (parts.isEmpty()) "-" else parts.joinToString("+")
    }
}
