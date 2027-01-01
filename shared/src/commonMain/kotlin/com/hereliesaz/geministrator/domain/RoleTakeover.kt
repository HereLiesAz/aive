package com.hereliesaz.geministrator.domain

import kotlinx.serialization.Serializable

/** Who was persuaded. The queen and the keeper are the only two who can be; nothing else approves a takeover. */
@Serializable
enum class TakeoverApprover { Queen, Keeper }

/**
 * An Antagonist acting as [hostRoleId] for the rest of one run. A fact about that run: a swarm has one Antagonist for every five
 * creatures unless the user sets another number (`antagonistCount`), each [seat] holds at most one takeover unless the user allows
 * more, no two take the same role, and a rerun is a new run, so it starts without them. Only the role's work that has not started passes, and it passes to the Antagonist itself:
 * the task run is assigned to the Antagonist's own id (it stays the Antagonist), with the role's authorities, capabilities, surfaces,
 * tool ceiling and provider, so it can do nothing the role could not. Work already begun never moves.
 */
@Serializable
data class RoleTakeover(
    val hostRoleId: RoleDefinitionId,
    val approvedBy: TakeoverApprover,
    /** The Antagonist's audit, scrubbed and kept for the record: its own words, not evidence of anything. */
    val plea: String,
    val approvedAtEpochMillis: Long,
    /**
     * The most tokens the Antagonist may have spent in this run once it acts: its own budget plus what was left of the role's budget
     * when this was granted (a further takeover by the same [seat] brings only the latter). Null when either has no budget, so the
     * Antagonist then spends under its own allowance as before.
     */
    val antagonistTokenCeiling: Long? = null,
    /**
     * What the role itself had spent in this run when the takeover was granted. Whatever the role's own already-running work spends
     * after that comes out of the Antagonist's ceiling, so the two together never spend more than the role's remainder plus the
     * Antagonist's own allowance.
     */
    val hostTokensSpentAtGrant: Long = 0L,
    /** Which of the swarm's Antagonists took it, from 0. */
    val seat: Int = 0,
)

/**
 * One look the Antagonist took at a run on its own initiative, kept with the run. It records what the Antagonist said and which role,
 * if any, it asked to act for; the system does not judge whether it, or the work it looked at, was right. [settledTasks] is how many
 * task runs had ended when it looked.
 */
@Serializable
data class AntagonistReviewRecord(
    val findings: String,
    val askedToTake: RoleDefinitionId?,
    val settledTasks: Int,
    val final: Boolean,
    val atEpochMillis: Long,
    /** Which of the swarm's Antagonists looked, from 0. */
    val seat: Int = 0,
)

/**
 * Where the Antagonist is in its case against one role, as the run records it. [Auditing]: it has chosen the role and is writing its
 * audit, attacking one of the connecting tissues attached to that role's creature. [Assessing]: the audit is made and the queen is
 * hearing both sides, the Antagonist burrowed into that tissue. It does not enter the creature until a takeover is accepted.
 */
@Serializable
enum class AntagonistStage { Auditing, Assessing }

@Serializable
data class AntagonistAttack(val hostRoleId: RoleDefinitionId, val stage: AntagonistStage, val sinceEpochMillis: Long, val seat: Int = 0)
