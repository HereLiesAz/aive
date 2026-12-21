package com.hereliesaz.geministrator

/*
 * The rules of one streamed generation that read nothing but numbers and text: the tokens a failed or abandoned generation was still
 * billed for, and the rule that lets memory interrupt a generation and restart it. On Android and the desktop each is a call into Rust
 * (`aive_rules::generation` through `rust/crates/aive-ffi/src/runtime.rs`), which throws `NativeCoreUnavailable` if the library cannot be
 * loaded and does not fall back; there is no Kotlin copy. They are public because their callers (`InterruptibleGeneration`, the tool loop)
 * live in `:providers:llm`, which depends on this module, so the seam needs no interface of its own.
 */

/** Tokens billed to one or more attempts. A null count was not reported, which is not zero. */
data class BilledTokens(val inputTokens: Long?, val outputTokens: Long?) {
    /** True when either count was seen: a failure with such a total owes it. */
    fun isOwed(): Boolean = generationSpendIsOwed(this)

    /** This total plus one more attempt's counts; a missing count adds nothing. */
    fun plus(inputTokens: Long?, outputTokens: Long?): BilledTokens = generationSpend(this, inputTokens, outputTokens)

    /** This usage plus the estimate for the attempts memory abandoned; unchanged when nothing was abandoned. */
    fun withAbandoned(abandonedInputTokens: Long, abandonedOutputTokens: Long): BilledTokens =
        generationWithAbandoned(this, abandonedInputTokens, abandonedOutputTokens)

    companion object {
        /** Nothing reported yet. */
        val None: BilledTokens = BilledTokens(null, null)
    }
}

internal expect fun generationSpend(total: BilledTokens, inputTokens: Long?, outputTokens: Long?): BilledTokens

internal expect fun generationSpendIsOwed(total: BilledTokens): Boolean

internal expect fun generationWithAbandoned(reported: BilledTokens, abandonedInputTokens: Long, abandonedOutputTokens: Long): BilledTokens

/** Tokens estimated for [chars] characters of a stream that was cut off and so reported none: three characters a token, rounded up. */
expect fun estimateAbandonedTokens(chars: Int): Long

/** Whether a generation that is [active] takes [message] from memory: it starts with the memory marker and fewer than [maxInterrupts] interrupts have happened. */
expect fun generationAcceptsRecall(active: Boolean, message: String, interrupts: Int, maxInterrupts: Int): Boolean

/** The dynamic prompt a generation restarts with after memory interrupted it: the prompt, the reasoning and answer so far, and what memory brought back. */
expect fun generationContinuationText(prompt: String, reasoning: String, answer: String, recalls: List<String>): String
