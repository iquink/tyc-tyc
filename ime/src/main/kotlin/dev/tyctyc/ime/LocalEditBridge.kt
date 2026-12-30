package dev.tyctyc.ime

/**
 * Minimal target-editor operation produced by [LocalEditBridge] for execution through
 * [InputConnectionQueue] without modifying [InputConnectionQueue] itself.
 */
sealed interface LocalEditOp {
    /** Commit [text] at the current caret or replacing the active selection. */
    data class CommitText(val text: String) : LocalEditOp

    /** Delete the currently selected range (non-collapsed selection). */
    data object DeleteSelection : LocalEditOp

    /** Delete [codeUnits] UTF-16 code units ([codePoints] full Unicode code points) before the caret. */
    data class DeleteBackward(val codeUnits: Int, val codePoints: Int) : LocalEditOp

    /** Move caret / set selection in target document coordinates (UTF-16 offsets). */
    data class SetSelection(val documentStart: Int, val documentEnd: Int) : LocalEditOp

    /** Select all text in the target field. */
    data object SelectAll : LocalEditOp

    /** Clear all text in the target field (only after explicit user confirmation). */
    data object ClearAll : LocalEditOp
}

/**
 * Result of a successful local edit mutation applied to [LocalEditBridge].
 */
data class LocalEditMutation(
    val state: FieldDuplicateState,
    val operation: LocalEditOp,
    val fieldGeneration: Long,
    val revision: Long,
    /** Target document caret/selection start if document origin is known, else -1. */
    val documentSelStart: Int,
    /** Target document caret/selection end if document origin is known, else -1. */
    val documentSelEnd: Int,
)

/**
 * Result of reconciling an incoming remote snapshot (`onUpdateSelection` / `PREVIEW_REFRESH`)
 * against the local buffer held by [LocalEditBridge].
 */
data class ReconcileResult(
    val accepted: Boolean,
    val state: FieldDuplicateState,
    val fieldGeneration: Long,
    val revision: Long,
)

/**
 * Synchronized local multiline edit buffer for `CenterFieldDuplicateSlot`, built on top of
 * [DuplicateRevisionCoordinator].
 *
 * - Keeps local `text`, `selectionStart`, and `selectionEnd` strictly bound to `fieldGeneration`
 *   and monotonic `revision`.
 * - Applies UTF-16-safe local inserts, deletions, and tap-to-caret moves with
 *   [DuplicateSyncSource.LOCAL_EDIT] while emitting minimal [LocalEditOp] actions for
 *   [InputConnectionQueue].
 * - Rejects stale remote snapshots (`onUpdateSelection` / `PREVIEW_REFRESH`) whose generation or
 *   revision lags behind fresher local edits, while cleanly accepting newer remote snapshots.
 * - Strictly disabled and cleared whenever [isSensitive] is true (passwords or `FLAG_SECURE`).
 */
