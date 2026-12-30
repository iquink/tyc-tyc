package dev.tyctyc.layouts

enum class SplitDuplicatePlacement(val code: String, val shortLabel: String) {
    TOP_BAR("top_bar", "TOP"),
    CENTER_SLOT("center_slot", "CENTER"),
    AUTO("auto", "AUTO");

    companion object {
        fun fromCode(code: String?): SplitDuplicatePlacement? =
            entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) }
    }
}

enum class ResolvedDuplicatePlacement {
    TOP_BAR,
    CENTER_SLOT,
}

/**
 * Computed horizontal weights and scaled key height for landscape split mode.
 */
data class SplitGeometry(
    val halfFraction: Float,
    val centerGapFraction: Float,
    val centerGapWidthDp: Float,
    val scaledKeyHeightDp: Float,
    val bottomRowKeyHeightDp: Float = scaledKeyHeightDp,
    val resolvedPlacement: ResolvedDuplicatePlacement,
) {
    val totalFraction: Float
        get() = halfFraction * 2f + centerGapFraction

    /**
     * Exact deterministic height of a 4-row split keyboard in dp.
     * Equals [fixedSplitUpperRowsHeightDp] + [fixedSplitBottomRowHeightDp].
     * Depends strictly on [SplitLayoutConfig] scales/caps — never on font size or text length.
     */
    val fixedSplitHeightDp: Float
        get() = fixedSplitUpperRowsHeightDp + fixedSplitBottomRowHeightDp

    /**
     * Height of the upper 3 split rows (left/right letter halves and center duplicate slot).
     */
    val fixedSplitUpperRowsHeightDp: Float
        get() = scaledKeyHeightDp * SplitLayoutConfig.SPLIT_UPPER_KEY_ROWS +
            SplitLayoutConfig.SPLIT_ROW_SPACING_DP * (SplitLayoutConfig.SPLIT_UPPER_KEY_ROWS - 1) +
            SplitLayoutConfig.SPLIT_HALF_VERTICAL_PADDING_DP +
            SplitLayoutConfig.SPLIT_ROW_SPACING_DP

    /**
     * Height of the unified bottom row (containing the single long Space bar in split mode),
     * independently scaled and capped via [bottomRowKeyHeightDp].
     */
    val fixedSplitBottomRowHeightDp: Float
        get() = bottomRowKeyHeightDp + SplitLayoutConfig.SPLIT_HALF_VERTICAL_PADDING_DP

    /**
     * Fixed height for TOP_BAR duplicate placement so font size changes never shift keyboard height.
     */
    val fixedTopDuplicateBarHeightDp: Float
        get() = SplitLayoutConfig.TOP_DUPLICATE_BAR_HEIGHT_DP
}

/**
 * Pure-JVM configuration for landscape split keyboard sizing and duplicate-field placement.
 * Keeps safe bounds centralized in `:layouts` so UI components never hardcode magic scale values.
 */
