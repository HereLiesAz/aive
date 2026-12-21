package com.hereliesaz.geministrator.memory.procedural

/**
 * Several named operations done in the same order, one after another, in several runs. This is a
 * habit of more than one step. The order is the order they finished, as observed; a clock is not a
 * dependency graph, and nothing here claims one step caused the next.
 */
data class FormedSequence(
    val operations: List<String>,
    /** Distinct runs in which these ran consecutively, in this order. */
    val runs: Int,
    /** Of those runs, how many had every step complete without being failed or turned back. */
    val cleanRuns: Int,
    val lastSeenAtEpochMillis: Long,
    val offered: Boolean,
)

object HabitSequences {
    const val MIN_STEPS = 2

    /** The reference of a sequence of action habits an event recalled (`seq:<op>><op>...`), as `proc:<op>@<version>` is a single habit's. */
    const val REF_PREFIX = "seq:"

    fun refOf(operations: List<String>): String = REF_PREFIX + operations.joinToString(">")

    /** The operations a sequence reference names, in order, or null when [ref] is not one. */
    fun operationsOf(ref: String): List<String>? =
        if (!ref.startsWith(REF_PREFIX)) null
        else ref.removePrefix(REF_PREFIX).split('>').takeIf { it.size >= MIN_STEPS && it.all(String::isNotBlank) }
}
