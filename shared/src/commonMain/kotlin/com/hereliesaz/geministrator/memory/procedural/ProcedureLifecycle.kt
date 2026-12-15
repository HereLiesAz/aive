package com.hereliesaz.geministrator.memory.procedural

import kotlinx.serialization.Serializable

/*
 * The promotion ladder, version history and permission bounds for replay habits. These extend
 * [ReplayHabit] and [HabitReplayLedger]; they add no second store. Nothing here executes anything:
 * the planner still requires `approved && Active`, and a demotion quarantines, so a failing habit
 * stops replaying and goes back to deliberation until the Keeper acts.
 */

/** Deliberation -> experience -> procedure -> habit -> reflex. */
@Serializable
enum class PromotionRung { Deliberation, Experience, Procedure, Habit, Reflex;

    fun coerceAtMost(max: PromotionRung): PromotionRung = if (ordinal > max.ordinal) max else this
}

@Serializable
enum class ReplayVersionCause { Regenerated, RolledBack }

/** A version that was replaced. Kept whole so a rollback can restore it exactly. */
@Serializable
data class ReplayVersionRecord(
    val version: Int,
    val template: ReplayTemplate,
    val approvedDigest: String?,
    val replacedAtEpochMillis: Long,
    val cause: ReplayVersionCause,
)

@Serializable
data class LadderEvent(val atEpochMillis: Long, val from: PromotionRung, val to: PromotionRung, val reason: String)

internal fun List<LadderEvent>.plusBounded(event: LadderEvent): List<LadderEvent> = (this + event).takeLast(32)

/**
 * Bounds on what a habit may do. [maxSideEffect] is a ceiling and [allowedExecutorKinds] (empty means
 * no executor restriction) a whitelist. Bounds only narrow: [narrowedBy] returns the intersection, so
 * a proposal that is wider than the current bounds cannot replace them.
 */
@Serializable
data class ReplayPermissions(
    val maxSideEffect: ProcedureSideEffect = ProcedureSideEffect.Privileged,
    val allowedExecutorKinds: Set<String> = emptySet(),
) {
    fun permits(sideEffect: ProcedureSideEffect, executorKind: String): Boolean =
        sideEffect.ordinal <= maxSideEffect.ordinal &&
            (allowedExecutorKinds.isEmpty() || executorKind in allowedExecutorKinds)

    fun narrowedBy(other: ReplayPermissions): ReplayPermissions = ReplayPermissions(
        maxSideEffect = if (other.maxSideEffect.ordinal < maxSideEffect.ordinal) other.maxSideEffect else maxSideEffect,
        allowedExecutorKinds = when {
            allowedExecutorKinds.isEmpty() -> other.allowedExecutorKinds
            other.allowedExecutorKinds.isEmpty() -> allowedExecutorKinds
            else -> allowedExecutorKinds intersect other.allowedExecutorKinds
        },
    )
}

object PromotionLadder {
    /** The next rung if the gates for it are met, else null (see [refusal]). */
    fun next(habit: ReplayHabit): PromotionRung? {
        if (habit.status != ReplayStatus.Active) return null
        val target = PromotionRung.entries.getOrNull(habit.rung.ordinal + 1) ?: return null
        return target.takeIf { refusalFor(habit, it) == null }
    }

    fun refusal(habit: ReplayHabit): String {
        if (habit.status != ReplayStatus.Active) return "set aside (${habit.status.name.lowercase()}); the Keeper must reinstate it first"
        val target = PromotionRung.entries.getOrNull(habit.rung.ordinal + 1) ?: return "already at the top rung"
        return refusalFor(habit, target) ?: "none"
    }

    private fun refusalFor(habit: ReplayHabit, target: PromotionRung): String? = when {
        target >= PromotionRung.Habit && !habit.approved -> "the Keeper has not approved this version"
        target == PromotionRung.Reflex &&
            (habit.permissions?.maxSideEffect != ProcedureSideEffect.ReadOnly) -> "a reflex must be bounded to read-only"
        else -> null
    }
}
