package dev.tyctyc.hardware

/**
 * Pure-JVM hardware key codes decoupled from Android SDK.
 * Numeric values mirror standard Android `KeyEvent.KEYCODE_*` constants for thin boundary conversion.
 */
enum class HardwareKeyCode(
    val androidKeyCode: Int,
    val isAlphabetic: Boolean = false,
    val isModifier: Boolean = false,
) {
    DIGIT_0(7),
    DIGIT_1(8),
    DIGIT_2(9),
    DIGIT_3(10),
    DIGIT_4(11),
    DIGIT_5(12),
    DIGIT_6(13),
    DIGIT_7(14),
    DIGIT_8(15),
    DIGIT_9(16),

    A(29, isAlphabetic = true),
    B(30, isAlphabetic = true),
    C(31, isAlphabetic = true),
    D(32, isAlphabetic = true),
    E(33, isAlphabetic = true),
    F(34, isAlphabetic = true),
    G(35, isAlphabetic = true),
    H(36, isAlphabetic = true),
    I(37, isAlphabetic = true),
    J(38, isAlphabetic = true),
    K(39, isAlphabetic = true),
    L(40, isAlphabetic = true),
    M(41, isAlphabetic = true),
    N(42, isAlphabetic = true),
    O(43, isAlphabetic = true),
    P(44, isAlphabetic = true),
    Q(45, isAlphabetic = true),
    R(46, isAlphabetic = true),
    S(47, isAlphabetic = true),
    T(48, isAlphabetic = true),
    U(49, isAlphabetic = true),
    V(50, isAlphabetic = true),
    W(51, isAlphabetic = true),
    X(52, isAlphabetic = true),
    Y(53, isAlphabetic = true),
    Z(54, isAlphabetic = true),

    COMMA(55),
    PERIOD(56),
    ALT_LEFT(57, isModifier = true),
    ALT_RIGHT(58, isModifier = true),
    SHIFT_LEFT(59, isModifier = true),
    SHIFT_RIGHT(60, isModifier = true),
    TAB(61),
    SPACE(62),
    ENTER(66),
    DEL(67),
    GRAVE(68),
    MINUS(69),
    EQUALS(70),
    LEFT_BRACKET(71),
    RIGHT_BRACKET(72),
    BACKSLASH(73),
    SEMICOLON(74),
    APOSTROPHE(75),
    SLASH(76),
    ESCAPE(111),
    CTRL_LEFT(113, isModifier = true),
    CTRL_RIGHT(114, isModifier = true),
    CAPS_LOCK(115, isModifier = true),
    META_LEFT(117, isModifier = true),
    META_RIGHT(118, isModifier = true),

    UNKNOWN(-1);

    companion object {
        private val byAndroidCode: Map<Int, HardwareKeyCode> =
            entries.filter { it != UNKNOWN }.associateBy { it.androidKeyCode }

        private val byNameNormalized: Map<String, HardwareKeyCode> =
            entries.filter { it != UNKNOWN }.associateBy { it.name }

        /**
         * Linux evdev scan codes for physical ISO/ANSI & Nordic keyboard cases when Android
         * reports KEYCODE_UNKNOWN or layout-dependent keycodes.
         */
        private val byLinuxScanCode: Map<Int, HardwareKeyCode> = mapOf(
            41 to GRAVE,          // §/½ (Nordic), ё/Ё (RU), `/~ (US)
            26 to LEFT_BRACKET,   // å/Å (Nordic), х/Х (RU), [/{ (US)
            27 to RIGHT_BRACKET,  // ¨/^ (Nordic), ъ/Ъ (RU), ]/} (US)
            39 to SEMICOLON,      // ö/Ö (Nordic), ж/Ж (RU), ;/: (US)
            40 to APOSTROPHE,     // ä/Ä (Nordic), э/Э (RU), '/" (US)
            51 to COMMA,
            52 to PERIOD,
            53 to SLASH,
            43 to BACKSLASH,
            12 to MINUS,
            13 to EQUALS,
            57 to SPACE,
            28 to ENTER,
            14 to DEL,
            15 to TAB,
            1 to ESCAPE,
            42 to SHIFT_LEFT,
            54 to SHIFT_RIGHT,
            29 to CTRL_LEFT,
            97 to CTRL_RIGHT,
            56 to ALT_LEFT,
            100 to ALT_RIGHT,     // AltGr on Nordic/ISO cases
            58 to CAPS_LOCK,
            125 to META_LEFT,
            126 to META_RIGHT,
        )

        fun fromAndroidKeyCode(androidKeyCode: Int): HardwareKeyCode =
            byAndroidCode[androidKeyCode] ?: UNKNOWN

        fun fromLinuxScanCode(scanCode: Int): HardwareKeyCode =
            if (scanCode > 0) byLinuxScanCode[scanCode] ?: UNKNOWN else UNKNOWN

        fun fromAndroidOrScanCode(androidKeyCode: Int, scanCode: Int): HardwareKeyCode {
            val fromAndroid = fromAndroidKeyCode(androidKeyCode)
            return if (fromAndroid != UNKNOWN) fromAndroid else fromLinuxScanCode(scanCode)
        }

        fun fromName(rawName: String): HardwareKeyCode? {
            val normalized = rawName.trim()
                .uppercase()
                .removePrefix("KEYCODE_")
                .removePrefix("KEY_")
            return byNameNormalized[normalized]
        }
    }
}
