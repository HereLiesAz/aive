package com.hereliesaz.geministrator.domain

import kotlinx.serialization.Serializable

/** Who was persuaded. The queen and the keeper are the only two who can be; nothing else approves a takeover. */
@Serializable
enum class TakeoverApprover { Queen, Keeper }

/**
 * The Antagonist acting as [hostRoleId] for the rest of one run. A fact about that run: the run holds at most one (one per hive),
 * and a rerun is a new run, so it starts without it. The role stays [hostRoleId] (its identity, authorities, tool ceiling and
 * task assignments are unchanged); only who acts for it changes, and only for work that has not started.
 */
@Serializable
data class RoleTakeover(
    val hostRoleId: RoleDefinitionId,
    val approvedBy: TakeoverApprover,
    /** The Antagonist's case, as it made it (redacted text kept for the record, not as evidence of anything). */
    val plea: String,
    val approvedAtEpochMillis: Long,
    /**
     * The most tokens the Antagonist may have spent in this run once it acts: what it had spent when it was granted plus the
     * remainder of the role's token budget then. Null when the role had no budget, so the Antagonist has none from it.
     */
    val antagonistTokenCeiling: Long? = null,
)

@Serializable
enum class AntagonistVerdict { Pass, Revise, Reject }

/**
 * One review the Antagonist made of a run on its own initiative, kept with the run. It records what the Antagonist said; the
 * system does not judge whether it, or the work it reviewed, was right. [settledTasks] is how many task runs had ended when it looked.
 */
@Serializable
data class AntagonistReviewRecord(
    val verdict: AntagonistVerdict,
    val findings: String,
    val settledTasks: Int,
    val final: Boolean,
    val atEpochMillis: Long,
)
