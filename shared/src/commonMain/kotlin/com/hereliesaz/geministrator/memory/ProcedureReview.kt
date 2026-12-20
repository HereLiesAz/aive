package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.memory.procedural.FormedHabit

/**
 * The `procedure-review` responsibility: what a procedure is checked against.
 *
 * A procedure here is a formed habit (a named operation done again and again, `HabitFormation`), and it is checked against its own
 * record and nothing else: the receipts of its uses (how many finished, failed, were turned back by a reviewer, or were never
 * looked at by one) and the contrasts those receipts already hold (the same operation with the same values, completed on one side
 * and failed or turned back on the other, not yet answered by a 'stands' decision; `HABITS_AS_MEMORY.md` sections 3 and 5.1).
 * The review states these as facts in the words of the offer. It does not rule: it never says which side holds, never disables,
 * demotes or deletes a habit, and writes nothing but a journal line, so it needs no approval. Contrast is consolidation, not
 * judgment; deciding is for a deliberation by an agent or the keeper.
 */
object ProcedureReview {
    /** The most facts one note carries; the rest are counted. */
    const val MAX_LISTED = 5

    /** One line per procedure that has something to look at, in operation order. Empty when none does. */
    fun findings(habits: List<FormedHabit>): List<String> =
        habits.sortedBy { it.operation }.mapNotNull { habit ->
            val facts = buildList {
                if (habit.openContrasts.isNotEmpty()) {
                    add(
                        "${habit.openContrasts.size} open contrast" + (if (habit.openContrasts.size == 1) "" else "s") + ": " +
                            habit.openContrasts.take(2).joinToString("; ") { "${it.signature} completed ${it.completed}, turned back or failed ${it.turnedBack}" },
                    )
                }
                if (habit.recentFailedUses > 0) add("${habit.recentFailedUses} of the last ${habit.recentUses} uses failed")
                if (habit.rejectedUses > 0) add("${habit.rejectedUses} uses turned back by a reviewer")
                if (habit.unreviewedUses > 0 && habit.uses >= 1) add("${habit.unreviewedUses} uses no reviewer has looked at")
            }
            if (facts.isEmpty()) null else "${habit.operation} (version ${habit.version}): ${facts.joinToString(", ")}"
        }

    /** The journal line for [findings], or null when there is nothing to say. */
    fun note(findings: List<String>): String? =
        findings.takeIf { it.isNotEmpty() }?.let {
            val more = it.size - MAX_LISTED
            "Procedures with facts to look at: ${it.size}. " + it.take(MAX_LISTED).joinToString("; ") + if (more > 0) "; and $more more" else ""
        }?.take(500)

    /** Examines at most [budget] procedures (units); returns the note, if any, and the units spent. */
    fun review(habits: List<FormedHabit>, budget: Int): Pair<String?, Int> {
        val examined = habits.take(budget.coerceAtLeast(0))
        return note(findings(examined)) to examined.size
    }
}
