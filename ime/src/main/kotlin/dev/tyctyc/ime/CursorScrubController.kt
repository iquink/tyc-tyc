package dev.tyctyc.ime

import kotlin.math.abs

/**
 * Converts continuous horizontal drag deltas (in pixels) into discrete signed cursor steps.
 *
 * - Accumulates sub-step deltas across frames so slow finger motion stays responsive.
 * - Resets leftover remainder immediately when horizontal direction reverses so reversing
 *   direction never feels sticky or lags behind the finger.
 */
class CursorScrubAccumulator(
    private val stepPx: Float,
) {
    init {
        require(stepPx > 0f && stepPx.isFinite()) { "stepPx must be finite and > 0" }
    }

    var remainderPx: Float = 0f
        private set

    var lastDirection: Int = 0
        private set

    fun feedDelta(dxPx: Float): Int {
        if (!dxPx.isFinite() || dxPx == 0f) return 0
        val direction = if (dxPx > 0f) 1 else -1
        if (lastDirection != 0 && direction != lastDirection) {
            remainderPx = 0f
        }
        lastDirection = direction
        remainderPx += dxPx

        val steps = (remainderPx / stepPx).toInt()
        if (steps != 0) {
            remainderPx -= steps * stepPx
        }
        return steps
    }

    fun reset() {
        remainderPx = 0f
        lastDirection = 0
    }
}

/**
 * Pure-JVM UTF-16-safe multi-step cursor movement math using [FieldDuplicateSync].
 * Never splits surrogate pairs (supplementary code points / emojis) and clamps to valid bounds.
 */
object CursorScrubMath {

    /**
     * Computes target UTF-16 caret offset in [text] after applying [steps] signed cursor steps
     * from selection `[selectionStart, selectionEnd]`.
     */
    fun computeTargetOffset(
        text: CharSequence,
        selectionStart: Int,
        selectionEnd: Int,
        steps: Int,
    ): Int {
        val len = text.length
        val start = minOf(selectionStart, selectionEnd).coerceIn(0, len)
        val end = maxOf(selectionStart, selectionEnd).coerceIn(0, len)
        if (steps == 0) return end

        var remaining = abs(steps)
        var cursor: Int
        if (steps > 0) {
            if (start != end) {
                cursor = end
                remaining -= 1
            } else {
                cursor = end
            }
            while (remaining > 0 && cursor < len) {
                val delta = FieldDuplicateSync.forwardStepCodeUnits(text.subSequence(cursor, len))
                if (delta <= 0) break
                cursor = (cursor + delta).coerceAtMost(len)
                remaining -= 1
            }
        } else {
            if (start != end) {
                cursor = start
                remaining -= 1
            } else {
                cursor = start
            }
            while (remaining > 0 && cursor > 0) {
                val delta = FieldDuplicateSync.backwardStepCodeUnits(text.subSequence(0, cursor))
                if (delta <= 0) break
                cursor = (cursor - delta).coerceAtLeast(0)
                remaining -= 1
            }
        }
        return cursor.coerceIn(0, len)
    }

    /**
     * Advances forward by [steps] (>= 1) using [textAfterCursor] returned by `InputConnection.getTextAfterCursor`.
     */
    fun advanceForward(
        selStart: Int,
        selEnd: Int,
        textAfterCursor: CharSequence,
        steps: Int,
    ): Int {
        val start = minOf(selStart, selEnd).coerceAtLeast(0)
        val end = maxOf(selStart, selEnd).coerceAtLeast(0)
        if (steps <= 0) return end

        var remaining = steps
        var consumed = 0
        if (start != end) {
            remaining -= 1
        }
        val limit = textAfterCursor.length
        while (remaining > 0 && consumed < limit) {
            val delta = FieldDuplicateSync.forwardStepCodeUnits(
                textAfterCursor.subSequence(consumed, limit),
            )
            if (delta <= 0) break
            consumed = (consumed + delta).coerceAtMost(limit)
            remaining -= 1
        }
        return end + consumed
    }

    /**
     * Moves backward by [steps] (>= 1) using [textBeforeCursor] returned by `InputConnection.getTextBeforeCursor`.
     */
    fun advanceBackward(
        selStart: Int,
        selEnd: Int,
        textBeforeCursor: CharSequence,
        steps: Int,
    ): Int {
        val start = minOf(selStart, selEnd).coerceAtLeast(0)
        val end = maxOf(selStart, selEnd).coerceAtLeast(0)
        if (steps <= 0) return start

        var remaining = steps
        var cursorInBefore = textBeforeCursor.length
        var consumed = 0
        if (start != end) {
            remaining -= 1
        }
        while (remaining > 0 && cursorInBefore > 0) {
            val delta = FieldDuplicateSync.backwardStepCodeUnits(
                textBeforeCursor.subSequence(0, cursorInBefore),
            )
            if (delta <= 0) break
            cursorInBefore = (cursorInBefore - delta).coerceAtLeast(0)
            consumed += delta
            remaining -= 1
        }
        return (start - consumed).coerceAtLeast(0)
    }
}

