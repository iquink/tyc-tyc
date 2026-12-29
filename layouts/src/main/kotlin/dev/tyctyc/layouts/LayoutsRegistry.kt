package dev.tyctyc.layouts

/**
 * Registry containing strictly the 3 MVP-0 layouts:
 * - Russian JCUKEN (ЙЦУКЕН)
 * - Nordic (QWERTY + å/ä/ö)
 * - US QWERTY
 *
 * No emojis, no dictionaries, no autocorrect, no ML/AI runtimes.
 */
object LayoutsRegistry {

    private fun charKey(
        prefix: String,
        normal: String,
        shifted: String,
        side: SplitSide,
        weight: Float = 1f,
    ): KeySpec = KeySpec(
        id = "${prefix}_$normal",
        action = KeyAction.Character(normal = normal, shifted = shifted),
        splitSide = side,
        weight = weight,
    )

    private fun letterRow(
        prefix: String,
        leftChars: String,
        rightChars: String,
    ): KeyRow {
        val left = leftChars.map { ch ->
            charKey(prefix, ch.toString(), ch.uppercase(), SplitSide.LEFT)
        }
        val right = rightChars.map { ch ->
            charKey(prefix, ch.toString(), ch.uppercase(), SplitSide.RIGHT)
        }
        return KeyRow(left + right)
    }

    private fun bottomRow(prefix: String): KeyRow = KeyRow(
        listOf(
            KeySpec("${prefix}_sym", KeyAction.ToggleSymbols, SplitSide.LEFT, weight = 1.4f),
            KeySpec("${prefix}_lang", KeyAction.SwitchLayout, SplitSide.LEFT, weight = 1.2f),
            charKey(prefix, ",", ",", SplitSide.LEFT, weight = 1f),
            KeySpec("${prefix}_space", KeyAction.Space, SplitSide.LEFT, weight = 4.2f),
            charKey(prefix, ".", ".", SplitSide.RIGHT, weight = 1f),
            KeySpec("${prefix}_enter", KeyAction.Enter, SplitSide.RIGHT, weight = 1.6f),
        )
    )

    private fun splitBottomRow(prefix: String): SplitKeyRow = SplitKeyRow(
        left = listOf(
            KeySpec("${prefix}_split_sym", KeyAction.ToggleSymbols, SplitSide.LEFT, weight = 1.3f),
            KeySpec("${prefix}_split_lang", KeyAction.SwitchLayout, SplitSide.LEFT, weight = 1.1f),
            charKey(prefix, ",", ",", SplitSide.LEFT, weight = 0.9f),
            KeySpec("${prefix}_split_space_l", KeyAction.Space, SplitSide.LEFT, weight = 2.0f),
        ),
        right = listOf(
            KeySpec("${prefix}_split_space_r", KeyAction.Space, SplitSide.RIGHT, weight = 2.0f),
            charKey(prefix, ".", ".", SplitSide.RIGHT, weight = 0.9f),
            KeySpec("${prefix}_split_enter", KeyAction.Enter, SplitSide.RIGHT, weight = 1.5f),
        ),
    )

    private fun commonSymbolsRows(prefix: String): List<KeyRow> = listOf(
        KeyRow(
            listOf(
                charKey("${prefix}_s", "1", "!", SplitSide.LEFT),
                charKey("${prefix}_s", "2", "@", SplitSide.LEFT),
                charKey("${prefix}_s", "3", "#", SplitSide.LEFT),
                charKey("${prefix}_s", "4", "$", SplitSide.LEFT),
                charKey("${prefix}_s", "5", "%", SplitSide.LEFT),
                charKey("${prefix}_s", "6", "^", SplitSide.RIGHT),
                charKey("${prefix}_s", "7", "&", SplitSide.RIGHT),
                charKey("${prefix}_s", "8", "*", SplitSide.RIGHT),
                charKey("${prefix}_s", "9", "(", SplitSide.RIGHT),
                charKey("${prefix}_s", "0", ")", SplitSide.RIGHT),
            )
        ),
        KeyRow(
            listOf(
                charKey("${prefix}_s", "-", "_", SplitSide.LEFT),
                charKey("${prefix}_s", "/", "\\", SplitSide.LEFT),
                charKey("${prefix}_s", ":", "|", SplitSide.LEFT),
                charKey("${prefix}_s", ";", "~", SplitSide.LEFT),
                charKey("${prefix}_s", "(", "[", SplitSide.LEFT),
                charKey("${prefix}_s", ")", "]", SplitSide.RIGHT),
                charKey("${prefix}_s", "=", "+", SplitSide.RIGHT),
                charKey("${prefix}_s", "&", "{", SplitSide.RIGHT),
                charKey("${prefix}_s", "@", "}", SplitSide.RIGHT),
                charKey("${prefix}_s", "\"", "`", SplitSide.RIGHT),
            )
        ),
        KeyRow(
            listOf(
                KeySpec("${prefix}_s_shift", KeyAction.Shift, SplitSide.LEFT, weight = 1.4f),
                charKey("${prefix}_s", ".", "<", SplitSide.LEFT),
                charKey("${prefix}_s", ",", ">", SplitSide.LEFT),
                charKey("${prefix}_s", "?", "¿", SplitSide.LEFT),
                charKey("${prefix}_s", "!", "¡", SplitSide.RIGHT),
                charKey("${prefix}_s", "'", "\"", SplitSide.RIGHT),
                charKey("${prefix}_s", "+", "*", SplitSide.RIGHT),
                charKey("${prefix}_s", "_", "-", SplitSide.RIGHT),
                KeySpec("${prefix}_s_bs", KeyAction.Backspace, SplitSide.RIGHT, weight = 1.4f),
            )
        ),
        bottomRow("${prefix}_s"),
    )

