package dev.tyctyc.hardware

enum class KeyActionType {
    DOWN,
    UP,
}

data class KeyModifiers(
    val shift: Boolean = false,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val altGr: Boolean = false,
    val meta: Boolean = false,
    val capsLock: Boolean = false,
) {
    /**
     * System shortcut modifiers that must pass through to apps/OS unless matched
     * by an explicit layout switch binding.
     */
    val hasSystemPassThroughModifier: Boolean
        get() = ctrl || alt || altGr || meta
}

data class HardwareKeyEvent(
    val keyCode: HardwareKeyCode,
    val action: KeyActionType,
    val modifiers: KeyModifiers = KeyModifiers(),
    val repeatCount: Int = 0,
    val rawAndroidKeyCode: Int = keyCode.androidKeyCode,
    val scanCode: Int = 0,
)
