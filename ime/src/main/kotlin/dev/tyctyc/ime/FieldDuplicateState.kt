package dev.tyctyc.ime

import kotlin.math.abs

/**
 * Controls how much text from the target field is mirrored into the landscape duplicate preview.
 */
enum class DuplicateTextMode(
    val code: String,
    val displayLabel: String,
) {
    WINDOWED("windowed", "Окно"),
    FULL_TEXT("full_text", "Весь текст");

    companion object {
        fun fromCode(code: String?): DuplicateTextMode? =
            entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) }
    }
}

/**
 * Directed selection range where [start] is the anchor and [end] is the active moving edge.
 */
data class SelectionRange(
    val start: Int,
    val end: Int,
) {
    val min: Int get() = minOf(start, end)
    val max: Int get() = maxOf(start, end)
    val isCollapsed: Boolean get() = start == end
}

/**
 * Origin of a [FieldDuplicateState] snapshot for race-free synchronization with `onUpdateSelection`.
 */
enum class DuplicateSyncSource {
    SELECTION_ECHO,
    PREVIEW_REFRESH,
    LOCAL_SCRUB,
    LOCAL_EDIT,
    RESET,
}

/**
 * Coordinates strictly monotonic snapshot revisions and field-change generations so delayed
 * asynchronous preview refreshes or selection echoes never overwrite newer local state.
 */
class DuplicateRevisionCoordinator {
    var currentRevision: Long = 0L
        private set

    var fieldGeneration: Long = 0L
        private set

    var lastSource: DuplicateSyncSource = DuplicateSyncSource.RESET
        private set

    fun nextRevision(source: DuplicateSyncSource): Long {
        currentRevision += 1L
        lastSource = source
        return currentRevision
    }

    /**
     * Bumps [fieldGeneration] and allocates a new [DuplicateSyncSource.RESET] revision when
     * switching fields (`onStartInputView`) or entering sensitive mode (`isSensitiveInput = true`).
     */
    fun resetForFieldChange(): Long {
        fieldGeneration += 1L
        return nextRevision(DuplicateSyncSource.RESET)
    }

    /**
     * Returns true only if the candidate belongs to the active [fieldGeneration] and is not older
     * than [currentRevision].
     */
    fun canApply(candidateGeneration: Long, candidateRevision: Long): Boolean {
        return candidateGeneration == fieldGeneration && candidateRevision >= currentRevision
    }

    /**
     * Adopts an externally-assigned [revision] when reconciling an accepted remote snapshot so
     * subsequent older revisions are rejected monotonically.
     */
    fun adoptRevision(revision: Long, source: DuplicateSyncSource): Long {
        if (revision > currentRevision) {
            currentRevision = revision
        }
        lastSource = source
        return currentRevision
    }
}

/**
 * Result of normalizing line breaks (`\r\n`, `\r`, `\n`, Unicode separators) with exact
 * remapped selection/composing indices so caret alignment never drifts.
 */
data class NormalizedTextSnapshot(
    val text: String,
    val selectionStart: Int,
    val selectionEnd: Int,
    val composingStart: Int,
    val composingEnd: Int,
)

/**
 * Snapshot of the landscape field duplicate preview bar: visible text window,
 * directed cursor/selection offsets inside [text], and active composing status.
 *
 * Strictly cleared to [EMPTY] whenever [SecurityPolicy.isSensitiveInput] is true.
 */
