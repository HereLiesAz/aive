package com.hereliesaz.geministrator.memory.procedural

/** A formed habit chosen for a task, with why it matched. Nothing here runs anything. */
data class HabitOffer(
    val habit: FormedHabit,
    /** The words of the habit's operation that the task also uses. */
    val matchedCues: List<String>,
)

/**
 * Picks the few formed habits worth putting in front of a model. The offer text is the native core's
 * ([habitOfferTextNatively], [describeHabitsNatively]). It does not score a habit as good or bad: a habit is
 * something the model may use or not.
 */
object HabitOffers {
    const val MAX_OFFERS = 3

    /** A habit's cue: the plain words of its operation, which are what a task would name (the native core's). */
    fun cuesOf(habit: FormedHabit): List<String> = cuesOf(habit.operation)

    fun cuesOf(operation: String): List<String> = habitCuesOfNatively(operation)

    /**
     * The offered habits whose cue appears in [objective], most matched first, then most used. At
     * most [MAX_OFFERS]. A habit still forming is never offered; an active override is shown wherever its cue
     * appears, even before the habit is offered (the native core's rule, [habitValuesSelectNatively]).
     */
    fun select(habits: List<FormedHabit>, objective: String): List<HabitOffer> = habitValuesSelectNatively(habits, objective)

    /** The sequences whose first step a task names, at most two (the native core's). */
    fun selectSequences(sequences: List<FormedSequence>, objective: String): List<FormedSequence> =
        habitValuesSelectSequencesNatively(sequences, objective)

    /**
     * What the habits add up to, as counts only, so the keeper can see whether the machinery is doing
     * anything and where it is not: nothing here ranks or scores a habit.
     */
    data class Stats(
        val habits: Int,
        val offered: Int,
        val uses: Int,
        val failedUses: Int,
        val flagsUsed: Int,
        val flagsHandled: Int,
        val flagsKeeper: Int,
        val openContrastsUnanswered: Int,
        val activeOverrides: Int,
        val superseded: Int,
        val sequences: Int,
    )

    fun stats(habits: List<FormedHabit>, sequences: List<FormedSequence> = emptyList()): Stats = habitStatsNatively(habits, sequences)
}
