package dev.tyctyc.hardware

import dev.tyctyc.layouts.LayoutId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HardwareKeyMapperTest {

    @Test
    fun `maps Russian JCUKEN physical keys with shift and capsLock`() {
        val mapper = HardwareKeyMapper(initialLayout = LayoutId.RU_JCUKEN)

        assertEquals(
            KeyMapResult.CommitText("й"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.Q, KeyActionType.DOWN)),
        )
        assertEquals(
            KeyMapResult.CommitText("Й"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.Q, KeyActionType.DOWN, KeyModifiers(shift = true))),
        )
        assertEquals(
            KeyMapResult.CommitText("Й"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.Q, KeyActionType.DOWN, KeyModifiers(capsLock = true))),
        )
        assertEquals(
            KeyMapResult.CommitText("й"),
            mapper.handle(
                HardwareKeyEvent(HardwareKeyCode.Q, KeyActionType.DOWN, KeyModifiers(shift = true, capsLock = true)),
            ),
        )
        assertEquals(
            KeyMapResult.CommitText("ж"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.SEMICOLON, KeyActionType.DOWN)),
        )
        assertEquals(
            KeyMapResult.CommitText("э"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.APOSTROPHE, KeyActionType.DOWN)),
        )
        assertEquals(
            KeyMapResult.CommitText("ё"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.GRAVE, KeyActionType.DOWN)),
        )
    }

    @Test
    fun `maps Nordic å, ö, ä physical keys`() {
        val mapper = HardwareKeyMapper(initialLayout = LayoutId.NORDIC)

        assertEquals(
            KeyMapResult.CommitText("å"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.LEFT_BRACKET, KeyActionType.DOWN)),
        )
        assertEquals(
            KeyMapResult.CommitText("Å"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.LEFT_BRACKET, KeyActionType.DOWN, KeyModifiers(shift = true))),
        )
        assertEquals(
            KeyMapResult.CommitText("ö"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.SEMICOLON, KeyActionType.DOWN)),
        )
        assertEquals(
            KeyMapResult.CommitText("ä"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.APOSTROPHE, KeyActionType.DOWN)),
        )
    }

    @Test
    fun `capsLock does not shift non-letter digit symbols`() {
        val mapper = HardwareKeyMapper(initialLayout = LayoutId.US_QWERTY)

        assertEquals(
            KeyMapResult.CommitText("1"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.DIGIT_1, KeyActionType.DOWN, KeyModifiers(capsLock = true))),
        )
        assertEquals(
            KeyMapResult.CommitText("!"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.DIGIT_1, KeyActionType.DOWN, KeyModifiers(shift = true))),
        )
    }

    @Test
    fun `passes through Ctrl, Alt, AltGr, and Meta shortcuts untouched`() {
        val mapper = HardwareKeyMapper(initialLayout = LayoutId.RU_JCUKEN)

        val shortcuts = listOf(
            HardwareKeyEvent(HardwareKeyCode.C, KeyActionType.DOWN, KeyModifiers(ctrl = true)),
            HardwareKeyEvent(HardwareKeyCode.V, KeyActionType.DOWN, KeyModifiers(ctrl = true)),
            HardwareKeyEvent(HardwareKeyCode.F, KeyActionType.DOWN, KeyModifiers(alt = true)),
            HardwareKeyEvent(HardwareKeyCode.A, KeyActionType.DOWN, KeyModifiers(altGr = true)),
            HardwareKeyEvent(HardwareKeyCode.L, KeyActionType.DOWN, KeyModifiers(meta = true)),
        )

        shortcuts.forEach { event ->
            assertEquals(KeyMapResult.PassThrough, mapper.handle(event), "Expected PassThrough for $event")
        }
    }

    @Test
    fun `custom switch bindings cycle layouts and support direct layout jump`() {
        val customProfile = HardwareProfile(
            name = "custom",
            enabledLayouts = listOf(LayoutId.US_QWERTY, LayoutId.RU_JCUKEN, LayoutId.NORDIC),
            switchBindings = listOf(
                LayoutSwitchBinding(keyCode = HardwareKeyCode.SPACE, ctrl = true),
                LayoutSwitchBinding(keyCode = HardwareKeyCode.DIGIT_3, alt = true, targetLayout = LayoutId.NORDIC),
            ),
        )
        val mapper = HardwareKeyMapper(profile = customProfile, initialLayout = LayoutId.US_QWERTY)

        // Cyclic Ctrl+Space: US -> RU
        assertEquals(
            KeyMapResult.SwitchLayout(LayoutId.RU_JCUKEN),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.SPACE, KeyActionType.DOWN, KeyModifiers(ctrl = true))),
        )
        assertEquals(LayoutId.RU_JCUKEN, mapper.currentLayout)

        // Key repeat on binding should NOT rapidly flap layouts; falls through to PassThrough
        assertEquals(
            KeyMapResult.PassThrough,
            mapper.handle(
                HardwareKeyEvent(
                    HardwareKeyCode.SPACE,
                    KeyActionType.DOWN,
                    KeyModifiers(ctrl = true),
                    repeatCount = 1,
                ),
            ),
        )

        // Direct jump Alt+3 -> NORDIC
        assertEquals(
            KeyMapResult.SwitchLayout(LayoutId.NORDIC),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.DIGIT_3, KeyActionType.DOWN, KeyModifiers(alt = true))),
        )
        assertEquals(LayoutId.NORDIC, mapper.currentLayout)
    }

    @Test
    fun `consumes matching KEY_UP after consumed KEY_DOWN and passes through unconsumed KEY_UP`() {
        val mapper = HardwareKeyMapper(initialLayout = LayoutId.RU_JCUKEN)

        assertEquals(
            KeyMapResult.CommitText("й"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.Q, KeyActionType.DOWN)),
        )
        assertEquals(
            KeyMapResult.ConsumeNoOp,
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.Q, KeyActionType.UP)),
        )
        // Second UP without matching DOWN passes through
        assertEquals(
            KeyMapResult.PassThrough,
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.Q, KeyActionType.UP)),
        )
        // Non-character key like ENTER passes through on both DOWN and UP
        assertEquals(
            KeyMapResult.PassThrough,
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.ENTER, KeyActionType.DOWN)),
        )
        assertEquals(
            KeyMapResult.PassThrough,
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.ENTER, KeyActionType.UP)),
        )
    }

    @Test
    fun `profile keyOverrides take precedence over default physical tables`() {
        val profile = HardwareProfile.DEFAULT.copy(
            keyOverrides = mapOf(
                LayoutId.US_QWERTY to mapOf(
                    HardwareKeyCode.GRAVE to HardwareKeyOutput(normal = "§", shifted = "±", capsLockAffected = false),
                ),
            ),
        )
        val mapper = HardwareKeyMapper(profile = profile, initialLayout = LayoutId.US_QWERTY)

        assertEquals(
            KeyMapResult.CommitText("§"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.GRAVE, KeyActionType.DOWN)),
        )
        assertEquals(
            KeyMapResult.CommitText("±"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.GRAVE, KeyActionType.DOWN, KeyModifiers(shift = true))),
        )
    }

    @Test
    fun `handles Nordic physical case scan codes for §, ё, å, ö, ä even when Android keyCode is UNKNOWN`() {
        val mapper = HardwareKeyMapper(initialLayout = LayoutId.NORDIC)

        // Scan code 41 -> § / ½ on Nordic
        assertEquals(
            KeyMapResult.CommitText("§"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.UNKNOWN, KeyActionType.DOWN, scanCode = 41)),
        )
        assertEquals(
            KeyMapResult.ConsumeNoOp,
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.UNKNOWN, KeyActionType.UP, scanCode = 41)),
        )
        assertEquals(
            KeyMapResult.CommitText("½"),
            mapper.handle(
                HardwareKeyEvent(HardwareKeyCode.UNKNOWN, KeyActionType.DOWN, KeyModifiers(shift = true), scanCode = 41),
            ),
        )
        // Scan codes 26, 39, 40 -> å, ö, ä on Nordic
        assertEquals(
            KeyMapResult.CommitText("å"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.UNKNOWN, KeyActionType.DOWN, scanCode = 26)),
        )
        assertEquals(
            KeyMapResult.CommitText("ö"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.UNKNOWN, KeyActionType.DOWN, scanCode = 39)),
        )
        assertEquals(
            KeyMapResult.CommitText("ä"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.UNKNOWN, KeyActionType.DOWN, scanCode = 40)),
        )

        // Switch to RU_JCUKEN: scanCode 41 -> ё / Ё via schema v1 hardwareOverride
        mapper.setLayout(LayoutId.RU_JCUKEN)
        assertEquals(
            KeyMapResult.CommitText("ё"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.UNKNOWN, KeyActionType.DOWN, scanCode = 41)),
        )
        assertEquals(
            KeyMapResult.CommitText("Ё"),
            mapper.handle(
                HardwareKeyEvent(HardwareKeyCode.UNKNOWN, KeyActionType.DOWN, KeyModifiers(shift = true), scanCode = 41),
            ),
        )
    }

    @Test
    fun `AltGr key (scanCode 100) and AltGr combinations always PassThrough without conflicting with hardwareOverride`() {
        val mapper = HardwareKeyMapper(initialLayout = LayoutId.NORDIC)

        // Pressing AltGr itself (scanCode 100) passes through
        assertEquals(
            KeyMapResult.PassThrough,
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.UNKNOWN, KeyActionType.DOWN, scanCode = 100)),
        )
        // AltGr + key that has a hardwareOverride (GRAVE / LEFT_BRACKET) still passes through
        assertEquals(
            KeyMapResult.PassThrough,
            mapper.handle(
                HardwareKeyEvent(HardwareKeyCode.GRAVE, KeyActionType.DOWN, KeyModifiers(altGr = true), scanCode = 41),
            ),
        )
        assertEquals(
            KeyMapResult.PassThrough,
            mapper.handle(
                HardwareKeyEvent(
                    HardwareKeyCode.LEFT_BRACKET,
                    KeyActionType.DOWN,
                    KeyModifiers(altGr = true),
                    scanCode = 26,
                ),
            ),
        )
    }

    @Test
    fun `BUG-03 optional immediate tilde commits ~ on Nordic AltGr + RIGHT_BRACKET without breaking other AltGr or dead keys`() {
        val mapper = HardwareKeyMapper(
            initialLayout = LayoutId.NORDIC,
            immediateAltGrTilde = true,
        )

        // AltGr + ¨ (RIGHT_BRACKET / scanCode 27) immediately commits "~" without waiting for Space
        assertEquals(
            KeyMapResult.CommitText("~"),
            mapper.handle(
                HardwareKeyEvent(
                    HardwareKeyCode.RIGHT_BRACKET,
                    KeyActionType.DOWN,
                    KeyModifiers(altGr = true),
                    scanCode = 27,
                ),
            ),
        )
        assertEquals(
            KeyMapResult.ConsumeNoOp,
            mapper.handle(
                HardwareKeyEvent(
                    HardwareKeyCode.RIGHT_BRACKET,
                    KeyActionType.UP,
                    KeyModifiers(altGr = true),
                    scanCode = 27,
                ),
            ),
        )

        // Also works via physical scanCode 27 when Android reports UNKNOWN
        assertEquals(
            KeyMapResult.CommitText("~"),
            mapper.handle(
                HardwareKeyEvent(
                    HardwareKeyCode.UNKNOWN,
                    KeyActionType.DOWN,
                    KeyModifiers(altGr = true),
                    scanCode = 27,
                ),
            ),
        )

        // Normal ¨ (no AltGr) and Shift+¨ (^) stay untouched
        assertEquals(
            KeyMapResult.CommitText("¨"),
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.RIGHT_BRACKET, KeyActionType.DOWN, scanCode = 27)),
        )
        assertEquals(
            KeyMapResult.CommitText("^"),
            mapper.handle(
                HardwareKeyEvent(HardwareKeyCode.RIGHT_BRACKET, KeyActionType.DOWN, KeyModifiers(shift = true), scanCode = 27),
            ),
        )

        // Other AltGr combinations (e.g. AltGr+2, AltGr+EQUALS) still PassThrough untouched
        assertEquals(
            KeyMapResult.PassThrough,
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.DIGIT_2, KeyActionType.DOWN, KeyModifiers(altGr = true))),
        )
        assertEquals(
            KeyMapResult.PassThrough,
            mapper.handle(HardwareKeyEvent(HardwareKeyCode.EQUALS, KeyActionType.DOWN, KeyModifiers(altGr = true))),
        )

        // When disabled, AltGr + RIGHT_BRACKET falls back to PassThrough
        mapper.setImmediateAltGrTilde(false)
        assertEquals(
            KeyMapResult.PassThrough,
            mapper.handle(
                HardwareKeyEvent(
                    HardwareKeyCode.RIGHT_BRACKET,
                    KeyActionType.DOWN,
                    KeyModifiers(altGr = true),
                    scanCode = 27,
                ),
            ),
        )

        // Non-Nordic layouts still PassThrough even when immediateAltGrTilde is true
        mapper.setImmediateAltGrTilde(true)
        mapper.setLayout(LayoutId.US_QWERTY)
        assertEquals(
            KeyMapResult.PassThrough,
            mapper.handle(
                HardwareKeyEvent(
                    HardwareKeyCode.RIGHT_BRACKET,
                    KeyActionType.DOWN,
                    KeyModifiers(altGr = true),
                    scanCode = 27,
                ),
            ),
        )
    }
}
