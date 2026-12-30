package dev.tyctyc.hardware

import dev.tyctyc.layouts.LayoutId

data class HardwareKeyOutput(
    val normal: String,
    val shifted: String,
    val capsLockAffected: Boolean = true,
) {
    init {
        require(normal.isNotEmpty()) { "normal output must not be empty" }
        require(shifted.isNotEmpty()) { "shifted output must not be empty" }
    }

    fun resolve(modifiers: KeyModifiers): String {
        val useShifted = if (capsLockAffected) {
            modifiers.shift xor modifiers.capsLock
        } else {
            modifiers.shift
        }
        return if (useShifted) shifted else normal
    }
}

/**
 * Custom binding that switches keyboard layout either cyclically (when [targetLayout] is null)
 * or directly to [targetLayout].
 */
data class LayoutSwitchBinding(
    val keyCode: HardwareKeyCode,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val altGr: Boolean = false,
    val shift: Boolean = false,
    val meta: Boolean = false,
    val targetLayout: LayoutId? = null,
) {
    init {
        require(keyCode != HardwareKeyCode.UNKNOWN) { "Switch binding keyCode must not be UNKNOWN" }
    }

    fun matches(event: HardwareKeyEvent): Boolean {
        if (event.action != KeyActionType.DOWN) return false
        if (event.keyCode != keyCode) return false
        if (event.repeatCount > 0) return false

        val m = event.modifiers
        val effectiveCtrl = if (keyCode == HardwareKeyCode.CTRL_LEFT || keyCode == HardwareKeyCode.CTRL_RIGHT) {
            ctrl
        } else {
            m.ctrl
        }
        val effectiveAlt = if (keyCode == HardwareKeyCode.ALT_LEFT) {
            alt
        } else {
            m.alt
        }
        val effectiveAltGr = if (keyCode == HardwareKeyCode.ALT_RIGHT) {
            altGr
        } else {
            m.altGr
        }
        val effectiveShift = if (keyCode == HardwareKeyCode.SHIFT_LEFT || keyCode == HardwareKeyCode.SHIFT_RIGHT) {
            shift
        } else {
            m.shift
        }
        val effectiveMeta = if (keyCode == HardwareKeyCode.META_LEFT || keyCode == HardwareKeyCode.META_RIGHT) {
            meta
        } else {
            m.meta
        }

        return effectiveCtrl == ctrl &&
            effectiveAlt == alt &&
            effectiveAltGr == altGr &&
            effectiveShift == shift &&
            effectiveMeta == meta
    }
}

data class HardwareProfile(
    val name: String,
    val enabledLayouts: List<LayoutId>,
    val switchBindings: List<LayoutSwitchBinding>,
    val keyOverrides: Map<LayoutId, Map<HardwareKeyCode, HardwareKeyOutput>> = emptyMap(),
    /** Optional immediate commit of `~` on Nordic `AltGr + ¨` (RIGHT_BRACKET / scanCode 27) without dead-key wait. */
    val immediateAltGrTilde: Boolean = false,
) {
    init {
        require(name.isNotBlank()) { "Profile name must not be blank" }
        require(enabledLayouts.isNotEmpty()) { "enabledLayouts must not be empty" }
        require(enabledLayouts.distinct().size == enabledLayouts.size) {
            "enabledLayouts must not contain duplicates"
        }
    }

    companion object {
        val DEFAULT = HardwareProfile(
            name = "default",
            enabledLayouts = listOf(
                LayoutId.US_QWERTY,
                LayoutId.RU_JCUKEN,
                LayoutId.NORDIC,
            ),
            switchBindings = listOf(
                LayoutSwitchBinding(keyCode = HardwareKeyCode.SPACE, ctrl = true),
                LayoutSwitchBinding(keyCode = HardwareKeyCode.SPACE, meta = true),
                LayoutSwitchBinding(keyCode = HardwareKeyCode.SHIFT_LEFT, alt = true),
            ),
            keyOverrides = emptyMap(),
        )
    }
}
