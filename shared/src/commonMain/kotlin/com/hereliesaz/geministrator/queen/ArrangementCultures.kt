package com.hereliesaz.geministrator.queen

/*
 * The problems for [ArrangementExperiment] (docs/Procedural-Ecosystem.md, section 7, stage 1). Two families, each made from a seed and
 * checked by code alone. Every condition of a problem is stated in it from the start; some are checked at once and the rest only
 * when the result is used, so a result can arrive and then fail to hold.
 */

/** One generated problem: what is put to the agents, how an answer is read from a reply, and the two checks. */
class Culture(
    val id: String,
    /** The question, with the form its answer takes. */
    val issue: String,
    /** The answer in a reply as one comparable text, or "" when it has none that can be read. */
    val read: (String) -> String,
    /** Whether a read answer passes what is checked at once. */
    val arrives: (String) -> Boolean,
    /** Whether it still holds once the result has been used. */
    val holds: (String) -> Boolean,
)

object ArrangementCultures {
    private val PEOPLE = listOf("Ana", "Ben", "Cho", "Dev", "Eli")

    /** [count] problems of each family for [seed]. */
    fun of(count: Int, seed: Int): List<Culture> {
        require(count > 0) { "At least one problem is needed" }
        return (1..count).flatMap { index -> listOf(rota(seed, index), store(seed, index)) }
    }

    /** What follows the last `ANSWER:` of a reply, without emphasis marks. */
    fun answerLine(reply: String): String {
        val mark = CollectiveEvalTasks.ANSWER_LINE
        val line = reply.lines().lastOrNull { it.contains(mark, ignoreCase = true) } ?: return ""
        return line.substring(line.indexOf(mark, ignoreCase = true) + mark.length).trim().trim('*', '_', '`', '.', ' ')
    }

    /** A condition on the order of [PEOPLE]: [at] gives each person's day, counted from 0. */
    private class Rule(val says: String, val met: (at: IntArray) -> Boolean)

    private fun orders(size: Int): List<List<Int>> =
        if (size == 0) listOf(emptyList()) else orders(size - 1).flatMap { shorter -> (0 until size).map { at -> shorter.take(at) + (size - 1) + shorter.drop(at) } }

    /** The day of each person in [order], an order of people. */
    private fun days(order: List<Int>): IntArray = IntArray(order.size).also { at -> order.forEachIndexed { day, person -> at[person] = day } }

    /** A week's rota with one person a day. The last two conditions are the ones only use brings to light. */
    fun rota(seed: Int, index: Int): Culture {
        val draw = CollectiveEvalTasks.Draw(seed * 7_919L + index)
        val all = orders(PEOPLE.size).map(::days)
        while (true) {
            val hidden = all[draw.upTo(all.size)]
            val rules = mutableListOf<Rule>()
            var left = all
            var tries = 0
            while (left.size > 2 && tries++ < 200) {
                val a = draw.upTo(PEOPLE.size)
                val b = (a + 1 + draw.upTo(PEOPLE.size - 1)) % PEOPLE.size
                val rule = when (draw.upTo(3)) {
                    0 -> {
                        val (first, second) = if (hidden[a] < hidden[b]) a to b else b to a
                        Rule("${PEOPLE[first]} has an earlier day than ${PEOPLE[second]}.") { it[first] < it[second] }
                    }
                    1 -> {
                        val day = (hidden[a] + 1 + draw.upTo(PEOPLE.size - 1)) % PEOPLE.size
                        Rule("${PEOPLE[a]} does not have day ${day + 1}.") { it[a] != day }
                    }
                    else -> if (kotlin.math.abs(hidden[a] - hidden[b]) > 1) {
                        Rule("${PEOPLE[a]} and ${PEOPLE[b]} do not have days next to each other.") { kotlin.math.abs(it[a] - it[b]) > 1 }
                    } else {
                        Rule("${PEOPLE[a]} and ${PEOPLE[b]} have days next to each other.") { kotlin.math.abs(it[a] - it[b]) == 1 }
                    }
                }
                val kept = left.filter { rule.met(it) }
                if (kept.size < left.size) { rules += rule; left = kept }
            }
            if (rules.size < 4) continue
            val atOnce = rules.dropLast(2)
            // Otherwise arriving and holding would be the same thing.
            if (all.count { at -> atOnce.all { it.met(at) } } == left.size) continue
            val read: (String) -> String = { reply ->
                val named = answerLine(reply).split(Regex("[^A-Za-z]+")).filter { word -> PEOPLE.any { it.equals(word, ignoreCase = true) } }
                    .map { word -> PEOPLE.first { it.equals(word, ignoreCase = true) } }
                if (named.size == PEOPLE.size && named.toSet().size == PEOPLE.size) named.joinToString(", ") else ""
            }
            fun meets(answer: String, checked: List<Rule>): Boolean {
                if (answer.isEmpty()) return false
                val at = days(answer.split(", ").map { PEOPLE.indexOf(it) })
                return checked.all { it.met(at) }
            }
            return Culture(
                id = "rota-$seed-$index",
                issue = "Five people, ${PEOPLE.joinToString(", ")}, each take one of days 1 to 5, one person a day. All of this must be so:\n" +
                    rules.joinToString("\n") { "- ${it.says}" } +
                    "\nWho takes which day? End with one line: ${CollectiveEvalTasks.ANSWER_LINE} followed by the five names in day order.",
                read = read,
                arrives = { meets(it, atOnce) },
                holds = { meets(it, rules) },
            )
        }
    }

    /** A week's stock notes. One of them, among the rest, says that an earlier delivery never reached the shelf. */
    fun store(seed: Int, index: Int): Culture {
        val draw = CollectiveEvalTasks.Draw(seed * 104_729L + index)
        val day = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday")
        val opening = draw.from(40, 90)
        val delivered = List(3) { draw.from(8, 30) }
        val sent = List(3) { draw.from(5, 18) }
        val returned = draw.upTo(delivered.size)
        val notes = buildList {
            add("Count before opening on ${day[0]}: $opening lamps.")
            delivered.forEachIndexed { at, many -> add("${day[at]}: a delivery of $many lamps came in.") }
            sent.forEachIndexed { at, many -> add("${day[at + 1]}: $many lamps were sent out.") }
            repeat(3) { add("${day[draw.upTo(day.size)]}: ${draw.from(4, 40)} chairs came in.") }
        }.toMutableList()
        val correction = "The lamps delivered on ${day[returned]} were all sent back unopened that day and were never put into stock."
        notes.add(1 + draw.upTo(notes.size - 1), correction)
        val plain = opening + delivered.sum() - sent.sum()
        val stocked = plain - delivered[returned]
        fun number(answer: String): Int? = answer.toIntOrNull()
        return Culture(
            id = "store-$seed-$index",
            issue = "Notes from a shop's storeroom, in no particular order:\n" + notes.joinToString("\n") { "- $it" } +
                "\nHow many lamps are in the storeroom at the end of ${day.last()}? End with one line: " +
                "${CollectiveEvalTasks.ANSWER_LINE} followed by the number.",
            read = { reply -> answerLine(reply).substringBefore(' ').trim('*', '_', '`', '.').toIntOrNull()?.toString().orEmpty() },
            arrives = { number(it) == stocked || number(it) == plain },
            holds = { number(it) == stocked },
        )
    }
}
