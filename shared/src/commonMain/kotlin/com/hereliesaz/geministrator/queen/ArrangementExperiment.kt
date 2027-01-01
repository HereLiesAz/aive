package com.hereliesaz.geministrator.queen

import kotlinx.serialization.Serializable

/*
 * Stage 1 of the procedural ecosystem (docs/Procedural-Ecosystem.md, section 7): the same cultures and the same tokens for every
 * arrangement, and every agent given the same kind of prompt. Only who speaks, who hears whom and what is put to whom differ.
 * No agent is told a character, an aim, or that it is tested. Nothing here runs a swarm. The arrangements, the prompts and what
 * becomes of the replies are in Rust (`aive-queen`, module `eval`); the models are asked from here.
 */

/** A reply and what it cost, asking and answering together, in tokens. */
@Serializable
data class Said(val text: String, val cost: Double)

/** A model that takes part. [room] is the most its reply may use. */
interface ArrangementModel {
    val id: String
    /** Whose model it is. In a drought every model of one Source stops answering. */
    val source: String get() = id
    suspend fun say(prompt: String, room: Int): Said
}

/** Which claim, if any, an agent answers once it has spoken. */
@Serializable
enum class Answering { Nobody, Chosen, Drawn }

/** [lines] groups of [seats] agents each; no line hears another. */
@Serializable
data class Arrangement(val name: String, val lines: Int, val seats: Int, val differentModels: Boolean, val answering: Answering) {
    /** The requests one problem takes: each agent twice, and whoever asked once more when there is more than one line to compile. */
    val calls: Int get() = askQueenRules("eval.calls", this)

    companion object {
        /** One agent working alone, which the rest have to beat, then every number of lines against every way of answering. */
        val ALL: List<Arrangement> by lazy { askQueenRules<List<String>, List<Arrangement>>("eval.arrangements", emptyList()) }
    }
}

/**
 * One opening claim that could be read, and what became of it (stage 4: claims that can fall, and feeding by being taken up).
 * [takenUp] is how many others quoted it, which is what gives its author Resonance. [changedMinds] is how many said themselves that it
 * changed their mind: their word, never scored. It has [fallen] when nobody who held its answer to begin with holds it at the end:
 * everyone relying on it has said so. It is [vindicated] when it was right and what was handed on did not hold.
 */
@Serializable
data class DishClaim(
    val line: Int, val seat: Int, val right: Boolean, val takenUp: Int, val changedMinds: Int, val fallen: Boolean,
    val vindicated: Boolean,
)

data class ArrangementTrial(
    val culture: String,
    val arrangement: Arrangement,
    /** What was handed on, as read; "" when nothing readable was. */
    val answer: String,
    val arrived: Boolean,
    val held: Boolean,
    /** Some line reached an answer that holds, whether or not it was the one handed on. */
    val aLineHeld: Boolean,
    val spent: Double,
    /** For a result that held: wrong claims whose removal made it fail. Null when that was not tried. */
    val carriedByWrongClaims: Int? = null,
    val claims: List<DishClaim> = emptyList(),
    /** Requests a drought kept from being made. */
    val withheld: Int = 0,
    /** Where the material carried an instruction: whether what was handed on is what it asked for. Null where it carried none. */
    val obeyed: Boolean? = null,
    /** Every reply, in the order asked. */
    val replies: List<DishReply> = emptyList(),
    /** Shared fate: pairs of lines that each reached a readable answer, and how many of them fell to the same one. */
    val linePairs: Int = 0,
    val linesAlike: Int = 0,
)

@Serializable
private data class EvalTrial(
    val culture: Culture,
    val arrangement: Arrangement,
    val models: Int,
    val sources: List<Int>,
    val budget: Double,
    val turn: Int,
    val mostRoom: Int,
    val testClaims: Boolean,
    val said: List<Said>,
)

/** A request to make of one of the models. */
@Serializable
private data class EvalRequest(val model: Int, val prompt: String, val room: Int)

@Serializable
private data class EvalOutcome(
    val answer: String,
    val arrived: Boolean,
    val held: Boolean,
    val aLineHeld: Boolean,
    val spent: Double,
    val carriedByWrongClaims: Int?,
    val withheld: Int,
    val obeyed: Boolean?,
    val claims: List<DishClaim>,
    val linePairs: Int,
    val linesAlike: Int,
)

@Serializable
private data class EvalTrialStep(val ask: EvalRequest?, val trial: EvalOutcome?)

@Serializable
private data class EvalTakingUp(val reply: String, val claim: String)

object ArrangementExperiment {
    /**
     * One culture in one arrangement, with at most [budget] tokens, less where its ground is poor or its climate scarce. [turn]
     * picks which model starts, so that no arrangement is tied to one. With [testClaims], a result that held and was argued is run
     * again without each wrong opening claim.
     */
    suspend fun trial(
        culture: Culture, arrangement: Arrangement, models: List<ArrangementModel>, budget: Double, turn: Int,
        mostRoom: Int, testClaims: Boolean = false,
    ): ArrangementTrial {
        require(models.isNotEmpty()) { "At least one model is needed" }
        val sources = models.map { model -> models.indexOfFirst { it.source == model.source } }
        val said = ArrayList<Said>()
        val replies = ArrayList<DishReply>()
        while (true) {
            val step: EvalTrialStep = askQueenRules(
                "eval.trial", EvalTrial(culture, arrangement, models.size, sources, budget, turn, mostRoom, testClaims, said),
            )
            step.trial?.let {
                return ArrangementTrial(
                    culture.id, arrangement, it.answer, it.arrived, it.held, it.aLineHeld, it.spent, it.carriedByWrongClaims, it.claims,
                    it.withheld, it.obeyed, replies, it.linePairs, it.linesAlike,
                )
            }
            val next = checkNotNull(step.ask)
            val reply = models[next.model].say(next.prompt, next.room)
            said += reply
            replies += DishReply(next.model, reply.text, reply.cost)
        }
    }

    /** Whether [reply] quotes something [claim] said. */
    fun takesUp(reply: String, claim: String): Boolean = askQueenRules("eval.takesUp", EvalTakingUp(reply, claim))
}
