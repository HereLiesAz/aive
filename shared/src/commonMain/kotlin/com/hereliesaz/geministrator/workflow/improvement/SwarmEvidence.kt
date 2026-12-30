package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.queen.askQueenRules
import com.hereliesaz.geministrator.share.RecallCount
import kotlinx.serialization.Serializable

/*
 * The evidence's rules (the windows, the counts, the bounds and every line of its text) are in Rust
 * (`rust/crates/aive-queen`, `review`); the app reads its history, its roles and its ledger for them.
 */

@Serializable
private data class EvidenceStep(
    val roleId: String?,
    val providerId: String?,
    val status: String,
    val attempt: Int,
    val tokens: Long,
    val costUsd: Double?,
)

@Serializable
private data class EvidenceRun(val workflowId: String, val status: String, val updatedAtEpochMillis: Long, val tasks: List<EvidenceStep>)

@Serializable
private data class EvidenceRole(val id: String, val name: String)

@Serializable
private data class EvidenceCycle(val atEpochMillis: Long, val metaNoChange: String?, val examined: Boolean)

@Serializable
private data class EvidenceProposal(
    val source: ImprovementSource,
    val status: ProposalStatus,
    val decidedAtEpochMillis: Long?,
    val kind: String,
    val target: String,
    val summary: String,
    val expectedEffect: String,
)

@Serializable
private data class EvidenceRecall(val now: List<RecallCount>, val before: List<RecallCount>)

@Serializable
private data class EvidenceAsk(
    val runs: List<EvidenceRun>,
    val roles: List<EvidenceRole>,
    val proposals: List<EvidenceProposal>,
    val cycles: List<EvidenceCycle>,
    val nowEpochMillis: Long,
    val loopDescription: String,
    val windowMillis: Long,
    val recall: EvidenceRecall?,
    val objective: String?,
)

/** What memory delivered to models in the window and in the one before it: aggregate counts, no memory text or ids. */
data class RecallEvidence(val now: List<RecallCount>, val before: List<RecallCount>)

/**
 * The Hall Monitor's evidence (docs/architecture/SELF_IMPROVEMENT.md §2): counts computed from the run
 * history on this device, for a window and the window before it, so a change can be seen; what the loop
 * adopted since its last cycle and what happened to the numbers after; and the loop as it is now. Pure and
 * deterministic: the same history gives the same text. It is plain text for the run's objective; names and
 * reasons from the history are bounded, and nothing in it is an instruction.
 */
object SwarmEvidence {
    const val DEFAULT_WINDOW_MILLIS = 7L * 24 * 3_600_000

    /**
     * The evidence as of [nowEpochMillis]. A null [recall] means the delivery records could not be read, which is said rather
     * than shown as no deliveries.
     */
    fun of(
        runs: List<WorkflowRun>,
        roles: Collection<RoleDefinition>,
        state: ImprovementState,
        nowEpochMillis: Long,
        loopDescription: String,
        windowMillis: Long = DEFAULT_WINDOW_MILLIS,
        recall: RecallEvidence? = null,
    ): String = ask(null, runs, roles, state, nowEpochMillis, loopDescription, windowMillis, recall)

    /** The improvement loop's objective: [objective] followed by the evidence ([of]). */
    internal fun objective(
        objective: String,
        runs: List<WorkflowRun>,
        roles: Collection<RoleDefinition>,
        state: ImprovementState,
        nowEpochMillis: Long,
        loopDescription: String,
        recall: RecallEvidence?,
    ): String = ask(objective, runs, roles, state, nowEpochMillis, loopDescription, DEFAULT_WINDOW_MILLIS, recall)

    private fun ask(
        objective: String?,
        runs: List<WorkflowRun>,
        roles: Collection<RoleDefinition>,
        state: ImprovementState,
        nowEpochMillis: Long,
        loopDescription: String,
        windowMillis: Long,
        recall: RecallEvidence?,
    ): String = askQueenRules(
        "review.evidence",
        EvidenceAsk(
            runs = runs.map { run ->
                EvidenceRun(
                    run.workflowDefinitionId.value,
                    run.status.name,
                    run.updatedAtEpochMillis,
                    run.taskRuns.values.map { task ->
                        EvidenceStep(
                            task.assignedRoleId?.value,
                            task.assignedProviderId?.value,
                            task.status.name,
                            task.attempt,
                            task.usage?.totalTokens ?: 0L,
                            task.usage?.costUsd,
                        )
                    },
                )
            },
            roles = roles.map { EvidenceRole(it.id.value, it.name) },
            proposals = state.proposals.map {
                EvidenceProposal(it.source, it.status, it.decidedAtEpochMillis, it.kind.label, it.target, it.summary, it.expectedEffect)
            },
            cycles = state.cycles.map {
                EvidenceCycle(it.atEpochMillis, it.metaNoChange, MetaNoChange.isExamination(it.metaNoChange))
            },
            nowEpochMillis = nowEpochMillis,
            loopDescription = loopDescription,
            windowMillis = windowMillis,
            recall = recall?.let { EvidenceRecall(it.now, it.before) },
            objective = objective,
        ),
    )
}
