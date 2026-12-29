package dev.tyctyc.ime

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ImeInsetsCalculatorTest {

    @Test
    fun `portrait uses live navigationBars inset when available`() {
        val nav = ImeInsetsCalculator.resolvePortraitBottomNavInsetPx(
            isLandscape = false,
            windowInsetNavBottomPx = 126,
            windowMetricsNavBottomPx = 126,
            hasReceivedWindowInsets = true,
            resourceFallbackNavHeightPx = 120,
            alreadyInsetByWindowPx = 0,
        )
        assertEquals(126, nav)
    }

    @Test
    fun `portrait falls back before first onApplyWindowInsets when live inset is zero`() {
        val fromMetrics = ImeInsetsCalculator.resolvePortraitBottomNavInsetPx(
            isLandscape = false,
            windowInsetNavBottomPx = 0,
            windowMetricsNavBottomPx = 126,
            hasReceivedWindowInsets = false,
            resourceFallbackNavHeightPx = 120,
            alreadyInsetByWindowPx = 0,
        )
        assertEquals(126, fromMetrics)

        val fromResource = ImeInsetsCalculator.resolvePortraitBottomNavInsetPx(
            isLandscape = false,
            windowInsetNavBottomPx = 0,
            windowMetricsNavBottomPx = 0,
            hasReceivedWindowInsets = false,
            resourceFallbackNavHeightPx = 120,
            alreadyInsetByWindowPx = 0,
        )
        assertEquals(120, fromResource)
    }

    @Test
    fun `portrait avoids double padding when host window already inset above nav bar`() {
        val nav = ImeInsetsCalculator.resolvePortraitBottomNavInsetPx(
            isLandscape = false,
            windowInsetNavBottomPx = 0,
            windowMetricsNavBottomPx = 126,
            hasReceivedWindowInsets = true,
            resourceFallbackNavHeightPx = 126,
            alreadyInsetByWindowPx = 126,
        )
        assertEquals(0, nav)
    }

    @Test
    fun `landscape never adds bottom nav inset to split gap or container`() {
        val nav = ImeInsetsCalculator.resolvePortraitBottomNavInsetPx(
            isLandscape = true,
            windowInsetNavBottomPx = 126,
            windowMetricsNavBottomPx = 126,
            hasReceivedWindowInsets = true,
            resourceFallbackNavHeightPx = 126,
            alreadyInsetByWindowPx = 0,
        )
        assertEquals(0, nav)
    }

    @Test
    fun `portrait compute aligns contentTopInsets with total height and excludes 3-button navbar from touchable region`() {
        val bounds = KeyboardInsetsBounds(
            contentTopPx = 1594,
            contentBottomPx = 2400,
            totalHeightPx = 806, // 680 keys + 126 nav bar padding
            windowWidthPx = 1080,
            bottomNavInsetPx = 126,
            isSplitMode = false,
        )

        val computed = ImeInsetsCalculator.compute(
            bounds = bounds,
            windowHeightPx = 2400,
            fallbackContentTopPx = 1700,
            hasValidSplitRects = false,
        )

        assertEquals(1594, computed.contentTopInsets)
        assertEquals(1594, computed.visibleTopInsets)
        assertEquals(TouchableMode.PORTRAIT_ABOVE_NAV_BAR_REGION, computed.touchableMode)
        assertEquals(2274, computed.portraitTouchableBottomPx)
    }

    @Test
    fun `before first Compose measurement compute preserves super fallback contentTopInsets instead of clobbering with zero`() {
        val computed = ImeInsetsCalculator.compute(
            bounds = KeyboardInsetsBounds(),
            windowHeightPx = 2400,
            fallbackContentTopPx = 1650,
            hasValidSplitRects = false,
        )

        assertEquals(1650, computed.contentTopInsets)
        assertEquals(1650, computed.visibleTopInsets)
        assertEquals(TouchableMode.CONTENT, computed.touchableMode)
        assertNull(computed.portraitTouchableBottomPx)
    }

    @Test
    fun `split landscape mode preserves SPLIT_REGION touchable mode for center gap pass-through`() {
        val bounds = KeyboardInsetsBounds(
            contentTopPx = 560,
            contentBottomPx = 1080,
            totalHeightPx = 520,
            windowWidthPx = 2400,
            bottomNavInsetPx = 0,
            isSplitMode = true,
        )

        val computed = ImeInsetsCalculator.compute(
            bounds = bounds,
            windowHeightPx = 1080,
            fallbackContentTopPx = 560,
            hasValidSplitRects = true,
            hasValidDuplicateRect = false,
        )

        assertEquals(560, computed.contentTopInsets)
        assertEquals(560, computed.visibleTopInsets)
        assertEquals(TouchableMode.SPLIT_REGION, computed.touchableMode)
        assertEquals(false, computed.includeDuplicateInSplitRegion)
        assertNull(computed.portraitTouchableBottomPx)
    }

    @Test
    fun `split landscape mode includes center duplicate slot in SPLIT_REGION when visible`() {
        val bounds = KeyboardInsetsBounds(
            contentTopPx = 500,
            contentBottomPx = 1080,
            totalHeightPx = 580,
            windowWidthPx = 2400,
            bottomNavInsetPx = 0,
            isSplitMode = true,
        )

        val computed = ImeInsetsCalculator.compute(
            bounds = bounds,
            windowHeightPx = 1080,
            fallbackContentTopPx = 500,
            hasValidSplitRects = true,
            hasValidDuplicateRect = true,
        )

        assertEquals(500, computed.contentTopInsets)
        assertEquals(500, computed.visibleTopInsets)
        assertEquals(TouchableMode.SPLIT_REGION, computed.touchableMode)
        assertEquals(true, computed.includeDuplicateInSplitRegion)
        assertNull(computed.portraitTouchableBottomPx)
    }
}
