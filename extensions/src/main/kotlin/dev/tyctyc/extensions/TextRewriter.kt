package dev.tyctyc.extensions

/**
 * Extension point for future text rewriting / post-processing hooks.
 * MVP-0 ships only [NoOpTextRewriter]; no ML/AI runtimes are included in MVP-0.
 */
interface TextRewriter {
    val isAvailable: Boolean get() = false

    fun rewrite(input: String, instruction: String): String
}

object NoOpTextRewriter : TextRewriter {
    override val isAvailable: Boolean = false

    override fun rewrite(input: String, instruction: String): String = input
}
