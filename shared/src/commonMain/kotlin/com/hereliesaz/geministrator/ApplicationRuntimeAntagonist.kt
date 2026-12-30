package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AntagonistStage
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TakeoverApprover
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.queen.AntagonistReply
import com.hereliesaz.geministrator.queen.CollectiveVoice
import com.hereliesaz.geministrator.queen.MAX_TAKEOVER_PLEAS
import com.hereliesaz.geministrator.queen.TakeoverRoute
import com.hereliesaz.geministrator.queen.antagonistTakeoverGateId
import com.hereliesaz.geministrator.queen.parseEscalation
import com.hereliesaz.geministrator.queen.queenEscalationPrompt
import com.hereliesaz.geministrator.queen.takeoverGateHost
import com.hereliesaz.geministrator.queen.takeoverRoute
import com.hereliesaz.geministrator.queen.answerCollectively
import com.hereliesaz.geministrator.queen.antagonistReviewDue
import com.hereliesaz.geministrator.queen.settledTaskCount
import com.hereliesaz.geministrator.queen.antagonistAuditPrompt
import com.hereliesaz.geministrator.queen.antagonistReviewPrompt
import com.hereliesaz.geministrator.queen.askWithin
import com.hereliesaz.geministrator.queen.grantTakeover
import com.hereliesaz.geministrator.queen.parseAntagonistReply
import com.hereliesaz.geministrator.queen.queenPersuaded
import com.hereliesaz.geministrator.queen.takeoverPleaQuestion
import com.hereliesaz.geministrator.queen.takeoverRefusal
import com.hereliesaz.geministrator.queen.withAttack
import com.hereliesaz.geministrator.queen.withReview
import com.hereliesaz.geministrator.queen.withoutAttack
import com.hereliesaz.geministrator.workflow.WorkflowRuntimeState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

private const val REVIEW_TIMEOUT_MILLIS = 90_000L

/** The most looks at one run that are tried, whether or not they came to anything. */
private const val MAX_REVIEW_ATTEMPTS = 8
private const val ANTAGONIST_VOICE = "Antagonist"
private const val QUEEN_VOICE = "Queen"

/** A change to the case the Antagonist is making against a role; both null when the case has ended. */
internal data class AttackChange(val host: RoleDefinitionId?, val stage: AntagonistStage?)

/**
 * What the Antagonist's background reviews have found, held until the runtime's own cycle applies it to the run under its lock.
 * The job never touches a run; it only leaves a result here. Nothing here is persisted: the run keeps what was applied.
 */
internal class AntagonistWatch {
    private val lock = Mutex()
    private val inFlight = mutableSetOf<String>()
    private val reviews = mutableMapOf<String, MutableList<Pair<AntagonistReply, Boolean>>>()
    private val takeovers = mutableMapOf<String, Triple<RoleDefinitionId, TakeoverApprover, String>>()
    private val pleas = mutableMapOf<String, Int>()
    private val escalations = mutableMapOf<String, Pair<RoleDefinitionId, String>>()
    private val watched = mutableMapOf<String, MutableSet<String>>()
    private val attacks = mutableMapOf<String, AttackChange>()
    private val attempts = mutableMapOf<String, MutableSet<Pair<Int, Boolean>>>()