data class SplitLayoutConfig(
    /** Scales left/right half widths; smaller values free more central space for the duplicate slot. */
    val halfWidthScale: Float = DEFAULT_HALF_WIDTH_SCALE,
    /** Scales key row & center slot height in landscape split mode. */
    val heightScale: Float = DEFAULT_HEIGHT_SCALE,
    /** Where the landscape duplicate field is placed: TOP_BAR, CENTER_SLOT, or AUTO by center width. */
    val duplicatePlacement: SplitDuplicatePlacement = DEFAULT_PLACEMENT,
    /** Minimum center gap width in dp required by AUTO mode to place the duplicate in the center slot. */
    val minCenterSlotWidthDp: Float = DEFAULT_MIN_CENTER_SLOT_WIDTH_DP,
    /** Separate multiplier for the landscape bottom row height relative to scaled upper key height. */
    val bottomRowHeightMultiplier: Float = DEFAULT_BOTTOM_ROW_HEIGHT_MULTIPLIER,
    /** Maximum key height cap in dp for the landscape bottom row so tall split scales stay compact. */
    val bottomRowMaxKeyHeightDp: Float = DEFAULT_BOTTOM_ROW_MAX_KEY_HEIGHT_DP,
) {
    init {
        require(halfWidthScale.isFinite() && halfWidthScale in MIN_HALF_WIDTH_SCALE..MAX_HALF_WIDTH_SCALE) {
            "halfWidthScale must be in $MIN_HALF_WIDTH_SCALE..$MAX_HALF_WIDTH_SCALE, got $halfWidthScale"
        }
        require(heightScale.isFinite() && heightScale in MIN_HEIGHT_SCALE..MAX_HEIGHT_SCALE) {
            "heightScale must be in $MIN_HEIGHT_SCALE..$MAX_HEIGHT_SCALE, got $heightScale"
        }
        require(minCenterSlotWidthDp.isFinite() && minCenterSlotWidthDp > 0f) {
            "minCenterSlotWidthDp must be finite and > 0"
        }
        require(
            bottomRowHeightMultiplier.isFinite() &&
                bottomRowHeightMultiplier in MIN_BOTTOM_ROW_HEIGHT_MULTIPLIER..MAX_BOTTOM_ROW_HEIGHT_MULTIPLIER,
        ) {
            "bottomRowHeightMultiplier must be in $MIN_BOTTOM_ROW_HEIGHT_MULTIPLIER..$MAX_BOTTOM_ROW_HEIGHT_MULTIPLIER, got $bottomRowHeightMultiplier"
        }
        require(
            bottomRowMaxKeyHeightDp.isFinite() &&
                bottomRowMaxKeyHeightDp in MIN_BOTTOM_ROW_KEY_HEIGHT_DP..MAX_BOTTOM_ROW_KEY_HEIGHT_CAP_DP,
        ) {
            "bottomRowMaxKeyHeightDp must be in $MIN_BOTTOM_ROW_KEY_HEIGHT_DP..$MAX_BOTTOM_ROW_KEY_HEIGHT_CAP_DP, got $bottomRowMaxKeyHeightDp"
        }
    }

    fun halfFraction(): Float = MAX_HALF_FRACTION * halfWidthScale

    fun centerGapFraction(): Float = (1f - halfFraction() * 2f).coerceIn(MIN_CENTER_GAP_FRACTION, MAX_CENTER_GAP_FRACTION)

    fun scaledKeyHeightDp(baseLandscapeKeyHeightDp: Float = BASE_LANDSCAPE_KEY_HEIGHT_DP): Float =
        baseLandscapeKeyHeightDp * heightScale

    fun bottomRowKeyHeightDp(baseLandscapeKeyHeightDp: Float = BASE_LANDSCAPE_KEY_HEIGHT_DP): Float =
        (scaledKeyHeightDp(baseLandscapeKeyHeightDp) * bottomRowHeightMultiplier)
            .coerceIn(MIN_BOTTOM_ROW_KEY_HEIGHT_DP, bottomRowMaxKeyHeightDp)

    fun computeGeometry(
        containerWidthDp: Float,
        baseLandscapeKeyHeightDp: Float = BASE_LANDSCAPE_KEY_HEIGHT_DP,
    ): SplitGeometry {
        val safeWidth = if (containerWidthDp.isFinite() && containerWidthDp > 0f) containerWidthDp else 0f
        val half = halfFraction()
        val gap = (1f - half * 2f).coerceAtLeast(MIN_CENTER_GAP_FRACTION)
        val gapWidthDp = safeWidth * gap
        val placement = when (duplicatePlacement) {
            SplitDuplicatePlacement.TOP_BAR -> ResolvedDuplicatePlacement.TOP_BAR
            SplitDuplicatePlacement.CENTER_SLOT -> ResolvedDuplicatePlacement.CENTER_SLOT
            SplitDuplicatePlacement.AUTO -> if (gapWidthDp >= minCenterSlotWidthDp) {
                ResolvedDuplicatePlacement.CENTER_SLOT
            } else {
                ResolvedDuplicatePlacement.TOP_BAR
            }
        }
        val upperKeyHeight = scaledKeyHeightDp(baseLandscapeKeyHeightDp)
        val bottomKeyHeight = bottomRowKeyHeightDp(baseLandscapeKeyHeightDp)
        return SplitGeometry(
            halfFraction = half,
            centerGapFraction = gap,
            centerGapWidthDp = gapWidthDp,
            scaledKeyHeightDp = upperKeyHeight,
            bottomRowKeyHeightDp = bottomKeyHeight,
            resolvedPlacement = placement,
        )
    }

    companion object {
        const val MIN_HALF_WIDTH_SCALE: Float = 0.55f
        const val MAX_HALF_WIDTH_SCALE: Float = 1.00f
        const val DEFAULT_HALF_WIDTH_SCALE: Float = 0.78f

        const val MIN_HEIGHT_SCALE: Float = 0.85f
        const val MAX_HEIGHT_SCALE: Float = 1.35f
        const val DEFAULT_HEIGHT_SCALE: Float = 1.10f

        const val MIN_BOTTOM_ROW_HEIGHT_MULTIPLIER: Float = 0.65f
        const val MAX_BOTTOM_ROW_HEIGHT_MULTIPLIER: Float = 1.00f
        const val DEFAULT_BOTTOM_ROW_HEIGHT_MULTIPLIER: Float = 0.82f

        const val MIN_BOTTOM_ROW_KEY_HEIGHT_DP: Float = 30f
        const val MAX_BOTTOM_ROW_KEY_HEIGHT_CAP_DP: Float = 56f
        const val DEFAULT_BOTTOM_ROW_MAX_KEY_HEIGHT_DP: Float = 44f

        const val MAX_HALF_FRACTION: Float = 0.44f
        const val MIN_CENTER_GAP_FRACTION: Float = 0.12f
        const val MAX_CENTER_GAP_FRACTION: Float = 0.55f
        const val BASE_LANDSCAPE_KEY_HEIGHT_DP: Float = 42f
        const val SPLIT_KEY_ROWS: Int = 4
        const val SPLIT_UPPER_KEY_ROWS: Int = 3
        const val SPLIT_ROW_SPACING_DP: Float = 5f
        const val SPLIT_HALF_VERTICAL_PADDING_DP: Float = 6f
        const val TOP_DUPLICATE_BAR_HEIGHT_DP: Float = 42f
        const val DEFAULT_MIN_CENTER_SLOT_WIDTH_DP: Float = 120f

        val DEFAULT_PLACEMENT: SplitDuplicatePlacement = SplitDuplicatePlacement.CENTER_SLOT
        val DEFAULT: SplitLayoutConfig = SplitLayoutConfig()

        fun clampHalfWidthScale(value: Float): Float =
            if (value.isFinite()) value.coerceIn(MIN_HALF_WIDTH_SCALE, MAX_HALF_WIDTH_SCALE)
            else DEFAULT_HALF_WIDTH_SCALE

        fun clampHeightScale(value: Float): Float =
            if (value.isFinite()) value.coerceIn(MIN_HEIGHT_SCALE, MAX_HEIGHT_SCALE)
            else DEFAULT_HEIGHT_SCALE

        fun clampBottomRowHeightMultiplier(value: Float): Float =
            if (value.isFinite()) value.coerceIn(MIN_BOTTOM_ROW_HEIGHT_MULTIPLIER, MAX_BOTTOM_ROW_HEIGHT_MULTIPLIER)
            else DEFAULT_BOTTOM_ROW_HEIGHT_MULTIPLIER

        fun clampBottomRowMaxKeyHeightDp(value: Float): Float =
            if (value.isFinite()) value.coerceIn(MIN_BOTTOM_ROW_KEY_HEIGHT_DP, MAX_BOTTOM_ROW_KEY_HEIGHT_CAP_DP)
            else DEFAULT_BOTTOM_ROW_MAX_KEY_HEIGHT_DP

        fun sanitized(
            halfWidthScale: Float = DEFAULT_HALF_WIDTH_SCALE,
            heightScale: Float = DEFAULT_HEIGHT_SCALE,
            duplicatePlacement: SplitDuplicatePlacement = DEFAULT_PLACEMENT,
            minCenterSlotWidthDp: Float = DEFAULT_MIN_CENTER_SLOT_WIDTH_DP,
            bottomRowHeightMultiplier: Float = DEFAULT_BOTTOM_ROW_HEIGHT_MULTIPLIER,
            bottomRowMaxKeyHeightDp: Float = DEFAULT_BOTTOM_ROW_MAX_KEY_HEIGHT_DP,
        ): SplitLayoutConfig {
            val safeMinWidth = if (minCenterSlotWidthDp.isFinite() && minCenterSlotWidthDp > 0f) {
                minCenterSlotWidthDp
            } else {
                DEFAULT_MIN_CENTER_SLOT_WIDTH_DP
            }
            return SplitLayoutConfig(
                halfWidthScale = clampHalfWidthScale(halfWidthScale),
                heightScale = clampHeightScale(heightScale),
                duplicatePlacement = duplicatePlacement,
                minCenterSlotWidthDp = safeMinWidth,
                bottomRowHeightMultiplier = clampBottomRowHeightMultiplier(bottomRowHeightMultiplier),
                bottomRowMaxKeyHeightDp = clampBottomRowMaxKeyHeightDp(bottomRowMaxKeyHeightDp),
            )
        }
    }
}
