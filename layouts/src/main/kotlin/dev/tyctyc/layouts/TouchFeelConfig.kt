package dev.tyctyc.layouts

import kotlin.math.hypot

/**
 * Centralized tactile & touch tuning parameters for on-screen keys.
 * Kept in `:layouts` so UI components never hardcode magic touch numbers.
 */
data class TouchFeelConfig(
    /** Extra touch target expansion around each keycap in dp. */
    val hitSlopDp: Float = 6f,
    /** Pointer drift threshold in dp beyond which an active key press is cancelled. */
    val cancelSlopDp: Float = 42f,
    /** Minimum interval in ms between consecutive triggers of the same key to suppress bounce. */
    val debounceMs: Long = 35L,
    /** Whether tactile vibration is active on key press. */
    val hapticEnabled: Boolean = true,
    /** One-shot haptic pulse duration in ms. */
    val hapticDurationMs: Long = 12L,
    /** One-shot haptic amplitude: 1..255 or -1 for system default amplitude. */
    val hapticAmplitude: Int = 96,
    /** Initial hold delay in ms before Backspace starts repeating. */
    val repeatInitialDelayMs: Long = 380L,
    /** Interval in ms between repeated Backspace actions while held. */
    val repeatIntervalMs: Long = 55L,
) {
    init {
        require(hitSlopDp >= 0f && hitSlopDp.isFinite()) { "hitSlopDp must be finite and >= 0" }
        require(cancelSlopDp > 0f && cancelSlopDp.isFinite()) { "cancelSlopDp must be finite and > 0" }
        require(debounceMs >= 0L) { "debounceMs must be >= 0" }
        require(hapticDurationMs >= 0L) { "hapticDurationMs must be >= 0" }
        require(hapticAmplitude == DEFAULT_AMPLITUDE || hapticAmplitude in 1..255) {
            "hapticAmplitude must be $DEFAULT_AMPLITUDE or in 1..255"
        }
        require(repeatInitialDelayMs >= 0L) { "repeatInitialDelayMs must be >= 0" }
        require(repeatIntervalMs > 0L) { "repeatIntervalMs must be > 0" }
    }

    fun isWithinDebounceWindow(lastTriggerTimeMs: Long, nowMs: Long): Boolean {
        if (lastTriggerTimeMs < 0L || debounceMs == 0L) return false
        val elapsed = nowMs - lastTriggerTimeMs
        return elapsed in 0 until debounceMs
    }

    fun isCancelledByDrift(deltaXdp: Float, deltaYdp: Float): Boolean {
        return hypot(deltaXdp.toDouble(), deltaYdp.toDouble()) > cancelSlopDp.toDouble()
    }

    fun expandedWidthDp(baseWidthDp: Float): Float = baseWidthDp + hitSlopDp * 2f

    fun expandedHeightDp(baseHeightDp: Float): Float = baseHeightDp + hitSlopDp * 2f

    companion object {
        const val DEFAULT_AMPLITUDE: Int = -1
        val DEFAULT = TouchFeelConfig()
    }
}
