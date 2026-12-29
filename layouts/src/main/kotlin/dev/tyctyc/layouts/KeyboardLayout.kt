package dev.tyctyc.layouts

enum class SplitSide {
    LEFT,
    RIGHT,
}

enum class LayoutDirection {
    LTR,
    RTL,
}

/**
 * Physical key override attached to a schema v1 layout.
 * Kept strictly separate from the soft touch grid (`rows` / `symbolsRows`) so hardware
 * scan-code mappings never conflict with on-screen key layout.
 */
data class LayoutHardwareOverride(
    val keyCode: String,
    val scanCode: Int? = null,
    val normal: String,
    val shifted: String,
    val capsLockAffected: Boolean = true,
) {
    init {
        require(keyCode.isNotBlank()) { "keyCode must not be blank" }
        require(scanCode == null || scanCode > 0) { "scanCode must be > 0 when specified" }
        require(normal.isNotEmpty()) { "normal output must not be empty" }
        require(shifted.isNotEmpty()) { "shifted output must not be empty" }
    }
}

sealed interface KeyAction {
    data class Character(
        val normal: String,
        val shifted: String,
    ) : KeyAction {
        init {
            require(normal.isNotEmpty()) { "normal output must not be empty" }
            require(shifted.isNotEmpty()) { "shifted output must not be empty" }
        }

        fun output(shiftedState: Boolean): String = if (shiftedState) shifted else normal
    }

    data object Shift : KeyAction
    data object Backspace : KeyAction
    data object Enter : KeyAction
    data object Space : KeyAction
    data object SwitchLayout : KeyAction
    data object ToggleSymbols : KeyAction
}

data class KeySpec(
    val id: String,
    val action: KeyAction,
    val splitSide: SplitSide,
    val weight: Float = 1f,
) {
    init {
        require(id.isNotBlank()) { "KeySpec id must not be blank" }
        require(weight > 0f && weight.isFinite()) { "KeySpec weight must be finite and > 0" }
    }

    fun displayLabel(shifted: Boolean, symbolsActive: Boolean, layoutId: LayoutId): String =
        when (action) {
            is KeyAction.Character -> action.output(shifted)
            KeyAction.Shift -> if (shifted) "⇧" else "shift"
            KeyAction.Backspace -> "⌫"
            KeyAction.Enter -> "↵"
            KeyAction.Space -> layoutId.shortLabel
            KeyAction.SwitchLayout -> layoutId.shortLabel
            KeyAction.ToggleSymbols -> if (symbolsActive) "ABC" else "?123"
        }
}

data class KeyRow(
    val keys: List<KeySpec>,
) {
    init {
        require(keys.isNotEmpty()) { "KeyRow must contain at least one key" }
    }
}

data class SplitKeyRow(
    val left: List<KeySpec>,
    val right: List<KeySpec>,
) {
    init {
        require(left.isNotEmpty()) { "SplitKeyRow left half must not be empty" }
        require(right.isNotEmpty()) { "SplitKeyRow right half must not be empty" }
    }
}

data class KeyboardLayout(
    val id: LayoutId,
    val rows: List<KeyRow>,
    val symbolsRows: List<KeyRow>,
    val splitBottomRow: SplitKeyRow,
    val schemaVersion: Int = LAYOUT_SCHEMA_VERSION_V1,
    val locale: String = "en-US",
    val script: String = "Latn",
    val direction: LayoutDirection = LayoutDirection.LTR,
    val extendsId: LayoutId? = null,
    val hardwareOverride: Map<String, LayoutHardwareOverride> = emptyMap(),
) {
    init {
        require(schemaVersion == LAYOUT_SCHEMA_VERSION_V1) {
            "Unsupported layout schemaVersion: $schemaVersion"
        }
        require(locale.isNotBlank()) { "locale must not be blank" }
        require(script.isNotBlank()) { "script must not be blank" }
        require(rows.size == 4) { "MVP-0 layout must have 4 standard rows" }
        require(symbolsRows.size == 4) { "MVP-0 layout must have 4 symbol rows" }
    }

    fun activeRows(symbols: Boolean): List<KeyRow> = if (symbols) symbolsRows else rows

    /**
     * Partitions rows into left and right halves for split landscape mode.
     * The bottom row uses [splitBottomRow] so both thumbs get a dedicated Space bar.
     */
    fun splitRows(symbols: Boolean): List<SplitKeyRow> {
        val source = activeRows(symbols)
        return source.mapIndexed { index, row ->
            if (index == source.lastIndex) {
                splitBottomRow
            } else {
                SplitKeyRow(
                    left = row.keys.filter { it.splitSide == SplitSide.LEFT },
                    right = row.keys.filter { it.splitSide == SplitSide.RIGHT },
                )
            }
        }
    }

    companion object {
        const val LAYOUT_SCHEMA_VERSION_V1: Int = 1
    }
}
