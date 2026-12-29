package dev.tyctyc.layouts

/**
 * Registry containing strictly the 3 MVP-0 layouts loaded from Schema v1 JSON resources
 * (`layouts/us_qwerty.json`, `layouts/nordic.json`, `layouts/ru_jcuken.json`) with compiled
 * fallback defaults so a damaged file never crashes the IME.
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
        val left = leftChars.map { ch -> charKey(prefix, ch.toString(), ch.uppercase(), SplitSide.LEFT) }
        val right = rightChars.map { ch -> charKey(prefix, ch.toString(), ch.uppercase(), SplitSide.RIGHT) }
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

    private val fallbackUsQwerty: KeyboardLayout = KeyboardLayout(
        id = LayoutId.US_QWERTY,
        locale = "en-US",
        script = "Latn",
        direction = LayoutDirection.LTR,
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
        hardwareOverride = mapOf(
            "GRAVE" to LayoutHardwareOverride("GRAVE", scanCode = 41, normal = "`", shifted = "~", capsLockAffected = false),
        ),
    )

    private val fallbackNordic: KeyboardLayout = KeyboardLayout(
        id = LayoutId.NORDIC,
        locale = "sv-SE",
        script = "Latn",
        direction = LayoutDirection.LTR,
        extendsId = LayoutId.US_QWERTY,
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
        hardwareOverride = mapOf(
            "GRAVE" to LayoutHardwareOverride("GRAVE", scanCode = 41, normal = "§", shifted = "½", capsLockAffected = false),
            "LEFT_BRACKET" to LayoutHardwareOverride("LEFT_BRACKET", scanCode = 26, normal = "å", shifted = "Å", capsLockAffected = true),
            "SEMICOLON" to LayoutHardwareOverride("SEMICOLON", scanCode = 39, normal = "ö", shifted = "Ö", capsLockAffected = true),
            "APOSTROPHE" to LayoutHardwareOverride("APOSTROPHE", scanCode = 40, normal = "ä", shifted = "Ä", capsLockAffected = true),
        ),
    )

    private val fallbackRuJcuken: KeyboardLayout = KeyboardLayout(
        id = LayoutId.RU_JCUKEN,
        locale = "ru-RU",
        script = "Cyrl",
        direction = LayoutDirection.LTR,
        extendsId = LayoutId.US_QWERTY,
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
        hardwareOverride = mapOf(
            "GRAVE" to LayoutHardwareOverride("GRAVE", scanCode = 41, normal = "ё", shifted = "Ё", capsLockAffected = true),
            "LEFT_BRACKET" to LayoutHardwareOverride("LEFT_BRACKET", scanCode = 26, normal = "х", shifted = "Х", capsLockAffected = true),
            "RIGHT_BRACKET" to LayoutHardwareOverride("RIGHT_BRACKET", scanCode = 27, normal = "ъ", shifted = "Ъ", capsLockAffected = true),
            "SEMICOLON" to LayoutHardwareOverride("SEMICOLON", scanCode = 39, normal = "ж", shifted = "Ж", capsLockAffected = true),
            "APOSTROPHE" to LayoutHardwareOverride("APOSTROPHE", scanCode = 40, normal = "э", shifted = "Э", capsLockAffected = true),
        ),
    )

    private val fallbacks: Map<LayoutId, KeyboardLayout> = mapOf(
        LayoutId.US_QWERTY to fallbackUsQwerty,
        LayoutId.NORDIC to fallbackNordic,
        LayoutId.RU_JCUKEN to fallbackRuJcuken,
    )

    private val loadResults: Map<LayoutId, LayoutLoadResult> by lazy {
        val rawById = mapOf(
            LayoutId.US_QWERTY to readResource("/layouts/us_qwerty.json").orEmpty(),
            LayoutId.NORDIC to readResource("/layouts/nordic.json").orEmpty(),
            LayoutId.RU_JCUKEN to readResource("/layouts/ru_jcuken.json").orEmpty(),
        )
        LayoutSchemaLoader.parseBundle(rawById = rawById, fallbacks = fallbacks)
    }

    val usQwerty: KeyboardLayout get() = get(LayoutId.US_QWERTY)
    val nordic: KeyboardLayout get() = get(LayoutId.NORDIC)
    val ruJcuken: KeyboardLayout get() = get(LayoutId.RU_JCUKEN)

    fun get(id: LayoutId): KeyboardLayout =
        loadResults[id]?.layout ?: fallbacks[id] ?: error("Unsupported layout id: $id")

    fun loadResult(id: LayoutId): LayoutLoadResult =
        loadResults[id] ?: error("Unsupported layout id: $id")

    fun all(): List<KeyboardLayout> = listOf(ruJcuken, nordic, usQwerty)

    fun defaultFallback(id: LayoutId): KeyboardLayout =
        fallbacks[id] ?: error("Unsupported layout id: $id")

    private fun readResource(path: String): String? =
        LayoutsRegistry::class.java.getResourceAsStream(path)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
}
