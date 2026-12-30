package dev.tyctyc.ime

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FieldDuplicateSyncTest {

    @Test
    fun `buildFromSurrounding places caret accurately at start, middle, end, and with selection`() {
        val mid = FieldDuplicateSync.buildFromSurrounding(
            before = "Привет ",
            selected = "",
            after = "мир",
            rawSelStart = 7,
        )
        assertEquals("Привет мир", mid.text)
        assertEquals(7, mid.selectionStart)
        assertEquals(7, mid.selectionEnd)
        assertEquals(7, mid.caretIndex)
        assertFalse(mid.hasSelectionRange)
        assertFalse(mid.hasComposing)

        val selected = FieldDuplicateSync.buildFromSurrounding(
            before = "Åäö ",
            selected = "test",
            after = "!",
            rawSelStart = 4,
        )
        assertEquals("Åäö test!", selected.text)
        assertEquals(4, selected.normalizedSelectionStart)
        assertEquals(8, selected.normalizedSelectionEnd)
        assertEquals(8, selected.caretIndex)
        assertTrue(selected.hasSelectionRange)
    }

    @Test
    fun `buildFromSurrounding tracks composing flag and projects composing span into preview`() {
        val state = FieldDuplicateSync.buildFromSurrounding(
            before = "hello wo",
            selected = "",
            after = "",
            rawSelStart = 18,
            composingStart = 16,
            composingEnd = 18,
        )
        assertTrue(state.hasComposing)
        assertEquals(6 until 8, state.validComposingRange)

        val noComp = FieldDuplicateSync.buildFromSurrounding(
            before = "hello",
            selected = "",
            after = "",
            rawSelStart = 5,
            composingStart = -1,
            composingEnd = -1,
        )
        assertFalse(noComp.hasComposing)
        assertNull(noComp.validComposingRange)
    }

    @Test
    fun `buildFromSurrounding preserves 1-to-1 caret index across newlines and strips broken surrogates`() {
        val pair = String(Character.toChars(0x1F680))
        val orphanLow = pair[1].toString()
        val orphanHigh = pair[0].toString()

        val state = FieldDuplicateSync.buildFromSurrounding(
            before = "${orphanLow}ab\nc",
            selected = "",
            after = "d$orphanHigh",
        )
        assertEquals("ab↵cd", state.text)
        assertEquals(4, state.caretIndex)
    }

    @Test
    fun `buildFromFullText windows long text around cursor without splitting surrogate pairs`() {
        val pair = String(Character.toChars(0x1F680))
        val text = "a".repeat(30) + pair + "b".repeat(30)
        val state = FieldDuplicateSync.buildFromFullText(
            fullText = text,
            rawSelStart = 32,
            rawSelEnd = 32,
            maxCodeUnits = 20,
        )
        assertTrue(state.text.length <= 20)
        assertTrue(state.caretIndex in 0..state.text.length)
        assertFalse(Character.isLowSurrogate(state.text.first()))
        assertFalse(Character.isHighSurrogate(state.text.last()))
    }

    @Test
    fun `backward and forward cursor steps handle BMP and UTF-16 surrogate pairs`() {
        val pair = String(Character.toChars(0x1F680))
        assertEquals(0, FieldDuplicateSync.backwardStepCodeUnits(""))
        assertEquals(0, FieldDuplicateSync.forwardStepCodeUnits(""))
        assertEquals(1, FieldDuplicateSync.backwardStepCodeUnits("åä"))
        assertEquals(1, FieldDuplicateSync.forwardStepCodeUnits("öя"))
        assertEquals(2, FieldDuplicateSync.backwardStepCodeUnits("a$pair"))
        assertEquals(2, FieldDuplicateSync.forwardStepCodeUnits("${pair}b"))
    }

    @Test
    fun `sensitive input hard-disables preview text, caret, and composing state`() {
        val s1 = FieldDuplicateSync.buildFromSurrounding(
            before = "secret",
            selected = "123",
            after = "!",
            rawSelStart = 6,
            composingStart = 0,
            composingEnd = 6,
            isSensitive = true,
        )
        assertEquals(FieldDuplicateState.EMPTY, s1)
        assertEquals("", s1.text)
        assertEquals(0, s1.caretIndex)
        assertFalse(s1.hasComposing)

        val s2 = FieldDuplicateSync.buildFromFullText(
            fullText = "top-secret",
            rawSelStart = 4,
            rawSelEnd = 10,
            composingStart = 0,
            composingEnd = 4,
            isSensitive = true,
        )
        assertEquals(FieldDuplicateState.EMPTY, s2)
        assertFalse(s2.hasSelectionRange)
        assertEquals(0, s2.selectedCodePointCount)
    }

    @Test
    fun `alignToUtf16Boundary snaps mid-surrogate offsets cleanly without splitting pairs`() {
        val rocket = String(Character.toChars(0x1F680))
        val text = "a${rocket}b" // indices: a=0, high=1, low=2, b=3, end=4

        assertEquals(1, FieldDuplicateSync.alignToUtf16Boundary(text, 2, preferForward = false))
        assertEquals(3, FieldDuplicateSync.alignToUtf16Boundary(text, 2, preferForward = true))
        assertEquals(0, FieldDuplicateSync.alignToUtf16Boundary(text, -5, preferForward = false))
        assertEquals(4, FieldDuplicateSync.alignToUtf16Boundary(text, 99, preferForward = true))
    }

    @Test
    fun `buildFromSurrounding preserves backward selection direction and UTF-16 code point count`() {
        val rocket = String(Character.toChars(0x1F680))
        val state = FieldDuplicateSync.buildFromSurrounding(
            before = "ab",
            selected = "${rocket}å",
            after = "z",
            rawSelStart = 5, // anchor on right
            rawSelEnd = 2,   // active moving edge on left
        )
        assertEquals("ab${rocket}åz", state.text)
        assertTrue(state.hasSelectionRange)
        assertEquals(2, state.normalizedSelectionStart)
        assertEquals(5, state.normalizedSelectionEnd)
        assertEquals(2, state.caretIndex)  // active edge on left
        assertEquals(5, state.anchorIndex) // anchor on right
        assertEquals(2, state.selectedCodePointCount) // rocket (1 cp) + å (1 cp)
    }

    @Test
    fun `extendSelectionInText extends, shrinks, and crosses anchor safely over UTF-16 surrogate pairs`() {
        val rocket = String(Character.toChars(0x1F680))
        val tube = String(Character.toChars(0x1F9EA))
        val text = "a${rocket}${tube}ö" // a(0..1), rocket(1..3), tube(3..5), ö(5..6)

        // Extend forward from anchor=1 over rocket + tube (2 steps -> 1..5)
        val r1 = FieldDuplicateSync.extendSelectionInText(text, anchor = 1, activeEnd = 1, steps = 2)
        assertEquals(SelectionRange(1, 5), r1)

        // Shrink back by 1 step over tube (1..3)
        val r2 = FieldDuplicateSync.extendSelectionInText(text, anchor = r1.start, activeEnd = r1.end, steps = -1)
        assertEquals(SelectionRange(1, 3), r2)

        // Cross anchor backward by 2 steps: 3 -> 1 -> 0 (backward selection 1..0)
        val r3 = FieldDuplicateSync.extendSelectionInText(text, anchor = r2.start, activeEnd = r2.end, steps = -2)
        assertEquals(SelectionRange(1, 0), r3)

        // Clamp at text boundaries
        val rMax = FieldDuplicateSync.extendSelectionInText(text, anchor = 1, activeEnd = 1, steps = 50)
        assertEquals(SelectionRange(1, text.length), rMax)
        val rMin = FieldDuplicateSync.extendSelectionInText(text, anchor = 5, activeEnd = 5, steps = -50)
        assertEquals(SelectionRange(5, 0), rMin)
    }

    @Test
    fun `extendSelectionWithSurrounding extends forward and backward across surrogate boundaries`() {
        val rocket = String(Character.toChars(0x1F680))

        // Caret at 7 right before rocket in "Привет 🚀 мир": +1 selects entire rocket (7..9)
        val forward = FieldDuplicateSync.extendSelectionWithSurrounding(
            anchor = 7,
            activeEnd = 7,
            beforeMinSelection = "Привет ",
            selectedText = "",
            afterMaxSelection = "$rocket мир",
            steps = 1,
        )
        assertEquals(SelectionRange(7, 9), forward)

        // Now shrink back by -1 from (7..9) -> collapses cleanly to (7..7)
        val shrunk = FieldDuplicateSync.extendSelectionWithSurrounding(
            anchor = 7,
            activeEnd = 9,
            beforeMinSelection = "Привет ",
            selectedText = rocket,
            afterMaxSelection = " мир",
            steps = -1,
        )
        assertEquals(SelectionRange(7, 7), shrunk)
    }

    @Test
    fun `ScrubEchoGuard accepts exact and normalized selection range echoes while blocking stale rollbacks`() {
        val guard = ScrubEchoGuard(echoTimeoutMs = 300L)
        guard.onBatchEnqueued()
        guard.onSelectionDispatched(selStart = 10, selEnd = 6, nowMs = 1000L)
        guard.onBatchCompleted()

        // Stale rollback echo (10, 8) within timeout -> ignored
        assertTrue(guard.shouldIgnoreEcho(newSelStart = 10, newSelEnd = 8, nowMs = 1050L))

        // Editor-normalized backward selection echo (6, 10) -> accepted and clears guard
        assertFalse(guard.shouldIgnoreEcho(newSelStart = 6, newSelEnd = 10, nowMs = 1080L))
    }

    @Test
    fun `clampWindowLimitChars and computeWindowBudget enforce 120 to 2000 bounds with 450 default`() {
        assertEquals(450, FieldDuplicateSync.DEFAULT_WINDOW_LIMIT_CHARS)
        assertEquals(120, FieldDuplicateSync.clampWindowLimitChars(10))
        assertEquals(450, FieldDuplicateSync.clampWindowLimitChars(450))
        assertEquals(2000, FieldDuplicateSync.clampWindowLimitChars(9999))

        val (before, after) = FieldDuplicateSync.computeWindowBudget(450)
        assertEquals(300, before)
        assertEquals(150, after)
        assertEquals(450, before + after)

        val settings = ImeSettings(duplicateWindowLimitChars = 50).sanitized()
        assertEquals(120, settings.duplicateWindowLimitChars)
        val settingsHigh = ImeSettings(duplicateWindowLimitChars = 5000).sanitized()
        assertEquals(2000, settingsHigh.duplicateWindowLimitChars)
    }

    @Test
    fun `WINDOWED mode truncates long text to windowLimitChars while preserving exact caret`() {
        val longText = buildString {
            repeat(160) { i -> append("0123456789") } // 1600 chars
        }
        val caret = 825
        val state = FieldDuplicateSync.buildForModeFromText(
            fullText = longText,
            mode = DuplicateTextMode.WINDOWED,
            windowLimitChars = 450,
            rawSelStart = caret,
            rawSelEnd = caret,
            isSensitive = false,
        )

        assertEquals(450, state.text.length)
        assertEquals(300, state.caretIndex) // 2/3 of 450 before caret
        assertEquals(longText.substring(caret - 300, caret + 150), state.text)
    }

    @Test
    fun `FULL_TEXT mode loads entire text up to safe ceiling and preserves caret and selection`() {
        val longText = "A".repeat(1650)
        val state = FieldDuplicateSync.loadSnapshot(
            mode = DuplicateTextMode.FULL_TEXT,
            windowLimitChars = 450,
            rawSelStart = 500,
            rawSelEnd = 520,
            isSensitive = false,
            readExtractedFullText = { longText },
            readSurrounding = { _, _ -> error("Should not fall back when FULL_TEXT succeeded") },
        )

        assertEquals(1650, state.text.length)
        assertEquals(500, state.normalizedSelectionStart)
        assertEquals(520, state.normalizedSelectionEnd)
        assertEquals(520, state.caretIndex)

        // Megabyte-like input is safely capped at FULL_TEXT_MAX_CHARS (20_000)
        val huge = "x".repeat(25_000)
        val capped = FieldDuplicateSync.buildForModeFromText(
            fullText = huge,
            mode = DuplicateTextMode.FULL_TEXT,
            windowLimitChars = 450,
            rawSelStart = 15_000,
            rawSelEnd = 15_000,
            isSensitive = false,
        )
        assertEquals(FieldDuplicateSync.FULL_TEXT_MAX_CHARS, capped.text.length)
        assertTrue(capped.caretIndex in 0..capped.text.length)
    }

    @Test
    fun `FULL_TEXT seamlessly falls back to WINDOWED when extracted text is null or throws without losing caret`() {
        var requestedBefore = 0
        var requestedAfter = 0

        val fromNull = FieldDuplicateSync.loadSnapshot(
            mode = DuplicateTextMode.FULL_TEXT,
            windowLimitChars = 450,
            rawSelStart = 100,
            rawSelEnd = 100,
            isSensitive = false,
            readExtractedFullText = { null },
            readSurrounding = { b, a ->
                requestedBefore = b
                requestedAfter = a
                Triple("before-part", "", "after-part")
            },
        )
        assertEquals(300, requestedBefore)
        assertEquals(150, requestedAfter)
        assertEquals("before-partafter-part", fromNull.text)
        assertEquals("before-part".length, fromNull.caretIndex)

        val fromThrow = FieldDuplicateSync.loadSnapshot(
            mode = DuplicateTextMode.FULL_TEXT,
            windowLimitChars = 300,
            rawSelStart = 50,
            rawSelEnd = 50,
            isSensitive = false,
            readExtractedFullText = { throw IllegalStateException("IPC busy") },
            readSurrounding = { _, _ -> Triple("abc", "", "def") },
        )
        assertEquals("abcdef", fromThrow.text)
        assertEquals(3, fromThrow.caretIndex)
    }

    @Test
    fun `loadSnapshot returns EMPTY without reading InputConnection when isSensitive is true in both modes`() {
        var extractedCalled = false
        var surroundingCalled = false

        DuplicateTextMode.entries.forEach { mode ->
            val state = FieldDuplicateSync.loadSnapshot(
                mode = mode,
                windowLimitChars = 450,
                rawSelStart = 5,
                rawSelEnd = 10,
                isSensitive = true,
                readExtractedFullText = {
                    extractedCalled = true
                    "secret-password"
                },
                readSurrounding = { _, _ ->
                    surroundingCalled = true
                    Triple("sec", "ret", "!")
                },
            )
            assertEquals(FieldDuplicateState.EMPTY, state)
        }
        assertFalse(extractedCalled)
        assertFalse(surroundingCalled)
    }

    @Test
    fun `clampFontSizeSp and clampVisibleCharsLimit enforce safe ranges and sanitize ImeSettings`() {
        assertEquals(13f, FieldDuplicateSync.DEFAULT_FONT_SIZE_SP, 0.0001f)
        assertEquals(11f, FieldDuplicateSync.clampFontSizeSp(4f), 0.0001f)
        assertEquals(16.5f, FieldDuplicateSync.clampFontSizeSp(16.5f), 0.0001f)
        assertEquals(22f, FieldDuplicateSync.clampFontSizeSp(40f), 0.0001f)
        assertEquals(13f, FieldDuplicateSync.clampFontSizeSp(Float.NaN), 0.0001f)
        assertEquals(13f, FieldDuplicateSync.clampFontSizeSp(Float.POSITIVE_INFINITY), 0.0001f)

        assertEquals(320, FieldDuplicateSync.DEFAULT_VISIBLE_CHARS_LIMIT)
        assertEquals(80, FieldDuplicateSync.clampVisibleCharsLimit(10))
        assertEquals(320, FieldDuplicateSync.clampVisibleCharsLimit(320))
        assertEquals(2000, FieldDuplicateSync.clampVisibleCharsLimit(9999))

        val sanitizedLow = ImeSettings(
            duplicateFontSizeSp = 6f,
            duplicateVisibleCharsLimit = 20,
        ).sanitized()
        assertEquals(11f, sanitizedLow.duplicateFontSizeSp, 0.0001f)
        assertEquals(80, sanitizedLow.duplicateVisibleCharsLimit)

        val sanitizedHigh = ImeSettings(
            duplicateFontSizeSp = 36f,
            duplicateVisibleCharsLimit = 5000,
        ).sanitized()
        assertEquals(22f, sanitizedHigh.duplicateFontSizeSp, 0.0001f)
        assertEquals(2000, sanitizedHigh.duplicateVisibleCharsLimit)
    }

    @Test
    fun `WINDOWED respects duplicateVisibleCharsLimit separately from load window while FULL_TEXT keeps full text`() {
        val longText = "0123456789".repeat(160) // 1600 chars
        val caret = 800

        // WINDOWED with windowLimitChars=450 but tighter visibleCharsLimit=180 -> trimmed cleanly to 180 around caret
        val windowedTight = FieldDuplicateSync.loadSnapshot(
            mode = DuplicateTextMode.WINDOWED,
            windowLimitChars = 450,
            visibleCharsLimit = 180,
            rawSelStart = caret,
            rawSelEnd = caret,
            isSensitive = false,
            readExtractedFullText = { longText },
            readSurrounding = { b, a ->
                Triple(
                    longText.substring((caret - b).coerceAtLeast(0), caret),
                    "",
                    longText.substring(caret, (caret + a).coerceAtMost(longText.length)),
                )
            },
        )
        assertEquals(180, windowedTight.text.length)
        assertEquals(120, windowedTight.caretIndex) // 2/3 of 180

        // FULL_TEXT ignores visibleCharsLimit when extracted text succeeds
        val full = FieldDuplicateSync.loadSnapshot(
            mode = DuplicateTextMode.FULL_TEXT,
            windowLimitChars = 450,
            visibleCharsLimit = 180,
            rawSelStart = caret,
            rawSelEnd = caret,
            isSensitive = false,
            readExtractedFullText = { longText },
            readSurrounding = { _, _ -> error("Should not fall back") },
        )
        assertEquals(1600, full.text.length)
        assertEquals(800, full.caretIndex)

        // FULL_TEXT fallback to WINDOWED respects visibleCharsLimit without losing caret
        val fallback = FieldDuplicateSync.loadSnapshot(
            mode = DuplicateTextMode.FULL_TEXT,
            windowLimitChars = 450,
            visibleCharsLimit = 150,
            rawSelStart = caret,
            rawSelEnd = caret,
            isSensitive = false,
            readExtractedFullText = { null },
            readSurrounding = { b, a ->
                Triple(
                    longText.substring((caret - b).coerceAtLeast(0), caret),
                    "",
                    longText.substring(caret, (caret + a).coerceAtMost(longText.length)),
                )
            },
        )
        assertEquals(150, fallback.text.length)
        assertEquals(100, fallback.caretIndex)
    }

    @Test
    fun `BUG-05 rightward selection advances smoothly without rolling back even when InputConnection selectedText is stale`() {
        val rocket = String(Character.toChars(0x1F680))
        val text = "Hello ${rocket} world" // "Hello "(6) + rocket(2) + " world"(6) = 14

        // Step 1: anchor=0, activeEnd=0 -> +1 => (0, 1)
        val s1 = FieldDuplicateSync.extendSelectionWithSurrounding(
            anchor = 0,
            activeEnd = 0,
            beforeMinSelection = "",
            selectedText = "",
            afterMaxSelection = text,
            steps = 1,
        )
        assertEquals(SelectionRange(0, 1), s1)

        // Step 2: rapid second tap BEFORE Binder updates selectedText (selectedText still "" and afterMaxSelection still starts at 0!)
        val s2 = FieldDuplicateSync.extendSelectionWithSurrounding(
            anchor = 0,
            activeEnd = 1,
            beforeMinSelection = "",
            selectedText = "", // stale!
            afterMaxSelection = text,
            steps = 1,
        )
        assertEquals(SelectionRange(0, 2), s2)

        // Step 3: rapid third tap with selectedText still lagging by 1 char ("H" instead of "He")
        val s3 = FieldDuplicateSync.extendSelectionWithSurrounding(
            anchor = 0,
            activeEnd = 2,
            beforeMinSelection = "",
            selectedText = "H", // lags by 1 char
            afterMaxSelection = text.substring(1),
            steps = 1,
        )
        assertEquals(SelectionRange(0, 3), s3)

        // Step 4: extend across UTF-16 surrogate pair rocket with stale null selectedText
        val sSurrogate = FieldDuplicateSync.extendSelectionWithSurrounding(
            anchor = 0,
            activeEnd = 6,
            beforeMinSelection = "",
            selectedText = null, // stale null
            afterMaxSelection = text,
            steps = 1,
        )
        assertEquals(SelectionRange(0, 8), sSurrogate)
    }

    @Test
    fun `normalizeLineBreaks collapses CRLF and Unicode separators while preserving exact caret index`() {
        // Raw: "ab\r\ncd\u2028ef\u2029gh"
        // Indices: a=0, b=1, \r=2, \n=3, c=4, d=5, \u2028=6, e=7, f=8, \u2029=9, g=10, h=11
        val raw = "ab\r\ncd\u2028ef\u2029gh"
        val normalized = FieldDuplicateSync.normalizeLineBreaks(
            rawText = raw,
            selectionStart = 4, // 'c' right after \r\n
            selectionEnd = 10,  // 'g' right after \u2029
            composingStart = 7, // 'e'
            composingEnd = 9,   // after 'f'
        )
        // Normalized: "ab↵cd↵ef↵gh"
        // Indices: a=0, b=1, ↵=2, c=3, d=4, ↵=5, e=6, f=7, ↵=8, g=9, h=10
        assertEquals("ab↵cd↵ef↵gh", normalized.text)
        assertEquals(3, normalized.selectionStart)
        assertEquals(9, normalized.selectionEnd)
        assertEquals(6, normalized.composingStart)
        assertEquals(8, normalized.composingEnd)

        // Multiline conversion is strictly 1-to-1 (zero caret index drift)
        val multiline = FieldDuplicateSync.toMultilineDisplayText(normalized.text)
        assertEquals("ab\ncd\nef\ngh", multiline)
        assertEquals(normalized.text.length, multiline.length)
        assertEquals('c', multiline[normalized.selectionStart])
        assertEquals('g', multiline[normalized.selectionEnd])

        // buildFromFullText with CRLF preserves exact caret right after CRLF
        val state = FieldDuplicateSync.buildFromFullText(
            fullText = "line1\r\nline2",
            rawSelStart = 7, // start of 'line2'
            rawSelEnd = 7,
        )
        assertEquals("line1↵line2", state.text)
        assertEquals(6, state.caretIndex)
        assertEquals('l', FieldDuplicateSync.toMultilineDisplayText(state.text)[state.caretIndex])
    }

    @Test
    fun `stable window anchoring prevents horizontal text shift while scrubbing inside visible window`() {
        val longText = "word ".repeat(300) // 1500 chars
        val initial = FieldDuplicateSync.buildFromFullText(
            fullText = longText,
            rawSelStart = 700,
            rawSelEnd = 700,
            maxCodeUnits = 320,
        )
        assertTrue(initial.windowOrigin > 0)

        // Scrub right by +1, +5, -3 inside the window -> windowOrigin and text stay 100% anchored!
        val stepRight = FieldDuplicateSync.buildFromFullText(
            fullText = longText,
            rawSelStart = 705,
            rawSelEnd = 705,
            maxCodeUnits = 320,
            previousWindowOrigin = initial.windowOrigin,
        )
        assertEquals(initial.windowOrigin, stepRight.windowOrigin)
        assertEquals(initial.text, stepRight.text)
        assertEquals(initial.caretIndex + 5, stepRight.caretIndex)

        // In-place locked window update during IME scrubbing moves only caret without changing text
        val locked = FieldDuplicateSync.updateCaretInLockedWindow(
            current = initial,
            newSelStart = 710,
            newSelEnd = 710,
        )
        assertEquals(initial.text, locked?.text)
        assertEquals(initial.caretIndex + 10, locked?.caretIndex)
        assertEquals(DuplicateSyncSource.LOCAL_SCRUB, locked?.syncSource)
    }

    @Test
    fun `DuplicateRevisionCoordinator drops stale revisions and invalidates previous field generation on reset`() {
        val coordinator = DuplicateRevisionCoordinator()
        assertEquals(0L, coordinator.currentRevision)
        assertEquals(0L, coordinator.fieldGeneration)

        val gen1 = coordinator.fieldGeneration
        val refreshRev = coordinator.nextRevision(DuplicateSyncSource.PREVIEW_REFRESH)
        assertEquals(1L, refreshRev)
        assertEquals(DuplicateSyncSource.PREVIEW_REFRESH, coordinator.lastSource)
        assertTrue(coordinator.canApply(gen1, refreshRev))

        // Newer LOCAL_SCRUB advances revision to 2 -> delayed refreshRev (1) MUST be rejected!
        val scrubRev = coordinator.nextRevision(DuplicateSyncSource.LOCAL_SCRUB)
        assertEquals(2L, scrubRev)
        assertFalse(coordinator.canApply(gen1, refreshRev))
        assertTrue(coordinator.canApply(gen1, scrubRev))

        // Field switch / sensitive transition bumps generation and stamps RESET
        val resetRev = coordinator.resetForFieldChange()
        assertEquals(3L, resetRev)
        assertEquals(1L, coordinator.fieldGeneration)
        assertEquals(DuplicateSyncSource.RESET, coordinator.lastSource)

        // Any queued callback from gen1 (even if rev checked) MUST be rejected
        assertFalse(coordinator.canApply(gen1, scrubRev))
        assertFalse(coordinator.canApply(gen1, resetRev))

        // New field echo on gen2 is accepted cleanly
        val echoRev = coordinator.nextRevision(DuplicateSyncSource.SELECTION_ECHO)
        assertTrue(coordinator.canApply(coordinator.fieldGeneration, echoRev))

        val resetState = FieldDuplicateState.reset(resetRev)
        assertEquals("", resetState.text)
        assertEquals(resetRev, resetState.revision)
        assertEquals(DuplicateSyncSource.RESET, resetState.syncSource)
    }
}
