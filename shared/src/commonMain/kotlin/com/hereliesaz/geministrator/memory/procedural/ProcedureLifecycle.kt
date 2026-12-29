package com.hereliesaz.geministrator.memory.procedural

import kotlinx.serialization.Serializable

/*
 * Version history and permission bounds for replay habits. These extend [ReplayHabit] and [HabitReplayLedger], whose
 * store keeps every version as a row of its own ([HabitReplayLedger.versions]). There is no promotion ladder: it was retired, and the only gate on a habit is policy at run
 * time (docs/architecture/HABITS_AS_MEMORY.md, section 7).
 */

@Serializable
enum class ReplayVersionCause { Regenerated, RolledBack }

/** A version that was replaced. Kept whole so a rollback can restore it exactly. */
@Serializable
data class ReplayVersionRecord(
    val version: Int,
    val template: ReplayTemplate,
    val replacedAtEpochMillis: Long,
    val cause: ReplayVersionCause,
)

/**
 * Bounds on what a habit may do. [maxSideEffect] is a ceiling and [allowedExecutorKinds] a whitelist: null restricts no
 * executor, and an empty one allows none. Bounds only narrow: [narrowedBy] returns the intersection, so
 * a proposal that is wider than the current bounds cannot replace them.
 */
@Serializable
data class ReplayPermissions(
    val maxSideEffect: ProcedureSideEffect = ProcedureSideEffect.Privileged,
    val allowedExecutorKinds: Set<String>? = null,
) {
    fun permits(sideEffect: ProcedureSideEffect, executorKind: String): Boolean =
        sideEffect.ordinal <= maxSideEffect.ordinal &&
            (allowedExecutorKinds == null || executorKind in allowedExecutorKinds)

    fun narrowedBy(other: ReplayPermissions): ReplayPermissions = ReplayPermissions(
        maxSideEffect = if (other.maxSideEffect.ordinal < maxSideEffect.ordinal) other.maxSideEffect else maxSideEffect,
        allowedExecutorKinds = when {
            allowedExecutorKinds == null -> other.allowedExecutorKinds
            other.allowedExecutorKinds == null -> allowedExecutorKinds
            else -> allowedExecutorKinds intersect other.allowedExecutorKinds
        },
    )
}
