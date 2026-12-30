package dev.tyctyc.ime

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HardwareKeyboardVisibilityPolicyTest {

    @Test
    fun `hides soft keyboard when hardware keyboard is attached and autoHide is true`() {
        assertFalse(
            HardwareKeyboardVisibilityPolicy.shouldShowInputView(
                autoHideOnHardwareKeyboard = true,
                hasHardwareKeyboard = true,
                superResult = true,
            ),
        )
        assertFalse(
            HardwareKeyboardVisibilityPolicy.shouldShowInputView(
                autoHideOnHardwareKeyboard = true,
                hasHardwareKeyboard = true,
                superResult = false,
            ),
        )
    }

    @Test
    fun `keeps soft keyboard available when hardware keyboard is attached and autoHide is false`() {
        // Even when AOSP super.onEvaluateInputViewShown() returns false due to physical keyboard
        assertTrue(
            HardwareKeyboardVisibilityPolicy.shouldShowInputView(
                autoHideOnHardwareKeyboard = false,
                hasHardwareKeyboard = true,
                superResult = false,
            ),
        )
        assertTrue(
            HardwareKeyboardVisibilityPolicy.shouldShowInputView(
                autoHideOnHardwareKeyboard = false,
                hasHardwareKeyboard = true,
                superResult = true,
            ),
        )
    }

    @Test
    fun `defers to superResult when no hardware keyboard is connected`() {
        assertTrue(
            HardwareKeyboardVisibilityPolicy.shouldShowInputView(
                autoHideOnHardwareKeyboard = true,
                hasHardwareKeyboard = false,
                superResult = true,
            ),
        )
        assertFalse(
            HardwareKeyboardVisibilityPolicy.shouldShowInputView(
                autoHideOnHardwareKeyboard = true,
                hasHardwareKeyboard = false,
                superResult = false,
            ),
        )
        assertTrue(
            HardwareKeyboardVisibilityPolicy.shouldShowInputView(
                autoHideOnHardwareKeyboard = false,
                hasHardwareKeyboard = false,
                superResult = true,
            ),
        )
        assertFalse(
            HardwareKeyboardVisibilityPolicy.shouldShowInputView(
                autoHideOnHardwareKeyboard = false,
                hasHardwareKeyboard = false,
                superResult = false,
            ),
        )
    }
}
