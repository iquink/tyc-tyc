package dev.tyctyc.layouts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SplitLayoutConfigTest {

    @Test
    fun `default split config matches safe bounds and defaults to CENTER_SLOT`() {
        val cfg = SplitLayoutConfig.DEFAULT
        assertEquals(0.78f, cfg.halfWidthScale, 0.0001f)
        assertEquals(1.10f, cfg.heightScale, 0.0001f)
        assertEquals(SplitDuplicatePlacement.CENTER_SLOT, cfg.duplicatePlacement)
    }

    @Test
    fun `sanitized clamps out-of-range and non-finite scale values safely`() {
        val low = SplitLayoutConfig.sanitized(halfWidthScale = 0.10f, heightScale = 0.20f)
        assertEquals(SplitLayoutConfig.MIN_HALF_WIDTH_SCALE, low.halfWidthScale, 0.0001f)
        assertEquals(SplitLayoutConfig.MIN_HEIGHT_SCALE, low.heightScale, 0.0001f)

        val high = SplitLayoutConfig.sanitized(halfWidthScale = 2.5f, heightScale = 4.0f)
        assertEquals(SplitLayoutConfig.MAX_HALF_WIDTH_SCALE, high.halfWidthScale, 0.0001f)
        assertEquals(SplitLayoutConfig.MAX_HEIGHT_SCALE, high.heightScale, 0.0001f)

        val nonFinite = SplitLayoutConfig.sanitized(
            halfWidthScale = Float.NaN,
            heightScale = Float.POSITIVE_INFINITY,
            minCenterSlotWidthDp = Float.NEGATIVE_INFINITY,
        )
        assertEquals(SplitLayoutConfig.DEFAULT_HALF_WIDTH_SCALE, nonFinite.halfWidthScale, 0.0001f)
        assertEquals(SplitLayoutConfig.DEFAULT_HEIGHT_SCALE, nonFinite.heightScale, 0.0001f)
        assertEquals(SplitLayoutConfig.DEFAULT_MIN_CENTER_SLOT_WIDTH_DP, nonFinite.minCenterSlotWidthDp, 0.0001f)
    }

    @Test
    fun `direct constructor fails fast on invalid scale bounds`() {
        assertThrows(IllegalArgumentException::class.java) {
            SplitLayoutConfig(halfWidthScale = 0.30f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SplitLayoutConfig(halfWidthScale = 1.20f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SplitLayoutConfig(heightScale = 0.50f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SplitLayoutConfig(heightScale = 1.60f)
        }
    }

    @Test
    fun `split geometry preserves total weight 1 and expands center gap as halves narrow`() {
        val wideHalves = SplitLayoutConfig(halfWidthScale = 1.0f, heightScale = 0.85f).computeGeometry(800f)
        val defaultHalves = SplitLayoutConfig.DEFAULT.computeGeometry(800f)
        val narrowHalves = SplitLayoutConfig(halfWidthScale = 0.55f, heightScale = 1.35f).computeGeometry(800f)

        assertEquals(1.0f, wideHalves.totalFraction, 0.0001f)
        assertEquals(1.0f, defaultHalves.totalFraction, 0.0001f)
        assertEquals(1.0f, narrowHalves.totalFraction, 0.0001f)

        assertTrue(wideHalves.centerGapFraction < defaultHalves.centerGapFraction)
        assertTrue(defaultHalves.centerGapFraction < narrowHalves.centerGapFraction)
        assertTrue(wideHalves.centerGapWidthDp < narrowHalves.centerGapWidthDp)

        assertEquals(42f * 0.85f, wideHalves.scaledKeyHeightDp, 0.001f)
        assertEquals(42f * 1.10f, defaultHalves.scaledKeyHeightDp, 0.001f)
        assertEquals(42f * 1.35f, narrowHalves.scaledKeyHeightDp, 0.001f)
    }

    @Test
    fun `AUTO placement picks CENTER_SLOT when gap width meets threshold and TOP_BAR when too narrow`() {
        val auto = SplitLayoutConfig(
            halfWidthScale = 0.80f, // gapFraction = 1 - 2*(0.44*0.80) = 0.296
            duplicatePlacement = SplitDuplicatePlacement.AUTO,
            minCenterSlotWidthDp = 120f,
        )

        val landscapeWide = auto.computeGeometry(containerWidthDp = 800f) // gap = 236.8 dp >= 120 dp
        assertEquals(ResolvedDuplicatePlacement.CENTER_SLOT, landscapeWide.resolvedPlacement)

        val narrowPreview = auto.computeGeometry(containerWidthDp = 320f) // gap = 94.7 dp < 120 dp
        assertEquals(ResolvedDuplicatePlacement.TOP_BAR, narrowPreview.resolvedPlacement)

        // Explicit TOP_BAR / CENTER_SLOT always honor explicit choice
        assertEquals(
            ResolvedDuplicatePlacement.TOP_BAR,
            auto.copy(duplicatePlacement = SplitDuplicatePlacement.TOP_BAR).computeGeometry(800f).resolvedPlacement,
        )
        assertEquals(
            ResolvedDuplicatePlacement.CENTER_SLOT,
            auto.copy(duplicatePlacement = SplitDuplicatePlacement.CENTER_SLOT).computeGeometry(320f).resolvedPlacement,
        )
    }

    @Test
    fun `SplitDuplicatePlacement parses codes case-insensitively`() {
        assertEquals(SplitDuplicatePlacement.TOP_BAR, SplitDuplicatePlacement.fromCode("top_bar"))
        assertEquals(SplitDuplicatePlacement.CENTER_SLOT, SplitDuplicatePlacement.fromCode(" CENTER_SLOT "))
        assertEquals(SplitDuplicatePlacement.AUTO, SplitDuplicatePlacement.fromCode("auto"))
        assertNull(SplitDuplicatePlacement.fromCode("invalid"))
    }
}
