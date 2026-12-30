package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.idTail
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.activeRoles
import com.hereliesaz.geministrator.domain.resolveRoleCollection
import com.hereliesaz.geministrator.persistence.RepositoryWorkflowEventSink
import com.hereliesaz.geministrator.queen.Dispute
import com.hereliesaz.geministrator.queen.InvestigationRequest
import com.hereliesaz.geministrator.queen.disputeTestDefinition
import com.hereliesaz.geministrator.research.ResearchInvestigation
import com.hereliesaz.geministrator.template.LaunchRoles
import com.hereliesaz.geministrator.workflow.WorkflowDefinitionPreparer
import com.hereliesaz.geministrator.workflow.WorkflowLaunchService
import kotlinx.coroutines.flow.update
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import com.hereliesaz.geministrator.queen.DisputeOutcome
import com.hereliesaz.geministrator.queen.DisputeResolution
import com.hereliesaz.geministrator.queen.Disputant
import com.hereliesaz.geministrator.queen.Escalation
import com.hereliesaz.geministrator.queen.EscalationReason
import com.hereliesaz.geministrator.queen.InvestigationKind
import com.hereliesaz.geministrator.queen.InvestigationLauncher
import com.hereliesaz.geministrator.queen.QueenModel
import com.hereliesaz.geministrator.queen.withFindings
import com.hereliesaz.geministrator.queen.disputeNotes
import com.hereliesaz.geministrator.queen.settleWithAgreement

/**
 * The one place a dispute between two creatures is raised for the queen to settle. Called today from the cycle (see [ApplicationRuntime], the
 * Nanny and the Antagonist); any other pair of creatures goes through here too. No ruling, research or test starts until both [parties] agree to her stated approach (see
 * [settleWithAgreement]); what she says about it, or about handing it to the keeper, is kept for [runId] and shown in Messages.
 * An agreed investigation is handed to [launcher] (see [DisputeInvestigator]); with none, or when it cannot start one, the
 * keeper has it. A research that returns findings ([findingsOf]) makes them listed facts for the one ruling that follows;
 * a test runs as its own swarm, which the keeper can open and stop. [mayCall] is where the keeper's spend caps are checked before
 * a model call; the models should already be metered.
 */
