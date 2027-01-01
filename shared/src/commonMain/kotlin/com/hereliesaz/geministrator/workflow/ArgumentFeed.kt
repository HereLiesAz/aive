package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.control.ControlRedaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** What an argument is over; it names the fold the chat holds it in. */
enum class ArgumentKind {
    /** The Antagonist's case for taking over a creature, and what was said back. */
    Takeover,

    /** A dispute between creatures that the queen settles. */
    Dispute,

    /** What two creatures wrote to each other. */
    Messages,

    /** The Nanny's ruling on a round of training and the Antagonist's challenge to it. */
    Ruling,
}

/** One turn of an argument: who said it, and all of what they said. */
data class ArgumentTurn(
    /** Increasing; newer turns have larger ids. */
    val id: Long,
    val runId: String,
    /** The same for every turn of one argument within its run. */
    val argument: String,
    val kind: ArgumentKind,
    /** What the argument is named for: role IDs, or for a ruling the round. */
    val about: List<String>,
    /** The speaker's role ID. */
    val speaker: String,
    /** The role ID whose step it sits under in the chat; null: under the queen. */
    val under: String?,
    val text: String,
    val atEpochMillis: Long,
)

/**
 * The words of the arguments between agents, for the chat: every turn whole, with its paragraphs. In memory only and bounded, at
 * most [maxTurns] turns (the oldest drop first) of at most [maxTurnChars] each. Unlike [SessionActivityFeeds], which holds what a
 * creature is doing and never a message's words, this is what was said.
 */
@OptIn(ExperimentalTime::class)
class ArgumentFeed(
    val maxTurns: Int = DEFAULT_MAX_TURNS,
    val maxTurnChars: Int = DEFAULT_MAX_TURN_CHARS,
    private val nowEpochMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private data class Held(val nextId: Long, val turns: List<ArgumentTurn>)

    private val state = MutableStateFlow(Held(0L, emptyList()))
    private val _turns = MutableStateFlow<List<ArgumentTurn>>(emptyList())

    /** Every retained turn, oldest first. */
    val turns: StateFlow<List<ArgumentTurn>> = _turns.asStateFlow()

    /** Adds what [speaker] said; blank text is ignored. Keys are scrubbed before it is held. */
    fun say(
        runId: String, argument: String, kind: ArgumentKind, about: List<String>, speaker: String, under: String?, text: String,
    ) {
        val clean = ControlRedaction.scrub(text).replace("\r\n", "\n").trim()
            .let { if (it.length > maxTurnChars) it.take(maxTurnChars - 1).trimEnd() + "…" else it }
        if (clean.isEmpty()) return
        val at = nowEpochMillis()
        state.update { held ->
            val turn = ArgumentTurn(held.nextId, runId, argument, kind, about, speaker, under, clean, at)
            Held(held.nextId + 1, (held.turns + turn).takeLast(maxTurns))
        }
        // A reader that took an older snapshot never leaves it published after a newer one.
        while (true) {
            val shown = _turns.value
            val snapshot = state.value
            if (_turns.compareAndSet(shown, snapshot.turns) && state.value === snapshot) return
        }
    }

    companion object {
        const val DEFAULT_MAX_TURNS = 200
        const val DEFAULT_MAX_TURN_CHARS = 32_000

        /** The app's arguments: the runtime says them here and the chat reads them. */
        val Shared: ArgumentFeed = ArgumentFeed()
    }
}
