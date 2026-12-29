package dev.tyctyc.extensions

/**
 * Container passed into IME core to wire optional extensions without coupling core logic
 * to concrete implementations.
 */
data class KeyboardExtensions(
    val swipeDecoder: SwipeDecoder = NoOpSwipeDecoder,
    val voiceProvider: VoiceProvider = NoOpVoiceProvider,
    val textRewriter: TextRewriter = NoOpTextRewriter,
) {
    companion object {
        val NO_OP = KeyboardExtensions()
    }
}
