package dev.tyctyc.ime

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LocalEditBridgeTest {

    @Test
    fun `applyLocalCommit inserts text at caret and replaces active selection with LOCAL_EDIT revision`() {
        val coordinator = DuplicateRevisionCoordinator()
        val bridge = LocalEditBridge(coordinator)

        val initial = FieldDuplicateState(
            text = "Hello world",
            selectionStart = 6,
            selectionEnd = 11,
            windowOrigin = 10,
        )
        val seedRev = coordinator.nextRevision(DuplicateSyncSource.PREVIEW_REFRESH)
        val seeded = bridge.reconcileRemoteSnapshot(
            remoteState = initial,
            candidateGeneration = coordinator.fieldGeneration,
            candidateRevision = seedRev,
            source = DuplicateSyncSource.PREVIEW_REFRESH,
        )
        assertTrue(seeded.accepted)

        // Replace "world" with "Kotlin"
        val replaced = bridge.applyLocalCommit("Kotlin")
        assertNotNull(replaced)
        replaced!!
        assertEquals("Hello Kotlin", replaced.state.text)
        assertEquals(12, replaced.state.selectionStart)
        assertEquals(12, replaced.state.selectionEnd)
        assertEquals(DuplicateSyncSource.LOCAL_EDIT, replaced.state.syncSource)
        assertEquals(LocalEditOp.CommitText("Kotlin"), replaced.operation)
        assertEquals(seedRev + 1L, replaced.revision)
        assertEquals(22, replaced.documentSelStart)
        assertEquals(22, replaced.documentSelEnd)

        // Append "!" at collapsed caret
        val appended = bridge.applyLocalCommit("!")
        assertNotNull(appended)
        appended!!
        assertEquals("Hello Kotlin!", appended.state.text)
        assertEquals(13, appended.state.caretIndex)
        assertEquals(seedRev + 2L, appended.revision)
        assertEquals(23, appended.documentSelEnd)
    }

    @Test
    fun `applyLocalCommit normalizes CRLF line breaks and handles UTF-16 surrogate pairs`() {
        val coordinator = DuplicateRevisionCoordinator()
        val bridge = LocalEditBridge(coordinator)

        val m1 = bridge.applyLocalCommit("A\r\n🚀B")
        assertNotNull(m1)
        m1!!
        assertEquals("A↵🚀B", m1.state.text)
        assertEquals("A\n🚀B", FieldDuplicateSync.toMultilineDisplayText(m1.state.text))
        // "A" (1) + "↵" (1) + "🚀" (2) + "B" (1) = 5 UTF-16 code units
        assertEquals(5, m1.state.caretIndex)
        assertEquals(LocalEditOp.CommitText("A\r\n🚀B"), m1.operation)

        // Commit inside buffer right after surrogate pair (offset 3 mid-surrogate -> aligns backward to 2)
        val tap = bridge.applyLocalTapSelection(localOffset = 3)
        assertNotNull(tap)
        assertEquals(2, tap!!.state.caretIndex)

        val m2 = bridge.applyLocalCommit("🧪")
        assertNotNull(m2)
        assertEquals("A↵🧪🚀B", m2!!.state.text)
        assertEquals("A\n🧪🚀B", FieldDuplicateSync.toMultilineDisplayText(m2.state.text))
        assertEquals(4, m2.state.caretIndex)
    }

    @Test
    fun `applyLocalDelete removes active selection and emits DeleteSelection`() {
        val coordinator = DuplicateRevisionCoordinator()
        val bridge = LocalEditBridge(coordinator)

        val rev = coordinator.nextRevision(DuplicateSyncSource.PREVIEW_REFRESH)
        bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(
                text = "Привет 🚀🧪 мир",
                selectionStart = 7,
                selectionEnd = 11, // selects "🚀🧪" (4 UTF-16 code units)
                windowOrigin = 0,
            ),
            candidateGeneration = coordinator.fieldGeneration,
            candidateRevision = rev,
            source = DuplicateSyncSource.PREVIEW_REFRESH,
        )

        val deleted = bridge.applyLocalDelete()
        assertNotNull(deleted)
        deleted!!
        assertEquals("Привет  мир", deleted.state.text)
        assertEquals(7, deleted.state.selectionStart)
        assertEquals(7, deleted.state.selectionEnd)
        assertEquals(LocalEditOp.DeleteSelection, deleted.operation)
        assertEquals(DuplicateSyncSource.LOCAL_EDIT, deleted.state.syncSource)
        assertEquals(7, deleted.documentSelStart)
    }

    @Test
    fun `applyLocalDelete removes full UTF-16 surrogate pairs backward without splitting surrogates`() {
        val coordinator = DuplicateRevisionCoordinator()
        val bridge = LocalEditBridge(coordinator)

        bridge.applyLocalCommit("Hi🚀🧪")
        assertEquals(6, bridge.selectionEnd)

        // Delete 1 code point ("🧪" = 2 UTF-16 code units)
        val d1 = bridge.applyLocalDelete(backwardCodePoints = 1)
        assertNotNull(d1)
        d1!!
        assertEquals("Hi🚀", d1.state.text)
        assertEquals(4, d1.state.caretIndex)
        assertEquals(LocalEditOp.DeleteBackward(codeUnits = 2, codePoints = 1), d1.operation)
        assertFalse(d1.state.text.any { Character.isHighSurrogate(it) } && !d1.state.text.any { Character.isLowSurrogate(it) })

        // Delete 2 code points ("🚀" + "i" = 3 UTF-16 code units)
        val d2 = bridge.applyLocalDelete(backwardCodePoints = 2)
        assertNotNull(d2)
        d2!!
        assertEquals("H", d2.state.text)
        assertEquals(1, d2.state.caretIndex)
        assertEquals(LocalEditOp.DeleteBackward(codeUnits = 3, codePoints = 2), d2.operation)

        // Delete remaining "H"
        val d3 = bridge.applyLocalDelete(backwardCodePoints = 1)
        assertNotNull(d3)
        assertEquals("", d3!!.state.text)
        assertEquals(0, d3.state.caretIndex)

        // At index 0 -> null, revision unchanged
        val revBefore = bridge.revision
        assertNull(bridge.applyLocalDelete(backwardCodePoints = 1))
        assertEquals(revBefore, bridge.revision)
    }

    @Test
    fun `applyLocalDelete supports explicit range with UTF-16 boundary alignment`() {
        val coordinator = DuplicateRevisionCoordinator()
        val bridge = LocalEditBridge(coordinator)
        bridge.applyLocalCommit("ab🚀cd")
        // Indices: a=0, b=1, 🚀=[2,3], c=4, d=5. Passing 3..4 (mid-surrogate to 'c') widens cleanly to [2,5).
        val deleted = bridge.applyLocalDelete(range = 3..4)
        assertNotNull(deleted)
        deleted!!
        assertEquals("abd", deleted.state.text)
        assertEquals(2, deleted.state.caretIndex)
        assertEquals(LocalEditOp.DeleteSelection, deleted.operation)
    }

    @Test
    fun `applyLocalTapSelection aligns UTF-16 boundary and maps windowOrigin to document offset`() {
        val coordinator = DuplicateRevisionCoordinator()
        val bridge = LocalEditBridge(coordinator)
        val rev = coordinator.nextRevision(DuplicateSyncSource.PREVIEW_REFRESH)
        bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(
                text = "xy🚀z",
                selectionStart = 0,
                selectionEnd = 0,
                windowOrigin = 100,
            ),
            candidateGeneration = coordinator.fieldGeneration,
            candidateRevision = rev,
            source = DuplicateSyncSource.PREVIEW_REFRESH,
        )

        // Tap inside surrogate pair at local offset 3 -> snaps to 2, document offset 102
        val tapped = bridge.applyLocalTapSelection(localOffset = 3)
        assertNotNull(tapped)
        tapped!!
        assertEquals(2, tapped.state.caretIndex)
        assertEquals(LocalEditOp.SetSelection(documentStart = 102, documentEnd = 102), tapped.operation)
        assertEquals(102, tapped.documentSelStart)
        assertEquals(DuplicateSyncSource.LOCAL_EDIT, tapped.state.syncSource)
    }

    @Test
    fun `reconcileRemoteSnapshot rejects stale revision after local edit and accepts newer remote snapshot`() {
        val coordinator = DuplicateRevisionCoordinator()
        val bridge = LocalEditBridge(coordinator)

        val gen = coordinator.fieldGeneration
        val staleRev = coordinator.nextRevision(DuplicateSyncSource.PREVIEW_REFRESH) // rev 1
        bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(text = "base", selectionStart = 4, selectionEnd = 4, windowOrigin = 0),
            candidateGeneration = gen,
            candidateRevision = staleRev,
            source = DuplicateSyncSource.PREVIEW_REFRESH,
        )

        // Local edit advances revision to 2
        val localEdit = bridge.applyLocalCommit(" + local")
        assertNotNull(localEdit)
        assertEquals(2L, localEdit!!.revision)
        assertEquals("base + local", bridge.text)

        // Delayed remote snapshot carrying stale revision 1 must NOT overwrite fresh local buffer
        val staleResult = bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(text = "base", selectionStart = 4, selectionEnd = 4, windowOrigin = 0),
            candidateGeneration = gen,
            candidateRevision = staleRev,
            source = DuplicateSyncSource.SELECTION_ECHO,
        )
        assertFalse(staleResult.accepted)
        assertEquals("base + local", bridge.text)
        assertEquals(2L, bridge.revision)

        // Newer remote snapshot (rev 3) is accepted cleanly
        val newerRev = coordinator.nextRevision(DuplicateSyncSource.SELECTION_ECHO) // rev 3
        val acceptedResult = bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(
                text = "base + local + remote",
                selectionStart = 21,
                selectionEnd = 21,
                windowOrigin = 0,
            ),
            candidateGeneration = gen,
            candidateRevision = newerRev,
            source = DuplicateSyncSource.SELECTION_ECHO,
        )
        assertTrue(acceptedResult.accepted)
        assertEquals("base + local + remote", bridge.text)
        assertEquals(21, bridge.selectionEnd)
        assertEquals(DuplicateSyncSource.SELECTION_ECHO, bridge.state.syncSource)
        assertEquals(3L, bridge.revision)
    }

    @Test
    fun `reconcileRemoteSnapshot rejects snapshot from previous fieldGeneration after reset`() {
        val coordinator = DuplicateRevisionCoordinator()
        val bridge = LocalEditBridge(coordinator)

        val oldGen = bridge.fieldGeneration
        bridge.applyLocalCommit("field one")
        val oldRev = bridge.revision

        // Simulate field switch (onStartInputView)
        val resetState = bridge.reset(isSensitive = false)
        assertEquals("", resetState.text)
        assertEquals(DuplicateSyncSource.RESET, resetState.syncSource)
        assertEquals(oldGen + 1L, bridge.fieldGeneration)

        // Late snapshot from previous fieldGeneration must be rejected even with high revision
        val rejected = bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(text = "field one stale", selectionStart = 5, selectionEnd = 5),
            candidateGeneration = oldGen,
            candidateRevision = oldRev + 100L,
            source = DuplicateSyncSource.PREVIEW_REFRESH,
        )
        assertFalse(rejected.accepted)
        assertEquals("", bridge.text)
    }

    @Test
    fun `isSensitive true disables commit delete tap and reconcile and clears local buffer`() {
        val coordinator = DuplicateRevisionCoordinator()
        val bridge = LocalEditBridge(coordinator)

        bridge.applyLocalCommit("visible text")
        assertEquals("visible text", bridge.text)

        // Sensitive commit clears buffer and returns null
        assertNull(bridge.applyLocalCommit("secret", isSensitive = true))
        assertEquals("", bridge.text)
        assertTrue(bridge.isSensitiveDisabled)
        assertEquals(DuplicateSyncSource.RESET, bridge.state.syncSource)

        // Sensitive delete returns null and keeps buffer empty
        assertNull(bridge.applyLocalDelete(backwardCodePoints = 1, isSensitive = true))
        assertEquals("", bridge.text)

        // Sensitive tap returns null and keeps buffer empty
        assertNull(bridge.applyLocalTapSelection(localOffset = 0, isSensitive = true))
        assertEquals("", bridge.text)

        // Sensitive reconcile rejects remote snapshot and clears buffer
        val res = bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(text = "top-secret-password", selectionStart = 5, selectionEnd = 5),
            candidateGeneration = bridge.fieldGeneration,
            candidateRevision = bridge.revision + 1L,
            source = DuplicateSyncSource.PREVIEW_REFRESH,
            isSensitive = true,
        )
        assertFalse(res.accepted)
        assertEquals("", res.state.text)
        assertEquals("", bridge.text)
        assertTrue(bridge.isSensitiveDisabled)
    }

    @Test
    fun `ImeSettings defaults enableDirectDuplicateEdit to false and preserves flag when sanitized`() {
        val defaults = ImeSettings()
        assertFalse(defaults.enableDirectDuplicateEdit)

        val enabled = defaults.copy(enableDirectDuplicateEdit = true).sanitized()
        assertTrue(enabled.enableDirectDuplicateEdit)
    }

    @Test
    fun `reconcileRemoteSnapshot preserves windowOrigin when remote snapshot omits origin and does not snap caret to end`() {
        val coordinator = DuplicateRevisionCoordinator()
        val bridge = LocalEditBridge(coordinator)

        val gen = bridge.fieldGeneration
        val rev1 = coordinator.nextRevision(DuplicateSyncSource.PREVIEW_REFRESH)
        val seeded = bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(
                text = "Первая строка↵Вторая строка",
                selectionStart = 6,
                selectionEnd = 6,
                windowOrigin = 240,
            ),
            candidateGeneration = gen,
            candidateRevision = rev1,
            source = DuplicateSyncSource.PREVIEW_REFRESH,
        )
        assertTrue(seeded.accepted)
        assertEquals(240, bridge.windowOrigin)

        // Newer remote snapshot with unknown windowOrigin (-1) and unknown selection (-1)
        val rev2 = coordinator.nextRevision(DuplicateSyncSource.SELECTION_ECHO)
        val reconciled = bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(
                text = "Первая строка↵Вторая строка",
                selectionStart = -1,
                selectionEnd = -1,
                windowOrigin = -1,
            ),
            candidateGeneration = gen,
            candidateRevision = rev2,
            source = DuplicateSyncSource.SELECTION_ECHO,
        )
        assertTrue(reconciled.accepted)
        assertEquals(gen, bridge.fieldGeneration)
        assertEquals(240, bridge.windowOrigin)
        assertEquals(6, bridge.selectionStart)
        assertEquals(6, bridge.selectionEnd)
    }

    @Test
    fun `reconcileRemoteSnapshot rejects equal revision while active LOCAL_EDIT buffer is held`() {
        val coordinator = DuplicateRevisionCoordinator()
        val bridge = LocalEditBridge(coordinator)

        val gen = bridge.fieldGeneration
        val seedRev = coordinator.nextRevision(DuplicateSyncSource.PREVIEW_REFRESH)
        bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(
                text = "Hello",
                selectionStart = 5,
                selectionEnd = 5,
                windowOrigin = 120,
            ),
            candidateGeneration = gen,
            candidateRevision = seedRev,
            source = DuplicateSyncSource.PREVIEW_REFRESH,
        )

        val localEdit = bridge.applyLocalCommit(" world")
        assertNotNull(localEdit)
        val localRev = localEdit!!.revision
        assertEquals("Hello world", bridge.text)
        assertEquals(120, bridge.windowOrigin)

        // Equal revision must NOT overwrite active LOCAL_EDIT buffer
        val sameRevResult = bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(
                text = "Hello",
                selectionStart = 5,
                selectionEnd = 5,
                windowOrigin = 999,
            ),
            candidateGeneration = gen,
            candidateRevision = localRev,
            source = DuplicateSyncSource.SELECTION_ECHO,
        )
        assertFalse(sameRevResult.accepted)
        assertEquals("Hello world", bridge.text)
        assertEquals(120, bridge.windowOrigin)

        // Strictly newer revision IS accepted
        val newerRev = coordinator.nextRevision(DuplicateSyncSource.SELECTION_ECHO)
        val accepted = bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(
                text = "Hello world!",
                selectionStart = 12,
                selectionEnd = 12,
                windowOrigin = 120,
            ),
            candidateGeneration = gen,
            candidateRevision = newerRev,
            source = DuplicateSyncSource.SELECTION_ECHO,
        )
        assertTrue(accepted.accepted)
        assertEquals("Hello world!", bridge.text)
        assertEquals(120, bridge.windowOrigin)
    }

    @Test
    fun `loadSnapshot preserves previousWindowOrigin without jumping to end of field during scroll`() {
        val longText = buildString {
            repeat(120) { append("0123456789") } // 1200 chars
        }

        // Unknown selection (-1, -1) with active previousWindowOrigin = 150 must stay anchored at 150, NOT jump to end
        val unknownSelSnapshot = FieldDuplicateSync.loadSnapshot(
            mode = DuplicateTextMode.WINDOWED,
            windowLimitChars = 450,
            visibleCharsLimit = 200,
            rawSelStart = -1,
            rawSelEnd = -1,
            isSensitive = false,
            previousWindowOrigin = 150,
            preserveWindowOrigin = true,
            readExtractedFullText = { longText },
            readSurrounding = { _, _ -> Triple(null, null, null) },
        )
        assertEquals(150, unknownSelSnapshot.windowOrigin)
        assertEquals(longText.substring(150, 350), unknownSelSnapshot.text)

        // Tapping near top edge of active window (doc offset 154 inside 150..350) keeps windowOrigin = 150
        val nearEdgeSnapshot = FieldDuplicateSync.loadSnapshot(
            mode = DuplicateTextMode.WINDOWED,
            windowLimitChars = 450,
            visibleCharsLimit = 200,
            rawSelStart = 154,
            rawSelEnd = 154,
            isSensitive = false,
            previousWindowOrigin = 150,
            preserveWindowOrigin = true,
            readExtractedFullText = { longText },
            readSurrounding = { before, after ->
                val bStart = (154 - before).coerceAtLeast(0)
                val aEnd = (154 + after).coerceAtMost(longText.length)
                Triple(longText.substring(bStart, 154), "", longText.substring(154, aEnd))
            },
        )
        assertEquals(150, nearEdgeSnapshot.windowOrigin)
        assertEquals(4, nearEdgeSnapshot.caretIndex)
        assertEquals(longText.substring(150, 350), nearEdgeSnapshot.text)
    }

    @Test
    fun `tap followed by UTF-16 commit and delete preserves windowOrigin and updates exact document offsets`() {
        val coordinator = DuplicateRevisionCoordinator()
        val bridge = LocalEditBridge(coordinator)
        val gen = bridge.fieldGeneration
        val seedRev = coordinator.nextRevision(DuplicateSyncSource.PREVIEW_REFRESH)

        // "АБ" (2) + "🚀" (2) + "ВГ" (2) + "🧪" (2) + "ДЕ" (2) = 10 UTF-16 code units
        bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(
                text = "АБ🚀ВГ🧪ДЕ",
                selectionStart = 10,
                selectionEnd = 10,
                windowOrigin = 50,
            ),
            candidateGeneration = gen,
            candidateRevision = seedRev,
            source = DuplicateSyncSource.PREVIEW_REFRESH,
        )

        // Tap inside surrogate pair "🚀" (offset 3 -> snaps cleanly to 2, doc offset 52)
        val tap1 = bridge.applyLocalTapSelection(localOffset = 3)
        assertNotNull(tap1)
        assertEquals(2, tap1!!.state.caretIndex)
        assertEquals(50, bridge.windowOrigin)
        assertEquals(LocalEditOp.SetSelection(52, 52), tap1.operation)

        // Insert "Ж" at tapped position
        val inserted = bridge.applyLocalCommit("Ж")
        assertNotNull(inserted)
        assertEquals("АБЖ🚀ВГ🧪ДЕ", inserted!!.state.text)
        assertEquals(3, inserted.state.caretIndex)
        assertEquals(50, bridge.windowOrigin)
        assertEquals(53, inserted.documentSelEnd)

        // Tap right after "🚀" (offset 5 -> doc offset 55) and delete 1 code point backward -> deletes full "🚀"
        val tap2 = bridge.applyLocalTapSelection(localOffset = 5)
        assertNotNull(tap2)
        assertEquals(5, tap2!!.state.caretIndex)
        assertEquals(LocalEditOp.SetSelection(55, 55), tap2.operation)

        val deleted = bridge.applyLocalDelete(backwardCodePoints = 1)
        assertNotNull(deleted)
        assertEquals("АБЖВГ🧪ДЕ", deleted!!.state.text)
        assertEquals(3, deleted.state.caretIndex)
        assertEquals(50, bridge.windowOrigin)
        assertEquals(53, deleted.documentSelEnd)
        assertEquals(LocalEditOp.DeleteBackward(codeUnits = 2, codePoints = 1), deleted.operation)
        assertEquals(gen, bridge.fieldGeneration)
        // Verify no lone surrogate remains
        for (i in deleted.state.text.indices) {
            val ch = deleted.state.text[i]
            if (Character.isHighSurrogate(ch)) {
                assertTrue(i + 1 < deleted.state.text.length && Character.isLowSurrogate(deleted.state.text[i + 1]))
            }
            if (Character.isLowSurrogate(ch)) {
                assertTrue(i - 1 >= 0 && Character.isHighSurrogate(deleted.state.text[i - 1]))
            }
        }
    }

    @Test
    fun `applyLocalSelectAll and applyLocalClear enforce confirmation and sensitive cutoff`() {
        val coordinator = DuplicateRevisionCoordinator()
        val bridge = LocalEditBridge(coordinator)

        // Empty buffer -> both SelectAll and Clear return null
        assertNull(bridge.applyLocalSelectAll(isSensitive = false))
        assertNull(bridge.applyLocalClear(confirmed = true, isSensitive = false))

        bridge.applyLocalCommit("Текст 🚀")
        val selAll = bridge.applyLocalSelectAll(isSensitive = false)
        assertNotNull(selAll)
        assertEquals(0, selAll!!.state.selectionStart)
        assertEquals(bridge.text.length, selAll.state.selectionEnd)
        assertEquals(LocalEditOp.SelectAll, selAll.operation)
        assertEquals(DuplicateSyncSource.LOCAL_EDIT, selAll.state.syncSource)

        // Unconfirmed clear is rejected
        assertNull(bridge.applyLocalClear(confirmed = false, isSensitive = false))
        assertEquals("Текст 🚀", bridge.text)

        // Confirmed clear wipes buffer cleanly
        val cleared = bridge.applyLocalClear(confirmed = true, isSensitive = false)
        assertNotNull(cleared)
        assertEquals("", cleared!!.state.text)
        assertEquals(0, cleared.state.caretIndex)
        assertEquals(LocalEditOp.ClearAll, cleared.operation)

        // Sensitive SelectAll/Clear always reset and return null
        bridge.applyLocalCommit("secret")
        assertNull(bridge.applyLocalSelectAll(isSensitive = true))
        assertEquals("", bridge.text)
        assertTrue(bridge.isSensitiveDisabled)
    }

    @Test
    fun `applyLocalSelectionRange aligns UTF-16 boundaries maps windowOrigin and advances LOCAL_EDIT revision`() {
        val coordinator = DuplicateRevisionCoordinator()
        val bridge = LocalEditBridge(coordinator)
        val gen = bridge.fieldGeneration
        val seedRev = coordinator.nextRevision(DuplicateSyncSource.PREVIEW_REFRESH)

        // "АБ" (0..2), "🚀" (2..4), "ВГ" (4..6), "🧪" (6..8), "ДЕ" (8..10)
        bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(
                text = "АБ🚀ВГ🧪ДЕ",
                selectionStart = 0,
                selectionEnd = 0,
                windowOrigin = 80,
            ),
            candidateGeneration = gen,
            candidateRevision = seedRev,
            source = DuplicateSyncSource.PREVIEW_REFRESH,
        )

        // Mid-surrogate bounds (3..7) snap safely to full UTF-16 code points (2..8) -> "🚀ВГ🧪"
        val forward = bridge.applyLocalSelectionRange(start = 3, end = 7, isSensitive = false)
        assertNotNull(forward)
        forward!!
        assertEquals(2, forward.state.selectionStart)
        assertEquals(8, forward.state.selectionEnd)
        assertEquals("🚀ВГ🧪", forward.state.selectedText)
        assertEquals(DuplicateSyncSource.LOCAL_EDIT, forward.state.syncSource)
        assertEquals(seedRev + 1L, forward.revision)
        assertEquals(gen, forward.fieldGeneration)
        assertEquals(LocalEditOp.SetSelection(82, 88), forward.operation)
        assertEquals(82, forward.documentSelStart)
        assertEquals(88, forward.documentSelEnd)

        // Backward range (7..3) preserves direction while snapping safely to (8..2)
        val backward = bridge.applyLocalSelectionRange(start = 7, end = 3, isSensitive = false)
        assertNotNull(backward)
        backward!!
        assertEquals(8, backward.state.selectionStart)
        assertEquals(2, backward.state.selectionEnd)
        assertEquals("🚀ВГ🧪", backward.state.selectedText)
        assertEquals(LocalEditOp.SetSelection(88, 82), backward.operation)
        assertEquals(seedRev + 2L, backward.revision)

        // External onUpdateSelection with non-collapsed range updates highlight without resetting fieldGeneration
        val remoteRev = coordinator.nextRevision(DuplicateSyncSource.SELECTION_ECHO)
        val externalUpdate = bridge.reconcileRemoteSnapshot(
            remoteState = FieldDuplicateState(
                text = "АБ🚀ВГ🧪ДЕ",
                selectionStart = 0,
                selectionEnd = 4,
                windowOrigin = 80,
            ),
            candidateGeneration = gen,
            candidateRevision = remoteRev,
            source = DuplicateSyncSource.SELECTION_ECHO,
        )
        assertTrue(externalUpdate.accepted)
        assertEquals(gen, bridge.fieldGeneration)
        assertEquals("АБ🚀", bridge.state.selectedText)
        assertEquals(80, bridge.windowOrigin)

        // Sensitive mode strictly blocks applyLocalSelectionRange and clears local buffer
        assertNull(bridge.applyLocalSelectionRange(start = 0, end = 4, isSensitive = true))
        assertEquals("", bridge.text)
        assertFalse(bridge.state.hasSelectionRange)
        assertTrue(bridge.isSensitiveDisabled)
    }

    @Test
    fun `wordRangeAt handles Cyrillic Nordic Latin words and UTF-16 surrogate pairs safely`() {
        assertEquals(SelectionRange(0, 0), LocalEditBridge.wordRangeAt("", 0))

        val sample = "Привет, Åäö! 🚀🧪 world_42"
        // "Привет" = 0..6
        assertEquals(SelectionRange(0, 6), LocalEditBridge.wordRangeAt(sample, 2))
        // Tapping right at trailing edge of "Привет" (offset 6 on ',') selects "Привет"
        assertEquals(SelectionRange(0, 6), LocalEditBridge.wordRangeAt(sample, 6))
        // "Åäö" = 8..11
        assertEquals(SelectionRange(8, 11), LocalEditBridge.wordRangeAt(sample, 9))
        // "🚀" = 13..15 — both leading (13) and mid-surrogate (14) select full surrogate pair [13, 15)
        assertEquals(SelectionRange(13, 15), LocalEditBridge.wordRangeAt(sample, 13))
        assertEquals(SelectionRange(13, 15), LocalEditBridge.wordRangeAt(sample, 14))
        // "🧪" = 15..17 — mid-surrogate (16) selects full [15, 17)
        assertEquals(SelectionRange(15, 17), LocalEditBridge.wordRangeAt(sample, 16))
        // "world_42" = 18..26 — tapping at very end of string selects "world_42"
        assertEquals(SelectionRange(18, 26), LocalEditBridge.wordRangeAt(sample, sample.length))
    }

    @Test
    fun `paragraphRangeAt handles normalized and raw line breaks and UTF-16 surrogates safely`() {
        assertEquals(SelectionRange(0, 0), LocalEditBridge.paragraphRangeAt("", 0))

        val normalized = "Первая строка↵Вторая 🚀 строка↵Третья"
        // Line 1: 0..13
        assertEquals(SelectionRange(0, 13), LocalEditBridge.paragraphRangeAt(normalized, 0))
        assertEquals(SelectionRange(0, 13), LocalEditBridge.paragraphRangeAt(normalized, 13))
        // Line 2: 14..30 ("Вторая 🚀 строка"), including mid-surrogate of 🚀 (offset 22)
        val line2Start = normalized.indexOf("Вторая")
        val line2End = normalized.indexOf("↵Третья")
        val rocketMid = normalized.indexOf("🚀") + 1
        assertEquals(SelectionRange(line2Start, line2End), LocalEditBridge.paragraphRangeAt(normalized, rocketMid))
        // Line 3: "Третья"
        val line3Start = normalized.indexOf("Третья")
        assertEquals(SelectionRange(line3Start, normalized.length), LocalEditBridge.paragraphRangeAt(normalized, normalized.length))

        // Raw CRLF and empty middle line
        val raw = "One\r\n\r\nThree"
        assertEquals(SelectionRange(0, 3), LocalEditBridge.paragraphRangeAt(raw, 4)) // '\n' of first \r\n snaps to line 1
        assertEquals(SelectionRange(5, 5), LocalEditBridge.paragraphRangeAt(raw, 5)) // empty middle line
        assertEquals(SelectionRange(7, 12), LocalEditBridge.paragraphRangeAt(raw, 9)) // "Three"
    }
}
