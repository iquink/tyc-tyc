package dev.tyctyc.ime

/**
 * Contextual actions available around the duplicate text viewport (icon-only, no text clutter).
 */
enum class DuplicateContextAction {
    SELECT_ALL,
    PASTE,
    COPY,
    CUT,
    CLEAR,
}

/**
 * Contextual visibility/availability flags for [DuplicateContextAction]s.
 * Strictly [NONE] whenever [SecurityPolicy.isSensitiveInput] is true.
 */
data class DuplicateActionAvailability(
    val canSelectAll: Boolean = false,
    val canPaste: Boolean = false,
    val canCopy: Boolean = false,
    val canCut: Boolean = false,
    val canClear: Boolean = false,
) {
    val leftCandidates: List<DuplicateContextAction>
        get() = buildList {
            if (canSelectAll) add(DuplicateContextAction.SELECT_ALL)
            if (canPaste) add(DuplicateContextAction.PASTE)
        }

    val rightCandidates: List<DuplicateContextAction>
        get() = buildList {
            if (canCopy) add(DuplicateContextAction.COPY)
            if (canCut) add(DuplicateContextAction.CUT)
            if (canClear) add(DuplicateContextAction.CLEAR)
        }

    val allAvailable: List<DuplicateContextAction>
        get() = leftCandidates + rightCandidates

    fun isAvailable(action: DuplicateContextAction): Boolean = when (action) {
        DuplicateContextAction.SELECT_ALL -> canSelectAll
        DuplicateContextAction.PASTE -> canPaste
        DuplicateContextAction.COPY -> canCopy
        DuplicateContextAction.CUT -> canCut
        DuplicateContextAction.CLEAR -> canClear
    }

    companion object {
        val NONE = DuplicateActionAvailability()
    }
}

/**
 * Width/height-aware placement plan for contextual action icons beside the duplicate text box.
 * Never squeezes the text viewport below its minimum readable width; excess actions spill into
 * [overflowActions].
 */
data class DuplicateActionSlotPlan(
    val leftActions: List<DuplicateContextAction> = emptyList(),
    val rightActions: List<DuplicateContextAction> = emptyList(),
    val overflowActions: List<DuplicateContextAction> = emptyList(),
) {
    val hasOverflow: Boolean get() = overflowActions.isNotEmpty()
}

/**
 * Pure-JVM logic for contextual duplicate-slot actions (Select All, Paste, Copy, Cut, Clear, Delete).
 *
 * Security invariants:
 * - When [isSensitive] is true (password field or FLAG_SECURE), every operation is strictly denied
 *   without reading fallback InputConnection text, touching ClipboardManager, or mutating text.
 * - Cut NEVER deletes if Copy fails or if selected text is unavailable.
 * - Clear requires explicit confirmation ([confirmed] == true) to prevent accidental wipes.
 * - Never logs selected, clipboard, or cleared text.
 */
object SelectionActionHelper {

    const val DEFAULT_MIN_TEXT_WIDTH_DP: Float = 96f
    const val DEFAULT_SIDE_RAIL_WIDTH_DP: Float = 30f

    fun computeActionAvailability(
        state: FieldDuplicateState,
        isSensitive: Boolean,
        hasClipboardText: Boolean,
    ): DuplicateActionAvailability {
        if (isSensitive) return DuplicateActionAvailability.NONE
        val hasText = state.text.isNotEmpty()
        val hasSelection = state.hasSelectionRange
        return DuplicateActionAvailability(
            canSelectAll = hasText,
            canPaste = hasClipboardText,
            canCopy = hasSelection,
            canCut = hasSelection,
            canClear = hasText,
        )
    }

    fun planActionSlots(
        availability: DuplicateActionAvailability,
        availableWidthDp: Float,
        maxPerRail: Int = 3,
        minTextWidthDp: Float = DEFAULT_MIN_TEXT_WIDTH_DP,
        railWidthDp: Float = DEFAULT_SIDE_RAIL_WIDTH_DP,
    ): DuplicateActionSlotPlan {
        val leftAll = availability.leftCandidates
        val rightAll = availability.rightCandidates
        if (leftAll.isEmpty() && rightAll.isEmpty()) {
            return DuplicateActionSlotPlan()
        }

        val safeMaxPerRail = maxPerRail.coerceAtLeast(1)
        val needsLeft = leftAll.isNotEmpty()
        val needsRight = rightAll.isNotEmpty()
        val width = if (availableWidthDp.isFinite()) availableWidthDp.coerceAtLeast(0f) else 0f

        val canFitTwoRails = width >= minTextWidthDp + 2f * railWidthDp
        val canFitOneRail = width >= minTextWidthDp + railWidthDp

        return when {
            needsLeft && needsRight && canFitTwoRails -> DuplicateActionSlotPlan(
                leftActions = leftAll.take(safeMaxPerRail),
                rightActions = rightAll.take(safeMaxPerRail),
                overflowActions = leftAll.drop(safeMaxPerRail) + rightAll.drop(safeMaxPerRail),
            )

            needsLeft && !needsRight && canFitOneRail -> DuplicateActionSlotPlan(
                leftActions = leftAll.take(safeMaxPerRail),
                overflowActions = leftAll.drop(safeMaxPerRail),
            )

            !needsLeft && needsRight && canFitOneRail -> DuplicateActionSlotPlan(
                rightActions = rightAll.take(safeMaxPerRail),
                overflowActions = rightAll.drop(safeMaxPerRail),
            )

            needsLeft && needsRight && canFitOneRail -> DuplicateActionSlotPlan(
                rightActions = rightAll.take(safeMaxPerRail),
                overflowActions = leftAll + rightAll.drop(safeMaxPerRail),
            )

            else -> DuplicateActionSlotPlan(
                overflowActions = leftAll + rightAll,
            )
        }
    }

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

    fun performSelectAll(
        state: FieldDuplicateState,
        isSensitive: Boolean,
        selectAll: () -> Unit,
    ): Boolean {
        if (isSensitive) return false
        if (state.text.isEmpty()) return false
        selectAll()
        return true
    }

    fun performPaste(
        isSensitive: Boolean,
        readClipboardText: () -> String?,
        commitText: (String) -> Unit,
    ): Boolean {
        if (isSensitive) return false
        val clip = try {
            readClipboardText()
        } catch (_: Throwable) {
            null
        }
        if (clip.isNullOrEmpty()) return false
        commitText(clip)
        return true
    }

    fun performClear(
        state: FieldDuplicateState,
        isSensitive: Boolean,
        confirmed: Boolean,
        clearAll: () -> Unit,
    ): Boolean {
        if (isSensitive || !confirmed) return false
        if (state.text.isEmpty()) return false
        clearAll()
        return true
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