    /**
     * Starts a review of the run as it stands ([settled] task runs ended, [final] when it has ended), unless one is already in flight or this
     * very look has been tried: a review that records nothing (no model, a reply that is no review, a timeout) is not tried again until new
     * work has ended, so a failing model costs one call per look and never one a second. At most [MAX_REVIEW_ATTEMPTS] a run.
     */
    suspend fun begin(runId: String, settled: Int, final: Boolean): Boolean = lock.withLock {
        val tried = attempts.getOrPut(runId) { mutableSetOf() }
        if (runId in inFlight || (settled to final) in tried || tried.size >= MAX_REVIEW_ATTEMPTS) false
        else { tried += settled to final; inFlight.add(runId) }
    }
    /** Whether the Antagonist still has anything in progress or waiting to be applied for this run. */
    suspend fun hasWork(runId: String): Boolean = lock.withLock {
        runId in inFlight || reviews[runId].orEmpty().isNotEmpty() || runId in takeovers || runId in escalations || runId in attacks
    }
    suspend fun end(runId: String) = lock.withLock { inFlight.remove(runId) }
    suspend fun leaveReview(runId: String, reply: AntagonistReply, final: Boolean) =
        lock.withLock { reviews.getOrPut(runId) { mutableListOf() }.add(reply to final) }
    suspend fun leaveTakeover(runId: String, host: RoleDefinitionId, by: TakeoverApprover, plea: String) =
        lock.withLock { takeovers[runId] = Triple(host, by, plea) }
    suspend fun leaveEscalation(runId: String, host: RoleDefinitionId, plea: String) = lock.withLock { escalations[runId] = host to plea }
    suspend fun takeEscalation(runId: String) = lock.withLock { escalations.remove(runId) }
    suspend fun watching(runId: String): Set<String> = lock.withLock { watched[runId].orEmpty().toSet() }
    suspend fun watch(runId: String, gateId: String) = lock.withLock { watched.getOrPut(runId) { mutableSetOf() }.add(gateId) }
    suspend fun unwatch(runId: String, gateId: String) = lock.withLock { watched[runId]?.remove(gateId) }
    suspend fun leaveAttack(runId: String, host: RoleDefinitionId, stage: AntagonistStage) =
        lock.withLock { attacks[runId] = AttackChange(host, stage) }
    suspend fun leaveAttackEnded(runId: String) = lock.withLock { attacks[runId] = AttackChange(null, null) }
    suspend fun takeAttack(runId: String): AttackChange? = lock.withLock { attacks.remove(runId) }
    suspend fun plead(runId: String): Boolean = lock.withLock {
        val made = pleas[runId] ?: 0
        if (made >= MAX_TAKEOVER_PLEAS) false else true.also { pleas[runId] = made + 1 }
    }
    suspend fun take(runId: String) = lock.withLock { reviews.remove(runId).orEmpty() to takeovers.remove(runId) }
}

/**
 * The Antagonist's own work, unasked: apply what its reviews left, and start a review when new work has ended. Called in the cycle,
 * under the runtime's lock. Returns the state with the run it keeps; a failure leaves the state as it was.
 */
@OptIn(ExperimentalTime::class)
internal suspend fun ApplicationRuntime.antagonistWatchLocked(state: WorkflowRuntimeState, nowEpochMillis: Long): WorkflowRuntimeState {
    var run = state.run
    val (found, takeover) = antagonistWatch.take(run.id.value)
    for ((reply, final) in found) run = withReview(run, reply, final, nowEpochMillis)
    if (takeover != null) {
        val host = run.roleSnapshot.firstOrNull { it.id == takeover.first }
        run = grantTakeover(run, host, takeover.second, takeover.third, nowEpochMillis) ?: run
    }
    antagonistWatch.takeAttack(run.id.value)?.let { change ->
        run = if (change.host == null || change.stage == null) withoutAttack(run) else withAttack(run, change.host, change.stage, nowEpochMillis)
    }
    run = TakeoverGates(persistence, antagonistWatch).apply(run, nowEpochMillis)
    // A case is only ever being made in a live run.
    if (run.status in setOf(
            com.hereliesaz.geministrator.domain.WorkflowRunStatus.Completed, com.hereliesaz.geministrator.domain.WorkflowRunStatus.Failed,
            com.hereliesaz.geministrator.domain.WorkflowRunStatus.Cancelled,
        )) run = withoutAttack(run)
    // What waits on the keeper in Messages: the plea's role by name, or nothing once it is decided.
    val waiting = persistence.approvalGates.unresolved(run.id)
        .firstOrNull { it.kind == com.hereliesaz.geministrator.workflow.ApprovalGateKind.AntagonistTakeover }
    val waitingFor = waiting?.let { takeoverGateHost(it.id.value, run.id.value) }
        ?.let { id -> run.roleSnapshot.firstOrNull { it.id.value == id }?.name }
    if (waitingFor == null) takeoverPleas.remove(run.id.value) else takeoverPleas[run.id.value] = waitingFor
    // A case with nobody making it and no keeper deciding it is over, however it came to be left: a refused escalation, or one a restart
    // interrupted. It is never left on the hive as a burrow nothing will end.
    if (run.antagonistAttack != null && waiting == null && !antagonistWatch.hasWork(run.id.value)) run = withoutAttack(run)
    if (run !== state.run) persistence.runs.put(run)
    val settled = run.status == com.hereliesaz.geministrator.domain.WorkflowRunStatus.Completed ||
        run.status == com.hereliesaz.geministrator.domain.WorkflowRunStatus.Failed ||
        run.status == com.hereliesaz.geministrator.domain.WorkflowRunStatus.Cancelled
    if (antagonistReviewDue(run) && antagonistWatch.begin(run.id.value, settledTaskCount(run), settled)) {
        val snapshot = run
        launchQueenWork(run.id.value) {
            try {
                reviewRunAsAntagonist(snapshot, settled)
            } finally {
                antagonistWatch.end(snapshot.id.value)
            }
        }
    }
    return if (run === state.run) state else state.copy(run = run)
}

