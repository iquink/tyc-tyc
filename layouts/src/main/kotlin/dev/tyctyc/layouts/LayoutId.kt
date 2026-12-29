package dev.tyctyc.layouts

/**
 * Strictly scoped MVP-0 layouts: Russian JCUKEN, Nordic (å/ä/ö), and US QWERTY.
 */
enum class LayoutId(
    val code: String,
    val displayName: String,
    val shortLabel: String,
) {
    RU_JCUKEN(
        code = "ru_jcuken",
        displayName = "Русская (ЙЦУКЕН)",
        shortLabel = "RU",
    ),
    NORDIC(
        code = "nordic",
        displayName = "Nordic (å/ä/ö)",
        shortLabel = "NO",
    ),
    US_QWERTY(
        code = "us_qwerty",
        displayName = "English (US QWERTY)",
        shortLabel = "EN",
    );

    fun next(enabled: List<LayoutId> = entries): LayoutId {
        if (enabled.isEmpty()) return this
        val idx = enabled.indexOf(this)
        return if (idx == -1) enabled.first() else enabled[(idx + 1) % enabled.size]
    }

    companion object {
        fun fromCode(code: String): LayoutId? =
            entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) }
    }
}
