package dev.tyctyc.ime

import dev.tyctyc.layouts.SplitDuplicatePlacement
import dev.tyctyc.layouts.SplitLayoutConfig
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
            hasValidBottomBarRect = true,
        )

        assertEquals(500, computed.contentTopInsets)
        assertEquals(500, computed.visibleTopInsets)
        assertEquals(TouchableMode.SPLIT_REGION, computed.touchableMode)
        assertEquals(true, computed.includeDuplicateInSplitRegion)
        assertEquals(true, computed.includeBottomBarInSplitRegion)
        assertNull(computed.portraitTouchableBottomPx)
    }

    @Test
    fun `center duplicate slot height is invariant to fontSizeSp and text length and aligns with SPLIT_REGION`() {
        val baseConfig = SplitLayoutConfig(
            halfWidthScale = 0.78f,
            heightScale = 1.10f,
            duplicatePlacement = SplitDuplicatePlacement.CENTER_SLOT,
        )
        val geometry = baseConfig.computeGeometry(containerWidthDp = 840f)
        val expectedUpperHeightDp = 42f * 1.10f * 3f + 5f * 2f + 6f + 5f
        val expectedBottomKeyHeightDp = (42f * 1.10f * 0.82f).coerceIn(30f, 44f)
        val expectedBottomHeightDp = expectedBottomKeyHeightDp + 6f
        val expectedFixedHeightDp = expectedUpperHeightDp + expectedBottomHeightDp
        assertEquals(expectedUpperHeightDp, geometry.fixedSplitUpperRowsHeightDp, 0.001f)
        assertEquals(expectedBottomKeyHeightDp, geometry.bottomRowKeyHeightDp, 0.001f)
        assertEquals(expectedBottomHeightDp, geometry.fixedSplitBottomRowHeightDp, 0.001f)
        assertEquals(expectedFixedHeightDp, geometry.fixedSplitHeightDp, 0.001f)
        assertEquals(42f, geometry.fixedTopDuplicateBarHeightDp, 0.001f)

        // Changing fontSizeSp (11..22 sp) or loading short/long/20k text never changes split slot height
        val fontSizes = listOf(11f, 13f, 18f, 22f)
        val texts = listOf("", "short", "A".repeat(450), "B".repeat(2000), "C".repeat(25_000))
        fontSizes.forEach { sp ->
            texts.forEach { text ->
                val settings = ImeSettings(
                    splitHalfWidthScale = baseConfig.halfWidthScale,
                    splitHeightScale = baseConfig.heightScale,
                    splitDuplicatePlacement = baseConfig.duplicatePlacement,
                    duplicateFontSizeSp = sp,
                    duplicateTextMode = DuplicateTextMode.FULL_TEXT,
                ).sanitized()
                val preview = FieldDuplicateSync.buildForModeFromText(
                    fullText = text,
                    mode = settings.duplicateTextMode,
                    windowLimitChars = settings.duplicateWindowLimitChars,
                    visibleCharsLimit = settings.duplicateVisibleCharsLimit,
                    rawSelStart = text.length,
                    rawSelEnd = text.length,
                )
                val g = settings.splitLayoutConfig.computeGeometry(containerWidthDp = 840f)
                assertEquals(expectedFixedHeightDp, g.fixedSplitHeightDp, 0.001f)
                assertEquals(42f, g.fixedTopDuplicateBarHeightDp, 0.001f)
                assertEquals(sp, settings.duplicateFontSizeSp, 0.0001f)
                assertEquals(text.length.coerceAtMost(FieldDuplicateSync.FULL_TEXT_MAX_CHARS), preview.text.length)
            }
        }

        // Center slot duplicate vertical bounds clamp strictly to the fixed split half bounds [splitTop, splitBottom]
        assertEquals(
            520 to 1080,
            ImeInsetsCalculator.alignDuplicateVerticalBoundsForSplit(
                duplicateTop = 410,    // oversized transient top
                duplicateBottom = 1120, // oversized transient bottom
                splitTop = 520,
                splitBottom = 1080,
            ),
        )

        // TOP_BAR duplicate placement above split halves preserves its own fixed top bar height
        assertEquals(
            420 to 520,
            ImeInsetsCalculator.alignDuplicateVerticalBoundsForSplit(
                duplicateTop = 420,
                duplicateBottom = 520,
                splitTop = 520,
                splitBottom = 1080,
            ),
        )

        // Bottom bar vertical bounds never spill upward into split gap and clamp to contentBottom
        assertEquals(
            960 to 1080,
            ImeInsetsCalculator.alignBottomBarVerticalBoundsForSplit(
                bottomBarTop = 940,     // transient upward overlap into split halves/gap
                bottomBarBottom = 1100, // transient downward overflow
                splitBottom = 960,
                contentBottom = 1080,
            ),
        )
        assertEquals(
            960 to 1072,
            ImeInsetsCalculator.alignBottomBarVerticalBoundsForSplit(
                bottomBarTop = 960,
                bottomBarBottom = 1072,
                splitBottom = 960,
                contentBottom = 1080,
            ),
        )
    }
}