/** One review, and the plea if it asks and may. A missing model, an over-cap spend or a reply that says nothing it was asked for is simply no review. */
private suspend fun ApplicationRuntime.reviewRunAsAntagonist(run: WorkflowRun, final: Boolean) {
    val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(listOf(run.id.value), captureWorkflowId = run.id.value)
    try {
        reviewRunAsAntagonist(run, final, memory)
    } finally {
        memory.flushReplies()
    }
}

/** [memory] gives each call its cues and keeps the replies in the run's bank (docs/passive-memory-tag-audit.md). */
private suspend fun ApplicationRuntime.reviewRunAsAntagonist(run: WorkflowRun, final: Boolean, memory: com.hereliesaz.geministrator.memory.DirectChatMemory) {
    val (models, roles) = trainingModels()
    models ?: return
    val conversation = "antagonist:${run.id.value}"
    val inEffect = rolesInEffect()
    val voice = models.voices[BuiltInRoles.Antagonist.id.value]
        ?.let { memory.configuredVoice(it, BuiltInRoles.Antagonist.id.value, conversation, inEffect) } ?: return
    val queen = memory.configuredVoice(models.queen, BuiltInRoles.Orchestrator.id.value, conversation, inEffect)
    val refusal = run.takeover?.let { "This run already has its one takeover." }
    val prompt = antagonistReviewPrompt(run, roles, refusal, final, com.hereliesaz.geministrator.workflow.SessionActivityFeeds.Shared.feeds.value)
    val reply = askWithin(voice, prompt, REVIEW_TIMEOUT_MILLIS, models.mayCall)?.let(::parseAntagonistReply) ?: return
    antagonistWatch.leaveReview(run.id.value, reply, final)
    val roleId = reply.takeoverRoleId ?: return
    val host = run.roleSnapshot.firstOrNull { it.id.value == roleId }
    // The cap on pleas is read from what the run recorded, so a restart does not give it more.
    if (takeoverRefusal(run, host) != null || host == null || run.antagonistReviews.count { it.askedToTake != null } >= MAX_TAKEOVER_PLEAS ||
        !antagonistWatch.plead(run.id.value)) return
    // It has chosen the agent to attack, and is writing its audit: it is at one of the connecting tissues of that creature.
    antagonistWatch.leaveAttack(run.id.value, host.id, AntagonistStage.Auditing)
    var sentToKeeper = false
    try {
        val audit = askWithin(
            voice, antagonistAuditPrompt(run, host, reply.findings, com.hereliesaz.geministrator.workflow.SessionActivityFeeds.Shared.feeds.value),
            REVIEW_TIMEOUT_MILLIS, models.mayCall,
        )?.trim()?.takeIf { it.isNotBlank() } ?: return
        val argued = reply.copy(case = com.hereliesaz.geministrator.control.ControlRedaction.scrub(audit).take(1200))
        // The audit is made: the queen hears both sides, and it is burrowed into that tissue. It does not enter the creature yet.
        antagonistWatch.leaveAttack(run.id.value, host.id, AntagonistStage.Assessing)
        // Rhetoracracy: the case is put to the queen; she is persuaded or not as she reports it, and nobody scores it.
        val answer = answerCollectively(
            question = takeoverPleaQuestion(host.name, argued),
            history = "",
            specialists = listOf(CollectiveVoice(ANTAGONIST_VOICE, voice), CollectiveVoice(QUEEN_VOICE, queen)),
            facilitator = CollectiveVoice("Facilitator", queen),
            admit = { _, _ -> models.mayCall() },
            timeBudgetMillis = REVIEW_TIMEOUT_MILLIS,
        )
        // She decides whether it is hers or the keeper's; an unreadable or failed answer goes to the person, never to a grant.
        val escalate = askWithin(queen, queenEscalationPrompt(host.name, argued.case), REVIEW_TIMEOUT_MILLIS, models.mayCall)
            ?.let(::parseEscalation)
        when (takeoverRoute(queenPersuaded(answer, ANTAGONIST_VOICE, QUEEN_VOICE), escalate)) {
            TakeoverRoute.Grant -> antagonistWatch.leaveTakeover(run.id.value, host.id, TakeoverApprover.Queen, argued.case)
            TakeoverRoute.Keeper -> { antagonistWatch.leaveEscalation(run.id.value, host.id, argued.case); sentToKeeper = true }
            TakeoverRoute.Nothing -> Unit
        }
    } finally {
        // Unless the keeper is deciding it, the case is over: the takeover (if granted) is applied first, and clears the rest.
        if (!sentToKeeper) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { antagonistWatch.leaveAttackEnded(run.id.value) }
    }
}

