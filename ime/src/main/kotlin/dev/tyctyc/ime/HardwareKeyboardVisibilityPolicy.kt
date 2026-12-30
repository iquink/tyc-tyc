package dev.tyctyc.ime

/**
 * Pure-JVM decision matrix for BUG-01: soft keyboard visibility when a hardware keyboard is attached.
 *
 * - When a physical keyboard is connected and [autoHideOnHardwareKeyboard] is true -> hide (`false`).
 * - When a physical keyboard is connected and [autoHideOnHardwareKeyboard] is false -> show (`true`),
 *   overriding AOSP's default `super.onEvaluateInputViewShown()` which otherwise returns `false`.
 * - When no physical keyboard is connected -> defer to [superResult].
 */
object HardwareKeyboardVisibilityPolicy {

    fun shouldShowInputView(
        autoHideOnHardwareKeyboard: Boolean,
        hasHardwareKeyboard: Boolean,
        superResult: Boolean,
    ): Boolean {
        if (!hasHardwareKeyboard) return superResult
        return !autoHideOnHardwareKeyboard
    }
}