class LocalEditBridge(
    private val coordinator: DuplicateRevisionCoordinator = DuplicateRevisionCoordinator(),
) {
    var state: FieldDuplicateState = FieldDuplicateState.EMPTY
        private set

    var isSensitiveDisabled: Boolean = false
        private set

    val text: String get() = state.text
    val selectionStart: Int get() = state.selectionStart
    val selectionEnd: Int get() = state.selectionEnd
    val windowOrigin: Int get() = state.windowOrigin
    val fieldGeneration: Long get() = coordinator.fieldGeneration
    val revision: Long get() = coordinator.currentRevision

    /**
     * Clears the local buffer, bumps [fieldGeneration], and records a [DuplicateSyncSource.RESET]
     * revision. Called on field switch (`onStartInputView`) or sensitive mode entry.
     */
    fun reset(isSensitive: Boolean = false): FieldDuplicateState {
        isSensitiveDisabled = isSensitive
        val resetRev = coordinator.resetForFieldChange()
        state = FieldDuplicateState.reset(resetRev)
        return state
    }

    /**
     * Applies a local text commit (replacing active selection if `selectionStart != selectionEnd`),
     * advances revision with [DuplicateSyncSource.LOCAL_EDIT], and returns the minimal
     * [LocalEditOp.CommitText] for [InputConnectionQueue].
     *
     * Returns `null` when [isSensitive] is true (clearing the buffer) or when [textToInsert] is empty.
     */
    fun applyLocalCommit(
        textToInsert: String,
        isSensitive: Boolean = false,
    ): LocalEditMutation? {
        if (isSensitive) {
            reset(isSensitive = true)
            return null
        }
        isSensitiveDisabled = false
        if (textToInsert.isEmpty()) return null

        val normalizedInsert = FieldDuplicateSync.normalizeLineBreaks(
            rawText = textToInsert,
            selectionStart = 0,
            selectionEnd = 0,
        ).text

        val currentText = state.text
        val selMin = state.normalizedSelectionStart
        val selMax = state.normalizedSelectionEnd
        val updatedText = currentText.substring(0, selMin) + normalizedInsert + currentText.substring(selMax)
        val newCaret = selMin + normalizedInsert.length

        val nextRev = coordinator.nextRevision(DuplicateSyncSource.LOCAL_EDIT)
        val nextState = state.copy(
            text = updatedText,
            selectionStart = newCaret,
            selectionEnd = newCaret,
            hasComposing = false,
            composingStart = -1,
            composingEnd = -1,
            revision = nextRev,
            syncSource = DuplicateSyncSource.LOCAL_EDIT,
        )
        state = nextState

        val docCaret = toDocumentOffset(nextState.windowOrigin, newCaret)
        return LocalEditMutation(
            state = nextState,
            operation = LocalEditOp.CommitText(textToInsert),
            fieldGeneration = coordinator.fieldGeneration,
            revision = nextRev,
            documentSelStart = docCaret,
            documentSelEnd = docCaret,
        )
    }

    /**
     * Deletes an explicit [range] (inclusive `IntRange` or `start until end`), the active selection
     * if `selectionStart != selectionEnd`, or [backwardCodePoints] full Unicode code points before
     * the caret without ever splitting UTF-16 surrogate pairs.
     *
     * Returns `null` when [isSensitive] is true (clearing the buffer) or when there is nothing to
     * delete in the local buffer.
     */
    fun applyLocalDelete(
        backwardCodePoints: Int = 1,
        range: IntRange? = null,
        isSensitive: Boolean = false,
    ): LocalEditMutation? {
        if (isSensitive) {
            reset(isSensitive = true)
            return null
        }
        isSensitiveDisabled = false

        val currentText = state.text

        if (range != null) {
            if (range.isEmpty()) return null
            val rawStart = range.first.coerceIn(0, currentText.length)
            val rawEndExclusive = (range.last + 1).coerceIn(0, currentText.length)
            val alignedStart = FieldDuplicateSync.alignToUtf16Boundary(
                text = currentText,
                offset = rawStart,
                preferForward = false,
            )
            val alignedEnd = FieldDuplicateSync.alignToUtf16Boundary(
                text = currentText,
                offset = rawEndExclusive,
                preferForward = true,
            )
            if (alignedEnd <= alignedStart) return null

            val updatedText = currentText.substring(0, alignedStart) + currentText.substring(alignedEnd)
            val nextRev = coordinator.nextRevision(DuplicateSyncSource.LOCAL_EDIT)
            val nextState = state.copy(
                text = updatedText,
                selectionStart = alignedStart,
                selectionEnd = alignedStart,
                hasComposing = false,
                composingStart = -1,
                composingEnd = -1,
                revision = nextRev,
                syncSource = DuplicateSyncSource.LOCAL_EDIT,
            )
            state = nextState

            val docCaret = toDocumentOffset(nextState.windowOrigin, alignedStart)
            return LocalEditMutation(
                state = nextState,
                operation = LocalEditOp.DeleteSelection,
                fieldGeneration = coordinator.fieldGeneration,
                revision = nextRev,
                documentSelStart = docCaret,
                documentSelEnd = docCaret,
            )
        }

        if (state.hasSelectionRange) {
            val selMin = state.normalizedSelectionStart
            val selMax = state.normalizedSelectionEnd
            val updatedText = currentText.substring(0, selMin) + currentText.substring(selMax)
            val nextRev = coordinator.nextRevision(DuplicateSyncSource.LOCAL_EDIT)
            val nextState = state.copy(
                text = updatedText,
                selectionStart = selMin,
                selectionEnd = selMin,
                hasComposing = false,
                composingStart = -1,
                composingEnd = -1,
                revision = nextRev,
                syncSource = DuplicateSyncSource.LOCAL_EDIT,
            )
            state = nextState

            val docCaret = toDocumentOffset(nextState.windowOrigin, selMin)
            return LocalEditMutation(
                state = nextState,
                operation = LocalEditOp.DeleteSelection,
                fieldGeneration = coordinator.fieldGeneration,
                revision = nextRev,
                documentSelStart = docCaret,
                documentSelEnd = docCaret,
            )
        }

        if (backwardCodePoints <= 0) return null
        val caret = state.caretIndex.coerceIn(0, currentText.length)
        if (caret <= 0) return null

        var pos = caret
        var deletedCodePoints = 0
        while (deletedCodePoints < backwardCodePoints && pos > 0) {
            val step = FieldDuplicateSync.backwardStepCodeUnits(currentText.subSequence(0, pos))
            if (step <= 0) break
            pos = (pos - step).coerceAtLeast(0)
            deletedCodePoints += 1
        }
        val deletedCodeUnits = caret - pos
        if (deletedCodeUnits <= 0) return null

        val updatedText = currentText.substring(0, pos) + currentText.substring(caret)
        val nextRev = coordinator.nextRevision(DuplicateSyncSource.LOCAL_EDIT)
        val nextState = state.copy(
            text = updatedText,
            selectionStart = pos,
            selectionEnd = pos,
            hasComposing = false,
            composingStart = -1,
            composingEnd = -1,
            revision = nextRev,
            syncSource = DuplicateSyncSource.LOCAL_EDIT,
        )
        state = nextState

        val docCaret = toDocumentOffset(nextState.windowOrigin, pos)
        return LocalEditMutation(
            state = nextState,
            operation = LocalEditOp.DeleteBackward(
                codeUnits = deletedCodeUnits,
                codePoints = deletedCodePoints,
            ),
            fieldGeneration = coordinator.fieldGeneration,
            revision = nextRev,
            documentSelStart = docCaret,
            documentSelEnd = docCaret,
        )
    }

    /**
     * Moves the local caret to [localOffset] (UTF-16-aligned) on tap inside `CenterFieldDuplicateSlot`
     * and emits [LocalEditOp.SetSelection] in target document coordinates.
     */
    fun applyLocalTapSelection(
        localOffset: Int,
        isSensitive: Boolean = false,
    ): LocalEditMutation? {
        if (isSensitive) {
            reset(isSensitive = true)
            return null
        }
        isSensitiveDisabled = false

        val aligned = FieldDuplicateSync.alignToUtf16Boundary(
            text = state.text,
            offset = localOffset,
            preferForward = false,
        )
        val nextRev = coordinator.nextRevision(DuplicateSyncSource.LOCAL_EDIT)
        val nextState = state.copy(
            selectionStart = aligned,
            selectionEnd = aligned,
            hasComposing = false,
            composingStart = -1,
            composingEnd = -1,
            revision = nextRev,
            syncSource = DuplicateSyncSource.LOCAL_EDIT,
        )
        state = nextState

        val docOffset = if (nextState.windowOrigin >= 0) nextState.windowOrigin + aligned else aligned
        return LocalEditMutation(
            state = nextState,
            operation = LocalEditOp.SetSelection(
                documentStart = docOffset,
                documentEnd = docOffset,
            ),
            fieldGeneration = coordinator.fieldGeneration,
            revision = nextRev,
            documentSelStart = docOffset,
            documentSelEnd = docOffset,
        )
    }

    /**
     * Applies an interactive selection range (`start..end`, directed or collapsed) in local buffer
     * coordinates with UTF-16 boundary alignment, monotonic [DuplicateSyncSource.LOCAL_EDIT]
     * revision, and emits [LocalEditOp.SetSelection] mapped into document coordinates.
     *
     * Returns `null` and clears the buffer when [isSensitive] is true.
     */
    fun applyLocalSelectionRange(
        start: Int,
        end: Int,
        isSensitive: Boolean = false,
    ): LocalEditMutation? {
        if (isSensitive) {
            reset(isSensitive = true)
            return null
        }
        isSensitiveDisabled = false

        val currentText = state.text
        val alignedStart = FieldDuplicateSync.alignToUtf16Boundary(
            text = currentText,
            offset = start,
            preferForward = start > end,
        )
        val alignedEnd = FieldDuplicateSync.alignToUtf16Boundary(
            text = currentText,
            offset = end,
            preferForward = end >= start,
        )

        val nextRev = coordinator.nextRevision(DuplicateSyncSource.LOCAL_EDIT)
        val nextState = state.copy(
            selectionStart = alignedStart,
            selectionEnd = alignedEnd,
            hasComposing = false,
            composingStart = -1,
            composingEnd = -1,
            revision = nextRev,
            syncSource = DuplicateSyncSource.LOCAL_EDIT,
        )
        state = nextState

        val docStart = if (nextState.windowOrigin >= 0) nextState.windowOrigin + alignedStart else alignedStart
        val docEnd = if (nextState.windowOrigin >= 0) nextState.windowOrigin + alignedEnd else alignedEnd
        return LocalEditMutation(
            state = nextState,
            operation = LocalEditOp.SetSelection(
                documentStart = docStart,
                documentEnd = docEnd,
            ),
            fieldGeneration = coordinator.fieldGeneration,
            revision = nextRev,
            documentSelStart = docStart,
            documentSelEnd = docEnd,
        )
    }

    /**
     * Selects the entire local buffer (`0..text.length`) and emits [LocalEditOp.SelectAll].
     * Returns `null` when [isSensitive] is true (clearing the buffer) or when text is empty.
     */
    fun applyLocalSelectAll(
        isSensitive: Boolean = false,
    ): LocalEditMutation? {
        if (isSensitive) {
            reset(isSensitive = true)
            return null
        }
        isSensitiveDisabled = false
        if (state.text.isEmpty()) return null

        val nextRev = coordinator.nextRevision(DuplicateSyncSource.LOCAL_EDIT)
        val nextState = state.copy(
            selectionStart = 0,
            selectionEnd = state.text.length,
            hasComposing = false,
            composingStart = -1,
            composingEnd = -1,
            revision = nextRev,
            syncSource = DuplicateSyncSource.LOCAL_EDIT,
        )
        state = nextState

        val docStart = toDocumentOffset(nextState.windowOrigin, 0)
        val docEnd = toDocumentOffset(nextState.windowOrigin, nextState.text.length)
        return LocalEditMutation(
            state = nextState,
            operation = LocalEditOp.SelectAll,
            fieldGeneration = coordinator.fieldGeneration,
            revision = nextRev,
            documentSelStart = docStart,
            documentSelEnd = docEnd,
        )
    }

    /**
     * Clears the entire local buffer and emits [LocalEditOp.ClearAll].
     * Returns `null` when [isSensitive] is true (clearing the buffer), when [confirmed] is false,
     * or when text is already empty.
     */
    fun applyLocalClear(
        confirmed: Boolean,
        isSensitive: Boolean = false,
    ): LocalEditMutation? {
        if (isSensitive) {
            reset(isSensitive = true)
            return null
        }
        isSensitiveDisabled = false
        if (!confirmed || state.text.isEmpty()) return null

        val nextRev = coordinator.nextRevision(DuplicateSyncSource.LOCAL_EDIT)
        val nextState = state.copy(
            text = "",
            selectionStart = 0,
            selectionEnd = 0,
            hasComposing = false,
            composingStart = -1,
            composingEnd = -1,
            windowOrigin = 0,
            revision = nextRev,
            syncSource = DuplicateSyncSource.LOCAL_EDIT,
        )
        state = nextState

        return LocalEditMutation(
            state = nextState,
            operation = LocalEditOp.ClearAll,
            fieldGeneration = coordinator.fieldGeneration,
            revision = nextRev,
            documentSelStart = 0,
            documentSelEnd = 0,
        )
    }

    /**
     * Keeps the local buffer synchronized when an existing local selection gesture (such as
     * cursor scrubbing or `SEL` extension) updates the locked preview window directly.
     */
    fun syncLocalState(
        updatedState: FieldDuplicateState,
        candidateGeneration: Long,
        candidateRevision: Long,
        source: DuplicateSyncSource = updatedState.syncSource,
        isSensitive: Boolean = false,
    ): FieldDuplicateState? {
        if (isSensitive) {
            reset(isSensitive = true)
            return null
        }
        isSensitiveDisabled = false
        if (!coordinator.canApply(candidateGeneration, candidateRevision)) {
            return null
        }
        val appliedRev = coordinator.adoptRevision(candidateRevision, source)
        val stamped = updatedState.copy(
            revision = appliedRev,
            syncSource = source,
        )
        state = stamped
        return stamped
    }

    /**
     * Reconciles an incoming remote snapshot (`onUpdateSelection` / `PREVIEW_REFRESH`) against the
     * local buffer:
     * - If [isSensitive] is true, clears the buffer and rejects the snapshot.
     * - If [candidateGeneration] does not match [fieldGeneration] or [candidateRevision] is older
     *   than [revision], keeps the fresher local buffer untouched (`accepted = false`).
     * - When the active local buffer holds an un-superseded [DuplicateSyncSource.LOCAL_EDIT], a
     *   remote snapshot must carry a strictly newer [candidateRevision] (`> state.revision`) to
     *   overwrite it; equal or older revisions are rejected.
     * - Preserves the active [windowOrigin] (within the same [fieldGeneration]) whenever the remote
     *   snapshot does not provide one (`windowOrigin < 0`) and never snaps an unknown selection
     *   (`selectionStart/End < 0`) to the end of the field.
     */
    fun reconcileRemoteSnapshot(
        remoteState: FieldDuplicateState,
        candidateGeneration: Long,
        candidateRevision: Long,
        source: DuplicateSyncSource = remoteState.syncSource,
        isSensitive: Boolean = false,
    ): ReconcileResult {
        if (isSensitive) {
            val cleared = reset(isSensitive = true)
            return ReconcileResult(
                accepted = false,
                state = cleared,
                fieldGeneration = coordinator.fieldGeneration,
                revision = coordinator.currentRevision,
            )
        }
        isSensitiveDisabled = false
        if (!coordinator.canApply(candidateGeneration, candidateRevision)) {
            return ReconcileResult(
                accepted = false,
                state = state,
                fieldGeneration = coordinator.fieldGeneration,
                revision = coordinator.currentRevision,
            )
        }
        if (state.syncSource == DuplicateSyncSource.LOCAL_EDIT && candidateRevision <= state.revision) {
            return ReconcileResult(
                accepted = false,
                state = state,
                fieldGeneration = coordinator.fieldGeneration,
                revision = coordinator.currentRevision,
            )
        }

        val normalized = FieldDuplicateSync.normalizeLineBreaks(
            rawText = remoteState.text,
            selectionStart = remoteState.selectionStart,
            selectionEnd = remoteState.selectionEnd,
            composingStart = remoteState.composingStart,
            composingEnd = remoteState.composingEnd,
        )
        val resolvedOrigin = if (remoteState.windowOrigin >= 0) {
            remoteState.windowOrigin
        } else {
            state.windowOrigin
        }
        val hasExplicitSelection = normalized.selectionStart >= 0 && normalized.selectionEnd >= 0
        val resolvedSelStart = if (hasExplicitSelection) {
            FieldDuplicateSync.alignToUtf16Boundary(
                text = normalized.text,
                offset = normalized.selectionStart,
                preferForward = false,
            )
        } else {
            FieldDuplicateSync.alignToUtf16Boundary(
                text = normalized.text,
                offset = state.selectionStart,
                preferForward = false,
            )
        }
        val resolvedSelEnd = if (hasExplicitSelection) {
            FieldDuplicateSync.alignToUtf16Boundary(
                text = normalized.text,
                offset = normalized.selectionEnd,
                preferForward = normalized.selectionEnd >= resolvedSelStart,
            )
        } else {
            FieldDuplicateSync.alignToUtf16Boundary(
                text = normalized.text,
                offset = state.selectionEnd,
                preferForward = state.selectionEnd >= resolvedSelStart,
            )
        }
        val appliedRev = coordinator.adoptRevision(candidateRevision, source)
        val acceptedState = remoteState.copy(
            text = normalized.text,
            selectionStart = resolvedSelStart,
            selectionEnd = resolvedSelEnd,
            composingStart = normalized.composingStart,
            composingEnd = normalized.composingEnd,
            hasComposing = remoteState.hasComposing &&
                normalized.composingStart >= 0 &&
                normalized.composingEnd > normalized.composingStart,
            windowOrigin = resolvedOrigin,
            revision = appliedRev,
            syncSource = source,
        )
        state = acceptedState
        return ReconcileResult(
            accepted = true,
            state = acceptedState,
            fieldGeneration = coordinator.fieldGeneration,
            revision = appliedRev,
        )
    }

    private fun toDocumentOffset(windowOrigin: Int, localOffset: Int): Int =
        if (windowOrigin >= 0) windowOrigin + localOffset else -1

    companion object {

        private enum class TokenCategory {
            WORD,
            WHITESPACE,
            LINE_BREAK,
            SYMBOL,
        }

        private fun isLineBreakCodePoint(cp: Int): Boolean =
            cp == '\n'.code ||
                cp == '\r'.code ||
                cp == '↵'.code ||
                cp == 0x0085 ||
                cp == 0x000B ||
                cp == 0x000C ||
                cp == 0x2028 ||
                cp == 0x2029

        private fun classifyCodePoint(cp: Int): TokenCategory = when {
            isLineBreakCodePoint(cp) -> TokenCategory.LINE_BREAK
            Character.isLetterOrDigit(cp) || cp == '_'.code -> TokenCategory.WORD
            Character.isWhitespace(cp) -> TokenCategory.WHITESPACE
            else -> TokenCategory.SYMBOL
        }

        /**
         * Returns the UTF-16-aligned word (or symbol/surrogate token) range around [offset]
         * without ever splitting a UTF-16 surrogate pair.
         */
        fun wordRangeAt(text: CharSequence, offset: Int): SelectionRange {
            val len = text.length
            if (len == 0) return SelectionRange(0, 0)

            var pos = FieldDuplicateSync.alignToUtf16Boundary(text, offset, preferForward = false)

            // Determine the probe code point. Prefer a WORD code point immediately before caret
            // when tapping right at the end of a word (or at end of text).
            if (pos >= len) {
                val prevCp = Character.codePointBefore(text, len)
                pos = (len - Character.charCount(prevCp)).coerceAtLeast(0)
            } else {
                val atCat = classifyCodePoint(Character.codePointAt(text, pos))
                if (atCat != TokenCategory.WORD && pos > 0) {
                    val prevCp = Character.codePointBefore(text, pos)
                    if (classifyCodePoint(prevCp) == TokenCategory.WORD) {
                        pos -= Character.charCount(prevCp)
                    }
                }
            }

            val probeCp = Character.codePointAt(text, pos)
            val probeCat = classifyCodePoint(probeCp)
            if (probeCat == TokenCategory.LINE_BREAK) {
                return SelectionRange(pos, pos)
            }

            var start = pos
            var end = (pos + Character.charCount(probeCp)).coerceAtMost(len)

            if (probeCat == TokenCategory.SYMBOL && Character.isSupplementaryCodePoint(probeCp)) {
                // Select a single supplementary symbol/emoji code point cleanly without merging neighbors.
                return SelectionRange(start, end)
            }

            while (start > 0) {
                val prevCp = Character.codePointBefore(text, start)
                val prevCat = classifyCodePoint(prevCp)
                if (prevCat != probeCat) break
                if (probeCat == TokenCategory.SYMBOL && Character.isSupplementaryCodePoint(prevCp)) break
                start -= Character.charCount(prevCp)
            }

            while (end < len) {
                val nextCp = Character.codePointAt(text, end)
                val nextCat = classifyCodePoint(nextCp)
                if (nextCat != probeCat) break
                if (probeCat == TokenCategory.SYMBOL && Character.isSupplementaryCodePoint(nextCp)) break
                end += Character.charCount(nextCp)
            }

            return SelectionRange(start, end)
        }

        /**
         * Returns the UTF-16-aligned paragraph / line range containing [offset], recognizing both
         * raw line breaks (`\n`, `\r\n`, `\r`, Unicode separators) and normalized `↵` markers.
         */
        fun paragraphRangeAt(text: CharSequence, offset: Int): SelectionRange {
            val len = text.length
            if (len == 0) return SelectionRange(0, 0)

            var pos = FieldDuplicateSync.alignToUtf16Boundary(text, offset, preferForward = false)

            // If offset lands on '\n' of a '\r\n' pair, step back to '\r' so line boundaries align cleanly.
            if (pos in 1 until len && text[pos] == '\n' && text[pos - 1] == '\r') {
                pos -= 1
            }

            var start = pos
            while (start > 0) {
                val prevCp = Character.codePointBefore(text, start)
                if (isLineBreakCodePoint(prevCp)) break
                start -= Character.charCount(prevCp)
            }

            var end = pos
            while (end < len) {
                val nextCp = Character.codePointAt(text, end)
                if (isLineBreakCodePoint(nextCp)) break
                end += Character.charCount(nextCp)
            }

            val alignedStart = FieldDuplicateSync.alignToUtf16Boundary(text, start, preferForward = false)
            val alignedEnd = FieldDuplicateSync.alignToUtf16Boundary(text, end, preferForward = true)
            return SelectionRange(alignedStart, alignedEnd)
        }
    }
}
