package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.idTail
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.activeRoles
import com.hereliesaz.geministrator.domain.resolveRoleCollection
import com.hereliesaz.geministrator.persistence.RepositoryWorkflowEventSink
import com.hereliesaz.geministrator.queen.DISPUTE_CALL_MILLIS
import com.hereliesaz.geministrator.queen.Dispute
import com.hereliesaz.geministrator.queen.DisputeCaseCall
import com.hereliesaz.geministrator.queen.DisputeEffect
import com.hereliesaz.geministrator.queen.InvestigationRequest
import com.hereliesaz.geministrator.queen.askWithin
import com.hereliesaz.geministrator.queen.disputeCaseStep
import com.hereliesaz.geministrator.queen.disputeTestDefinition
import com.hereliesaz.geministrator.queen.disputeTestObjective
import com.hereliesaz.geministrator.queen.withFacts
import com.hereliesaz.geministrator.research.ResearchInvestigation
import com.hereliesaz.geministrator.template.LaunchRoles
import com.hereliesaz.geministrator.workflow.WorkflowDefinitionPreparer
import com.hereliesaz.geministrator.workflow.WorkflowLaunchService
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import com.hereliesaz.geministrator.queen.DisputeResolution
import com.hereliesaz.geministrator.queen.Disputant
import com.hereliesaz.geministrator.queen.InvestigationLauncher
import com.hereliesaz.geministrator.queen.QueenModel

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
        // The most rounds a dispute takes before the keeper has it; an adopted proposal or an agent queen may have changed it.
        val values = sourceRun?.let { EcologyValueBook.at(it.createdAtEpochMillis) } ?: EcologyValueBook.now()
        val rounds = values.disputeRounds ?: providerRegistry.decisionRules.rules().disputeRounds
        // Rotation: the party who has facilitated least leads this dispute; the choice is kept so the next one differs.
        val priorFacilitations = providerRegistry.facilitationStore.counts()
        val voiced = parties.map { it.id }.filter { it in voicesWithMemory }
        var state: JsonElement = JsonNull
        var text: String? = null
        var lines = emptyList<String>()
        var ended: DisputeResolution? = null
        // Her rules say what comes next (`aive-queen`, `dispute`); this only performs it.
        while (ended == null) {
            val step = disputeCaseStep(
                DisputeCaseCall(
                    runId, caseKey, dispute, parties, queenWithMemory != null, voiced, investigated, rounds,
                    priorFacilitations, testFacts != null, state, text, lines, dissentLog.all, values.disputeMinimumRounds,
                ),
            )
            state = step.state
            text = null
            lines = emptyList()
            for (effect in step.effects) when (effect) {
                is DisputeEffect.Ask -> text = askWithin(
                    effect.by?.let { voicesWithMemory.getValue(it) } ?: requireNotNull(queenWithMemory),
                    effect.prompt, DISPUTE_CALL_MILLIS, mayCall,
                )?.also { words ->
                    com.hereliesaz.geministrator.workflow.ArgumentFeed.Shared.say(
                        runId, "dispute:$caseKey", com.hereliesaz.geministrator.workflow.ArgumentKind.Dispute, parties.map { it.id },
                        effect.by ?: BuiltInRoles.Orchestrator.id.value, null, words,
                    )
                }
                is DisputeEffect.FileDissent -> dissentLog.file(effect.party, effect.objection, material = true)
                is DisputeEffect.ResolveDissent -> dissentLog.resolve(effect.id, byKeeper = false, acceptedByDissenter = true)
                is DisputeEffect.RecordFacilitation -> providerRegistry.facilitationStore.record(effect.party)
                DisputeEffect.SaveDissent -> providerRegistry.dissentStore.save(caseKey, dissentLog)
                is DisputeEffect.Launch -> text = try {
                    launcher?.launch(effect.request)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                is DisputeEffect.Notes -> rememberDisputeNotes(runId, effect.notes.map { it.note() })
                is DisputeEffect.Findings -> lines = findingsOf(effect.id)
                is DisputeEffect.Replicate -> recordReplication(effect)
                is DisputeEffect.ReadTest -> lines = testFacts?.invoke(effect.id).orEmpty()
                is DisputeEffect.NoteEnding -> noteDisputeEnding(caseKey, rounds, effect.resolution, runId)
                is DisputeEffect.RecordPersuasion -> effect.reports.forEach { providerRegistry.persuasionStore.record(it) }
                is DisputeEffect.Anchor ->
                    anchorNote(runId, caseKey, dispute.withFacts(effect.facts), effect.resolution)
                        ?.let { rememberDisputeNotes(runId, listOf(it)) }
                is DisputeEffect.Done -> ended = effect.resolution
                is DisputeEffect.Log, is DisputeEffect.Facilitator, is DisputeEffect.FacilitatorFallback,
                is DisputeEffect.Assessment, is DisputeEffect.Persuasion -> Unit
            }
        }
        checkNotNull(ended)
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

/**
 * Keeps what the findings did to each option a party had named before them beside the case, append-only and durable;
 * a failed replication is never dropped.
 */
private suspend fun ApplicationRuntime.recordReplication(replicated: DisputeEffect.Replicate) {
    runCatching {
        val store = providerRegistry.replicationStore
        val log = store.load()
        replicated.entries.forEach { log.record(replicated.claimId, replicated.by, it.result, it.note) }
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
        objective = disputeTestObjective(dispute),
        nowEpochMillis = now,
        taskRunIdFactory = { id -> TaskRunId("${testRunId.value}-${id.value}") },
        parentWorkflowRunIds = listOf(source.id),
    )
    // Evidence for a dispute of the run on show: it goes on in the background.
    startStored(testRunId, show = false)
    return testRunId.value
}
