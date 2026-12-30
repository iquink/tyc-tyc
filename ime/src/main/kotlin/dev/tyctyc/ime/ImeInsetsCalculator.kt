package dev.tyctyc.ime

import android.graphics.Rect
import android.graphics.Region
import android.inputmethodservice.InputMethodService

/**
 * Measured IME UI bounds in window coordinates used to compute insets and touchableRegion.
 *
 * [duplicateBarRect] holds the active duplicate preview rectangle in either `TOP_BAR` or
 * `CENTER_SLOT` placement, and is `null` whenever the duplicate is disabled or hidden by
 * `SecurityPolicy` (so the empty center gap stays click-through).
 */
data class KeyboardInsetsBounds(
    val contentTopPx: Int = 0,
    val contentBottomPx: Int = 0,
    val totalHeightPx: Int = 0,
    val windowWidthPx: Int = 0,
    val bottomNavInsetPx: Int = 0,
    val isSplitMode: Boolean = false,
    val leftHalfRect: Rect? = null,
    val rightHalfRect: Rect? = null,
    val bottomBarRect: Rect? = null,
    val duplicateBarRect: Rect? = null,
)

/**
 * Pure-JVM computed inset decision so core portrait/split inset math is directly unit-testable
 * without an Android runtime.
 */
data class ComputedImeInsets(
    val contentTopInsets: Int,
    val visibleTopInsets: Int,
    val touchableMode: TouchableMode,
    val portraitTouchableBottomPx: Int? = null,
    val includeDuplicateInSplitRegion: Boolean = false,
    val includeBottomBarInSplitRegion: Boolean = false,
)

enum class TouchableMode {
    CONTENT,
    SPLIT_REGION,
    PORTRAIT_ABOVE_NAV_BAR_REGION,
}

/**
 * Isolated insets and touchableRegion calculator for [TycInputMethodService].
 *
 * ANTI-REGRESSION (AGENTS.md):
 * Do NOT touch onComputeInsets or touchableRegion logic when editing layouts, key labels,
 * or TouchFeelConfig. Any change here must be a dedicated, explicitly reviewed change.
 */
object ImeInsetsCalculator {

    /**
     * Resolves the bottom navigation bar padding needed inside the portrait [KeyboardView] container.
     *
     * Rules:
     * - In landscape mode, always returns 0 (the 3-button nav bar sits on the side, not the bottom,
     *   and bottom padding must never be added to the split center gap).
     * - In portrait mode, prefers the live `WindowInsetsCompat.Type.navigationBars().bottom`.
     * - Before the first `onApplyWindowInsets` arrives (or if the IME view receives 0 while still
     *   extending to the bottom of the screen), falls back to `windowMetricsNavBottomPx` or the
     *   system `navigation_bar_height` dimen minus any inset already applied by the IME window frame.
     */
    fun resolvePortraitBottomNavInsetPx(
        isLandscape: Boolean,
        windowInsetNavBottomPx: Int,
        windowMetricsNavBottomPx: Int,
        hasReceivedWindowInsets: Boolean,
        resourceFallbackNavHeightPx: Int,
        alreadyInsetByWindowPx: Int = 0,
    ): Int {
        if (isLandscape) return 0

        val safeLive = windowInsetNavBottomPx.coerceAtLeast(0)
        if (safeLive > 0) return safeLive

        val safeAlready = alreadyInsetByWindowPx.coerceAtLeast(0)
        val safeMetrics = windowMetricsNavBottomPx.coerceAtLeast(0)
        if (safeMetrics > 0) {
            return (safeMetrics - safeAlready).coerceAtLeast(0)
        }

        if (!hasReceivedWindowInsets) {
            val safeFallback = resourceFallbackNavHeightPx.coerceAtLeast(0)
            return (safeFallback - safeAlready).coerceAtLeast(0)
        }

        return 0
    }

    /**
     * Pure calculation of `contentTopInsets`, `visibleTopInsets`, and touchable mode.
     */
    fun compute(
        bounds: KeyboardInsetsBounds,
        windowHeightPx: Int,
        fallbackContentTopPx: Int,
        hasValidSplitRects: Boolean,
        hasValidDuplicateRect: Boolean = false,
        hasValidBottomBarRect: Boolean = false,
    ): ComputedImeInsets {
        val resolvedTop = when {
            bounds.totalHeightPx > 0 && bounds.contentTopPx > 0 -> bounds.contentTopPx
            bounds.totalHeightPx > 0 && windowHeightPx > 0 ->
                (windowHeightPx - bounds.totalHeightPx).coerceAtLeast(0)
            else -> fallbackContentTopPx.coerceAtLeast(0)
        }

        if (hasValidSplitRects) {
            return ComputedImeInsets(
                contentTopInsets = resolvedTop,
                visibleTopInsets = resolvedTop,
                touchableMode = TouchableMode.SPLIT_REGION,
                includeDuplicateInSplitRegion = hasValidDuplicateRect,
                includeBottomBarInSplitRegion = hasValidBottomBarRect,
            )
        }

        if (!bounds.isSplitMode && bounds.bottomNavInsetPx > 0 && bounds.windowWidthPx > 0) {
            val resolvedBottom = when {
                bounds.contentBottomPx > resolvedTop -> bounds.contentBottomPx
                bounds.totalHeightPx > 0 -> resolvedTop + bounds.totalHeightPx
                windowHeightPx > resolvedTop -> windowHeightPx
                else -> resolvedTop
            }
            val touchableBottom = (resolvedBottom - bounds.bottomNavInsetPx).coerceAtLeast(resolvedTop)
            if (touchableBottom > resolvedTop) {
                return ComputedImeInsets(
                    contentTopInsets = resolvedTop,
                    visibleTopInsets = resolvedTop,
                    touchableMode = TouchableMode.PORTRAIT_ABOVE_NAV_BAR_REGION,
                    portraitTouchableBottomPx = touchableBottom,
                )
            }
        }

        return ComputedImeInsets(
            contentTopInsets = resolvedTop,
            visibleTopInsets = resolvedTop,
            touchableMode = TouchableMode.CONTENT,
        )
    }