internal suspend fun ApplicationRuntime.raiseDispute(
    runId: String,
    dispute: Dispute,
    parties: List<Disputant>,
    queenModel: QueenModel?,
    voices: Map<String, QueenModel>,
    launcher: InvestigationLauncher? = null,
    /** True when this dispute already had its one investigation: she may not commission another. */
    investigated: Boolean = false,
    /** The findings a research left under the id [launcher] returned; they become listed facts for one more ruling. */
    findingsOf: (String) -> List<String> = { emptyList() },
    mayCall: () -> Boolean = { true },
    /** Reads a started test swarm's results back as listed facts (see [readBackTestReport]); null when they cannot be read. */
    testFacts: (suspend (String) -> List<String>?)? = null,
    /** Stable host case key, distinct for each report or training dispute; never model-authored. */
    caseKey: String,
): DisputeResolution {
    val sourceRun = persistence.runs.get(WorkflowRunId(runId))
    val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(
        if (sourceRun != null) listOf(runId) else emptyList(),
        captureWorkflowId = sourceRun?.id?.value,
        captureStandalone = sourceRun == null,
    )
    val settling = DisputeInProgress(caseKey, runId, parties.mapTo(linkedSetOf()) { it.id })
    disputesInProgress.update { it + settling }
    return try {
        val roles = rolesInEffect()
        val conversationId = "dispute:$caseKey"
        val queenWithMemory = queenModel?.let {
            memory.configuredVoice(it, BuiltInRoles.Orchestrator.id.value, conversationId, roles)
        }
        val voicesWithMemory = voices.mapValues { (roleId, model) ->
            memory.configuredVoice(model, roleId, conversationId, roles)
        }
        val dissentLog = providerRegistry.dissentStore.load(caseKey)
        // The most rounds a dispute takes before the keeper has it; an adopted proposal may have changed it.
        val rounds = providerRegistry.decisionRules.rules().disputeRounds
        // Rotation: the party who has facilitated least leads this dispute; the choice is kept so the next one differs.
        var chosen: String? = null
        val persuaded = mutableListOf<com.hereliesaz.geministrator.queen.PersuasionReport>()
        val hear: (String, String, Int) -> Unit = { party, said, round -> persuaded += com.hereliesaz.geministrator.queen.PersuasionReport(caseKey, party, said, round) }
        var fallbackFrom: String? = null
        // What each party held before it heard the other or any findings: the claim an investigation then tests.
        val assessed = linkedMapOf<String, String>()
        var resolution = settleWithAgreement(dispute, parties, queenWithMemory, voicesWithMemory, allowInvestigation = !investigated, mayCall = mayCall, independentProposals = true, dissent = dissentLog, minimumRounds = DISPUTE_MINIMUM_ROUNDS, maximumRounds = rounds,
            priorFacilitations = providerRegistry.facilitationStore.counts(), onFacilitator = { chosen = it.facilitator }, facilitatorLeads = true,
            onPersuasion = hear, onFacilitatorFallback = { fallbackFrom = it }, onAssessment = { party, option -> assessed[party] = option })
        chosen?.let { providerRegistry.facilitationStore.record(it) }
        providerRegistry.dissentStore.save(caseKey, dissentLog)
        var investigationRunId: String? = null
        val agreed = resolution as? DisputeResolution.Agreed
        val request = (agreed?.outcome as? DisputeOutcome.Investigate)?.request
        if (agreed != null && request != null) {
            investigationRunId = try {
                launcher?.launch(request)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (investigationRunId == null) {
                resolution = DisputeResolution.Escalated(Escalation(EscalationReason.CannotInvestigate, agreed.approach, emptyList(), request.missingFact))
            }
        }
        rememberDisputeNotes(runId, disputeNotes(runId, dispute.question, parties, resolution, investigationRunId))
        val found = if (request?.kind == InvestigationKind.Research && investigationRunId != null) findingsOf(investigationRunId) else emptyList()
        if (found.isNotEmpty()) {
            // One investigation per dispute: the second pass may not commission another, and both disputants agree again.
            resolution = settleWithAgreement(dispute.withFindings(found), parties, queenWithMemory, voicesWithMemory, allowInvestigation = false, mayCall = mayCall, independentProposals = true, dissent = dissentLog, minimumRounds = DISPUTE_MINIMUM_ROUNDS, maximumRounds = rounds, onPersuasion = hear)
            recordReplication(caseKey, assessed, resolution, "research findings")
            providerRegistry.dissentStore.save(caseKey, dissentLog)
            rememberDisputeNotes(runId, disputeNotes(runId, dispute.question, parties, resolution, null))
        }
        var finalDispute = if (found.isNotEmpty()) dispute.withFindings(found) else dispute
        val testRun = investigationRunId
        if (request?.kind == InvestigationKind.Test && testRun != null && testFacts != null && resolution is DisputeResolution.Agreed) {
            val read = testFacts(testRun).orEmpty()
            if (read.isNotEmpty()) {
                // One more agreed ruling on what the test found; she may not commission another investigation.
                finalDispute = dispute.withFindings(read)
                resolution = settleWithAgreement(dispute.withFindings(read), parties, queenWithMemory, voicesWithMemory, allowInvestigation = false, mayCall = mayCall, independentProposals = true, dissent = dissentLog, minimumRounds = DISPUTE_MINIMUM_ROUNDS, maximumRounds = rounds, onPersuasion = hear)
                recordReplication(caseKey, assessed, resolution, "test findings")
                providerRegistry.dissentStore.save(caseKey, dissentLog)
                rememberDisputeNotes(runId, disputeNotes(runId, dispute.question, parties, resolution, null))
            }
        }
        noteDisputeEnding(caseKey, rounds, resolution, runId)
        persuaded.forEach { providerRegistry.persuasionStore.record(it) }
        rememberDisputeNotes(runId, listOfNotNull(
            com.hereliesaz.geministrator.queen.persuasionNote(runId, caseKey, persuaded),
            fallbackFrom?.let { id -> com.hereliesaz.geministrator.queen.facilitatorFallbackNote(runId, caseKey, parties.firstOrNull { it.id == id }?.name ?: id) },
        ))
        anchorNote(runId, caseKey, finalDispute, resolution)?.let { rememberDisputeNotes(runId, listOf(it)) }
        resolution
    } finally {
        disputesInProgress.update { it - settling }
        memory.flushReplies()
    }
}

/** The advisory anchor note for an agreed ruling that cited facts, or null (nothing cited, not agreed, or the evidence book unreadable). */
private suspend fun ApplicationRuntime.anchorNote(runId: String, caseKey: String, dispute: Dispute, resolution: DisputeResolution): com.hereliesaz.geministrator.queen.QueenNote? {
    if (resolution !is DisputeResolution.Agreed) return null
    val book = runCatching { collectiveEvidence.snapshot() }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else return null }
    return com.hereliesaz.geministrator.queen.anchorNoteFor(runId, caseKey, dispute, resolution, book)
}

