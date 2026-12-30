package dev.tyctyc.ime

import kotlin.math.hypot

/**
 * Single-frame viewport anchor point for a left/right selection handle computed synchronously
 * from the active `TextLayoutResult` and live `verticalScrollState.value`.
 */
data class SelectionHandleAnchor(
    val xPx: Float,
    val stemTopYPx: Float,
    val knobCenterYPx: Float,
    val isVisible: Boolean,
)

/**
 * Pair of synchronously resolved left/right selection handles for the current draw/touch frame.
 */
data class ResolvedSelectionHandles(
    val startHandle: SelectionHandleAnchor,
    val endHandle: SelectionHandleAnchor,
)

enum class ActiveSelectionHandle {
    START,
    END,
}

/**
 * Pure-JVM geometry and stale-layout guard for ghost-free selection handles in
 * `CenterFieldDuplicateSlot`.
 *
 * Prevents 1-frame ghost handles during scroll or `windowOrigin` shifts by:
 * 1. Requiring `layoutText == expectedDisplayText` (rejecting stale `TextLayoutResult` frames).
 * 2. Computing handle coordinates directly from live `verticalScrollYPx` in the same frame.
 */
object SelectionHandleGeometry {

    fun resolveHandles(
        hasSelectionRange: Boolean,
        isSensitiveInput: Boolean,
        expectedDisplayText: String,
        layoutText: String?,
        startLeftPx: Float,
        startBottomPx: Float,
        endLeftPx: Float,
        endBottomPx: Float,
        textPaddingHPx: Float,
        textPaddingVPx: Float,
        verticalScrollYPx: Int,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        knobRadiusPx: Float,
        stemHeightPx: Float,
    ): ResolvedSelectionHandles? {
        if (!hasSelectionRange || isSensitiveInput) return null
        if (layoutText == null || layoutText != expectedDisplayText) return null
        if (viewportWidthPx <= 0 || viewportHeightPx <= 0) return null

        val minX = knobRadiusPx
        val maxX = (viewportWidthPx.toFloat() - knobRadiusPx).coerceAtLeast(minX)
        val scrollF = verticalScrollYPx.toFloat()

        fun buildAnchor(rawLeftPx: Float, rawBottomPx: Float): SelectionHandleAnchor {
            val x = (rawLeftPx + textPaddingHPx).coerceIn(minX, maxX)
            val stemTop = rawBottomPx + textPaddingVPx - scrollF - 1f
            val knobCenterY = stemTop + stemHeightPx + knobRadiusPx
            val visible = knobCenterY + knobRadiusPx >= 0f && stemTop <= viewportHeightPx.toFloat()
            return SelectionHandleAnchor(
                xPx = x,
                stemTopYPx = stemTop,
                knobCenterYPx = knobCenterY,
                isVisible = visible,
            )
        }

        return ResolvedSelectionHandles(
            startHandle = buildAnchor(startLeftPx, startBottomPx),
            endHandle = buildAnchor(endLeftPx, endBottomPx),
        )
    }

    /**
     * Hit-tests a touch point in viewport coordinates against the live start/end handles,
     * selecting the closer handle if both fall within [hitRadiusPx].
     */
    fun hitTestHandle(
        handles: ResolvedSelectionHandles?,
        touchXPx: Float,
        touchYPx: Float,
        hitRadiusPx: Float,
    ): ActiveSelectionHandle? {
        if (handles == null || hitRadiusPx <= 0f) return null

        val startDist = if (handles.startHandle.isVisible) {
            hypot(
                (touchXPx - handles.startHandle.xPx).toDouble(),
                (touchYPx - handles.startHandle.knobCenterYPx).toDouble(),
            ).toFloat()
        } else {
            Float.POSITIVE_INFINITY
        }
        val endDist = if (handles.endHandle.isVisible) {
            hypot(
                (touchXPx - handles.endHandle.xPx).toDouble(),
                (touchYPx - handles.endHandle.knobCenterYPx).toDouble(),
            ).toFloat()
        } else {
            Float.POSITIVE_INFINITY
        }

        val hitStart = startDist <= hitRadiusPx
        val hitEnd = endDist <= hitRadiusPx
        return when {
            hitStart && hitEnd -> if (startDist <= endDist) ActiveSelectionHandle.START else ActiveSelectionHandle.END
            hitStart -> ActiveSelectionHandle.START
            hitEnd -> ActiveSelectionHandle.END
            else -> null
        }
    }
}
