package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.HallMonitorRole
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.PolicyDecisionRecorded
import com.hereliesaz.geministrator.persistence.RepositoryWorkflowEventSink
import com.hereliesaz.geministrator.policy.PolicyEffect
import com.hereliesaz.geministrator.queen.AdoptionResult
import com.hereliesaz.geministrator.queen.TRAINING_OFFER_ID
import com.hereliesaz.geministrator.queen.TRAINING_REVIEW_ID
import com.hereliesaz.geministrator.queen.TrainingRoundCall
import com.hereliesaz.geministrator.queen.TrainingRoundEffect
import com.hereliesaz.geministrator.queen.TrainingRoundHeard
import com.hereliesaz.geministrator.queen.TrainingRunInfo
import com.hereliesaz.geministrator.queen.defaultTrainingLimits
import com.hereliesaz.geministrator.queen.exchangeOnRuling
import com.hereliesaz.geministrator.queen.reviewerFindings
import com.hereliesaz.geministrator.queen.tightenLimits
import com.hereliesaz.geministrator.queen.trainingAdoptedNote
import com.hereliesaz.geministrator.queen.trainingCarryForward
import com.hereliesaz.geministrator.queen.trainingDeliberated
import com.hereliesaz.geministrator.queen.trainingDisputants
import com.hereliesaz.geministrator.queen.trainingResults
import com.hereliesaz.geministrator.queen.trainingRoundStep
import com.hereliesaz.geministrator.queen.trainingRunInfo
import com.hereliesaz.geministrator.queen.trainingStepText
import com.hereliesaz.geministrator.workflow.WorkflowRuntimeState
import com.hereliesaz.geministrator.workflow.definitionFor
import com.hereliesaz.geministrator.workflow.isTerminal
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

// The training round driver. After a round's review is in, it reads the run, has the Nanny rule, the Antagonist challenge once,
// the Nanny answer once and, on a remaining disagreement, the queen settle the dispute (through raiseDispute, so both creatures
// must agree to her approach, her Source is the keeper's pin or automatic, and her calls are paced and held to the keeper's spend
// caps). Then it launches the next round, stops, or offers the keeper the specialist. The queen's job is the hive: the driver
// only reads and rules on the training swarm's own results, and the keeper's approval stays the only way to an adoption.
// What comes next at every point is her rules' to say (`aive-queen`, `training_loop`); this file only performs it.

/** Starts the driver for the training run [runId], off the cycle. The keeper's waiting is never counted against any creature. */
internal fun ApplicationRuntime.startTrainingDriver(runId: String, first: TrainingRoundHeard = TrainingRoundHeard.Start(runId)) {
    if (withPlatformLock(trainingDriven) { trainingDriven.add(runId) }) launchQueenWork(runId) { driveTrainingRound(runId, first) }
}

/** The code of the Story event that says a training run's specialist was put to the keeper: what a restart reads. */
private const val TRAINING_OFFERED_CODE = "queen.training.offered"

/** Drives again every training run a restart left unfinished; one already offered waits for the keeper's answer. */
internal suspend fun ApplicationRuntime.resumeTrainingRounds() {
    for (run in persistence.runsUpdatedSince(0)) {
        if (run.status.isTerminal()) continue
        val definition = persistence.definitionFor(run) ?: continue
        if (trainingRunInfo(definition) == null) continue
        val runId = run.id.value
        val offered = persistence.events.forRun(run.id).any { it is PolicyDecisionRecorded && it.code == TRAINING_OFFERED_CODE }
        if (offered) trainingOffered += runId
        startTrainingDriver(runId, TrainingRoundHeard.Resume(runId, offered))
    }
}

/** Records that [runId]'s specialist was put to the keeper, so the offer outlives the process. */
@OptIn(ExperimentalTime::class)
private suspend fun ApplicationRuntime.markTrainingOffered(runId: String) {
    trainingOffered += runId
    RepositoryWorkflowEventSink(persistence.events).append(
        PolicyDecisionRecorded(
            workflowRunId = WorkflowRunId(runId),
            effect = PolicyEffect.Allow,
            code = TRAINING_OFFERED_CODE,
            action = "offer",
            subjectType = "queen",
            resourceType = "specialist",
            reason = "The trained specialist was offered for adoption.",
            occurredAtEpochMillis = Clock.System.now().toEpochMilliseconds(),
        ),
    )
}

/**
 * Cancels the training run [runId] so its offer step can never be approved: through the live run when it is the active one,
 * else by cancelling the persisted run. True when the run has ended (now or already).
 */