/**
 * Protects cursor scrubbing against stale asynchronous `onUpdateSelection` echoes that would
 * otherwise roll the caret backwards during rapid horizontal swipes.
 */
class ScrubEchoGuard(
    private val echoTimeoutMs: Long = DEFAULT_ECHO_TIMEOUT_MS,
) {
    private var scrubbing: Boolean = false
    private var inFlightBatches: Int = 0
    private var expectedSelStart: Int? = null
    private var expectedSelEnd: Int? = null
    private var expectedRevision: Long = 0L
    private var lastDispatchTimeMs: Long = 0L

    var fieldGeneration: Long = 0L
        private set

    val activeExpectedRevision: Long
        get() = expectedRevision

    val isScrubbing: Boolean
        get() = scrubbing

    fun setScrubbing(active: Boolean) {
        scrubbing = active
    }

    fun onBatchEnqueued() {
        inFlightBatches += 1
    }

    fun onTargetDispatched(
        targetOffset: Int,
        nowMs: Long,
        revision: Long = expectedRevision + 1L,
    ) {
        onSelectionDispatched(targetOffset, targetOffset, nowMs, revision)
    }

    fun onSelectionDispatched(
        selStart: Int,
        selEnd: Int,
        nowMs: Long,
        revision: Long = expectedRevision + 1L,
    ) {
        if (revision < expectedRevision) return
        expectedSelStart = selStart
        expectedSelEnd = selEnd
        expectedRevision = revision
        lastDispatchTimeMs = nowMs
    }

    fun onFallbackDispatched(
        nowMs: Long,
        revision: Long = expectedRevision + 1L,
    ) {
        if (revision < expectedRevision) return
        // DPAD fallback has no exact expected offset; guard only briefly while in-flight.
        expectedSelStart = null
        expectedSelEnd = null
        expectedRevision = revision
        lastDispatchTimeMs = nowMs
    }

    fun onBatchCompleted() {
        if (inFlightBatches > 0) {
            inFlightBatches -= 1
        }
    }

    fun reset() {
        scrubbing = false
        inFlightBatches = 0
        expectedSelStart = null
        expectedSelEnd = null
        expectedRevision = 0L
        lastDispatchTimeMs = 0L
    }

    /**
     * Resets all guard state and advances [fieldGeneration] on field change (`onStartInputView`)
     * or transition into sensitive input (`isSensitiveInput = true`).
     */
    fun resetForFieldChange() {
        fieldGeneration += 1L
        reset()
    }

    /**
     * Returns true if the incoming `onUpdateSelection` callback is a stale echo that should be ignored.
     * When [echoRevision] is supplied and lags behind [activeExpectedRevision], drops the echo immediately.
     */
    fun shouldIgnoreEcho(
        newSelStart: Int,
        newSelEnd: Int,
        nowMs: Long,
        echoRevision: Long? = null,
    ): Boolean {
        if (inFlightBatches > 0) return true
        if (echoRevision != null && echoRevision < expectedRevision) return true

        val expStart = expectedSelStart
        val expEnd = expectedSelEnd
        if (expStart != null && expEnd != null) {
            val exactMatch = newSelStart == expStart && newSelEnd == expEnd
            val normalizedMatch = minOf(newSelStart, newSelEnd) == minOf(expStart, expEnd) &&
                maxOf(newSelStart, newSelEnd) == maxOf(expStart, expEnd)
            if (exactMatch || normalizedMatch) {
                expectedSelStart = null
                expectedSelEnd = null
                return false
            }
            // While actively scrubbing, suppress any non-matching delayed rollback echo regardless of latency.
            if (scrubbing) {
                return true
            }
            val elapsed = nowMs - lastDispatchTimeMs
            if (elapsed in 0 until echoTimeoutMs) {
                return true
            }
            expectedSelStart = null
            expectedSelEnd = null
        }

        if (scrubbing) {
            // Suppress asynchronous echoes while finger is actively dragging on long text.
            return true
        }
        return false
    }

    companion object {
        const val DEFAULT_ECHO_TIMEOUT_MS: Long = 300L
    }
}
