package dev.tyctyc.layouts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TouchFeelConfigTest {

    @Test
    fun `default touch config expands hit target symmetrically by hitSlopDp`() {
        val config = TouchFeelConfig(hitSlopDp = 6f)
        assertEquals(52f, config.expandedWidthDp(40f))
        assertEquals(62f, config.expandedHeightDp(50f))
    }

    @Test
    fun `cancelSlopDp cancels press only when Euclidean drift exceeds threshold`() {
        val config = TouchFeelConfig(cancelSlopDp = 40f)
        assertFalse(config.isCancelledByDrift(30f, 20f)) // hypot = 36.05 <= 40
        assertFalse(config.isCancelledByDrift(40f, 0f))  // exactly at boundary
        assertTrue(config.isCancelledByDrift(30f, 30f))  // hypot = 42.42 > 40
        assertTrue(config.isCancelledByDrift(0f, -45f))
    }

    @Test
    fun `debounceMs suppresses taps inside window and allows taps at or after boundary`() {
        val config = TouchFeelConfig(debounceMs = 35L)
        assertFalse(config.isWithinDebounceWindow(lastTriggerTimeMs = -1L, nowMs = 10L))
        assertTrue(config.isWithinDebounceWindow(lastTriggerTimeMs = 100L, nowMs = 100L))
        assertTrue(config.isWithinDebounceWindow(lastTriggerTimeMs = 100L, nowMs = 134L))
        assertFalse(config.isWithinDebounceWindow(lastTriggerTimeMs = 100L, nowMs = 135L))
        assertFalse(config.isWithinDebounceWindow(lastTriggerTimeMs = 100L, nowMs = 200L))
    }

    @Test
    fun `debounce disabled when debounceMs is zero`() {
        val config = TouchFeelConfig(debounceMs = 0L)
        assertFalse(config.isWithinDebounceWindow(lastTriggerTimeMs = 100L, nowMs = 100L))
    }

    @Test
    fun `invalid tactile config bounds fail fast`() {
        assertThrows(IllegalArgumentException::class.java) {
            TouchFeelConfig(hitSlopDp = -1f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TouchFeelConfig(cancelSlopDp = 0f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TouchFeelConfig(debounceMs = -5L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TouchFeelConfig(hapticAmplitude = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TouchFeelConfig(hapticAmplitude = 256)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TouchFeelConfig(repeatIntervalMs = 0L)
        }
    }
}