    val ruJcuken: KeyboardLayout = KeyboardLayout(
        id = LayoutId.RU_JCUKEN,
        rows = listOf(
            letterRow("ru", "йцукен", "гшщзхъ"),
            letterRow("ru", "фывапр", "олджэ"),
            KeyRow(
                listOf(KeySpec("ru_shift", KeyAction.Shift, SplitSide.LEFT, weight = 1.4f)) +
                    "ячсми".map { charKey("ru", it.toString(), it.uppercase(), SplitSide.LEFT) } +
                    "тьбю".map { charKey("ru", it.toString(), it.uppercase(), SplitSide.RIGHT) } +
                    listOf(KeySpec("ru_bs", KeyAction.Backspace, SplitSide.RIGHT, weight = 1.4f))
            ),
            bottomRow("ru"),
        ),
        symbolsRows = commonSymbolsRows("ru"),
        splitBottomRow = splitBottomRow("ru"),
    )

    val nordic: KeyboardLayout = KeyboardLayout(
        id = LayoutId.NORDIC,
        rows = listOf(
            letterRow("no", "qwert", "yuiopå"),
            letterRow("no", "asdfg", "hjklöä"),
            KeyRow(
                listOf(KeySpec("no_shift", KeyAction.Shift, SplitSide.LEFT, weight = 1.4f)) +
                    "zxcv".map { charKey("no", it.toString(), it.uppercase(), SplitSide.LEFT) } +
                    "bnm".map { charKey("no", it.toString(), it.uppercase(), SplitSide.RIGHT) } +
                    listOf(KeySpec("no_bs", KeyAction.Backspace, SplitSide.RIGHT, weight = 1.4f))
            ),
            bottomRow("no"),
        ),
        symbolsRows = commonSymbolsRows("no"),
        splitBottomRow = splitBottomRow("no"),
    )

    val usQwerty: KeyboardLayout = KeyboardLayout(
        id = LayoutId.US_QWERTY,
        rows = listOf(
            letterRow("us", "qwert", "yuiop"),
            letterRow("us", "asdfg", "hjkl"),
            KeyRow(
                listOf(KeySpec("us_shift", KeyAction.Shift, SplitSide.LEFT, weight = 1.4f)) +
                    "zxcv".map { charKey("us", it.toString(), it.uppercase(), SplitSide.LEFT) } +
                    "bnm".map { charKey("us", it.toString(), it.uppercase(), SplitSide.RIGHT) } +
                    listOf(KeySpec("us_bs", KeyAction.Backspace, SplitSide.RIGHT, weight = 1.4f))
            ),
            bottomRow("us"),
        ),
        symbolsRows = commonSymbolsRows("us"),
        splitBottomRow = splitBottomRow("us"),
    )

    private val byId: Map<LayoutId, KeyboardLayout> = mapOf(
        LayoutId.RU_JCUKEN to ruJcuken,
        LayoutId.NORDIC to nordic,
        LayoutId.US_QWERTY to usQwerty,
    )

    fun get(id: LayoutId): KeyboardLayout =
        byId[id] ?: error("Unsupported layout id: $id")

    fun all(): List<KeyboardLayout> = listOf(ruJcuken, nordic, usQwerty)
}
