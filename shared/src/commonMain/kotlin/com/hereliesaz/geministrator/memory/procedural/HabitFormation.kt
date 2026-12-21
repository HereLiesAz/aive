package com.hereliesaz.geministrator.memory.procedural

/**
 * When a habit forms and when a controlled pass counts. These are the keeper's decisions
 * (docs/architecture/HABITS_AS_MEMORY.md, section 9): a habit is offered at three uses, at low
 * strength, and an alternative to a habit consolidates after the same number of knowing passes,
 * because that alternative is just a new habit.
 */
data class HabitSettings(
    val offerAtUses: Int = 3,
    val controlledPassesToConsolidate: Int = 3,
) {
    init {
        require(offerAtUses >= 1 && controlledPassesToConsolidate >= 1)
    }
}

enum class HabitStrength {
    /** Seen, but not often enough to be offered. */
    Forming,

    /** Used often enough to be offered; the lowest strength that is. */
    Low,
}

/** One value a slot has taken, with how often and when. */
data class HabitSlotValue(
    val value: String,
    val count: Int,
    val firstSeenAtEpochMillis: Long,
    val lastSeenAtEpochMillis: Long,
)

/**
 * A slot of a habit: a configured value that varies across its uses. [values] is the slot's
 * register: every value it has taken, none ranked as correct, most used first.
 */
data class HabitSlot(
    val name: String,
    val type: ProcedureParameterType,
    val values: List<HabitSlotValue>,
)

/**
 * The flags written about a habit, counted by who wrote them, with the newest quoted. These are
 * counts and quotes, not a score: nothing divides them or ranks a habit by them.
 */
data class HabitFlags(
    val used: Int = 0,
    val handled: Int = 0,
    val keeper: Int = 0,
    val newest: List<ProcedureTraceFlag> = emptyList(),
) {
    val total: Int get() = used + handled + keeper

    companion object {
        const val NEWEST = 3
    }
}

/** A repository a habit has been used in, with how many uses were there. */
data class HabitEnvironment(val name: String, val uses: Int)

/**
 * A contrast within one habit: the same operation with the same configured values has both
 * completed and been failed or turned back. It is a fact, not a ruling; only a deliberation answers it.
 */
data class HabitContrast(
    /** The configured values the two sides share, as `name=value; ...`, or `(no values)`. */
    val signature: String,
    val completed: Int,
    val turnedBack: Int,
)

/**
 * An override on a habit: a written decision that its offer shows first, with what to do instead.
 * It informs and redirects; it never hides or blocks the habit, and the habit can still be chosen.
 */
data class HabitOverride(
    val author: String,
    val text: String,
    val alternative: String,
    val alternativeOperation: String?,
    val atEpochMillis: Long,
    /** Uses of the habit since the override: it was chosen anyway, or came up again. */
    val usesSince: Int,
    /** Uses of the alternative operation since the override, when it names one. */
    val alternativeUses: Int?,
    /** The alternative has become a habit of its own, so this override is history. */
    val retired: Boolean,
)

/**
 * What repeated runs of one named operation add up to. The frame is the named operation; the slots
 * are the fillers that varied. Nothing here judges: the counts are facts, and strength says only how
 * often the habit has been used. Every count is of the current version; what was done before a
 * superseding deliberation is [earlierUses], history.
 */
data class FormedHabit(
    val executorKind: String,
    val operation: String,
    /** Finished executions of the frame: completed plus failed. */
    val uses: Int,
    val completedUses: Int,
    val failedUses: Int,
    /**
     * Uses a different reviewing task approved since the last decline (all of them when there has been none): the
     * count a habit's eligibility reads. A decline restarts it from zero and never disqualifies for good.
     */
    val verifiedUses: Int,
    /** Uses a reviewing task turned back, over the whole current version. A fact; nothing disqualifies on it. */
    val rejectedUses: Int,
    val slots: List<HabitSlot>,
    val firstUsedAtEpochMillis: Long,
    val lastUsedAtEpochMillis: Long,
    val strength: HabitStrength,
    /** Of the newest [recentUses] uses (at most [HabitFormation.RECENT]), how many failed. */
    val recentUses: Int = 0,
    val recentFailedUses: Int = 0,
    val flags: HabitFlags = HabitFlags(),
    /** 1, plus one for each deliberation that superseded the habit. */
    val version: Int = 1,
    /** Uses from before the latest superseding deliberation: history, not counted above. */
    val earlierUses: Int = 0,
    /**
     * Contrasts among the uses since the last decline (all of them when there has been none) that no 'stands' decision
     * has answered. A decline restarts this too: a contrast between uses before it is [contrastsBeforeDecline].
     */
    val openContrasts: List<HabitContrast> = emptyList(),
    /** Contrasts that exist only among uses up to the last decline: history, shown as a fact, never blocking. */
    val contrastsBeforeDecline: List<HabitContrast> = emptyList(),
    /** The newest deliberation about this habit, of either outcome. */
    val lastDeliberation: ProcedureTraceDeliberation? = null,
    /** The newest override of the current version, if any, active or retired. */
    val habitOverride: HabitOverride? = null,
    /** Where the current version's uses were done, most used first. Empty if no receipt named one. */
    val environments: List<HabitEnvironment> = emptyList(),
    /** Approved uses from before the last decline: history, kept and shown, not counted in [verifiedUses]. */
    val verifiedUsesBeforeDecline: Int = 0,
    /** When the newest decline was recorded: a use turned back by a reviewer, or the keeper declining the habit's approval task. */
    val lastDeclineAtEpochMillis: Long? = null,
    /** Times the keeper declined the habit's approval task in the current version. */
    val keeperDeclines: Int = 0,
    /**
     * Completed uses since the last decline (all of them when there has been none). A habit made of an agent's own tool calls
     * ([ActionHabits]) has no reviewing task to verify a use, so this is the count its eligibility reads; a decline restarts it.
     */
    val usesSinceDecline: Int = 0,
) {
    val offered: Boolean get() = strength != HabitStrength.Forming

    /** An override that still stands and should be shown first. */
    val activeOverride: HabitOverride? get() = habitOverride?.takeUnless { it.retired }

    /** Uses no reviewing task has approved or turned back. */
    val unreviewedUses: Int get() = uses - verifiedUses - verifiedUsesBeforeDecline - rejectedUses
}

object HabitFormation {
    const val MAX_HABITS = 64

    /** The executor kind of a keeper-decline receipt: the approval task in front of a habit's step, declined. */
    const val KEEPER_DECLINE_KIND = "HumanApproval"

    /** How many of the newest uses make up a habit's recent outcomes. */
    const val RECENT = 3

    /** Most used first, then by name: the order the native formation returns habits in ([formHabitsNatively]). */
    internal val HABIT_ORDER: Comparator<FormedHabit> = compareByDescending<FormedHabit> { it.uses }.thenBy { it.operation }
}
