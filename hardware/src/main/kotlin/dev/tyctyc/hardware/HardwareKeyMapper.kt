package dev.tyctyc.hardware

import dev.tyctyc.layouts.LayoutId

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
) {
    var profile: HardwareProfile = profile
        private set

    var currentLayout: LayoutId =
        if (initialLayout in profile.enabledLayouts) initialLayout else profile.enabledLayouts.first()
        private set

    private val consumedDownKeys: MutableSet<HardwareKeyCode> = mutableSetOf()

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
        return if (consumedDownKeys.remove(event.keyCode)) {
            KeyMapResult.ConsumeNoOp
        } else {
            KeyMapResult.PassThrough
        }
    }

    private fun handleKeyDown(event: HardwareKeyEvent): KeyMapResult {
        // 1. Custom layout switch bindings take priority (even if they involve Ctrl/Alt/Meta).
        val matchedBinding = profile.switchBindings.firstOrNull { it.matches(event) }
        if (matchedBinding != null) {
            val nextLayout = matchedBinding.targetLayout
                ?: currentLayout.next(profile.enabledLayouts)
            currentLayout = nextLayout
            consumedDownKeys.add(event.keyCode)
            return KeyMapResult.SwitchLayout(nextLayout)
        }

        // 2. Pass through any Ctrl, Alt, AltGr, or Meta shortcut untouched.
        if (event.modifiers.hasSystemPassThroughModifier) {
            return KeyMapResult.PassThrough
        }

        // 3. Look up character output (profile override > default physical table).
        val output = profile.keyOverrides[currentLayout]?.get(event.keyCode)
            ?: HardwareLayoutTables.forLayout(currentLayout)[event.keyCode]
            ?: return KeyMapResult.PassThrough

        consumedDownKeys.add(event.keyCode)
        return KeyMapResult.CommitText(output.resolve(event.modifiers))
    }
}
