package dev.tyctyc.ime

/**
 * Pure-JVM sizing math for keycap glyphs relative to actual key dimensions, with safe inner
 * padding and overflow protection for narrow split keys, diacritics, and multi-char action labels.
 */
object KeyGlyphSizing {

    const val HORIZONTAL_SAFE_PADDING_DP: Float = 2f
    const val VERTICAL_SAFE_PADDING_DP: Float = 1.5f

    private const val MIN_LETTER_SP: Float = 14f
    private const val MAX_LETTER_SP: Float = 25f
    private const val LETTER_HEIGHT_RATIO: Float = 0.56f
    private const val LETTER_MAX_HEIGHT_RATIO: Float = 0.64f
    private const val LETTER_WIDTH_RATIO: Float = 0.72f

    private const val MIN_ACTION_SYMBOL_SP: Float = 13f
    private const val MAX_ACTION_SYMBOL_SP: Float = 21f
    private const val ACTION_SYMBOL_HEIGHT_RATIO: Float = 0.48f

    private const val MIN_ACTION_TEXT_SP: Float = 10f
    private const val MAX_ACTION_TEXT_SP: Float = 16f
    private const val ACTION_TEXT_HEIGHT_RATIO: Float = 0.34f
    private const val ACTION_TEXT_WIDTH_FACTOR: Float = 1.15f

    /**
     * Computes a readable, bounds-safe font size in sp for [label] inside a key of outer size
     * `[keyWidthDp] x [keyHeightDp]` with outer visual inset [visualInsetDp].
     */
    fun computeFontSizeSp(
        keyWidthDp: Float,
        keyHeightDp: Float,
        visualInsetDp: Float,
        label: String,
        isActionKey: Boolean,
    ): Float {
        if (label.isEmpty()) return MIN_ACTION_TEXT_SP

        val safeHeight = if (keyHeightDp.isFinite() && keyHeightDp > 0f) keyHeightDp else 42f
        val safeWidth = if (keyWidthDp.isFinite() && keyWidthDp > 0f) keyWidthDp else safeHeight
        val safeInset = if (visualInsetDp.isFinite() && visualInsetDp >= 0f) visualInsetDp else 0f

        val innerHeightDp = (safeHeight - safeInset * 2f - VERTICAL_SAFE_PADDING_DP * 2f).coerceAtLeast(14f)
        val innerWidthDp = (safeWidth - safeInset * 2f - HORIZONTAL_SAFE_PADDING_DP * 2f).coerceAtLeast(12f)
        val codePoints = Character.codePointCount(label, 0, label.length).coerceAtLeast(1)

        return if (!isActionKey) {
            val preferred = innerHeightDp * LETTER_HEIGHT_RATIO
            val maxByHeight = innerHeightDp * LETTER_MAX_HEIGHT_RATIO
            val maxByWidth = if (codePoints == 1) {
                innerWidthDp * LETTER_WIDTH_RATIO
            } else {
                (innerWidthDp * 0.92f) / codePoints
            }
            minOf(preferred, maxByHeight, maxByWidth).coerceIn(MIN_LETTER_SP, MAX_LETTER_SP)
        } else if (codePoints == 1) {
            val preferred = innerHeightDp * ACTION_SYMBOL_HEIGHT_RATIO
            val maxByHeight = innerHeightDp * 0.58f
            val maxByWidth = innerWidthDp * 0.70f
            minOf(preferred, maxByHeight, maxByWidth).coerceIn(MIN_ACTION_SYMBOL_SP, MAX_ACTION_SYMBOL_SP)
        } else {
            val preferred = innerHeightDp * ACTION_TEXT_HEIGHT_RATIO
            val maxByHeight = innerHeightDp * 0.44f
            val maxByWidth = (innerWidthDp * ACTION_TEXT_WIDTH_FACTOR) / codePoints
            minOf(preferred, maxByHeight, maxByWidth).coerceIn(MIN_ACTION_TEXT_SP, MAX_ACTION_TEXT_SP)
        }
    }
}
