package com.hereliesaz.geministrator.queen

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/*
 * The cultures for [ArrangementExperiment] (docs/Procedural-Ecosystem.md, sections 3 and 7). Each is made from one seed: a problem
 * of one family, checked by code alone; the terrain; the condition it is put through; and what is checked only when the result is
 * used, so a result can arrive and then fail to hold. They are made, their answers read and checked, and the kept results judged,
 * in Rust (`aive-queen`, modules `dish` and `eval`).
 */

@Serializable
private data class EvalReading(val checks: JsonElement, val reply: String)

@Serializable
private data class EvalChecking(val checks: JsonElement, val answer: String)

/**
 * How large the problem is ("small", "middle" or "large"), how much of the energy asked for there is, in percent, and whether each
 * agent hears only one other of its line.
 */
@Serializable
data class Terrain(val area: String, val richness: Int, val patchy: Boolean)

/**
 * One culture: what is put to the agents, how an answer is read from a reply, the two checks, and what will happen to it. [read],
 * [arrives] and [holds] are those of the problem as it is first put; a change of season changes them, and the run sees to that.
 */
@Serializable
class Culture internal constructor(
    val id: String,
    /** The question, with the form its answer takes. */
    val issue: String,
    /** What an answer is read and checked by: hers, handed back as it came. */
    internal val checks: JsonElement,
    /** Which generator made it, or 0 for a plain problem made without one. */
    val generator: Int,
    val seed: Long,
    /** "rota", "store", "trail", "program" or "detour". */
    val family: String,
    val terrain: Terrain,
    /** The condition: "calm", "scarcity", "drought", "season", "fog", "oddity" or "infestation". */
    val climate: String,
    /** What is checked only once the result is used: "late need", "long wear" or "none". */
    val afterlife: String,
    /** Used only to test, never to select. */
    val heldBack: Boolean,
    /** The problem after a change of season; this and the two below are hers, handed back as they came. */
    internal val later: JsonElement?,
    internal val dry: JsonElement?,
    internal val planted: String?,
    /** The fossil this is a variant of, when it is one. */
    val fossil: Fossil? = null,
) {
    /** What is at issue after a change of season, or null when there is none. */
    val laterIssue: String?
        get() = later?.jsonObject?.get("issue")?.jsonPrimitive?.content

    /** The answer in a reply as one comparable text, or "" when it has none that can be read. */
    val read: (String) -> String
        get() = { reply -> askQueenRules("eval.read", EvalReading(checks, reply)) }

    /** Whether a read answer passes what is checked at once. */
    val arrives: (String) -> Boolean
        get() = { answer -> askQueenRules("eval.arrives", EvalChecking(checks, answer)) }

    /** Whether it still holds once the result has been used. */
    val holds: (String) -> Boolean
        get() = { answer -> askQueenRules("eval.holds", EvalChecking(checks, answer)) }
}

@Serializable
private data class EvalCultureSet(
    val from: Long, val count: Int, val heldBack: Boolean, val skip: List<Long>, val calm: Boolean, val fossils: List<Fossil>,
)

@Serializable
private data class EvalWhichCulture(val seed: Int, val index: Int)

/** The arrangement kept for one kind of climate, with what it is kept for: results held, of how many, on how many tokens. */
@Serializable
data class KeptColony(val climate: String, val genome: Arrangement, val held: Int, val of: Int, val tokens: Double)

@Serializable
private data class EvalBreeding(val records: List<DishRecord>, val draw: Long)

object ArrangementCultures {
    /**
     * [count] cultures from seed [from] upwards: the held-back ones or the others, leaving out the seeds in [skip]. The same seed
     * makes the same culture. [calm] keeps each seed's problem and takes away what happens to it. With [fossils], each culture is
     * a variant under the condition of one of them, taken in turn; none is made where no fossil has a condition that can be.
     */
    fun dish(
        count: Int, from: Long, heldBack: Boolean = false, skip: Collection<Long> = emptyList(), calm: Boolean = false,
        fossils: List<Fossil> = emptyList(),
    ): List<Culture> {
        require(count > 0) { "At least one culture is needed" }
        return askQueenRules("dish.cultures", EvalCultureSet(from, count, heldBack, skip.toList(), calm, fossils))
    }

    /** The seeds in [records] that every arrangement has been through and all of them held, or none did. */
    fun retired(records: List<DishRecord>): List<Long> = askQueenRules("dish.retired", records)

    /**
     * For each climate, the arrangements in [records] whose results held most for the tokens spent, on the cultures all of them met
     * under it. There is no single champion.
     */
    fun best(records: List<DishRecord>): List<KeptColony> = askQueenRules("dish.best", records)

    /**
     * What to run beside the arrangements always run: each colony [records] keep for a climate that is not one of those, and one
     * variant of each, one change away and one never tried where there is one. [draw] picks the change.
     */
    fun bred(records: List<DishRecord>, draw: Long): List<Arrangement> = askQueenRules("dish.bred", EvalBreeding(records, draw))

    /** What follows the last `ANSWER:` of a reply, without emphasis marks. */
    fun answerLine(reply: String): String = askQueenRules("eval.answerLine", reply)

    /** A week's rota on plain ground. The last two conditions are the ones only use brings to light. */
    fun rota(seed: Int, index: Int): Culture = askQueenRules("eval.rota", EvalWhichCulture(seed, index))

    /** A week's stock notes on plain ground. One of them says that an earlier delivery never reached the shelf. */
    fun store(seed: Int, index: Int): Culture = askQueenRules("eval.store", EvalWhichCulture(seed, index))
}
