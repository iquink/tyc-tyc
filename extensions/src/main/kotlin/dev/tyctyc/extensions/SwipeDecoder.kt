package dev.tyctyc.extensions

/**
 * Single touch sample collected during a gesture swipe across keys.
 */
data class SwipePoint(
    val x: Float,
    val y: Float,
    val timestampMs: Long,
)

/**
 * Extension point for future swipe-typing decoders.
 * MVP-0 ships only [NoOpSwipeDecoder]; core modules must never hardcode concrete decoders.
 */
interface SwipeDecoder {
    val isEnabled: Boolean get() = false

    fun decode(points: List<SwipePoint>, layoutCode: String): String?
}

object NoOpSwipeDecoder : SwipeDecoder {
    override val isEnabled: Boolean = false

    override fun decode(points: List<SwipePoint>, layoutCode: String): String? = null
}
