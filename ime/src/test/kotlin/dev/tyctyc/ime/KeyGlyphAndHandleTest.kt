package dev.tyctyc.ime

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KeyGlyphAndHandleTest {

    @Test
    fun `KeyGlyphSizing scales letter glyphs above legacy 17sp while protecting narrow keys and multi-char actions`() {
        // Portrait standard key (36dp x 48dp): larger and clearer than legacy 17sp, fits safely within inner bounds
        val portraitLetter = KeyGlyphSizing.computeFontSizeSp(
            keyWidthDp = 36f,
            keyHeightDp = 48f,
            visualInsetDp = 1.5f,
            label = "Й",
            isActionKey = false,
        )
        assertTrue(portraitLetter > 18f, "Expected portrait letter glyph > 18sp, got $portraitLetter")
        assertTrue(portraitLetter <= 25f)

        // Landscape split tall key (44dp x 52dp): scales proportionally up to safe max
        val landscapeLetter = KeyGlyphSizing.computeFontSizeSp(
            keyWidthDp = 44f,
            keyHeightDp = 52f,
            visualInsetDp = 1.5f,
            label = "Å",
            isActionKey = false,
        )
        assertTrue(landscapeLetter >= portraitLetter)
        assertTrue(landscapeLetter <= 25f)

        // Narrow Russian split key (24dp x 46dp): shrinks gracefully by width guard without overflowing
        val narrowLetter = KeyGlyphSizing.computeFontSizeSp(
            keyWidthDp = 24f,
            keyHeightDp = 46f,
            visualInsetDp = 1.5f,
            label = "Щ",
            isActionKey = false,
        )
        assertTrue(narrowLetter < portraitLetter)
        assertTrue(narrowLetter >= 14f)

        // Multi-char action label (?123) on compact capped bottom row (40dp x 38dp) fits safely
        val symbolsAction = KeyGlyphSizing.computeFontSizeSp(
            keyWidthDp = 40f,
            keyHeightDp = 38f,
            visualInsetDp = 1.5f,
            label = "?123",
            isActionKey = true,
        )
        assertTrue(symbolsAction in 10f..14f)

        // Single-glyph action key (⌫) stays comfortably larger than multi-char text labels
        val backspaceGlyph = KeyGlyphSizing.computeFontSizeSp(
            keyWidthDp = 44f,
            keyHeightDp = 44f,
            visualInsetDp = 1.5f,
            label = "⌫",
            isActionKey = true,
        )
        assertTrue(backspaceGlyph > symbolsAction)
    }

    @Test
    fun `SelectionHandleGeometry rejects stale TextLayoutResult and tracks live verticalScrollYPx in same frame`() {
        val displayText = "Line 1\nLine 2\nLine 3"

        // Stale TextLayoutResult from previous windowOrigin/text MUST return null (zero ghost handles)
        val stale = SelectionHandleGeometry.resolveHandles(
            hasSelectionRange = true,
            isSensitiveInput = false,
            expectedDisplayText = displayText,
            layoutText = "Old window text",
            startLeftPx = 20f,
            startBottomPx = 60f,
            endLeftPx = 120f,
            endBottomPx = 100f,
            textPaddingHPx = 12f,
            textPaddingVPx = 8f,
            verticalScrollYPx = 0,
            viewportWidthPx = 300,
            viewportHeightPx = 180,
            knobRadiusPx = 10f,
            stemHeightPx = 6f,
        )
        assertNull(stale)

        // Sensitive input always suppresses handles
        val sensitive = SelectionHandleGeometry.resolveHandles(
            hasSelectionRange = true,
            isSensitiveInput = true,
            expectedDisplayText = displayText,
            layoutText = displayText,
            startLeftPx = 20f,
            startBottomPx = 60f,
            endLeftPx = 120f,
            endBottomPx = 100f,
            textPaddingHPx = 12f,
            textPaddingVPx = 8f,
            verticalScrollYPx = 0,
            viewportWidthPx = 300,
            viewportHeightPx = 180,
            knobRadiusPx = 10f,
            stemHeightPx = 6f,
        )
        assertNull(sensitive)

        // Same-frame scroll shift updates both handle Y coordinates by exact -scrollDelta with zero lag
        val atTop = SelectionHandleGeometry.resolveHandles(
            hasSelectionRange = true,
            isSensitiveInput = false,
            expectedDisplayText = displayText,
            layoutText = displayText,
            startLeftPx = 20f,
            startBottomPx = 60f,
            endLeftPx = 120f,
            endBottomPx = 140f,
            textPaddingHPx = 12f,
            textPaddingVPx = 8f,
            verticalScrollYPx = 0,
            viewportWidthPx = 300,
            viewportHeightPx = 180,
            knobRadiusPx = 10f,
            stemHeightPx = 6f,
        )
        assertNotNull(atTop)
        atTop!!
        assertTrue(atTop.startHandle.isVisible)
        assertTrue(atTop.endHandle.isVisible)

        val scrolled = SelectionHandleGeometry.resolveHandles(
            hasSelectionRange = true,
            isSensitiveInput = false,
            expectedDisplayText = displayText,
            layoutText = displayText,
            startLeftPx = 20f,
            startBottomPx = 60f,
            endLeftPx = 120f,
            endBottomPx = 140f,
            textPaddingHPx = 12f,
            textPaddingVPx = 8f,
            verticalScrollYPx = 100,
            viewportWidthPx = 300,
            viewportHeightPx = 180,
            knobRadiusPx = 10f,
            stemHeightPx = 6f,
        )
        assertNotNull(scrolled)
        scrolled!!
        assertEquals(atTop.startHandle.knobCenterYPx - 100f, scrolled.startHandle.knobCenterYPx, 0.001f)
        assertEquals(atTop.endHandle.knobCenterYPx - 100f, scrolled.endHandle.knobCenterYPx, 0.001f)
        // Start handle scrolled completely above viewport -> not visible and cannot be hit-tested
        assertFalse(scrolled.startHandle.isVisible)
        assertTrue(scrolled.endHandle.isVisible)

        // Hit-testing selects visible end handle, ignores off-screen start handle, and returns null far away
        assertEquals(
            ActiveSelectionHandle.END,
            SelectionHandleGeometry.hitTestHandle(
                handles = scrolled,
                touchXPx = scrolled.endHandle.xPx + 4f,
                touchYPx = scrolled.endHandle.knobCenterYPx - 3f,
                hitRadiusPx = 32f,
            ),
        )
        assertNull(
            SelectionHandleGeometry.hitTestHandle(
                handles = scrolled,
                touchXPx = scrolled.startHandle.xPx,
                touchYPx = scrolled.startHandle.knobCenterYPx,
                hitRadiusPx = 32f,
            ),
        )
        assertNull(
            SelectionHandleGeometry.hitTestHandle(
                handles = atTop,
                touchXPx = 280f,
                touchYPx = 170f,
                hitRadiusPx = 24f,
            ),
        )
    }
}
