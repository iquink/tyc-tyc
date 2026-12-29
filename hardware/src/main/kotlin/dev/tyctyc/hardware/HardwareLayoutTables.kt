package dev.tyctyc.hardware

import dev.tyctyc.layouts.LayoutId

/**
 * Physical ANSI key-to-character tables for the 3 MVP-0 layouts:
 * US QWERTY, Russian JCUKEN (ЙЦУКЕН), and Nordic (å/ä/ö).
 */
object HardwareLayoutTables {

    private fun letter(normal: String, shifted: String = normal.uppercase()): HardwareKeyOutput =
        HardwareKeyOutput(normal = normal, shifted = shifted, capsLockAffected = true)

    private fun symbol(normal: String, shifted: String): HardwareKeyOutput =
        HardwareKeyOutput(normal = normal, shifted = shifted, capsLockAffected = false)

    private val commonDigits: Map<HardwareKeyCode, HardwareKeyOutput> = mapOf(
        HardwareKeyCode.DIGIT_1 to symbol("1", "!"),
        HardwareKeyCode.DIGIT_2 to symbol("2", "@"),
        HardwareKeyCode.DIGIT_3 to symbol("3", "#"),
        HardwareKeyCode.DIGIT_4 to symbol("4", "$"),
        HardwareKeyCode.DIGIT_5 to symbol("5", "%"),
        HardwareKeyCode.DIGIT_6 to symbol("6", "^"),
        HardwareKeyCode.DIGIT_7 to symbol("7", "&"),
        HardwareKeyCode.DIGIT_8 to symbol("8", "*"),
        HardwareKeyCode.DIGIT_9 to symbol("9", "("),
        HardwareKeyCode.DIGIT_0 to symbol("0", ")"),
    )

    private val usQwertyTable: Map<HardwareKeyCode, HardwareKeyOutput> = commonDigits + mapOf(
        HardwareKeyCode.GRAVE to symbol("`", "~"),
        HardwareKeyCode.MINUS to symbol("-", "_"),
        HardwareKeyCode.EQUALS to symbol("=", "+"),

        HardwareKeyCode.Q to letter("q"),
        HardwareKeyCode.W to letter("w"),
        HardwareKeyCode.E to letter("e"),
        HardwareKeyCode.R to letter("r"),
        HardwareKeyCode.T to letter("t"),
        HardwareKeyCode.Y to letter("y"),
        HardwareKeyCode.U to letter("u"),
        HardwareKeyCode.I to letter("i"),
        HardwareKeyCode.O to letter("o"),
        HardwareKeyCode.P to letter("p"),
        HardwareKeyCode.LEFT_BRACKET to symbol("[", "{"),
        HardwareKeyCode.RIGHT_BRACKET to symbol("]", "}"),
        HardwareKeyCode.BACKSLASH to symbol("\\", "|"),

        HardwareKeyCode.A to letter("a"),
        HardwareKeyCode.S to letter("s"),
        HardwareKeyCode.D to letter("d"),
        HardwareKeyCode.F to letter("f"),
        HardwareKeyCode.G to letter("g"),
        HardwareKeyCode.H to letter("h"),
        HardwareKeyCode.J to letter("j"),
        HardwareKeyCode.K to letter("k"),
        HardwareKeyCode.L to letter("l"),
        HardwareKeyCode.SEMICOLON to symbol(";", ":"),
        HardwareKeyCode.APOSTROPHE to symbol("'", "\""),

        HardwareKeyCode.Z to letter("z"),
        HardwareKeyCode.X to letter("x"),
        HardwareKeyCode.C to letter("c"),
        HardwareKeyCode.V to letter("v"),
        HardwareKeyCode.B to letter("b"),
        HardwareKeyCode.N to letter("n"),
        HardwareKeyCode.M to letter("m"),
        HardwareKeyCode.COMMA to symbol(",", "<"),
        HardwareKeyCode.PERIOD to symbol(".", ">"),
        HardwareKeyCode.SLASH to symbol("/", "?"),
    )

