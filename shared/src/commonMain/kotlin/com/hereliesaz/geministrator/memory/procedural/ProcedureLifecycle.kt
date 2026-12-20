package com.hereliesaz.geministrator.memory.procedural

import kotlinx.serialization.Serializable

/*
 * Version history and permission bounds for replay habits. These extend [ReplayHabit] and [HabitReplayLedger]; they
 * add no second store. There is no promotion ladder: it was retired, and the only gate on a habit is policy at run
 * time (docs/architecture/HABITS_AS_MEMORY.md, section 7). Old stored ledgers still carry `rung` and `ladderLog`
 * fields; they are ignored on load.
 */

@Serializable
enum class ReplayVersionCause { Regenerated, RolledBack }

/** A version that was replaced. Kept whole so a rollback can restore it exactly. */
@Serializable
data class ReplayVersionRecord(
    val version: Int,
    val template: ReplayTemplate,
    val approvedDigest: String? = null,
    val replacedAtEpochMillis: Long,
    val cause: ReplayVersionCause,
)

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
