package com.hereliesaz.geministrator.queen

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/*
 * The problems for [ArrangementExperiment] (docs/Procedural-Ecosystem.md, section 7, stage 1). Two families, each made from a seed and
 * checked by code alone. Every condition of a problem is stated in it from the start; some are checked at once and the rest only
 * when the result is used, so a result can arrive and then fail to hold. The problems are made, and their answers read and checked,
 * in Rust (`aive-queen`, module `eval`).
 */

@Serializable
private data class EvalReading(val checks: JsonElement, val reply: String)

@Serializable
private data class EvalChecking(val checks: JsonElement, val answer: String)

/** One generated problem: what is put to the agents, how an answer is read from a reply, and the two checks. */
@Serializable
class Culture internal constructor(
    val id: String,
    /** The question, with the form its answer takes. */
    val issue: String,
    /** What an answer is read and checked by: hers, handed back as it came. */
    internal val checks: JsonElement,
) {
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
private data class EvalCultureSet(val count: Int, val seed: Int)

@Serializable
private data class EvalWhichCulture(val seed: Int, val index: Int)

object ArrangementCultures {
    /** [count] problems of each family for [seed]. */
    fun of(count: Int, seed: Int): List<Culture> {
        require(count > 0) { "At least one problem is needed" }
        return askQueenRules("eval.cultures", EvalCultureSet(count, seed))
    }

    /** What follows the last `ANSWER:` of a reply, without emphasis marks. */
    fun answerLine(reply: String): String = askQueenRules("eval.answerLine", reply)

    /** A week's rota with one person a day. The last two conditions are the ones only use brings to light. */
    fun rota(seed: Int, index: Int): Culture = askQueenRules("eval.rota", EvalWhichCulture(seed, index))

    /** A week's stock notes. One of them, among the rest, says that an earlier delivery never reached the shelf. */
    fun store(seed: Int, index: Int): Culture = askQueenRules("eval.store", EvalWhichCulture(seed, index))
}
