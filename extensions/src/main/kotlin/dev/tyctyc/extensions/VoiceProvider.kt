package dev.tyctyc.extensions

/**
 * Extension point for future voice-to-text providers.
 * MVP-0 ships only [NoOpVoiceProvider]; core modules must never hardcode concrete providers.
 */
interface VoiceProvider {
    val isAvailable: Boolean get() = false

    fun startListening(
        localeTag: String,
        onPartialResult: (String) -> Unit = {},
        onFinalResult: (String) -> Unit,
        onError: (String) -> Unit = {},
    )

    fun stopListening()
}

object NoOpVoiceProvider : VoiceProvider {
    override val isAvailable: Boolean = false

    override fun startListening(
        localeTag: String,
        onPartialResult: (String) -> Unit,
        onFinalResult: (String) -> Unit,
        onError: (String) -> Unit,
    ) = Unit

    override fun stopListening() = Unit
}
