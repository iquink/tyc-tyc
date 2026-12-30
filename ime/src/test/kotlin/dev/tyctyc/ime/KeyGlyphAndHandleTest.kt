package dev.tyctyc.ime

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KeyGlyphAndHandleTest {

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
