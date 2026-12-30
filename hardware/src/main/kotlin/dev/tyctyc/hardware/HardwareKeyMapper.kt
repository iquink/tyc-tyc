package dev.tyctyc.hardware

import dev.tyctyc.layouts.KeyboardLayout
import dev.tyctyc.layouts.LayoutHardwareOverride
import dev.tyctyc.layouts.LayoutId
import dev.tyctyc.layouts.LayoutsRegistry

sealed interface KeyMapResult {
    data class CommitText(val text: String) : KeyMapResult
    data class SwitchLayout(val newLayout: LayoutId) : KeyMapResult
    data object PassThrough : KeyMapResult
    data object ConsumeNoOp : KeyMapResult
}

/**
 * Pure-JVM hardware KeyEvent mapper:
 * - Evaluates custom layout switch bindings first.
 * - Passes through Ctrl / Alt / AltGr / Meta shortcuts so app/system shortcuts keep working.
 * - Maps physical key codes to characters according to active layout + optional profile overrides.
 * - Tracks consumed KEY_DOWN keys so matching KEY_UP events do not leak to the target app.
 */
class HardwareKeyMapper(
    profile: HardwareProfile = HardwareProfile.DEFAULT,
    initialLayout: LayoutId = profile.enabledLayouts.first(),
    private val layoutProvider: (LayoutId) -> KeyboardLayout = LayoutsRegistry::get,
    immediateAltGrTilde: Boolean = profile.immediateAltGrTilde,
) {
    var profile: HardwareProfile = profile
        private set

    var currentLayout: LayoutId =
        if (initialLayout in profile.enabledLayouts) initialLayout else profile.enabledLayouts.first()
        private set

    var immediateAltGrTilde: Boolean = immediateAltGrTilde
        private set

    private val consumedDownKeys: MutableSet<HardwareKeyCode> = mutableSetOf()

    fun setImmediateAltGrTilde(enabled: Boolean) {
        immediateAltGrTilde = enabled
    }

    fun updateProfile(newProfile: HardwareProfile) {
        profile = newProfile
        if (currentLayout !in newProfile.enabledLayouts) {
            currentLayout = newProfile.enabledLayouts.first()
        }
        consumedDownKeys.clear()
    }

    fun setLayout(layoutId: LayoutId) {
        if (layoutId in profile.enabledLayouts) {
            currentLayout = layoutId
        }
    }

    fun resetTracking() {
        consumedDownKeys.clear()
    }

    fun handle(event: HardwareKeyEvent): KeyMapResult {
        return when (event.action) {
            KeyActionType.UP -> handleKeyUp(event)
            KeyActionType.DOWN -> handleKeyDown(event)
        }
    }

    private fun handleKeyUp(event: HardwareKeyEvent): KeyMapResult {
        val resolvedCode = resolveKeyCode(event)
        return if (consumedDownKeys.remove(resolvedCode)) {
            KeyMapResult.ConsumeNoOp
        } else {
            KeyMapResult.PassThrough
        }
    }

    private fun handleKeyDown(event: HardwareKeyEvent): KeyMapResult {
        val resolvedCode = resolveKeyCode(event)
        val normalizedEvent = if (resolvedCode != event.keyCode) {
            event.copy(keyCode = resolvedCode)
        } else {
            event
        }

        // 1. Custom layout switch bindings take priority (even if they involve Ctrl/Alt/Meta).
        val matchedBinding = profile.switchBindings.firstOrNull { it.matches(normalizedEvent) }
        if (matchedBinding != null) {
            val nextLayout = matchedBinding.targetLayout
                ?: currentLayout.next(profile.enabledLayouts)
            currentLayout = nextLayout
            consumedDownKeys.add(resolvedCode)
            return KeyMapResult.SwitchLayout(nextLayout)
        }

        // 1b. Optional immediate tilde (~) commit on Nordic AltGr + ¨ (RIGHT_BRACKET / scanCode 27)
        // without waiting for a dead-key space, leaving all other AltGr and dead keys untouched.
        if (isImmediateNordicTildeCombo(resolvedCode, normalizedEvent.modifiers)) {
            consumedDownKeys.add(resolvedCode)
            return KeyMapResult.CommitText("~")
        }

        // 2. Pass through any Ctrl, Alt, AltGr, or Meta shortcut untouched.
        // Modifier keys themselves (including AltGr scanCode 100) also pass through.
        if (normalizedEvent.modifiers.hasSystemPassThroughModifier || resolvedCode.isModifier) {
            return KeyMapResult.PassThrough
        }

        // 3. Look up character output:
        //    (a) user hardware profile override
        //    (b) schema v1 layout hardwareOverride (by keyCode or physical scanCode)
        //    (c) default physical table for the active layout
        val output = profile.keyOverrides[currentLayout]?.get(resolvedCode)
            ?: resolveLayoutHardwareOverride(resolvedCode, normalizedEvent.scanCode)
            ?: HardwareLayoutTables.forLayout(currentLayout)[resolvedCode]
            ?: return KeyMapResult.PassThrough

        consumedDownKeys.add(resolvedCode)
        return KeyMapResult.CommitText(output.resolve(normalizedEvent.modifiers))
    }

    private fun isImmediateNordicTildeCombo(
        keyCode: HardwareKeyCode,
        modifiers: KeyModifiers,
    ): Boolean {
        if (!(immediateAltGrTilde || profile.immediateAltGrTilde)) return false
        if (currentLayout != LayoutId.NORDIC) return false
        if (keyCode != HardwareKeyCode.RIGHT_BRACKET) return false
        return modifiers.altGr && !modifiers.ctrl && !modifiers.alt && !modifiers.meta && !modifiers.shift
    }

    private fun resolveKeyCode(event: HardwareKeyEvent): HardwareKeyCode {
        return if (event.keyCode != HardwareKeyCode.UNKNOWN) {
            event.keyCode
        } else {
            HardwareKeyCode.fromLinuxScanCode(event.scanCode)
        }
    }

    private fun resolveLayoutHardwareOverride(
        keyCode: HardwareKeyCode,
        scanCode: Int,
    ): HardwareKeyOutput? {
        val overrides = layoutProvider(currentLayout).hardwareOverride
        if (overrides.isEmpty()) return null
        val match: LayoutHardwareOverride = overrides[keyCode.name]
            ?: (if (scanCode > 0) overrides.values.firstOrNull { it.scanCode == scanCode } else null)
            ?: return null
        return HardwareKeyOutput(
            normal = match.normal,
            shifted = match.shifted,
            capsLockAffected = match.capsLockAffected,
        )
    }
}
