package dev.tyctyc.ime

/**
 * UTF-16 helpers for Android InputConnection operations.
 * Ensures surrogate pairs (supplementary Unicode code points) are never split in half.
 */
object Utf16TextUtils {

    /**
     * Computes how many UTF-16 code units Backspace should remove given the tail text before cursor.
     * Returns 2 if the trailing pair is a valid UTF-16 surrogate pair, otherwise 1 (safe fallback
     * even if the host editor returns null/empty for getTextBeforeCursor).
     */
    fun backwardDeleteCodeUnits(textBeforeCursor: CharSequence?): Int {
        if (textBeforeCursor == null || textBeforeCursor.length < 2) return 1
        val last = textBeforeCursor[textBeforeCursor.length - 1]
        val prev = textBeforeCursor[textBeforeCursor.length - 2]
        return if (Character.isLowSurrogate(last) && Character.isHighSurrogate(prev)) 2 else 1
    }

    /**
     * Trims [text] from the start so at most [maxCodeUnits] UTF-16 units remain,
     * never starting on an orphaned low surrogate.
     */
    fun safeTrimTail(text: String, maxCodeUnits: Int): String {
        if (maxCodeUnits <= 0) return ""
        if (text.length <= maxCodeUnits) return text
        var start = text.length - maxCodeUnits
        if (start < text.length && Character.isLowSurrogate(text[start])) {
            start += 1
        }
        return if (start >= text.length) "" else text.substring(start)
    }
}
