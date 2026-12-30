package dev.tyctyc.ime

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SelectionActionHelperTest {

    @Test
    fun `resolveSelectedText prefers FieldDuplicateState slice and falls back to InputConnection`() {
        val rocket = String(Character.toChars(0x1F680))
        val state = FieldDuplicateState(
            text = "Привет ${rocket} мир",
            selectionStart = 7,
            selectionEnd = 9,
        )

        assertEquals(
            rocket,
            SelectionActionHelper.resolveSelectedText(state, fallbackSelectedText = "ignored", isSensitive = false),
        )

        // When preview state has no selection range, falls back to InputConnection.getSelectedText
        assertEquals(
            "fallback",
            SelectionActionHelper.resolveSelectedText(
                state = FieldDuplicateState.EMPTY,
                fallbackSelectedText = "fallback",
                isSensitive = false,
            ),
        )

        // Collapsed with no fallback -> null
        assertNull(
            SelectionActionHelper.resolveSelectedText(
                state = FieldDuplicateState(text = "abc", selectionStart = 1, selectionEnd = 1),
                fallbackSelectedText = null,
                isSensitive = false,
            ),
        )
    }

    @Test
    fun `performCopy writes UTF-16 selected text and blocks all access when sensitive`() {
        val rocket = String(Character.toChars(0x1F680))
        val tube = String(Character.toChars(0x1F9EA))
        val state = FieldDuplicateState(
            text = "Åäö ${rocket}${tube} ok",
            selectionStart = 4,
            selectionEnd = 8,
        )

        var copiedText: String? = null
        val ok = SelectionActionHelper.performCopy(
            state = state,
            isSensitive = false,
            writeToClipboard = {
                copiedText = it
                true
            },
        )
        assertTrue(ok)
        assertEquals("${rocket}${tube}", copiedText)

        // Sensitive mode: MUST NOT call fallback reader or clipboard writer
        var fallbackCalled = false
        var clipboardCalled = false
        val denied = SelectionActionHelper.performCopy(
            state = state,
            isSensitive = true,
            readFallbackSelected = {
                fallbackCalled = true
                "secret"
            },
            writeToClipboard = {
                clipboardCalled = true
                true
            },
        )
        assertFalse(denied)
        assertFalse(fallbackCalled)
        assertFalse(clipboardCalled)
    }

    @Test
    fun `performCut copies first then deletes, and never deletes if copy fails or text unavailable`() {
        val state = FieldDuplicateState(
            text = "Привет мир",
            selectionStart = 7,
            selectionEnd = 10,
        )

        val steps = mutableListOf<String>()
        val cutOk = SelectionActionHelper.performCut(
            state = state,
            isSensitive = false,
            writeToClipboard = { text ->
                steps += "copy:$text"
                true
            },
            deleteSelection = {
                steps += "delete"
            },
        )
        assertTrue(cutOk)
        assertEquals(listOf("copy:мир", "delete"), steps)

        // If clipboard write fails -> MUST NOT delete
        var deleteCalledOnFailure = false
        val cutFailed = SelectionActionHelper.performCut(
            state = state,
            isSensitive = false,
            writeToClipboard = { false },
            deleteSelection = { deleteCalledOnFailure = true },
        )
        assertFalse(cutFailed)
        assertFalse(deleteCalledOnFailure)

        // If clipboard throws -> MUST NOT delete
        var deleteCalledOnThrow = false
        val cutThrew = SelectionActionHelper.performCut(
            state = state,
            isSensitive = false,
            writeToClipboard = { throw SecurityException("clipboard denied") },
            deleteSelection = { deleteCalledOnThrow = true },
        )
        assertFalse(cutThrew)
        assertFalse(deleteCalledOnThrow)

        // If sensitive -> MUST NOT copy or delete
        var clipboardTouched = false
        var deleteCalledSensitive = false
        val cutSensitive = SelectionActionHelper.performCut(
            state = state,
            isSensitive = true,
            writeToClipboard = {
                clipboardTouched = true
                true
            },
            deleteSelection = { deleteCalledSensitive = true },
        )
        assertFalse(cutSensitive)
        assertFalse(clipboardTouched)
        assertFalse(deleteCalledSensitive)
    }

    @Test
    fun `performDelete requires active selection and non-sensitive input`() {
        val selected = FieldDuplicateState(text = "abcdef", selectionStart = 1, selectionEnd = 4)
        val collapsed = FieldDuplicateState(text = "abcdef", selectionStart = 2, selectionEnd = 2)

        var deletedCount = 0
        assertFalse(
            SelectionActionHelper.performDelete(
                state = collapsed,
                hasTrackedSelectionRange = false,
                isSensitive = false,
                deleteSelection = { deletedCount++ },
            ),
        )
        assertFalse(
            SelectionActionHelper.performDelete(
                state = selected,
                hasTrackedSelectionRange = true,
                isSensitive = true,
                deleteSelection = { deletedCount++ },
            ),
        )
        assertEquals(0, deletedCount)

        assertTrue(
            SelectionActionHelper.performDelete(
                state = selected,
                hasTrackedSelectionRange = true,
                isSensitive = false,
                deleteSelection = { deletedCount++ },
            ),
        )
        assertEquals(1, deletedCount)
    }

    @Test
    fun `deleteSelectedRangeInText removes forward, backward, and UTF-16 surrogate ranges cleanly`() {
        val rocket = String(Character.toChars(0x1F680))
        val text = "a${rocket}bå" // a(0..1), rocket(1..3), b(3..4), å(4..5)

        // Forward selection of rocket (1..3)
        assertEquals("abå" to 1, SelectionActionHelper.deleteSelectedRangeInText(text, 1, 3))
        // Backward selection of rocket + b (4..1)
        assertEquals("aå" to 1, SelectionActionHelper.deleteSelectedRangeInText(text, 4, 1))
        // Mid-surrogate raw offsets snap cleanly to full surrogate pair
        assertEquals("abå" to 1, SelectionActionHelper.deleteSelectedRangeInText(text, 2, 2))
    }

    @Test
    fun `computeActionAvailability enables Copy and Cut only on non-empty selection and SelectAll and Clear only on non-empty text`() {
        val emptyState = FieldDuplicateState.EMPTY
        val emptyNoClip = SelectionActionHelper.computeActionAvailability(
            state = emptyState,
            isSensitive = false,
            hasClipboardText = false,
        )
        assertFalse(emptyNoClip.canSelectAll)
        assertFalse(emptyNoClip.canPaste)
        assertFalse(emptyNoClip.canCopy)
        assertFalse(emptyNoClip.canCut)
        assertFalse(emptyNoClip.canClear)
        assertTrue(emptyNoClip.allAvailable.isEmpty())

        // Non-empty text with collapsed caret (empty selection) and no clipboard -> SelectAll + Clear only
        val collapsed = FieldDuplicateState(text = "Привет", selectionStart = 3, selectionEnd = 3)
        val collapsedAvail = SelectionActionHelper.computeActionAvailability(
            state = collapsed,
            isSensitive = false,
            hasClipboardText = false,
        )
        assertTrue(collapsedAvail.canSelectAll)
        assertFalse(collapsedAvail.canPaste)
        assertFalse(collapsedAvail.canCopy)
        assertFalse(collapsedAvail.canCut)
        assertTrue(collapsedAvail.canClear)
        assertEquals(listOf(DuplicateContextAction.SELECT_ALL), collapsedAvail.leftCandidates)
        assertEquals(listOf(DuplicateContextAction.CLEAR), collapsedAvail.rightCandidates)

        // Non-empty text with active selection and clipboard -> all 5 actions enabled
        val selected = FieldDuplicateState(text = "Привет мир", selectionStart = 0, selectionEnd = 6)
        val fullAvail = SelectionActionHelper.computeActionAvailability(
            state = selected,
            isSensitive = false,
            hasClipboardText = true,
        )
        assertTrue(fullAvail.canSelectAll)
        assertTrue(fullAvail.canPaste)
        assertTrue(fullAvail.canCopy)
        assertTrue(fullAvail.canCut)
        assertTrue(fullAvail.canClear)
        assertEquals(
            listOf(DuplicateContextAction.SELECT_ALL, DuplicateContextAction.PASTE),
            fullAvail.leftCandidates,
        )
        assertEquals(
            listOf(DuplicateContextAction.COPY, DuplicateContextAction.CUT, DuplicateContextAction.CLEAR),
            fullAvail.rightCandidates,
        )
    }

    @Test
    fun `computeActionAvailability enables Paste only when clipboard has text and denies all actions when isSensitive is true`() {
        val emptyWithClip = SelectionActionHelper.computeActionAvailability(
            state = FieldDuplicateState.EMPTY,
            isSensitive = false,
            hasClipboardText = true,
        )
        assertFalse(emptyWithClip.canSelectAll)
        assertTrue(emptyWithClip.canPaste)
        assertFalse(emptyWithClip.canCopy)
        assertFalse(emptyWithClip.canCut)
        assertFalse(emptyWithClip.canClear)

        // Sensitive input (password / FLAG_SECURE) forces all actions off even with text, selection, and clipboard
        val selected = FieldDuplicateState(text = "secret", selectionStart = 0, selectionEnd = 6)
        val sensitiveAvail = SelectionActionHelper.computeActionAvailability(
            state = selected,
            isSensitive = true,
            hasClipboardText = true,
        )
        assertEquals(DuplicateActionAvailability.NONE, sensitiveAvail)
        assertFalse(sensitiveAvail.canSelectAll)
        assertFalse(sensitiveAvail.canPaste)
        assertFalse(sensitiveAvail.canCopy)
        assertFalse(sensitiveAvail.canCut)
        assertFalse(sensitiveAvail.canClear)
        assertTrue(sensitiveAvail.allAvailable.isEmpty())
    }

    @Test
    fun `planActionSlots places side rails when wide and spills excess into overflow without squeezing text`() {
        val full = DuplicateActionAvailability(
            canSelectAll = true,
            canPaste = true,
            canCopy = true,
            canCut = true,
            canClear = true,
        )

        // Wide slot (>= 96 + 2*30 = 156dp) with height for 3 icons per rail -> both rails, no overflow
        val widePlan = SelectionActionHelper.planActionSlots(
            availability = full,
            availableWidthDp = 180f,
            maxPerRail = 3,
        )
        assertEquals(listOf(DuplicateContextAction.SELECT_ALL, DuplicateContextAction.PASTE), widePlan.leftActions)
        assertEquals(
            listOf(DuplicateContextAction.COPY, DuplicateContextAction.CUT, DuplicateContextAction.CLEAR),
            widePlan.rightActions,
        )
        assertFalse(widePlan.hasOverflow)

        // Wide slot but short vertical height (maxPerRail = 2) -> CLEAR spills to overflow cleanly
        val shortPlan = SelectionActionHelper.planActionSlots(
            availability = full,
            availableWidthDp = 180f,
            maxPerRail = 2,
        )
        assertEquals(listOf(DuplicateContextAction.SELECT_ALL, DuplicateContextAction.PASTE), shortPlan.leftActions)
        assertEquals(listOf(DuplicateContextAction.COPY, DuplicateContextAction.CUT), shortPlan.rightActions)
        assertEquals(listOf(DuplicateContextAction.CLEAR), shortPlan.overflowActions)

        // Medium-narrow slot (fits only 1 rail alongside 96dp min text width) -> right rail kept, left goes to overflow
        val oneRailPlan = SelectionActionHelper.planActionSlots(
            availability = full,
            availableWidthDp = 135f,
            maxPerRail = 3,
        )
        assertTrue(oneRailPlan.leftActions.isEmpty())
        assertEquals(
            listOf(DuplicateContextAction.COPY, DuplicateContextAction.CUT, DuplicateContextAction.CLEAR),
            oneRailPlan.rightActions,
        )
        assertEquals(
            listOf(DuplicateContextAction.SELECT_ALL, DuplicateContextAction.PASTE),
            oneRailPlan.overflowActions,
        )

        // Very narrow slot (< 96 + 30 = 126dp) -> zero side rails so text is not squeezed, all go to overflow
        val narrowPlan = SelectionActionHelper.planActionSlots(
            availability = full,
            availableWidthDp = 110f,
            maxPerRail = 3,
        )
        assertTrue(narrowPlan.leftActions.isEmpty())
        assertTrue(narrowPlan.rightActions.isEmpty())
        assertEquals(5, narrowPlan.overflowActions.size)
    }

    @Test
    fun `performSelectAll performPaste and performClear enforce confirmation and sensitive cutoff`() {
        val nonEmpty = FieldDuplicateState(text = "Hello", selectionStart = 2, selectionEnd = 2)

        // Select All: blocked on empty or sensitive, allowed on non-empty
        var selectAllCount = 0
        assertFalse(SelectionActionHelper.performSelectAll(FieldDuplicateState.EMPTY, isSensitive = false) { selectAllCount++ })
        assertFalse(SelectionActionHelper.performSelectAll(nonEmpty, isSensitive = true) { selectAllCount++ })
        assertTrue(SelectionActionHelper.performSelectAll(nonEmpty, isSensitive = false) { selectAllCount++ })
        assertEquals(1, selectAllCount)

        // Paste: blocked on sensitive (without reading clipboard) and on empty/null clipboard
        var clipboardReads = 0
        val committed = mutableListOf<String>()
        assertFalse(
            SelectionActionHelper.performPaste(
                isSensitive = true,
                readClipboardText = {
                    clipboardReads++
                    "secret"
                },
                commitText = { committed += it },
            ),
        )
        assertEquals(0, clipboardReads)
        assertFalse(
            SelectionActionHelper.performPaste(
                isSensitive = false,
                readClipboardText = { "" },
                commitText = { committed += it },
            ),
        )
        assertTrue(
            SelectionActionHelper.performPaste(
                isSensitive = false,
                readClipboardText = { "🚀 pasted" },
                commitText = { committed += it },
            ),
        )
        assertEquals(listOf("🚀 pasted"), committed)

        // Clear: blocked when unconfirmed, empty, or sensitive; allowed only when confirmed and non-empty
        var clearCount = 0
        assertFalse(SelectionActionHelper.performClear(nonEmpty, isSensitive = false, confirmed = false) { clearCount++ })
        assertFalse(SelectionActionHelper.performClear(nonEmpty, isSensitive = true, confirmed = true) { clearCount++ })
        assertFalse(SelectionActionHelper.performClear(FieldDuplicateState.EMPTY, isSensitive = false, confirmed = true) { clearCount++ })
        assertTrue(SelectionActionHelper.performClear(nonEmpty, isSensitive = false, confirmed = true) { clearCount++ })
        assertEquals(1, clearCount)
    }
}