data class FieldDuplicateState(
    val text: String = "",
    val selectionStart: Int = 0,
    val selectionEnd: Int = 0,
    val hasComposing: Boolean = false,
    val composingStart: Int = -1,
    val composingEnd: Int = -1,
    /** Start offset of [text] within the source document when windowed; -1 if unknown. */
    val windowOrigin: Int = -1,
    /** Strictly monotonic revision of this preview snapshot. */
    val revision: Long = 0L,
    /** Source that produced this snapshot. */
    val syncSource: DuplicateSyncSource = DuplicateSyncSource.RESET,
) {
    val normalizedSelectionStart: Int
        get() = FieldDuplicateSync.alignToUtf16Boundary(
            text = text,
            offset = minOf(selectionStart, selectionEnd),
            preferForward = false,
        )

    val normalizedSelectionEnd: Int
        get() = FieldDuplicateSync.alignToUtf16Boundary(
            text = text,
            offset = maxOf(selectionStart, selectionEnd),
            preferForward = true,
        )

    /**
     * Active edge of the caret/selection (right edge on forward selection, left edge on backward selection).
     */
    val caretIndex: Int
        get() = FieldDuplicateSync.alignToUtf16Boundary(
            text = text,
            offset = selectionEnd,
            preferForward = selectionEnd >= selectionStart,
        )

    val anchorIndex: Int
        get() = FieldDuplicateSync.alignToUtf16Boundary(
            text = text,
            offset = selectionStart,
            preferForward = selectionStart > selectionEnd,
        )

    val hasSelectionRange: Boolean
        get() = normalizedSelectionStart < normalizedSelectionEnd

    /**
     * UTF-16-aligned selected slice inside [text], or empty string when caret is collapsed.
     */
    val selectedText: String
        get() = if (hasSelectionRange) {
            text.substring(normalizedSelectionStart, normalizedSelectionEnd)
        } else {
            ""
        }

    val selectedCodePointCount: Int
        get() = if (hasSelectionRange) {
            Character.codePointCount(text, normalizedSelectionStart, normalizedSelectionEnd)
        } else {
            0
        }

    val validComposingRange: IntRange?
        get() = if (
            hasComposing &&
            composingStart >= 0 &&
            composingEnd > composingStart &&
            composingEnd <= text.length
        ) {
            composingStart until composingEnd
        } else {
            null
        }

    companion object {
        val EMPTY = FieldDuplicateState()

        fun reset(revision: Long): FieldDuplicateState = FieldDuplicateState(
            revision = revision,
            syncSource = DuplicateSyncSource.RESET,
        )
    }
}

/**
 * Pure-JVM helpers for building UTF-16-safe preview windows, computing code-point-aligned
 * cursor steps, and extending/shrinking text selections from an anchor.
 */
object FieldDuplicateSync {

    const val DEFAULT_BEFORE_CHARS: Int = 80
    const val DEFAULT_AFTER_CHARS: Int = 40
    const val DEFAULT_MAX_CODE_UNITS: Int = DEFAULT_BEFORE_CHARS + DEFAULT_AFTER_CHARS

    const val MIN_WINDOW_LIMIT_CHARS: Int = 120
    const val MAX_WINDOW_LIMIT_CHARS: Int = 2000
    const val DEFAULT_WINDOW_LIMIT_CHARS: Int = 450
    const val FULL_TEXT_MAX_CHARS: Int = 20_000

    const val MIN_VISIBLE_CHARS_LIMIT: Int = 80
    const val MAX_VISIBLE_CHARS_LIMIT: Int = 2000
    const val DEFAULT_VISIBLE_CHARS_LIMIT: Int = 320

    const val MIN_FONT_SIZE_SP: Float = 11f
    const val MAX_FONT_SIZE_SP: Float = 22f
    const val DEFAULT_FONT_SIZE_SP: Float = 13f

    fun clampWindowLimitChars(limitChars: Int): Int =
        limitChars.coerceIn(MIN_WINDOW_LIMIT_CHARS, MAX_WINDOW_LIMIT_CHARS)

    fun clampVisibleCharsLimit(limitChars: Int): Int =
        limitChars.coerceIn(MIN_VISIBLE_CHARS_LIMIT, MAX_VISIBLE_CHARS_LIMIT)

