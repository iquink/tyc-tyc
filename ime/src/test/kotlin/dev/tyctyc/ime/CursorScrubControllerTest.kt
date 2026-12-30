package dev.tyctyc.ime

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CursorScrubControllerTest {

    @Test
    fun `accumulator accumulates sub-step deltas and preserves remainder`() {
        val acc = CursorScrubAccumulator(stepPx = 10f)

        assertEquals(0, acc.feedDelta(4f))
        assertEquals(4f, acc.remainderPx, 0.001f)
        assertEquals(0, acc.feedDelta(4f))
        assertEquals(8f, acc.remainderPx, 0.001f)
        assertEquals(1, acc.feedDelta(4f))
        assertEquals(2f, acc.remainderPx, 0.001f)

        // Large single-frame drag produces multiple steps at once
        assertEquals(3, acc.feedDelta(35f))
        assertEquals(7f, acc.remainderPx, 0.001f)
    }

    @Test
    fun `accumulator resets leftover remainder immediately on direction reversal`() {
        val acc = CursorScrubAccumulator(stepPx = 10f)

        // Accumulate +8px to the right (below 1 step)
        assertEquals(0, acc.feedDelta(8f))
        assertEquals(8f, acc.remainderPx, 0.001f)
        assertEquals(1, acc.lastDirection)

        // Reverse direction by -4px: previous +8px remainder MUST be discarded (not +4px)
        assertEquals(0, acc.feedDelta(-4f))
        assertEquals(-4f, acc.remainderPx, 0.001f)
        assertEquals(-1, acc.lastDirection)

        // Next -6px completes a full -1 step cleanly
        assertEquals(-1, acc.feedDelta(-6f))
        assertEquals(0f, acc.remainderPx, 0.001f)
    }

    @Test
    fun `accumulator rejects invalid stepPx and clears state on reset`() {
        assertThrows(IllegalArgumentException::class.java) {
            CursorScrubAccumulator(stepPx = 0f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CursorScrubAccumulator(stepPx = -5f)
        }

        val acc = CursorScrubAccumulator(stepPx = 12f)
        acc.feedDelta(9f)
        acc.reset()
        assertEquals(0f, acc.remainderPx, 0.001f)
        assertEquals(0, acc.lastDirection)
    }

    @Test
    fun `computeTargetOffset clamps strictly to text bounds and respects UTF-16 surrogate pairs`() {
        val rocket = String(Character.toChars(0x1F680)) // 2 UTF-16 code units
        val tube = String(Character.toChars(0x1F9EA))   // 2 UTF-16 code units
        val text = "a${rocket}b${tube}å" // lengths: a(1) + rocket(2) + b(1) + tube(2) + å(1) = 7

        // Forward step by step from index 0: 0 -> 1 -> 3 -> 4 -> 6 -> 7
        assertEquals(1, CursorScrubMath.computeTargetOffset(text, 0, 0, steps = 1))
        assertEquals(3, CursorScrubMath.computeTargetOffset(text, 0, 0, steps = 2))
        assertEquals(4, CursorScrubMath.computeTargetOffset(text, 0, 0, steps = 3))
        assertEquals(6, CursorScrubMath.computeTargetOffset(text, 0, 0, steps = 4))
        assertEquals(7, CursorScrubMath.computeTargetOffset(text, 0, 0, steps = 5))
        // Clamped at text.length
        assertEquals(7, CursorScrubMath.computeTargetOffset(text, 0, 0, steps = 50))

        // Backward step by step from end (7): 7 -> 6 -> 4 -> 3 -> 1 -> 0
        assertEquals(6, CursorScrubMath.computeTargetOffset(text, 7, 7, steps = -1))
        assertEquals(4, CursorScrubMath.computeTargetOffset(text, 7, 7, steps = -2))
        assertEquals(3, CursorScrubMath.computeTargetOffset(text, 7, 7, steps = -3))
        assertEquals(1, CursorScrubMath.computeTargetOffset(text, 7, 7, steps = -4))
        assertEquals(0, CursorScrubMath.computeTargetOffset(text, 7, 7, steps = -5))
        // Clamped at 0
        assertEquals(0, CursorScrubMath.computeTargetOffset(text, 7, 7, steps = -50))
    }

    @Test
    fun `computeTargetOffset collapses active selection on first step`() {
        val text = "Привет мир"
        // Selection [2..6] ("ивет"): -1 collapses to 2; -2 collapses to 2 then steps to 1
        assertEquals(2, CursorScrubMath.computeTargetOffset(text, 2, 6, steps = -1))
        assertEquals(1, CursorScrubMath.computeTargetOffset(text, 2, 6, steps = -2))
        // +1 collapses to 6; +2 collapses to 6 then steps to 7
        assertEquals(6, CursorScrubMath.computeTargetOffset(text, 2, 6, steps = 1))
        assertEquals(7, CursorScrubMath.computeTargetOffset(text, 2, 6, steps = 2))
    }

    @Test
    fun `advanceForward and advanceBackward step over surrogate pairs using surrounding slices`() {
        val rocket = String(Character.toChars(0x1F680))
        // Caret at 10, text after cursor is "${rocket}x" -> 2 steps moves by 3 UTF-16 units to 13
        assertEquals(
            13,
            CursorScrubMath.advanceForward(selStart = 10, selEnd = 10, textAfterCursor = "${rocket}x", steps = 2),
        )
        // Caret at 13, text before cursor is "a${rocket}" -> 2 steps moves back by 3 UTF-16 units to 10
        assertEquals(
            10,
            CursorScrubMath.advanceBackward(selStart = 13, selEnd = 13, textBeforeCursor = "a$rocket", steps = 2),
        )
        // Never goes below 0
        assertEquals(
            0,
            CursorScrubMath.advanceBackward(selStart = 1, selEnd = 1, textBeforeCursor = "a", steps = 5),
        )
    }

    @Test
    fun `ScrubEchoGuard suppresses stale rollback echoes and clears on match or timeout`() {
        val guard = ScrubEchoGuard(echoTimeoutMs = 300L)
        guard.setScrubbing(true)

        // While batch is in-flight, ignore any echo
        guard.onBatchEnqueued()
        assertTrue(guard.shouldIgnoreEcho(newSelStart = 10, newSelEnd = 10, nowMs = 1000L))

        // Batch dispatches target 14 and completes
        guard.onTargetDispatched(targetOffset = 14, nowMs = 1010L)
        guard.onBatchCompleted()

        // Delayed echo for old offset 12 within timeout -> ignored (no rollback!)
        assertTrue(guard.shouldIgnoreEcho(newSelStart = 12, newSelEnd = 12, nowMs = 1050L))

        // Exact matching echo (14, 14) -> accepted and clears expectedTargetOffset
        assertFalse(guard.shouldIgnoreEcho(newSelStart = 14, newSelEnd = 14, nowMs = 1080L))

        // Another target dispatched, never matched (e.g. clamped at field end), expires after timeout
        guard.setScrubbing(false)
        guard.onTargetDispatched(targetOffset = 20, nowMs = 2000L)
        assertTrue(guard.shouldIgnoreEcho(newSelStart = 18, newSelEnd = 18, nowMs = 2200L))
        assertFalse(guard.shouldIgnoreEcho(newSelStart = 18, newSelEnd = 18, nowMs = 2350L))
    }

    @Test
    fun `ScrubEchoGuard suppresses late delayed rollback echoes while actively scrubbing on long text`() {
        val guard = ScrubEchoGuard(echoTimeoutMs = 300L)
        guard.setScrubbing(true)
        guard.onBatchEnqueued()
        guard.onTargetDispatched(targetOffset = 500, nowMs = 1000L)
        guard.onBatchCompleted()

        // Even if a slow editor sends a delayed rollback echo (480) after 400ms while finger is STILL scrubbing,
        // it MUST be ignored so the caret and vertical scroll do not jump backwards.
        assertTrue(guard.shouldIgnoreEcho(newSelStart = 480, newSelEnd = 480, nowMs = 1400L))

        // Exact target match (500, 500) is accepted cleanly
        assertFalse(guard.shouldIgnoreEcho(newSelStart = 500, newSelEnd = 500, nowMs = 1420L))

        // Once finger lifts and timeout expires, normal onUpdateSelection sync resumes
        guard.setScrubbing(false)
        assertFalse(guard.shouldIgnoreEcho(newSelStart = 505, newSelEnd = 505, nowMs = 1800L))
    }

    @Test
    fun `ScrubEchoGuard binds targets to batch revision and clears state on resetForFieldChange`() {
        val guard = ScrubEchoGuard(echoTimeoutMs = 300L)
        guard.setScrubbing(true)

        // Dispatch newer revision 5 targeting offset 40
        guard.onTargetDispatched(targetOffset = 40, nowMs = 1000L, revision = 5L)
        assertEquals(5L, guard.activeExpectedRevision)

        // Out-of-order older revision 3 targeting offset 32 MUST NOT overwrite revision 5
        guard.onTargetDispatched(targetOffset = 32, nowMs = 1020L, revision = 3L)
        assertEquals(5L, guard.activeExpectedRevision)

        // Stale echo with older revision 4 is dropped immediately
        assertTrue(guard.shouldIgnoreEcho(newSelStart = 40, newSelEnd = 40, nowMs = 1030L, echoRevision = 4L))
        // Non-matching offset at current revision is dropped
        assertTrue(guard.shouldIgnoreEcho(newSelStart = 32, newSelEnd = 32, nowMs = 1035L, echoRevision = 5L))
        // Exact match at revision 5 is accepted
        assertFalse(guard.shouldIgnoreEcho(newSelStart = 40, newSelEnd = 40, nowMs = 1040L, echoRevision = 5L))

        // Field change (onStartInputView / isSensitiveInput) resets guard and bumps generation
        guard.onBatchEnqueued()
        guard.onSelectionDispatched(selStart = 10, selEnd = 20, nowMs = 2000L, revision = 6L)
        val prevGen = guard.fieldGeneration
        guard.resetForFieldChange()

        assertEquals(prevGen + 1L, guard.fieldGeneration)
        assertFalse(guard.isScrubbing)
        assertEquals(0L, guard.activeExpectedRevision)
        // Fresh field onUpdateSelection is accepted immediately without stale blocking
        assertFalse(guard.shouldIgnoreEcho(newSelStart = 0, newSelEnd = 0, nowMs = 2010L))
    }
}