    private val ruJcukenTable: Map<HardwareKeyCode, HardwareKeyOutput> = mapOf(
        HardwareKeyCode.GRAVE to letter("ё", "Ё"),
        HardwareKeyCode.DIGIT_1 to symbol("1", "!"),
        HardwareKeyCode.DIGIT_2 to symbol("2", "\""),
        HardwareKeyCode.DIGIT_3 to symbol("3", "№"),
        HardwareKeyCode.DIGIT_4 to symbol("4", ";"),
        HardwareKeyCode.DIGIT_5 to symbol("5", "%"),
        HardwareKeyCode.DIGIT_6 to symbol("6", ":"),
        HardwareKeyCode.DIGIT_7 to symbol("7", "?"),
        HardwareKeyCode.DIGIT_8 to symbol("8", "*"),
        HardwareKeyCode.DIGIT_9 to symbol("9", "("),
        HardwareKeyCode.DIGIT_0 to symbol("0", ")"),
        HardwareKeyCode.MINUS to symbol("-", "_"),
        HardwareKeyCode.EQUALS to symbol("=", "+"),

        HardwareKeyCode.Q to letter("й"),
        HardwareKeyCode.W to letter("ц"),
        HardwareKeyCode.E to letter("у"),
        HardwareKeyCode.R to letter("к"),
        HardwareKeyCode.T to letter("е"),
        HardwareKeyCode.Y to letter("н"),
        HardwareKeyCode.U to letter("г"),
        HardwareKeyCode.I to letter("ш"),
        HardwareKeyCode.O to letter("щ"),
        HardwareKeyCode.P to letter("з"),
        HardwareKeyCode.LEFT_BRACKET to letter("х"),
        HardwareKeyCode.RIGHT_BRACKET to letter("ъ"),
        HardwareKeyCode.BACKSLASH to symbol("\\", "/"),

        HardwareKeyCode.A to letter("ф"),
        HardwareKeyCode.S to letter("ы"),
        HardwareKeyCode.D to letter("в"),
        HardwareKeyCode.F to letter("а"),
        HardwareKeyCode.G to letter("п"),
        HardwareKeyCode.H to letter("р"),
        HardwareKeyCode.J to letter("о"),
        HardwareKeyCode.K to letter("л"),
        HardwareKeyCode.L to letter("д"),
        HardwareKeyCode.SEMICOLON to letter("ж"),
        HardwareKeyCode.APOSTROPHE to letter("э"),

        HardwareKeyCode.Z to letter("я"),
        HardwareKeyCode.X to letter("ч"),
        HardwareKeyCode.C to letter("с"),
        HardwareKeyCode.V to letter("м"),
        HardwareKeyCode.B to letter("и"),
        HardwareKeyCode.N to letter("т"),
        HardwareKeyCode.M to letter("ь"),
        HardwareKeyCode.COMMA to letter("б"),
        HardwareKeyCode.PERIOD to letter("ю"),
        HardwareKeyCode.SLASH to symbol(".", ","),
    )

    private val nordicTable: Map<HardwareKeyCode, HardwareKeyOutput> = mapOf(
        HardwareKeyCode.GRAVE to symbol("§", "½"),
        HardwareKeyCode.DIGIT_1 to symbol("1", "!"),
        HardwareKeyCode.DIGIT_2 to symbol("2", "\""),
        HardwareKeyCode.DIGIT_3 to symbol("3", "#"),
        HardwareKeyCode.DIGIT_4 to symbol("4", "¤"),
        HardwareKeyCode.DIGIT_5 to symbol("5", "%"),
        HardwareKeyCode.DIGIT_6 to symbol("6", "&"),
        HardwareKeyCode.DIGIT_7 to symbol("7", "/"),
        HardwareKeyCode.DIGIT_8 to symbol("8", "("),
        HardwareKeyCode.DIGIT_9 to symbol("9", ")"),
        HardwareKeyCode.DIGIT_0 to symbol("0", "="),
        HardwareKeyCode.MINUS to symbol("+", "?"),
        HardwareKeyCode.EQUALS to symbol("´", "`"),

        HardwareKeyCode.Q to letter("q"),
        HardwareKeyCode.W to letter("w"),
        HardwareKeyCode.E to letter("e"),
        HardwareKeyCode.R to letter("r"),
        HardwareKeyCode.T to letter("t"),
        HardwareKeyCode.Y to letter("y"),
        HardwareKeyCode.U to letter("u"),
        HardwareKeyCode.I to letter("i"),
        HardwareKeyCode.O to letter("o"),
        HardwareKeyCode.P to letter("p"),
        HardwareKeyCode.LEFT_BRACKET to letter("å", "Å"),
        HardwareKeyCode.RIGHT_BRACKET to symbol("¨", "^"),
        HardwareKeyCode.BACKSLASH to symbol("'", "*"),

        HardwareKeyCode.A to letter("a"),
        HardwareKeyCode.S to letter("s"),
        HardwareKeyCode.D to letter("d"),
        HardwareKeyCode.F to letter("f"),
        HardwareKeyCode.G to letter("g"),
        HardwareKeyCode.H to letter("h"),
        HardwareKeyCode.J to letter("j"),
        HardwareKeyCode.K to letter("k"),
        HardwareKeyCode.L to letter("l"),
        HardwareKeyCode.SEMICOLON to letter("ö", "Ö"),
        HardwareKeyCode.APOSTROPHE to letter("ä", "Ä"),

        HardwareKeyCode.Z to letter("z"),
        HardwareKeyCode.X to letter("x"),
        HardwareKeyCode.C to letter("c"),
        HardwareKeyCode.V to letter("v"),
        HardwareKeyCode.B to letter("b"),
        HardwareKeyCode.N to letter("n"),
        HardwareKeyCode.M to letter("m"),
        HardwareKeyCode.COMMA to symbol(",", ";"),
        HardwareKeyCode.PERIOD to symbol(".", ":"),
        HardwareKeyCode.SLASH to symbol("-", "_"),
    )

    fun forLayout(layoutId: LayoutId): Map<HardwareKeyCode, HardwareKeyOutput> = when (layoutId) {
        LayoutId.US_QWERTY -> usQwertyTable
        LayoutId.RU_JCUKEN -> ruJcukenTable
        LayoutId.NORDIC -> nordicTable
    }
}
