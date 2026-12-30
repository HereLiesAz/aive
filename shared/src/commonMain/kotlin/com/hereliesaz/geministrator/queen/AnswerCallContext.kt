package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.control.ControlRedaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Tokens the model calls of one turn reported, added up. */
data class ReportedTokens(val input: Long, val output: Long)

/**
 * Adds up what the model calls made in this coroutine report (docs/MCP.md, OpenAI-compatible chat). A model that knows its usage
 * calls [report]; whoever makes the call says [unknown] when a call that may have been billed reported nothing. The total is
 * then not known, and [total] is null rather than a number that is too small.
 */
class AnswerTokenTally : AbstractCoroutineContextElement(Key) {
    private data class State(val input: Long = 0, val output: Long = 0, val reports: Int = 0, val unknown: Boolean = false)

    private val state = MutableStateFlow(State())

    /** How many calls have reported so far. */
    val reports: Int get() = state.value.reports

    fun report(input: Long?, output: Long?) = state.update {
        if (input == null || output == null) it.copy(reports = it.reports + 1, unknown = true)
        else it.copy(input = it.input + input, output = it.output + output, reports = it.reports + 1)
    }

    fun unknown() = state.update { it.copy(unknown = true) }

    fun total(): ReportedTokens? = state.value.takeIf { it.reports > 0 && !it.unknown }?.let { ReportedTokens(it.input, it.output) }

    companion object Key : CoroutineContext.Key<AnswerTokenTally>
}

/** Present while a call's text should be passed on as the model writes it. A model that can stream gives each piece to [onText]. */
class AnswerTextSink(private val onText: suspend (String) -> Unit) : AbstractCoroutineContextElement(Key) {
    /** True once any text has gone out: another Source can then no longer be asked, because its answer would follow half of this one. */
    var spoke: Boolean = false
        private set

    suspend fun text(piece: String) {
        if (piece.isEmpty()) return
        spoke = true
        onText(piece)
    }

    companion object Key : CoroutineContext.Key<AnswerTextSink>
}

/**
 * Turns raw pieces of an answer into the answer so far, safe to show before the whole is known: scrubbed as a whole each time, with
 * the last words held back, because a key's shape can be spread over several pieces. [accept] gives text whose every value is a
 * prefix of the finished answer (scrubbed, trimmed, cut at [maxChars]), or null when there is nothing new to show.
 */
internal class AnswerSoFar(private val maxChars: Int) {
    private val raw = StringBuilder()
    private var shown = 0

    fun accept(piece: String): String? {
        if (shown >= maxChars) return null
        raw.append(piece)
        val clean = ControlRedaction.scrub(raw.toString()).trim()
        val end = heldFrom(clean).coerceAtMost(maxChars)
        if (end <= shown) return null
        shown = end
        return clean.substring(0, end)
    }

    /** Where the last [HELD_WORDS] words of [text] begin. */
    private fun heldFrom(text: String): Int {
        var at = text.length
        repeat(HELD_WORDS) {
            while (at > 0 && !text[at - 1].isWhitespace()) at--
            while (at > 0 && text[at - 1].isWhitespace()) at--
        }
        return at
    }

    private companion object {
        /** More words than the longest shape [ControlRedaction] knows that spans words (a private key's header, or a name, a sign and a value). */
        const val HELD_WORDS = 8
    }
}
