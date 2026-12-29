package dev.tyctyc.ime

/**
 * Pure-JVM logic for basic selection actions (Copy, Cut, Delete) in the landscape duplicate bar.
 *
 * Security invariants:
 * - When [isSensitive] is true (password field or FLAG_SECURE), every operation is strictly denied
 *   without reading fallback InputConnection text, touching ClipboardManager, or mutating text.
 * - Cut NEVER deletes if Copy fails or if selected text is unavailable.
 * - Never logs selected or clipboard text.
 */
object SelectionActionHelper {

    fun resolveSelectedText(
        state: FieldDuplicateState,
        fallbackSelectedText: CharSequence?,
        isSensitive: Boolean,
    ): String? {
        if (isSensitive) return null
        if (state.hasSelectionRange && state.selectedText.isNotEmpty()) {
            return state.selectedText
        }
        val fallback = fallbackSelectedText?.toString()
        return if (!fallback.isNullOrEmpty()) fallback else null
    }

    fun performCopy(
        state: FieldDuplicateState,
        isSensitive: Boolean,
        readFallbackSelected: () -> CharSequence? = { null },
        writeToClipboard: (String) -> Boolean,
    ): Boolean {
        if (isSensitive) return false
        val primary = if (state.hasSelectionRange && state.selectedText.isNotEmpty()) {
            state.selectedText
        } else {
            null
        }
        val textToCopy = primary ?: resolveSelectedText(
            state = state,
            fallbackSelectedText = readFallbackSelected(),
            isSensitive = false,
        ) ?: return false

        return try {
            writeToClipboard(textToCopy)
        } catch (_: Throwable) {
            false
        }
    }

    fun performCut(
        state: FieldDuplicateState,
        isSensitive: Boolean,
        readFallbackSelected: () -> CharSequence? = { null },
        writeToClipboard: (String) -> Boolean,
        deleteSelection: () -> Unit,
    ): Boolean {
        if (isSensitive) return false
        val copied = performCopy(
            state = state,
            isSensitive = false,
            readFallbackSelected = readFallbackSelected,
            writeToClipboard = writeToClipboard,
        )
        if (!copied) return false
        deleteSelection()
        return true
    }

    fun performDelete(
        state: FieldDuplicateState,
        hasTrackedSelectionRange: Boolean,
        isSensitive: Boolean,
        deleteSelection: () -> Unit,
    ): Boolean {
        if (isSensitive) return false
        if (!state.hasSelectionRange && !hasTrackedSelectionRange) return false
        deleteSelection()
        return true
    }

    /**
     * UTF-16-safe deletion of a selected range in plain text (used in sandbox preview and tests).
     * Returns the updated text and collapsed caret offset.
     */
    fun deleteSelectedRangeInText(
        text: String,
        selectionStart: Int,
        selectionEnd: Int,
    ): Pair<String, Int> {
        val low = FieldDuplicateSync.alignToUtf16Boundary(
            text = text,
            offset = minOf(selectionStart, selectionEnd),
            preferForward = false,
        )
        val high = FieldDuplicateSync.alignToUtf16Boundary(
            text = text,
            offset = maxOf(selectionStart, selectionEnd),
            preferForward = true,
        )
        if (low >= high) return text to low
        return (text.substring(0, low) + text.substring(high)) to low
    }
}