    fun clampFontSizeSp(fontSizeSp: Float): Float =
        if (fontSizeSp.isFinite()) fontSizeSp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)
        else DEFAULT_FONT_SIZE_SP

    /**
     * Splits the clamped window character limit proportionally into `(beforeChars, afterChars)`
     * around the caret/selection (~2/3 before, ~1/3 after).
     */
    fun computeWindowBudget(windowLimitChars: Int): Pair<Int, Int> {
        val clamped = clampWindowLimitChars(windowLimitChars)
        val before = (clamped * 2) / 3
        val after = clamped - before
        return before to after
    }

    /**
     * Trims an already-loaded [FieldDuplicateState] down to [visibleCharsLimit] around its active
     * caret/selection edge while keeping UTF-16 surrogate boundaries and composing offsets intact.
     */
    fun trimStateToVisibleLimit(
        state: FieldDuplicateState,
        visibleCharsLimit: Int,
        previousWindowOrigin: Int = -1,
        preserveWindowOrigin: Boolean = false,
    ): FieldDuplicateState {
        val clampedVisible = clampVisibleCharsLimit(visibleCharsLimit)
        if (state.text.length <= clampedVisible) return state
        val relativePrevOrigin = when {
            previousWindowOrigin >= 0 && state.windowOrigin >= 0 ->
                (previousWindowOrigin - state.windowOrigin).coerceAtLeast(0)
            previousWindowOrigin >= 0 -> previousWindowOrigin
            else -> -1
        }
        val trimmed = buildFromFullText(
            fullText = state.text,
            rawSelStart = state.selectionStart,
            rawSelEnd = state.selectionEnd,
            composingStart = state.composingStart,
            composingEnd = state.composingEnd,
            maxCodeUnits = clampedVisible,
            isSensitive = false,
            previousWindowOrigin = relativePrevOrigin,
            preserveWindowOrigin = preserveWindowOrigin,
        )
        val combinedOrigin = when {
            state.windowOrigin >= 0 && trimmed.windowOrigin >= 0 -> state.windowOrigin + trimmed.windowOrigin
            trimmed.windowOrigin >= 0 -> trimmed.windowOrigin
            else -> state.windowOrigin
        }
        return trimmed.copy(
            windowOrigin = combinedOrigin,
            revision = state.revision,
            syncSource = state.syncSource,
        )
    }

    /**
     * Pure-JVM coordinator for loading a duplicate preview snapshot in either [DuplicateTextMode.WINDOWED]
     * or [DuplicateTextMode.FULL_TEXT] mode.
     *
     * - When [isSensitive] is true, returns [FieldDuplicateState.EMPTY] immediately without invoking readers.
     * - In [DuplicateTextMode.FULL_TEXT], attempts [readExtractedFullText] (capped safely at [FULL_TEXT_MAX_CHARS]),
     *   falling back seamlessly to [DuplicateTextMode.WINDOWED] if unavailable or if an exception occurs.
     * - In [DuplicateTextMode.WINDOWED], respects [visibleCharsLimit] for the visible window while using
     *   [windowLimitChars] (expanded if [visibleCharsLimit] is larger) for the IPC read budget.
     */
    fun loadSnapshot(
        mode: DuplicateTextMode,
        windowLimitChars: Int,
        rawSelStart: Int,
        rawSelEnd: Int,
        composingStart: Int = -1,
        composingEnd: Int = -1,
        isSensitive: Boolean = false,
        visibleCharsLimit: Int = windowLimitChars,
        previousWindowOrigin: Int = -1,
        preserveWindowOrigin: Boolean = false,
        readExtractedFullText: () -> String?,
        readSurrounding: (beforeChars: Int, afterChars: Int) -> Triple<CharSequence?, CharSequence?, CharSequence?>,
    ): FieldDuplicateState {
        if (isSensitive) return FieldDuplicateState.EMPTY

        val clampedWindowLimit = clampWindowLimitChars(windowLimitChars)
        val clampedVisibleLimit = clampVisibleCharsLimit(visibleCharsLimit)

        if (mode == DuplicateTextMode.FULL_TEXT) {
            val extracted = try {
                readExtractedFullText()
            } catch (_: Throwable) {
                null
            }
            if (extracted != null) {
                return buildFromFullText(
                    fullText = extracted,
                    rawSelStart = rawSelStart,
                    rawSelEnd = rawSelEnd,
                    composingStart = composingStart,
                    composingEnd = composingEnd,
                    maxCodeUnits = FULL_TEXT_MAX_CHARS,
                    isSensitive = false,
                    previousWindowOrigin = previousWindowOrigin,
                    preserveWindowOrigin = preserveWindowOrigin,
                )
            }
            // Seamless fallback to WINDOWED when full text snapshot is unavailable.
        }

        val loadBudget = clampWindowLimitChars(maxOf(clampedWindowLimit, clampedVisibleLimit))
        val (baseBeforeBudget, baseAfterBudget) = computeWindowBudget(loadBudget)
        // When preserving an anchored windowOrigin, ensure both sides cover at least
        // clampedVisibleLimit so tapping near the top or bottom edge of the window never
        // truncates the opposite edge and shifts windowOrigin.
        val beforeBudget = if (preserveWindowOrigin && previousWindowOrigin >= 0) {
            maxOf(baseBeforeBudget, clampedVisibleLimit)
        } else {
            baseBeforeBudget
        }
        val afterBudget = if (preserveWindowOrigin && previousWindowOrigin >= 0) {
            maxOf(baseAfterBudget, clampedVisibleLimit)
        } else {
            baseAfterBudget
        }
        val surrounding = try {
            readSurrounding(beforeBudget, afterBudget)
        } catch (_: Throwable) {
            Triple(null, null, null)
        }
        val (before, selected, after) = surrounding
        if (before != null || selected != null || after != null) {
            val rawState = buildFromSurrounding(
                before = before,
                selected = selected,
                after = after,
                rawSelStart = rawSelStart,
                rawSelEnd = rawSelEnd,
                composingStart = composingStart,
                composingEnd = composingEnd,
                isSensitive = false,
            )
            return trimStateToVisibleLimit(
                state = rawState,
                visibleCharsLimit = clampedVisibleLimit,
                previousWindowOrigin = previousWindowOrigin,
                preserveWindowOrigin = preserveWindowOrigin,
            )
        }

        val fallbackExtracted = try {
            readExtractedFullText().orEmpty()
        } catch (_: Throwable) {
            ""
        }
        return buildFromFullText(
            fullText = fallbackExtracted,
            rawSelStart = rawSelStart,
            rawSelEnd = rawSelEnd,
            composingStart = composingStart,
            composingEnd = composingEnd,
            maxCodeUnits = clampedVisibleLimit,
            isSensitive = false,
            previousWindowOrigin = previousWindowOrigin,
            preserveWindowOrigin = preserveWindowOrigin,
        )
    }

    /**
     * Convenience helper for in-memory text fields (e.g. `:app` sandbox simulation).
     * Passing [previousWindowOrigin] keeps the sliding window anchored horizontally while the
     * caret moves inside the visible slice so words stay stationary during scrubbing.
     */
    fun buildForModeFromText(
        fullText: String,
        mode: DuplicateTextMode,
        windowLimitChars: Int,
        rawSelStart: Int,
        rawSelEnd: Int,
        composingStart: Int = -1,
        composingEnd: Int = -1,
        isSensitive: Boolean = false,
        visibleCharsLimit: Int = windowLimitChars,
        previousWindowOrigin: Int = -1,
    ): FieldDuplicateState {
        if (isSensitive) return FieldDuplicateState.EMPTY
        val effectiveLimit = when (mode) {
            DuplicateTextMode.WINDOWED -> clampVisibleCharsLimit(visibleCharsLimit)
            DuplicateTextMode.FULL_TEXT -> FULL_TEXT_MAX_CHARS
        }
        return buildFromFullText(
            fullText = fullText,
            rawSelStart = rawSelStart,
            rawSelEnd = rawSelEnd,
            composingStart = composingStart,
            composingEnd = composingEnd,
            maxCodeUnits = effectiveLimit,
            isSensitive = false,
            previousWindowOrigin = previousWindowOrigin,
        )
    }

    /**
     * Normalizes `\r\n`, `\r`, `\n`, and Unicode line/paragraph separators (`\u0085`, `\u000B`,
     * `\u000C`, `\u2028`, `\u2029`) into a single [lineBreakChar] while remapping
     * selection and composing indices with zero drift.
     */
    fun normalizeLineBreaks(
        rawText: String,
        selectionStart: Int = -1,
        selectionEnd: Int = -1,
        composingStart: Int = -1,
        composingEnd: Int = -1,
        lineBreakChar: Char = '↵',
    ): NormalizedTextSnapshot {
        if (rawText.isEmpty()) {
            return NormalizedTextSnapshot(
                text = "",
                selectionStart = if (selectionStart >= 0) 0 else selectionStart,
                selectionEnd = if (selectionEnd >= 0) 0 else selectionEnd,
                composingStart = composingStart,
                composingEnd = composingEnd,
            )
        }

        var needsNormalization = false
        for (i in rawText.indices) {
            val ch = rawText[i]
            if (isLineBreakChar(ch) && ch != lineBreakChar) {
                needsNormalization = true
                break
            }
        }
        if (!needsNormalization) {
            return NormalizedTextSnapshot(
                text = rawText,
                selectionStart = selectionStart,
                selectionEnd = selectionEnd,
                composingStart = composingStart,
                composingEnd = composingEnd,
            )
        }

        val sb = StringBuilder(rawText.length)
        // indexMap[rawIdx] = corresponding index in normalized string (size = rawText.length + 1)
        val indexMap = IntArray(rawText.length + 1)
        var i = 0
        while (i < rawText.length) {
            val ch = rawText[i]
            val outPos = sb.length
            indexMap[i] = outPos
            if (ch == '\r' && i + 1 < rawText.length && rawText[i + 1] == '\n') {
                sb.append(lineBreakChar)
                // An offset between \r and \n maps cleanly right after the normalized break.
                indexMap[i + 1] = sb.length
                i += 2
            } else if (isLineBreakChar(ch)) {
                sb.append(lineBreakChar)
                i += 1
            } else {
                sb.append(ch)
                i += 1
            }
        }
        indexMap[rawText.length] = sb.length

        fun remap(idx: Int): Int = when {
            idx < 0 -> idx
            idx >= rawText.length -> sb.length
            else -> indexMap[idx]
        }

        return NormalizedTextSnapshot(
            text = sb.toString(),
            selectionStart = remap(selectionStart),
            selectionEnd = remap(selectionEnd),
            composingStart = remap(composingStart),
            composingEnd = remap(composingEnd),
        )
    }

    /**
     * Converts normalized single-char line-break markers (`↵`) into real `\n` for multi-line
     * TextArea display (1-to-1 UTF-16 length -> zero index shift for caret/selection/composing).
     */
    fun toMultilineDisplayText(normalizedText: String): String {
        if (!normalizedText.contains('↵')) return normalizedText
        return normalizedText.replace('↵', '\n')
    }

    /**
     * Attempts to shift only the caret/selection inside an existing [FieldDuplicateState]
     * without re-slicing [FieldDuplicateState.text], preventing any horizontal re-wrap/shift
     * while scrubbing inside the visible window. Returns `null` if the new position falls
     * near/outside the current window boundary and requires a fresh snapshot.
     */
    fun updateCaretInLockedWindow(
        current: FieldDuplicateState,
        newSelStart: Int,
        newSelEnd: Int,
        edgeMarginChars: Int = 24,
    ): FieldDuplicateState? {
        if (current.text.isEmpty() || current.windowOrigin < 0) return null
        val localStart = newSelStart - current.windowOrigin
        val localEnd = newSelEnd - current.windowOrigin
        if (localStart !in 0..current.text.length || localEnd !in 0..current.text.length) {
            return null
        }
        val safeMargin = edgeMarginChars.coerceAtMost(current.text.length / 4)
        val nearLeftEdge = current.windowOrigin > 0 && localEnd < safeMargin
        val nearRightEdge = localEnd > current.text.length - safeMargin && current.text.length >= MIN_VISIBLE_CHARS_LIMIT
        if (nearLeftEdge || nearRightEdge) return null

        return current.copy(
            selectionStart = alignToUtf16Boundary(current.text, localStart, preferForward = false),
            selectionEnd = alignToUtf16Boundary(current.text, localEnd, preferForward = localEnd >= localStart),
            syncSource = DuplicateSyncSource.LOCAL_SCRUB,
        )
    }

    /**
     * Ensures [offset] is clamped to `0..text.length` and never lands between a UTF-16
     * high surrogate and its paired low surrogate.
     */
    fun alignToUtf16Boundary(
        text: CharSequence,
        offset: Int,
        preferForward: Boolean = false,
    ): Int {
        val clamped = offset.coerceIn(0, text.length)
        if (clamped in 1 until text.length &&
            Character.isLowSurrogate(text[clamped]) &&
            Character.isHighSurrogate(text[clamped - 1])
        ) {
            return if (preferForward) {
                (clamped + 1).coerceAtMost(text.length)
            } else {
                clamped - 1
            }
        }
        return clamped
    }

    /**
     * UTF-16 code units to step left (0 when [textBeforeCursor] is empty, 2 for a surrogate pair, else 1).
     */
    fun backwardStepCodeUnits(textBeforeCursor: CharSequence?): Int {
        if (textBeforeCursor == null || textBeforeCursor.isEmpty()) return 0
        return Utf16TextUtils.backwardDeleteCodeUnits(textBeforeCursor)
    }

    /**
     * UTF-16 code units to step right (0 when [textAfterCursor] is empty, 2 for a surrogate pair, else 1).
     */
    fun forwardStepCodeUnits(textAfterCursor: CharSequence?): Int {
        if (textAfterCursor == null || textAfterCursor.isEmpty()) return 0
        return if (
            textAfterCursor.length >= 2 &&
            Character.isHighSurrogate(textAfterCursor[0]) &&
            Character.isLowSurrogate(textAfterCursor[1])
        ) {
            2
        } else {
            1
        }
    }

    /**
     * Extends or shrinks a selection in [text] by moving [activeEnd] by [steps] UTF-16 code points
     * while keeping [anchor] fixed. Supports crossing the anchor cleanly in either direction.
     */
    fun extendSelectionInText(
        text: CharSequence,
        anchor: Int,
        activeEnd: Int,
        steps: Int,
    ): SelectionRange {
        val len = text.length
        val safeAnchor = alignToUtf16Boundary(text, anchor, preferForward = false)
        var cursor = alignToUtf16Boundary(text, activeEnd, preferForward = activeEnd >= safeAnchor)
        if (steps == 0) return SelectionRange(start = safeAnchor, end = cursor)

        var remaining = abs(steps)
        if (steps > 0) {
            while (remaining > 0 && cursor < len) {
                val delta = forwardStepCodeUnits(text.subSequence(cursor, len))
                if (delta <= 0) break
                cursor = (cursor + delta).coerceAtMost(len)
                remaining -= 1
            }
        } else {
            while (remaining > 0 && cursor > 0) {
                val delta = backwardStepCodeUnits(text.subSequence(0, cursor))
                if (delta <= 0) break
                cursor = (cursor - delta).coerceAtLeast(0)
                remaining -= 1
            }
        }
        return SelectionRange(start = safeAnchor, end = cursor.coerceIn(0, len))
    }

    /**
     * Extends or shrinks a selection using surrounding `InputConnection` slices
     * (`getTextBeforeCursor` + `getSelectedText` + `getTextAfterCursor`).
     *
     * BUG-05 fix: handles stale/null `selectedText` during rapid rightward extension without
     * rolling `activeEnd` backwards toward the anchor.
     */
    fun extendSelectionWithSurrounding(
        anchor: Int,
        activeEnd: Int,
        beforeMinSelection: CharSequence?,
        selectedText: CharSequence?,
        afterMaxSelection: CharSequence?,
        steps: Int,
    ): SelectionRange? {
        if (beforeMinSelection == null && selectedText == null && afterMaxSelection == null) {
            return null
        }
        val safeAnchor = anchor.coerceAtLeast(0)
        val safeActive = activeEnd.coerceAtLeast(0)
        if (steps == 0) return SelectionRange(start = safeAnchor, end = safeActive)

        val minSel = minOf(safeAnchor, safeActive)
        val maxSel = maxOf(safeAnchor, safeActive)
        val expectedSelectedLen = maxSel - minSel

        val rawBefore = stripLeadingLowSurrogate(beforeMinSelection?.toString().orEmpty())
        val rawSelected = selectedText?.toString().orEmpty()
        val rawAfter = stripTrailingHighSurrogate(afterMaxSelection?.toString().orEmpty())

        // Fast & exact path when extending RIGHT from anchor (or collapsed caret):
        // never depends on rawSelected matching expectedSelectedLen (immune to stale Binder IPC).
        if (steps > 0 && safeActive >= safeAnchor) {
            val staleGap = (expectedSelectedLen - rawSelected.length).coerceAtLeast(0)
            if (staleGap <= rawAfter.length) {
                var posInAfter = alignToUtf16Boundary(rawAfter, staleGap, preferForward = true)
                var remaining = steps
                var advanced = 0
                while (remaining > 0 && posInAfter < rawAfter.length) {
                    val delta = forwardStepCodeUnits(rawAfter.subSequence(posInAfter, rawAfter.length))
                    if (delta <= 0) break
                    posInAfter = (posInAfter + delta).coerceAtMost(rawAfter.length)
                    advanced += delta
                    remaining -= 1
                }
                return SelectionRange(start = safeAnchor, end = safeActive + advanced)
            }
            return SelectionRange(start = safeAnchor, end = safeActive)
        }

        // Fast & exact path when extending LEFT from anchor (or collapsed caret):
        if (steps < 0 && safeActive <= safeAnchor) {
            var posInBefore = rawBefore.length
            var remaining = abs(steps)
            var retreated = 0
            while (remaining > 0 && posInBefore > 0) {
                val delta = backwardStepCodeUnits(rawBefore.subSequence(0, posInBefore))
                if (delta <= 0) break
                posInBefore = (posInBefore - delta).coerceAtLeast(0)
                retreated += delta
                remaining -= 1
            }
            return SelectionRange(start = safeAnchor, end = (safeActive - retreated).coerceAtLeast(0))
        }

        // Shrinking or crossing anchor when selected slice length matches tracked selection:
        if (rawSelected.length == expectedSelectedLen) {
            val combined = rawBefore + rawSelected + rawAfter
            val windowOrigin = (minSel - rawBefore.length).coerceAtLeast(0)
            val localAnchor = (safeAnchor - windowOrigin).coerceIn(0, combined.length)
            val localActive = (safeActive - windowOrigin).coerceIn(0, combined.length)
            val updatedLocal = extendSelectionInText(
                text = combined,
                anchor = localAnchor,
                activeEnd = localActive,
                steps = steps,
            )
            return SelectionRange(
                start = safeAnchor,
                end = (windowOrigin + updatedLocal.end).coerceAtLeast(0),
            )
        }

        // Stale selectedText fallback when shrinking: step safely without snapping back to anchor.
        val fallbackEnd = (safeActive + steps).coerceAtLeast(0)
        return SelectionRange(start = safeAnchor, end = fallbackEnd)
    }

    /**
     * Builds a cursor/selection-centered [FieldDuplicateState] from `getTextBeforeCursor` +
     * `getSelectedText` + `getTextAfterCursor`. Preserves selection direction when
     * [rawSelStart] and [rawSelEnd] indicate a backward selection (`rawSelStart > rawSelEnd`).
     */
    fun buildFromSurrounding(
        before: CharSequence?,
        selected: CharSequence?,
        after: CharSequence?,
        rawSelStart: Int = -1,
        rawSelEnd: Int = -1,
        composingStart: Int = -1,
        composingEnd: Int = -1,
        isSensitive: Boolean = false,
    ): FieldDuplicateState {
        if (isSensitive) return FieldDuplicateState.EMPTY

        val rawBeforeStr = stripLeadingLowSurrogate(before?.toString().orEmpty())
        val rawSelectedStr = stripTrailingHighSurrogate(stripLeadingLowSurrogate(selected?.toString().orEmpty()))
        val rawAfterStr = stripTrailingHighSurrogate(after?.toString().orEmpty())

        val safeBefore = normalizeLineBreaks(rawBeforeStr).text
        val safeSelected = normalizeLineBreaks(rawSelectedStr).text
        val safeAfter = normalizeLineBreaks(rawAfterStr).text

        val combined = safeBefore + safeSelected + safeAfter
        val selLow = safeBefore.length
        val selHigh = safeBefore.length + safeSelected.length
        val isReversed = rawSelStart >= 0 && rawSelEnd >= 0 && rawSelStart > rawSelEnd
        val previewSelStart = if (isReversed) selHigh else selLow
        val previewSelEnd = if (isReversed) selLow else selHigh

        val rawMinSel = if (rawSelStart >= 0 && rawSelEnd >= 0) {
            minOf(rawSelStart, rawSelEnd)
        } else {
            rawSelStart
        }

        val computedOrigin = if (rawMinSel >= 0) (rawMinSel - safeBefore.length).coerceAtLeast(0) else -1

        val hasComposing = composingStart >= 0 && composingEnd > composingStart
        val (mappedCompStart, mappedCompEnd) = if (hasComposing && rawMinSel >= 0) {
            val windowOrigin = rawMinSel - safeBefore.length
            val start = alignToUtf16Boundary(combined, composingStart - windowOrigin, preferForward = false)
            val end = alignToUtf16Boundary(combined, composingEnd - windowOrigin, preferForward = true)
            if (end > start) start to end else -1 to -1
        } else {
            -1 to -1
        }

        return FieldDuplicateState(
            text = combined,
            selectionStart = previewSelStart,
            selectionEnd = previewSelEnd,
            hasComposing = hasComposing,
            composingStart = mappedCompStart,
            composingEnd = mappedCompEnd,
            windowOrigin = computedOrigin,
        )
    }

    /**
     * Fallback builder when only full/extracted text and raw selection indices are available.
     * Windows around [rawSelEnd] (active edge) while preserving valid UTF-16 surrogate boundaries.
     * When [previousWindowOrigin] is provided and the caret stays comfortably inside the previous
     * window, keeps `windowStart` anchored so wrapped lines never shift horizontally while scrubbing.
     */
    fun buildFromFullText(
        fullText: String,
        rawSelStart: Int,
        rawSelEnd: Int,
        composingStart: Int = -1,
        composingEnd: Int = -1,
        maxCodeUnits: Int = DEFAULT_MAX_CODE_UNITS,
        isSensitive: Boolean = false,
        previousWindowOrigin: Int = -1,
        preserveWindowOrigin: Boolean = false,
    ): FieldDuplicateState {
        if (isSensitive) return FieldDuplicateState.EMPTY

        val normalized = normalizeLineBreaks(
            rawText = fullText,
            selectionStart = rawSelStart,
            selectionEnd = rawSelEnd,
            composingStart = composingStart,
            composingEnd = composingEnd,
        )
        val sanitized = normalized.text
        val hasExplicitSelection = normalized.selectionStart >= 0 || normalized.selectionEnd >= 0
        val clampedStart = if (normalized.selectionStart >= 0) {
            alignToUtf16Boundary(sanitized, normalized.selectionStart, preferForward = false)
        } else if (previousWindowOrigin >= 0) {
            // Do not snap caret/window to the end of the field when selection is unknown and a
            // previous scroll window origin is active.
            alignToUtf16Boundary(sanitized, previousWindowOrigin, preferForward = false)
        } else {
            sanitized.length
        }
        val clampedEnd = if (normalized.selectionEnd >= 0) {
            alignToUtf16Boundary(
                sanitized,
                normalized.selectionEnd,
                preferForward = normalized.selectionEnd >= clampedStart,
            )
        } else {
            clampedStart
        }

        var windowStart = 0
        var windowEnd = sanitized.length
        if (sanitized.length > maxCodeUnits && maxCodeUnits > 0) {
            val maxValidStart = (sanitized.length - maxCodeUnits).coerceAtLeast(0)
            val edgeMargin = (maxCodeUnits / 10).coerceIn(8, 32)
            val canKeepPreviousWindow = previousWindowOrigin >= 0 && run {
                val prevStart = previousWindowOrigin.coerceIn(0, maxValidStart)
                val prevEnd = (prevStart + maxCodeUnits).coerceAtMost(sanitized.length)
                if (!hasExplicitSelection) {
                    true
                } else if (preserveWindowOrigin) {
                    clampedEnd in prevStart..prevEnd
                } else {
                    val leftLimit = if (prevStart == 0) 0 else prevStart + edgeMargin
                    val rightLimit = if (prevEnd == sanitized.length) sanitized.length else prevEnd - edgeMargin
                    clampedEnd in leftLimit..rightLimit
                }
            }

            windowStart = if (canKeepPreviousWindow) {
                previousWindowOrigin.coerceIn(0, maxValidStart)
            } else {
                val preferredBefore = (maxCodeUnits * 2) / 3
                (clampedEnd - preferredBefore).coerceIn(0, maxValidStart)
            }
            windowEnd = (windowStart + maxCodeUnits).coerceAtMost(sanitized.length)
            if (windowStart < windowEnd && Character.isLowSurrogate(sanitized[windowStart])) {
                windowStart += 1
            }
            if (windowEnd > windowStart && Character.isHighSurrogate(sanitized[windowEnd - 1])) {
                windowEnd -= 1
            }
        }

        val slice = if (windowStart < windowEnd) sanitized.substring(windowStart, windowEnd) else ""
        val previewSelStart = alignToUtf16Boundary(slice, clampedStart - windowStart, preferForward = false)
        val previewSelEnd = alignToUtf16Boundary(
            slice,
            clampedEnd - windowStart,
            preferForward = clampedEnd >= clampedStart,
        )

        val hasComposing = normalized.composingStart >= 0 && normalized.composingEnd > normalized.composingStart
        val (mappedCompStart, mappedCompEnd) = if (hasComposing) {
            val s = alignToUtf16Boundary(slice, normalized.composingStart - windowStart, preferForward = false)
            val e = alignToUtf16Boundary(slice, normalized.composingEnd - windowStart, preferForward = true)
            if (e > s) s to e else -1 to -1
        } else {
            -1 to -1
        }

        return FieldDuplicateState(
            text = slice,
            selectionStart = previewSelStart,
            selectionEnd = previewSelEnd,
            hasComposing = hasComposing,
            composingStart = mappedCompStart,
            composingEnd = mappedCompEnd,
            windowOrigin = windowStart,
        )
    }

    private fun stripLeadingLowSurrogate(text: String): String =
        if (text.isNotEmpty() && Character.isLowSurrogate(text[0])) text.substring(1) else text

    private fun stripTrailingHighSurrogate(text: String): String =
        if (text.isNotEmpty() && Character.isHighSurrogate(text[text.length - 1])) {
            text.substring(0, text.length - 1)
        } else {
            text
        }

    private fun isLineBreakChar(ch: Char): Boolean = when (ch) {
        '\n', '\r', '\u000B', '\u000C', '\u0085', '\u2028', '\u2029' -> true
        else -> false
    }
}
