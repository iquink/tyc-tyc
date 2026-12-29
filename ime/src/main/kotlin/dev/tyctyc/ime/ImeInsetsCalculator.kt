package dev.tyctyc.ime

import android.graphics.Rect
import android.graphics.Region
import android.inputmethodservice.InputMethodService

/**
 * Measured IME UI bounds in window coordinates used to compute insets and touchableRegion.
 */
data class KeyboardInsetsBounds(
    val contentTopPx: Int = 0,
    val isSplitMode: Boolean = false,
    val leftHalfRect: Rect? = null,
    val rightHalfRect: Rect? = null,
    val duplicateBarRect: Rect? = null,
)

/**
 * Isolated insets and touchableRegion calculator for [TycInputMethodService].
 *
 * ANTI-REGRESSION (AGENTS.md):
 * Do NOT touch onComputeInsets or touchableRegion logic when editing layouts, key labels,
 * or TouchFeelConfig. Any change here must be a dedicated, explicitly reviewed change.
 */
object ImeInsetsCalculator {

    fun apply(
        bounds: KeyboardInsetsBounds,
        outInsets: InputMethodService.Insets,
    ) {
        outInsets.contentTopInsets = bounds.contentTopPx
        outInsets.visibleTopInsets = bounds.contentTopPx

        val left = bounds.leftHalfRect
        val right = bounds.rightHalfRect
        val hasValidSplitRects = bounds.isSplitMode &&
            left != null && !left.isEmpty &&
            right != null && !right.isEmpty

        if (hasValidSplitRects) {
            outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
            val region = Region()
            region.op(left!!, Region.Op.UNION)
            region.op(right!!, Region.Op.UNION)
            val dup = bounds.duplicateBarRect
            if (dup != null && !dup.isEmpty) {
                region.op(dup, Region.Op.UNION)
            }
            outInsets.touchableRegion.set(region)
        } else {
            outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_CONTENT
        }
    }
}
