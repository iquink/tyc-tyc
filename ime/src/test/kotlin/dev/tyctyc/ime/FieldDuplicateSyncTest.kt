package dev.tyctyc.ime

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FieldDuplicateSyncTest {

    @Test
    fun `buildFromSurrounding places caret accurately at start, middle, end, and with selection`() {
        val mid = FieldDuplicateSync.buildFromSurrounding(
            before = "Привет ",
            selected = "",
            after = "мир",
            rawSelStart = 7,
        )
        assertEquals("Привет мир", mid.text)
        assertEquals(7, mid.selectionStart)
        assertEquals(7, mid.selectionEnd)
        assertEquals(7, mid.caretIndex)
        assertFalse(mid.hasSelectionRange)
        assertFalse(mid.hasComposing)

        val selected = FieldDuplicateSync.buildFromSurrounding(
            before = "Åäö ",
            selected = "test",
            after = "!",
            rawSelStart = 4,
        )
        assertEquals("Åäö test!", selected.text)
        assertEquals(4, selected.normalizedSelectionStart)
        assertEquals(8, selected.normalizedSelectionEnd)
        assertEquals(8, selected.caretIndex)
        assertTrue(selected.hasSelectionRange)
    }

    @Test
    fun `buildFromSurrounding tracks composing flag and projects composing span into preview`() {
        val state = FieldDuplicateSync.buildFromSurrounding(
            before = "hello wo",
            selected = "",
            after = "",
            rawSelStart = 18,
            composingStart = 16,
            composingEnd = 18,
        )
        assertTrue(state.hasComposing)
        assertEquals(6 until 8, state.validComposingRange)

        val noComp = FieldDuplicateSync.buildFromSurrounding(
            before = "hello",
            selected = "",
            after = "",
            rawSelStart = 5,
            composingStart = -1,
            composingEnd = -1,
        )
        assertFalse(noComp.hasComposing)
        assertNull(noComp.validComposingRange)
    }

    @Test
    fun `buildFromSurrounding preserves 1-to-1 caret index across newlines and strips broken surrogates`() {
        val pair = String(Character.toChars(0x1F680))
        val orphanLow = pair[1].toString()
        val orphanHigh = pair[0].toString()

        val state = FieldDuplicateSync.buildFromSurrounding(
            before = "${orphanLow}ab\nc",
            selected = "",
            after = "d$orphanHigh",
        )
        assertEquals("ab↵cd", state.text)
        assertEquals(4, state.caretIndex)
    }

    @Test
    fun `buildFromFullText windows long text around cursor without splitting surrogate pairs`() {
        val pair = String(Character.toChars(0x1F680))
        val text = "a".repeat(30) + pair + "b".repeat(30)
        val state = FieldDuplicateSync.buildFromFullText(
            fullText = text,
            rawSelStart = 32,
            rawSelEnd = 32,
            maxCodeUnits = 20,
        )
        assertTrue(state.text.length <= 20)
        assertTrue(state.caretIndex in 0..state.text.length)
        assertFalse(Character.isLowSurrogate(state.text.first()))
        assertFalse(Character.isHighSurrogate(state.text.last()))
    }

    @Test
    fun `backward and forward cursor steps handle BMP and UTF-16 surrogate pairs`() {
        val pair = String(Character.toChars(0x1F680))
        assertEquals(0, FieldDuplicateSync.backwardStepCodeUnits(""))
        assertEquals(0, FieldDuplicateSync.forwardStepCodeUnits(""))
        assertEquals(1, FieldDuplicateSync.backwardStepCodeUnits("åä"))
        assertEquals(1, FieldDuplicateSync.forwardStepCodeUnits("öя"))
        assertEquals(2, FieldDuplicateSync.backwardStepCodeUnits("a$pair"))
        assertEquals(2, FieldDuplicateSync.forwardStepCodeUnits("${pair}b"))
    }

    @Test
    fun `sensitive input hard-disables preview text, caret, and composing state`() {
        val s1 = FieldDuplicateSync.buildFromSurrounding(
            before = "secret",
            selected = "123",
            after = "!",
            rawSelStart = 6,
            composingStart = 0,
            composingEnd = 6,
            isSensitive = true,
        )
        assertEquals(FieldDuplicateState.EMPTY, s1)
        assertEquals("", s1.text)
        assertEquals(0, s1.caretIndex)
        assertFalse(s1.hasComposing)

        val s2 = FieldDuplicateSync.buildFromFullText(
            fullText = "top-secret",
            rawSelStart = 4,
            rawSelEnd = 10,
            composingStart = 0,
            composingEnd = 4,
            isSensitive = true,
        )
        assertEquals(FieldDuplicateState.EMPTY, s2)
    }
}