/** Convergence pacing for disputes: agreement does not close before this many exchange rounds (the guard also needs every assessment revealed). Must not exceed the rounds allowed ([com.hereliesaz.geministrator.queen.DecisionRules]). */
internal const val DISPUTE_MINIMUM_ROUNDS = 2

/**
 * Keeps what the findings did to each option a party had named before them ([assessed]) beside the case, append-only and durable;
 * a failed replication is never dropped. A party that named no option made no claim to test.
 */
private suspend fun ApplicationRuntime.recordReplication(caseKey: String, assessed: Map<String, String>, ruling: DisputeResolution, by: String) {
    if (assessed.isEmpty()) return
    runCatching {
        val store = providerRegistry.replicationStore
        val log = store.load()
        assessed.forEach { (party, option) ->
            log.record("dispute:$caseKey", by, com.hereliesaz.geministrator.queen.replicationOf(option, ruling), "$party first held $option")
        }
        store.save(log)
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
}

/**
 * Keeps how the dispute ended. When disputes keep ending without agreement, a change to how many rounds they get is put in the
 * improvement list, for the keeper to adopt, dismiss or put back.
 */
private suspend fun ApplicationRuntime.noteDisputeEnding(caseKey: String, rounds: Int, resolution: DisputeResolution, runId: String) {
    runCatching {
        val ending = com.hereliesaz.geministrator.queen.disputeEnding(caseKey, rounds, resolution) ?: return@runCatching
        val rules = providerRegistry.decisionRules.recordEnding(ending)
        val ledger = queenLedger ?: return@runCatching
        val proposal = com.hereliesaz.geministrator.queen.decisionRuleProposal(rules, ledger.state().proposals, runId, currentEpochMillis()) ?: return@runCatching
        ledger.merge { state -> if (state.proposals.any { it.id == proposal.id }) state else state.copy(proposals = state.proposals + proposal) }
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
}

/** Every record of something checked again: what parties held before findings came in, then tests run again on the same commit. */
internal suspend fun ApplicationRuntime.replicationRecords(): List<com.hereliesaz.geministrator.queen.Replication> =
    providerRegistry.replicationStore.load().all + com.hereliesaz.geministrator.queen.testReplications(collectiveEvidence.snapshot())

/** How long a finished test report is waited for, and how often it is looked for. The keeper's own waiting is not counted against any creature. */
private const val TEST_READ_BACK_POLLS = 120
private const val TEST_READ_BACK_POLL_MILLIS = 5_000L

/**
 * The results of the test swarm [testRunId] as listed facts, once its Reviewer report is complete ([testReportFacts]); empty when the
 * run ended without one, null when it is still not complete after about ten minutes (the keeper still has the run to open). The
 * test run goes on by itself beside the others; this only reads it.
 */
internal suspend fun ApplicationRuntime.readBackTestReport(testRunId: String): List<String>? {
    repeat(TEST_READ_BACK_POLLS) {
        val run = persistence.runs.get(WorkflowRunId(testRunId)) ?: return null
        com.hereliesaz.geministrator.queen.testReportFacts(run)?.let { return it }
        kotlinx.coroutines.delay(TEST_READ_BACK_POLL_MILLIS)
    }
    return null
}

/**
 * Her own model, the voice of each creature that may be in a dispute (by role id), and the research she may commission. Until
 * the app gives the runtime one ([ApplicationRuntime.disputeModels]) she is away: a dispute then goes to the keeper in Messages.
 * [mayCall] is where the keeper's spend caps are checked before a model call.
 */
class DisputeModels(
    val queen: QueenModel,
    val voices: Map<String, QueenModel> = emptyMap(),
    val research: ResearchInvestigation? = null,
    val mayCall: () -> Boolean = { true },
)

/**
 * The Test investigation: a small swarm of generic Planner and Reviewer creatures that tries each safe disputed option on a
 * small generated task and reports how each did ([disputeTestDefinition]). It is a normal persisted run, so the keeper's spend
 * caps and each creature's time allowance apply, and the keeper can open it and stop it. Launched from the project of [runId],
 * Manual integration, evidence only. Returns the new run's id, or null when it cannot start (no such run or project, a missing
 * Planner or Reviewer, fewer than two safe options, or a launch that fails).
 */
@OptIn(ExperimentalTime::class)
internal suspend fun ApplicationRuntime.launchDisputeTestSwarm(runId: String, dispute: Dispute, request: InvestigationRequest): String? {
    val source = persistence.runs.get(WorkflowRunId(runId)) ?: return null
    val project = persistence.projects.get(source.projectId) ?: return null
    // As in every launch: the run uses the generation the keeper selected, and the stored roles stay as they are.
    val storedRoles = activeRoles(resolveRoleCollection(persistence.roles.all()))
    val roles = LaunchRoles.resolve(storedRoles).filter { it.enabled }
    val planner = roles.firstOrNull { it.id == BuiltInRoles.Planner.id } ?: return null
    val reviewer = roles.firstOrNull { it.id == BuiltInRoles.Reviewer.id } ?: return null
    val now = Clock.System.now().toEpochMilliseconds()
    val definitionId = WorkflowDefinitionId("dispute-test-$now-${idTail()}")
    val definition = disputeTestDefinition(definitionId, dispute, request, planner, reviewer) ?: return null
    val testRunId = WorkflowRunId("dispute-test-run-$now-${idTail()}")
    val testRoles = listOf(planner, reviewer)
    WorkflowLaunchService(
        preparer = WorkflowDefinitionPreparer(providerRegistry, testRoles),
        persistence = persistence,
        eventSink = RepositoryWorkflowEventSink(persistence.events),
        roles = testRoles,
        rolesToPersist = storedRoles.filter { it.id == planner.id || it.id == reviewer.id },
    ).launch(
        project = project,
        definition = definition,
        workflowRunId = testRunId,
        objective = "Try the disputed options and report how each did: ${dispute.question.replace('\n', ' ').trim().take(200)}",
        nowEpochMillis = now,
        taskRunIdFactory = { id -> TaskRunId("${testRunId.value}-${id.value}") },
        parentWorkflowRunIds = listOf(source.id),
    )
    // Evidence for a dispute of the run on show: it goes on in the background.
    startStored(testRunId, show = false)
    return testRunId.value
}
