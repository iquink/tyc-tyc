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
}
