package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.HallMonitorPauseReviewState
import com.hereliesaz.geministrator.InboxEntryKind
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.inboxEntries
import com.hereliesaz.geministrator.inboxItemKeys
import com.hereliesaz.geministrator.spendStopInboxKey
import com.hereliesaz.geministrator.workflow.formatUsd
import kotlinx.serialization.Serializable

/**
 * Everything the queen says about [run] at [level]: pure, from what the run holds, so the same state
 * gives the same notes (it is derived on every publish and stored nowhere). Order: sentences on
 * existing rows, then the Nanny's relay, the queen's own "I noticed", the digest of waits, and the
 * one living status line last. A finished run gets its one finish note.
 */
fun queenUpdate(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    roles: Collection<RoleDefinition>,
    level: QueenLevel,
    review: HallMonitorPauseReviewState? = null,
    /** What she consulted before planning this run, if anything. */
    research: com.hereliesaz.geministrator.research.ResearchRecord? = null,
    /** What she found missing when this run was launched (see [missingForPlanning]); said once, with where to fix it. */
    missing: List<Missing> = emptyList(),
    /** What she says about disputes she could not settle herself (see [disputeNotes]); always said. */
    disputes: List<QueenNote> = emptyList(),
    /** Her suggestions still waiting on the keeper ([queenSuggestionNotes]); never while frozen, stopped or finished. */
    suggestions: List<QueenNote> = emptyList(),
    /** How long the swarm has stood still, from [stalledMinutes]; null when it has not. */
    stalledForMinutes: Int? = null,
    /** What the planner named as the signs that the hive is reached (see [HiveSigns]); empty means the default signs. */
    hiveSigns: List<HiveSign> = emptyList(),
    /** What the hive still needs created or obtained (see [Blockers]); said as what is missing, and it holds the hive from being reached. */
    blockers: List<Blocker> = emptyList(),
    /**
     * Quiet's one essential line: the "Done so far / what I am doing" status shows at Quiet too, so the queen is
     * never absent from a running swarm. Quiet keeps everything else quiet (no digest of waits, no slow notes). The line is
     * derived from the run, so it is the same single row, replaced whenever the swarm's state changes (it starts, a step
     * finishes or begins). Off by default so a caller that wants the plain Quiet set can still ask for it.
     */
    essentialStatus: Boolean = false,
    /** Her lines while she follows the keeper through the tutorial ([tutorialNotesAfter]); the progress line shows at Helpful only. */
    tutorial: List<QueenNote> = emptyList(),
): List<QueenNote> {
    // The notes her other rules make; where each goes, if anywhere, is decided with her own.
    val others: Map<String, List<QueenNote>> = mapOf(
        "tutorial" to tutorialNotesFor(tutorial, level),
        "missing" to missingNotes(run.id.value, missing, level),
        "blockers" to blockerNotes(run.id.value, definition, run, blockers),
        "disputes" to disputes,
        "tutorialFailures" to tutorialFailureNotes(definition, run),
        "lifecycle" to listOfNotNull(hiveLifecycleNote(definition, run)),
        "nanny" to nannyRelay(definition, run, review),
        "suggestions" to suggestions,
    )
    val asked = SignalsUpdate(
        swarm = signalsSwarm(definition, run, roles, signalsInboxSteps(definition, run)),
        scene = nannyScene(definition, run),
        level = level.name,
        essentialStatus = essentialStatus,
        stalledForMinutes = stalledForMinutes,
        research = research?.let { SignalsResearch(it.consulted.size, it.leads, it.skipped.map { skip -> skip.reason.name }) },
        spend = run.spendPause?.let {
            SignalsSpend(
                kind = it.kind.name,
                unknownCost = it.unknownCost,
                cap = formatUsd(it.capUsd),
                spent = formatUsd(it.spentUsd),
                pausedAt = it.pausedAtEpochMillis,
                key = spendStopInboxKey(run, it),
            )
        },
        hive = if (run.status == WorkflowRunStatus.Completed) signalsHive(definition, run, hiveSigns, blockers) else null,
        inboxCount = inboxItemKeys(run).size,
        given = others.mapValues { (_, notes) -> notes.map { SignalsGiven(it.voice.name, it.suggestion?.action?.name) } },
    )
    return askQueenRules<SignalsUpdate, List<SignalsPart>>("signals.update", asked).map { part ->
        part.note?.note() ?: others.getValue(requireNotNull(part.group))[part.index]
    }
}

@Serializable
private data class SignalsResearch(val consulted: Int, val leads: Int, val skipped: List<String>)

@Serializable
private data class SignalsSpend(
    val kind: String,
    val unknownCost: Boolean,
    val cap: String,
    val spent: String,
    val pausedAt: Long,
    val key: String,
)

/** What a completed run's record shows of the hive: its signs, where to look first, and the blockers still open. */
@Serializable
private data class SignalsHive(val unmet: Int, val total: Int, val look: String?, val openBlockers: List<String>)

@Serializable
private data class SignalsGiven(val voice: String, val action: String?)

@Serializable
private data class SignalsUpdate(
    val swarm: SignalsSwarm,
    val scene: NannyScene,
    val level: String,
    val essentialStatus: Boolean,
    val stalledForMinutes: Int?,
    val research: SignalsResearch?,
    val spend: SignalsSpend?,
    val hive: SignalsHive?,
    val inboxCount: Int,
    val given: Map<String, List<SignalsGiven>>,
)

@Serializable
private data class SignalsPart(val group: String?, val index: Int, val note: SignalsNote?)

private fun signalsHive(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    hiveSigns: List<HiveSign>,
    blockers: List<Blocker>,
): SignalsHive {
    val checks = checkHive(definition, run, hiveSigns)
    val unmet = checks.count { !it.met }
    val look = if (unmet > 0) firstUnmetStep(definition, run, checks) else null
    return SignalsHive(
        unmet = unmet,
        total = checks.size,
        look = look?.id?.value,
        openBlockers = Blockers.unmet(Blockers.resolved(blockers, definition, run)).map { it.id },
    )
}

/** The steps with each one's wait on the keeper: its Messages key and what kind of wait it is. */
private fun signalsInboxSteps(definition: WorkflowDefinition, run: WorkflowRun): List<SignalsStep> {
    val kinds: Map<String, InboxEntryKind> = inboxEntries(
        com.hereliesaz.geministrator.LiveWorkflowPresentation(
            project = com.hereliesaz.geministrator.domain.Project(run.projectId, "", createdAtEpochMillis = 0, updatedAtEpochMillis = 0),
            definition = definition, run = run, roles = emptyList(),
        ),
    ).distinctBy { it.taskId }.associate { it.taskId to it.kind }
    return definition.tasks.map { task ->
        signalsStep(task).copy(
            inboxKey = inboxItemKeys(run, task.id.value).firstOrNull(),
            inboxKind = kinds[task.id.value]?.name,
        )
    }
}

@Serializable
private data class SignalsDigest(val swarm: SignalsSwarm, val inboxCount: Int)

/**
 * What waits on the keeper, as one line: the count is the badge's own count ([inboxItemKeys]), and
 * it leads to the first wait. Null when nothing waits.
 */
internal fun waitsDigest(definition: WorkflowDefinition, run: WorkflowRun): QueenNote? =
    askQueenRules<SignalsDigest, SignalsNote?>(
        "signals.waitsDigest",
        SignalsDigest(
            signalsSwarm(definition, run, steps = signalsInboxSteps(definition, run)),
            inboxItemKeys(run).size,
        ),
    )?.note()