@OptIn(ExperimentalTime::class)
internal suspend fun ApplicationRuntime.cancelTrainingRun(runId: String): Boolean {
    if (cancelActiveRun(WorkflowRunId(runId))) return true
    val run = persistence.runs.get(WorkflowRunId(runId)) ?: return false
    if (run.status.isTerminal()) return true
    val definition = persistence.definitionFor(run) ?: return false
    val project = persistence.projects.get(run.projectId) ?: return false
    return try {
        coordinator.cancel(project, definition, WorkflowRuntimeState(run), Clock.System.now().toEpochMilliseconds())
        true
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}

/** One round: rule, challenge, answer, settle, then refine, stop or offer. */
internal suspend fun ApplicationRuntime.driveTrainingRound(runId: String, first: TrainingRoundHeard) {
    var state: JsonElement = JsonNull
    var heard: TrainingRoundHeard? = first
    // What is held between steps: the run as last read for its review, what it trained for and the models that ruled.
    var reviewed: WorkflowRun? = null
    var trained: TrainingRunInfo? = null
    var models: DisputeModels? = null
    // A resumed round skips the review that sets these.
    if (first is TrainingRoundHeard.Resume) {
        reviewed = persistence.runs.get(WorkflowRunId(runId)) ?: return
        trained = trainingRunInfo(persistence.definitionFor(reviewed) ?: return) ?: return
    }
    while (heard != null) {
        val step = trainingRoundStep(TrainingRoundCall(state, heard))
        state = step.state
        heard = null
        for (effect in step.effects) when (effect) {
            TrainingRoundEffect.ReadReview -> {
                val run = persistence.runs.get(WorkflowRunId(runId))
                reviewed = run
                heard = TrainingRoundHeard.Review(
                    found = run != null,
                    reviewed = run != null && trainingStepText(run, TRAINING_REVIEW_ID) != null,
                    ended = run != null && run.status.isTerminal(),
                )
            }
            is TrainingRoundEffect.Wait -> delay(effect.millis)
            TrainingRoundEffect.Deliberate -> {
                val run = checkNotNull(reviewed)
                val definition = persistence.definitionFor(run) ?: return
                val info = trainingRunInfo(definition) ?: return
                trained = info
                val results = trainingResults(run)
                val findings = reviewerFindings(trainingStepText(run, TRAINING_REVIEW_ID).orEmpty())
                val values = EcologyValueBook.at(run.createdAtEpochMillis)
                val limits = tightenLimits(
                    defaultTrainingLimits(keeperHourlyCapUsd(), values.trainingRounds, values.trainingTasks), trainerLimitOf(run),
                )
                val (wired, configuredRoles) = trainingModels()
                models = wired
                val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(
                    listOf(run.id.value), captureWorkflowId = run.id.value,
                )
                val conversationId = "training-ruling:${run.id.value}"
                val exchange = try {
                    exchangeOnRuling(
                        results, findings, info.round, limits,
                        nanny = wired?.voices?.get(HallMonitorRole.id.value)?.let {
                            memory.configuredVoice(it, HallMonitorRole.id.value, conversationId, configuredRoles)
                        },
                        antagonist = wired?.voices?.get(BuiltInRoles.Antagonist.id.value)?.let {
                            memory.configuredVoice(it, BuiltInRoles.Antagonist.id.value, conversationId, configuredRoles)
                        },
                        mayCall = wired?.mayCall ?: { true },
                        said = { by, words ->
                            com.hereliesaz.geministrator.workflow.ArgumentFeed.Shared.say(
                                run.id.value, "ruling:${info.round}", com.hereliesaz.geministrator.workflow.ArgumentKind.Ruling,
                                listOf(info.round.toString()),
                                (if (by == "Nanny") HallMonitorRole.id else BuiltInRoles.Antagonist.id).value, null, words,
                            )
                        },
                    )
                } finally {
                    memory.flushReplies()
                }
                heard = trainingDeliberated(info.domain, info.round, limits, findings, results, exchange)
            }
            // The Nanny and the Antagonist are the two creatures in dispute; the same route as any dispute (notes for Messages included).
            is TrainingRoundEffect.Settle -> heard = TrainingRoundHeard.Settled(
                raiseDispute(
                    runId, effect.dispute, trainingDisputants(), models?.queen, models?.voices.orEmpty(),
                    launcher = null, investigated = effect.investigated, mayCall = models?.mayCall ?: { true },
                    caseKey = effect.caseKey,
                ),
            )
            is TrainingRoundEffect.Notes -> rememberDisputeNotes(runId, effect.notes.map { it.note(runId) })
            TrainingRoundEffect.MarkOffered -> markTrainingOffered(runId)
            TrainingRoundEffect.Republish -> republishState()
            TrainingRoundEffect.ReadOffer -> {
                val run = persistence.runs.get(WorkflowRunId(runId))
                val offer = run?.taskRuns?.values?.firstOrNull { it.taskDefinitionId.value == TRAINING_OFFER_ID }
                heard = TrainingRoundHeard.Offer(found = run != null, status = offer?.status?.name)
            }
            TrainingRoundEffect.Adopt -> {
                val info = checkNotNull(trained)
                val result = adoptTrainedSpecialist(runId, info.parentRoleId, info.domain)
                heard = TrainingRoundHeard.Adopted(result is AdoptionResult.Adopted)
            }
            TrainingRoundEffect.NoteAdopted -> rememberDisputeNotes(runId, listOf(trainingAdoptedNote(runId, checkNotNull(trained).domain)))
            TrainingRoundEffect.Cancel -> cancelTrainingRun(runId)
            is TrainingRoundEffect.Carry -> carryRound(runId, checkNotNull(trained), effect.reason, effect.findings)
            is TrainingRoundEffect.Launch -> {
                val info = checkNotNull(trained)
                launchTrainingSwarm(
                    sourceRunId = runId, domain = info.domain, parentRoleId = info.parentRoleId, round = effect.round,
                    findings = effect.findings, trainerLimit = trainerLimitOf(checkNotNull(reviewed)),
                    keeperSpendCapUsd = keeperHourlyCapUsd(),
                )
            }
        }
    }
}

private suspend fun ApplicationRuntime.carryRound(runId: String, info: TrainingRunInfo, reason: String?, findings: List<String>) {
    val run = persistence.runs.get(WorkflowRunId(runId)) ?: return
    val definition = persistence.definitionFor(run) ?: return
    carryEndedRunFindings(definition, run) { existing, now ->
        trainingCarryForward(runId, definition.id.value, info.domain, reason, findings, existing, now)
    }
}
