package dev.tyctyc.ime

/**
 * Snapshot of the landscape field duplicate preview bar: visible text window,
 * cursor/selection offsets inside [text], and active composing status.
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
) {
    val normalizedSelectionStart: Int
        get() = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)

    val normalizedSelectionEnd: Int
        get() = maxOf(selectionStart, selectionEnd).coerceIn(0, text.length)

    val caretIndex: Int
        get() = selectionEnd.coerceIn(0, text.length)

    val hasSelectionRange: Boolean
        get() = normalizedSelectionStart < normalizedSelectionEnd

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
    }
}

/**
 * Pure-JVM helpers for building UTF-16-safe preview windows and computing
 * code-point-aligned left/right cursor steps for the landscape duplicate bar.
 */
object FieldDuplicateSync {

    const val DEFAULT_BEFORE_CHARS: Int = 80
    const val DEFAULT_AFTER_CHARS: Int = 40
    const val DEFAULT_MAX_CODE_UNITS: Int = DEFAULT_BEFORE_CHARS + DEFAULT_AFTER_CHARS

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
     * Builds a cursor-centered [FieldDuplicateState] from `getTextBeforeCursor` + `getSelectedText`
     * + `getTextAfterCursor`. Guaranteed to align the caret exactly even in long fields.
     */
    fun buildFromSurrounding(
        before: CharSequence?,
        selected: CharSequence?,
        after: CharSequence?,
        rawSelStart: Int = -1,
        composingStart: Int = -1,
        composingEnd: Int = -1,
        isSensitive: Boolean = false,
    ): FieldDuplicateState {
        if (isSensitive) return FieldDuplicateState.EMPTY

        val safeBefore = sanitizeSingleLine(stripLeadingLowSurrogate(before?.toString().orEmpty()))
        val safeSelected = sanitizeSingleLine(selected?.toString().orEmpty())
        val safeAfter = sanitizeSingleLine(stripTrailingHighSurrogate(after?.toString().orEmpty()))

        val combined = safeBefore + safeSelected + safeAfter
        val previewSelStart = safeBefore.length
        val previewSelEnd = safeBefore.length + safeSelected.length

        val hasComposing = composingStart >= 0 && composingEnd > composingStart
        val (mappedCompStart, mappedCompEnd) = if (hasComposing && rawSelStart >= 0) {
            val windowOrigin = rawSelStart - safeBefore.length
            val start = (composingStart - windowOrigin).coerceIn(0, combined.length)
            val end = (composingEnd - windowOrigin).coerceIn(0, combined.length)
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
        )
    }

    /**
     * Fallback builder when only full/extracted text and raw selection indices are available.
     * Windows around [rawSelEnd] while preserving valid UTF-16 surrogate boundaries.
     */
    fun buildFromFullText(
        fullText: String,
        rawSelStart: Int,
        rawSelEnd: Int,
        composingStart: Int = -1,
        composingEnd: Int = -1,
        maxCodeUnits: Int = DEFAULT_MAX_CODE_UNITS,
        isSensitive: Boolean = false,
    ): FieldDuplicateState {
        if (isSensitive) return FieldDuplicateState.EMPTY

        val sanitized = sanitizeSingleLine(fullText)
        val clampedStart = if (rawSelStart >= 0) rawSelStart.coerceIn(0, sanitized.length) else sanitized.length
        val clampedEnd = if (rawSelEnd >= 0) rawSelEnd.coerceIn(0, sanitized.length) else clampedStart

        var windowStart = 0
        var windowEnd = sanitized.length
        if (sanitized.length > maxCodeUnits && maxCodeUnits > 0) {
            val preferredBefore = (maxCodeUnits * 2) / 3
            windowStart = (clampedEnd - preferredBefore).coerceIn(0, sanitized.length - maxCodeUnits)
            windowEnd = (windowStart + maxCodeUnits).coerceAtMost(sanitized.length)
            if (windowStart < windowEnd && Character.isLowSurrogate(sanitized[windowStart])) {
                windowStart += 1
            }
            if (windowEnd > windowStart && Character.isHighSurrogate(sanitized[windowEnd - 1])) {
                windowEnd -= 1
            }
        }

        val slice = if (windowStart < windowEnd) sanitized.substring(windowStart, windowEnd) else ""
        val previewSelStart = (clampedStart - windowStart).coerceIn(0, slice.length)
        val previewSelEnd = (clampedEnd - windowStart).coerceIn(0, slice.length)

        val hasComposing = composingStart >= 0 && composingEnd > composingStart
        val (mappedCompStart, mappedCompEnd) = if (hasComposing) {
            val s = (composingStart - windowStart).coerceIn(0, slice.length)
            val e = (composingEnd - windowStart).coerceIn(0, slice.length)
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

    /**
     * Replaces newlines with a single visible symbol (1-to-1 UTF-16 length) so single-line
     * duplicate preview indices match target InputConnection indices exactly.
     */
    private fun sanitizeSingleLine(text: String): String {
        if (!text.contains('\n') && !text.contains('\r')) return text
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                '\n', '\r' -> sb.append('↵')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }
}