    /**
     * Ensures a center-slot duplicate rectangle in split mode stays vertically aligned within
     * the fixed height of the left/right split halves (so `touchableRegion` never spills above
     * the fixed split slot even during transient layout frames).
     * For TOP_BAR placement (`duplicateBottom <= splitTop`), preserves the top bar bounds as-is.
     */
    fun alignDuplicateVerticalBoundsForSplit(
        duplicateTop: Int,
        duplicateBottom: Int,
        splitTop: Int,
        splitBottom: Int,
    ): Pair<Int, Int> {
        if (duplicateBottom <= duplicateTop) return duplicateTop to duplicateBottom
        // TOP_BAR sits strictly above the split halves -> preserve its own fixed height bounds.
        if (duplicateBottom <= splitTop) {
            return duplicateTop to duplicateBottom
        }
        // CENTER_SLOT overlaps the split halves vertically -> clamp strictly to fixed split height.
        val clampedTop = duplicateTop.coerceAtLeast(splitTop)
        val clampedBottom = duplicateBottom.coerceAtMost(splitBottom).coerceAtLeast(clampedTop)
        return clampedTop to clampedBottom
    }

    /**
     * Synchronizes the unified bottom row's vertical bounds with the split halves and container
     * bottom so a capped/resized landscape bottom row never spills upward into the click-through
     * center gap and never extends past the container bottom.
     */
    fun alignBottomBarVerticalBoundsForSplit(
        bottomBarTop: Int,
        bottomBarBottom: Int,
        splitBottom: Int,
        contentBottom: Int,
    ): Pair<Int, Int> {
        if (bottomBarBottom <= bottomBarTop) return bottomBarTop to bottomBarBottom
        val clampedTop = bottomBarTop.coerceAtLeast(splitBottom)
        val clampedBottom = if (contentBottom > clampedTop) {
            bottomBarBottom.coerceAtMost(contentBottom)
        } else {
            bottomBarBottom
        }.coerceAtLeast(clampedTop)
        return clampedTop to clampedBottom
    }

    fun apply(
        bounds: KeyboardInsetsBounds,
        outInsets: InputMethodService.Insets,
        windowHeightPx: Int = 0,
    ) {
        val left = bounds.leftHalfRect
        val right = bounds.rightHalfRect
        val bottomBar = bounds.bottomBarRect
        val dup = bounds.duplicateBarRect
        val hasValidSplitRects = bounds.isSplitMode &&
            left != null && !left.isEmpty &&
            right != null && !right.isEmpty
        val hasValidDuplicateRect = dup != null && !dup.isEmpty
        val hasValidBottomBarRect = bottomBar != null && !bottomBar.isEmpty

        val computed = compute(
            bounds = bounds,
            windowHeightPx = windowHeightPx,
            fallbackContentTopPx = outInsets.contentTopInsets,
            hasValidSplitRects = hasValidSplitRects,
            hasValidDuplicateRect = hasValidDuplicateRect,
            hasValidBottomBarRect = hasValidBottomBarRect,
        )

        outInsets.contentTopInsets = computed.contentTopInsets
        outInsets.visibleTopInsets = computed.visibleTopInsets

        when (computed.touchableMode) {
            TouchableMode.SPLIT_REGION -> {
                // Include left half, right half, unified bottom space bar, and active duplicate window,
                // leaving any empty center gap outside keys and duplicate window click-through.
                outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
                val region = Region()
                region.op(left!!, Region.Op.UNION)
                region.op(right!!, Region.Op.UNION)
                val splitTop = minOf(left.top, right.top)
                val splitBottom = maxOf(left.bottom, right.bottom)
                if (computed.includeBottomBarInSplitRegion && bottomBar != null && !bottomBar.isEmpty) {
                    val (barTop, barBottom) = alignBottomBarVerticalBoundsForSplit(
                        bottomBarTop = bottomBar.top,
                        bottomBarBottom = bottomBar.bottom,
                        splitBottom = splitBottom,
                        contentBottom = bounds.contentBottomPx,
                    )
                    if (barBottom > barTop) {
                        region.op(Rect(bottomBar.left, barTop, bottomBar.right, barBottom), Region.Op.UNION)
                    }
                }
                if (computed.includeDuplicateInSplitRegion && dup != null && !dup.isEmpty) {
                    val (alignedTop, alignedBottom) = alignDuplicateVerticalBoundsForSplit(
                        duplicateTop = dup.top,
                        duplicateBottom = dup.bottom,
                        splitTop = splitTop,
                        splitBottom = splitBottom,
                    )
                    if (alignedBottom > alignedTop) {
                        region.op(Rect(dup.left, alignedTop, dup.right, alignedBottom), Region.Op.UNION)
                    }
                }
                outInsets.touchableRegion.set(region)
            }

            TouchableMode.PORTRAIT_ABOVE_NAV_BAR_REGION -> {
                // Keep keyboard keys touchable while letting the 3-button nav bar strip stay clickable.
                outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
                val touchableBottom = computed.portraitTouchableBottomPx ?: computed.contentTopInsets
                outInsets.touchableRegion.set(
                    0,
                    computed.contentTopInsets,
                    bounds.windowWidthPx,
                    touchableBottom,
                )
            }

            TouchableMode.CONTENT -> {
                outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_CONTENT
            }
        }
    }
}
