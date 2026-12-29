package dev.tyctyc.ime

import android.text.InputType
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo

/**
 * Single source of truth for sensitive input detection.
 *
 * Hard rule (AGENTS.md):
 * Whenever the target input is a password field OR FLAG_SECURE is active,
 * the landscape field duplicate bar and all character/KeyEvent logging MUST be disabled.
 */
object SecurityPolicy {

    fun isPasswordInputType(inputType: Int): Boolean {
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (inputClass) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD

            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD

            else -> false
        }
    }

    fun isPasswordField(editorInfo: EditorInfo?): Boolean {
        if (editorInfo == null) return false
        return isPasswordInputType(editorInfo.inputType)
    }

    fun isWindowFlagSecure(window: Window?): Boolean {
        val flags = window?.attributes?.flags ?: 0
        return (flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
    }

    fun isSensitiveInput(
        editorInfo: EditorInfo?,
        isWindowSecure: Boolean,
        hostFlagSecureActive: Boolean = false,
    ): Boolean {
        return isWindowSecure || hostFlagSecureActive || isPasswordField(editorInfo)
    }
}