/**
 * The keeper's gate for a plea the queen sent up: opened once (a human decision, never delegated), then watched until the keeper
 * decides. Approved, the takeover is granted with the keeper as the one persuaded; rejected, nothing is. Rediscovered from the
 * gate store each cycle, so a restart loses nothing.
 */
internal class TakeoverGates(
    private val persistence: com.hereliesaz.geministrator.persistence.WorkflowPersistence,
    private val watch: AntagonistWatch,
) {
    private val coordinator = com.hereliesaz.geministrator.workflow.ApprovalGateCoordinator(
        repository = persistence.approvalGates,
        eventSink = com.hereliesaz.geministrator.persistence.RepositoryWorkflowEventSink(persistence.events),
    )

    suspend fun apply(run: WorkflowRun, nowEpochMillis: Long): WorkflowRun {
        var next = run
        watch.takeEscalation(run.id.value)?.let { (hostId, plea) ->
            val host = run.roleSnapshot.firstOrNull { it.id == hostId }
            if (takeoverRefusal(run, host) == null && host != null) {
                val id = antagonistTakeoverGateId(run.id.value, hostId.value)
                coordinator.open(
                    id = id, workflowRunId = run.id, taskDefinitionId = null,
                    kind = com.hereliesaz.geministrator.workflow.ApprovalGateKind.AntagonistTakeover,
                    reason = "The Antagonist asks to take over ${host.name} for the rest of this run: ${plea.take(600)}",
                    requiresHuman = true, nowEpochMillis = nowEpochMillis,
                )
                watch.watch(run.id.value, id.value)
            }
        }
        persistence.approvalGates.unresolved(run.id)
            .filter { it.kind == com.hereliesaz.geministrator.workflow.ApprovalGateKind.AntagonistTakeover }
            .forEach { watch.watch(run.id.value, it.id.value) }
        for (gateId in watch.watching(run.id.value)) {
            val gate = persistence.approvalGates.get(com.hereliesaz.geministrator.domain.ApprovalGateId(gateId)) ?: continue
            when (gate.status) {
                com.hereliesaz.geministrator.workflow.ApprovalGateStatus.Pending,
                com.hereliesaz.geministrator.workflow.ApprovalGateStatus.Applying -> Unit
                com.hereliesaz.geministrator.workflow.ApprovalGateStatus.Approved -> {
                    val host = takeoverGateHost(gateId, run.id.value)?.let { id -> next.roleSnapshot.firstOrNull { it.id.value == id } }
                    next = grantTakeover(next, host, TakeoverApprover.Keeper, gate.reason, nowEpochMillis) ?: next
                    watch.unwatch(run.id.value, gateId)
                }
                com.hereliesaz.geministrator.workflow.ApprovalGateStatus.Rejected -> {
                    next = withoutAttack(next)
                    watch.unwatch(run.id.value, gateId)
                }
            }
        }
        return next
    }

    /** The keeper's decision on the plea waiting for [run]; false when none waits. The next [apply] acts on it. */
    suspend fun decide(run: WorkflowRun, approved: Boolean, nowEpochMillis: Long): Boolean {
        val gate = persistence.approvalGates.unresolved(run.id)
            .firstOrNull { it.kind == com.hereliesaz.geministrator.workflow.ApprovalGateKind.AntagonistTakeover } ?: return false
        coordinator.decide(
            id = gate.id, approved = approved, decidedByRoleId = null,
            note = if (approved) "Approved by you" else "Declined by you",
            nowEpochMillis = nowEpochMillis,
        )
        return true
    }
}

/** The keeper's decision on a takeover plea the queen sent up; false when the run has none waiting. The cycle applies it. */
@OptIn(ExperimentalTime::class)
internal suspend fun ApplicationRuntime.decideAntagonistTakeover(runId: String, approved: Boolean): Boolean {
    val run = persistence.runs.get(com.hereliesaz.geministrator.domain.WorkflowRunId(runId)) ?: return false
    return TakeoverGates(persistence, antagonistWatch).decide(run, approved, Clock.System.now().toEpochMilliseconds())
}
