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

    /** Words every operation of a kind shares; matching on them would match everything. */
    private val genericWords = setOf(
        "github", "action", "deployment", "repository", "service", "nested", "workflow",
        "yml", "yaml", "script", "test", "runner",
    )

    private val splitter = Regex("[^A-Za-z0-9]+")

    private fun words(text: String): List<String> =
        text.lowercase().split(splitter).filter { it.length >= 2 }

    /** A habit's cue: the plain words of its operation, which are what a task would name. */
    fun cuesOf(habit: FormedHabit): List<String> = cuesOf(habit.operation)

    fun cuesOf(operation: String): List<String> =
        words(operation)
            .filter { it !in genericWords && !it.all(Char::isDigit) }
            .distinct()

    /**
     * The offered habits whose cue appears in [objective], most matched first, then most used. At
     * most [MAX_OFFERS]. A habit still forming is never offered.
     */
    fun select(habits: List<FormedHabit>, objective: String): List<HabitOffer> {
        val taskWords = words(objective).toSet()
        // An active override is shown wherever its cue appears, even before the habit is offered.
        return habits.filter { it.offered || it.activeOverride != null }
            .mapNotNull { habit ->
                val matched = cuesOf(habit).filter { it in taskWords }
                if (matched.isEmpty()) null else HabitOffer(habit, matched)
            }
            .sortedWith(
                compareByDescending<HabitOffer> { it.matchedCues.size }
                    .thenByDescending { it.habit.uses }
                    .thenBy { it.habit.operation },
            )
            .take(MAX_OFFERS)
    }

    /** The sequences whose first step a task names, at most two. */
    fun selectSequences(sequences: List<FormedSequence>, objective: String): List<FormedSequence> {
        val taskWords = words(objective).toSet()
        return sequences.filter { sequence -> cuesOf(sequence.operations.first()).any { it in taskWords } }.take(2)
    }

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

    fun stats(habits: List<FormedHabit>, sequences: List<FormedSequence> = emptyList()): Stats = Stats(
        habits = habits.size,
        offered = habits.count { it.offered },
        uses = habits.sumOf { it.uses },
        failedUses = habits.sumOf { it.failedUses },
        flagsUsed = habits.sumOf { it.flags.used },
        flagsHandled = habits.sumOf { it.flags.handled },
        flagsKeeper = habits.sumOf { it.flags.keeper },
        openContrastsUnanswered = habits.count { it.openContrasts.isNotEmpty() && it.lastDeliberation == null },
        activeOverrides = habits.count { it.activeOverride != null },
        superseded = habits.count { it.version > 1 },
        sequences = sequences.size,
    )
}
