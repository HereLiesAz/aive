package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AntagonistStage
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TakeoverApprover
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.queen.AntagonistReply
import com.hereliesaz.geministrator.queen.CollectiveVoice
import com.hereliesaz.geministrator.queen.antagonistCount
import com.hereliesaz.geministrator.queen.askQueenRules
import com.hereliesaz.geministrator.queen.residualLimits
import com.hereliesaz.geministrator.queen.casesPut
import com.hereliesaz.geministrator.queen.rolesSpokenFor
import com.hereliesaz.geministrator.queen.takeoverGateSeat
import com.hereliesaz.geministrator.queen.takeoverSpent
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
import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@Serializable
private data class ResidualTried(val settled: Int, val ended: Boolean)

@Serializable
private data class ResidualLook(
    val inFlight: Boolean, val waiting: Boolean, val tried: List<ResidualTried>, val settled: Int, val ended: Boolean,
)

private const val ANTAGONIST_VOICE = "Antagonist"
private const val QUEEN_VOICE = "Queen"

/** A change to the case one Antagonist is making against a role; both null when its case has ended. */
internal data class AttackChange(val seat: Int, val host: RoleDefinitionId?, val stage: AntagonistStage?)

/** A takeover the queen granted, waiting for the cycle to apply it. */
internal data class GrantedTakeover(val seat: Int, val host: RoleDefinitionId, val by: TakeoverApprover, val plea: String)

/** A case the queen sent up to the keeper, waiting for the cycle to open its gate. */
internal data class Escalation(val seat: Int, val host: RoleDefinitionId, val plea: String)

/** One look's review, waiting for the cycle, with the count of ended tasks it saw. */
internal data class LeftReview(val seat: Int, val reply: AntagonistReply, val final: Boolean, val settled: Int)

/** The plea the keeper is being shown: its gate, and the role by name. */
internal data class WaitingPlea(val gateId: String, val role: String)

/** Everything the Antagonists left for one run since the cycle last looked. */
internal data class AntagonistLeft(
    val reviews: List<LeftReview>,
    val takeovers: List<GrantedTakeover>,
    /** The seat of each case put to the queen. */
    val cases: List<Int>,
    val attacks: List<AttackChange>,
)

/**
 * What the Antagonists' background reviews have found, held until the runtime's own cycle applies it to the run under its lock.
 * The job never touches a run; it only leaves a result here. Nothing here is persisted: the run keeps what was applied.
 */
internal class AntagonistWatch {
    private val lock = Mutex()
    private val inFlight = mutableSetOf<String>()
    private val reviews = mutableMapOf<String, MutableList<LeftReview>>()
    private val takeovers = mutableMapOf<String, MutableList<GrantedTakeover>>()
    private val cases = mutableMapOf<String, MutableList<Int>>()
    private val escalations = mutableMapOf<String, MutableList<Escalation>>()
    private val watched = mutableMapOf<String, MutableSet<String>>()
    /** The latest change to each Antagonist's case, by seat. */
    private val attacks = mutableMapOf<String, MutableMap<Int, AttackChange>>()
    private val attempts = mutableMapOf<String, MutableSet<Pair<Int, Boolean>>>()

    /**
     * Starts a look at the run as it stands ([settled] task runs ended, [final] when it has ended), unless the queen's rule refuses
     * it: one is in flight, what the last one left has not been applied yet (the run would not show it), this very look has been
     * tried, or its tries are spent (`rust/crates/aive-queen`, `residual`).
     */
    suspend fun begin(runId: String, settled: Int, final: Boolean): Boolean = lock.withLock {
        val tried = attempts.getOrPut(runId) { mutableSetOf() }
        val may = askQueenRules<ResidualLook, Boolean>(
            "residual.beginLook",
            ResidualLook(runId in inFlight, waiting(runId), tried.map { ResidualTried(it.first, it.second) }, settled, final),
        )
        if (may) {
            tried += settled to final
            inFlight.add(runId)
        }
        may
    }
    /** Whether an Antagonist still has anything in progress or waiting to be applied for this run. */
    suspend fun hasWork(runId: String): Boolean = lock.withLock { runId in inFlight || waiting(runId) }
    private fun waiting(runId: String): Boolean =
        reviews[runId].orEmpty().isNotEmpty() || takeovers[runId].orEmpty().isNotEmpty() ||
            escalations[runId].orEmpty().isNotEmpty() || cases[runId].orEmpty().isNotEmpty() || attacks[runId].orEmpty().isNotEmpty()
    suspend fun end(runId: String) = lock.withLock { inFlight.remove(runId) }
    suspend fun leaveReview(runId: String, review: LeftReview) =
        lock.withLock { reviews.getOrPut(runId) { mutableListOf() }.add(review) }
    suspend fun leaveTakeover(runId: String, takeover: GrantedTakeover) =
        lock.withLock { takeovers.getOrPut(runId) { mutableListOf() }.add(takeover) }
    suspend fun leaveEscalation(runId: String, escalation: Escalation) =
        lock.withLock { escalations.getOrPut(runId) { mutableListOf() }.add(escalation) }
    suspend fun takeEscalations(runId: String): List<Escalation> = lock.withLock { escalations.remove(runId).orEmpty() }
    suspend fun watching(runId: String): Set<String> = lock.withLock { watched[runId].orEmpty().toSet() }
    suspend fun watch(runId: String, gateId: String) = lock.withLock { watched.getOrPut(runId) { mutableSetOf() }.add(gateId) }
    suspend fun unwatch(runId: String, gateId: String) = lock.withLock { watched[runId]?.remove(gateId) }
    suspend fun leaveAttack(runId: String, seat: Int, host: RoleDefinitionId, stage: AntagonistStage) =
        lock.withLock { attacks.getOrPut(runId) { mutableMapOf() }.put(seat, AttackChange(seat, host, stage)) }
    suspend fun leaveAttackEnded(runId: String, seat: Int) =
        lock.withLock { attacks.getOrPut(runId) { mutableMapOf() }.put(seat, AttackChange(seat, null, null)) }
    /** A case that has reached the queen: one of the few that Antagonist may put. */
    suspend fun leaveCase(runId: String, seat: Int) = lock.withLock { cases.getOrPut(runId) { mutableListOf() }.add(seat) }
    suspend fun take(runId: String): AntagonistLeft = lock.withLock {
        AntagonistLeft(
            reviews.remove(runId).orEmpty(), takeovers.remove(runId).orEmpty(), cases.remove(runId).orEmpty(),
            attacks.remove(runId)?.values?.toList().orEmpty(),
        )
    }
}

/**
 * The Antagonist's own work, unasked: apply what its reviews left, and start a review when new work has ended. Called in the cycle,
 * under the runtime's lock. Returns the state with the run it keeps; a failure leaves the state as it was.
 */
@OptIn(ExperimentalTime::class)
internal suspend fun ApplicationRuntime.antagonistWatchLocked(state: WorkflowRuntimeState, nowEpochMillis: Long): WorkflowRuntimeState {
    var run = state.run
    val left = antagonistWatch.take(run.id.value)
    for (review in left.reviews) run = withReview(run, review.reply, review.final, nowEpochMillis, review.seat, review.settled)
    // Cases ending or moving on first, so a role one Antagonist has let go of is free for another's grant in the same batch.
    for (change in left.attacks) {
        run = if (change.host == null || change.stage == null) withoutAttack(run, change.seat)
        else withAttack(run, change.host, change.stage, nowEpochMillis, change.seat)
    }
    for (granted in left.takeovers) {
        val host = run.roleSnapshot.firstOrNull { it.id == granted.host }
        run = grantTakeover(run, host, granted.by, granted.plea, nowEpochMillis, granted.seat) ?: run
    }
    if (left.cases.isNotEmpty()) run = run.copy(antagonistCases = run.antagonistCases + left.cases)
    run = TakeoverGates(persistence, antagonistWatch).apply(run, nowEpochMillis)
    // A case is only ever being made in a live run.
    if (run.status in setOf(
            com.hereliesaz.geministrator.domain.WorkflowRunStatus.Completed, com.hereliesaz.geministrator.domain.WorkflowRunStatus.Failed,
            com.hereliesaz.geministrator.domain.WorkflowRunStatus.Cancelled,
        )) run = withoutAttack(run)
    // What waits on the keeper in Messages: the plea's role by name, or nothing once it is decided.
    val gates = persistence.approvalGates.unresolved(run.id)
        .filter { it.kind == com.hereliesaz.geministrator.workflow.ApprovalGateKind.AntagonistTakeover }
    // The keeper is shown one at a time, the one [TakeoverGates.decide] would answer.
    val waiting = gates.firstOrNull()
    val plea = waiting?.let { gate ->
        val host = takeoverGateHost(gate.id.value, run.id.value)
        run.roleSnapshot.firstOrNull { it.id.value == host }?.let { WaitingPlea(gate.id.value, it.name) }
    }
    if (plea == null) takeoverPleas.remove(run.id.value) else takeoverPleas[run.id.value] = plea
    // A case with nobody making it and no keeper deciding it is over, however it came to be left: a refused escalation, or one a restart
    // interrupted. It is never left on the hive as a burrow nothing will end.
    if (run.antagonistAttacks.isNotEmpty() && !antagonistWatch.hasWork(run.id.value)) {
        // Watched gates too: a decision taken during this cycle is applied in the next, and the case stands until then.
        val held = (gates.map { it.id.value } + antagonistWatch.watching(run.id.value))
            .mapNotNull { takeoverGateSeat(it, run.id.value) }.toSet()
        for (attack in run.antagonistAttacks) if (attack.seat !in held) run = withoutAttack(run, attack.seat)
    }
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

/**
 * One look: each of the swarm's Antagonists in turn, so none goes after a role an earlier one has just gone after. [memory] gives each
 * call its cues and keeps the replies in the run's bank (docs/passive-memory-tag-audit.md).
 */
private suspend fun ApplicationRuntime.reviewRunAsAntagonist(run: WorkflowRun, final: Boolean, memory: com.hereliesaz.geministrator.memory.DirectChatMemory) {
    val (models, roles) = trainingModels()
    models ?: return
    val answers = models.voices[BuiltInRoles.Antagonist.id.value] ?: return
    val inEffect = rolesInEffect()
    // What this look has already decided, which the run does not carry until the cycle applies it.
    var seen = run
    for (seat in 0 until antagonistCount(run)) {
        val conversation = if (seat == 0) "antagonist:${run.id.value}" else "antagonist:${run.id.value}:$seat"
        val voice = memory.configuredVoice(answers, BuiltInRoles.Antagonist.id.value, conversation, inEffect)
        val queen = memory.configuredVoice(models.queen, BuiltInRoles.Orchestrator.id.value, conversation, inEffect)
        val spokenFor = rolesSpokenFor(seen, seat)
        val prompt = antagonistReviewPrompt(
            seen, roles, takeoverSpent(seen, seat), final, com.hereliesaz.geministrator.workflow.SessionActivityFeeds.Shared.feeds.value,
            spokenFor,
        )
        val opening = askWithin(voice, prompt, residualLimits.reviewTimeoutMillis, models.mayCall) ?: continue
        val reply = parseAntagonistReply(opening) ?: continue
        antagonistWatch.leaveReview(run.id.value, LeftReview(seat, reply, final, settledTaskCount(run)))
        val roleId = reply.takeoverRoleId ?: continue
        val host = seen.roleSnapshot.firstOrNull { it.id.value == roleId } ?: continue
        // The cap on cases is read from what the run recorded, so a restart does not give it more.
        if (takeoverRefusal(seen, host, seat) != null) continue
        seen = pleadForTakeover(seen, seat, host, opening, reply, voice, queen, models.mayCall)
    }
}

/**
 * One Antagonist's case against [host], from its audit to the queen's ruling. Returns [seen] with what it now holds, so the next
 * Antagonist of the same look is refused that role.
 */
private suspend fun ApplicationRuntime.pleadForTakeover(
    seen: WorkflowRun, seat: Int, host: com.hereliesaz.geministrator.domain.RoleDefinition, opening: String, reply: AntagonistReply,
    voice: com.hereliesaz.geministrator.queen.QueenModel, queen: com.hereliesaz.geministrator.queen.QueenModel, mayCall: () -> Boolean,
): WorkflowRun {
    val id = seen.id.value
    // It has chosen the agent to attack, and is writing its audit: it is at one of the connecting tissues of that creature.
    antagonistWatch.leaveAttack(id, seat, host.id, AntagonistStage.Auditing)
    var held = seen
    var sentToKeeper = false
    // What each side says goes to the chat as one argument, under the creature it is over.
    val argument = "takeover:$seat:${host.id.value}:${currentEpochMillis()}"
    fun said(speaker: com.hereliesaz.geministrator.domain.RoleDefinitionId, text: String) =
        com.hereliesaz.geministrator.workflow.ArgumentFeed.Shared.say(
            id, argument, com.hereliesaz.geministrator.workflow.ArgumentKind.Takeover, listOf(host.id.value), speaker.value, host.id.value, text,
        )
    try {
        val audit = askWithin(
            voice, antagonistAuditPrompt(seen, host, reply.findings, com.hereliesaz.geministrator.workflow.SessionActivityFeeds.Shared.feeds.value),
            residualLimits.reviewTimeoutMillis, mayCall,
        )?.trim()?.takeIf { it.isNotBlank() } ?: return seen
        said(BuiltInRoles.Antagonist.id, opening)
        said(BuiltInRoles.Antagonist.id, audit)
        val argued = reply.copy(case = com.hereliesaz.geministrator.control.ControlRedaction.scrub(audit).take(residualLimits.caseMaxChars))
        // The audit is made: the queen hears both sides, and it is burrowed into that tissue. It does not enter the creature yet.
        antagonistWatch.leaveAttack(id, seat, host.id, AntagonistStage.Assessing)
        antagonistWatch.leaveCase(id, seat)
        held = withAttack(seen.copy(antagonistCases = seen.antagonistCases + seat), host.id, AntagonistStage.Assessing, seen.updatedAtEpochMillis, seat)
        // Rhetoracracy: the case is put to the queen; she is persuaded or not as she reports it, and nobody scores it.
        val answer = answerCollectively(
            question = takeoverPleaQuestion(host.name, argued),
            history = "",
            specialists = listOf(CollectiveVoice(ANTAGONIST_VOICE, voice), CollectiveVoice(QUEEN_VOICE, queen)),
            facilitator = CollectiveVoice("Facilitator", queen),
            // Each side's own words; the facilitator's account of them is neither side's.
            recordContribution = { speaker, words ->
                when (speaker.role) {
                    ANTAGONIST_VOICE -> said(BuiltInRoles.Antagonist.id, words)
                    QUEEN_VOICE -> said(BuiltInRoles.Orchestrator.id, words)
                }
            },
            admit = { _, _ -> mayCall() },
            timeBudgetMillis = residualLimits.reviewTimeoutMillis,
        )
        // She decides whether it is hers or the keeper's; an unreadable or failed answer goes to the person, never to a grant.
        val escalate = askWithin(queen, queenEscalationPrompt(host.name, argued.case), residualLimits.reviewTimeoutMillis, mayCall)
            ?.also { said(BuiltInRoles.Orchestrator.id, it) }
            ?.let(::parseEscalation)
        when (takeoverRoute(queenPersuaded(answer, ANTAGONIST_VOICE, QUEEN_VOICE), escalate)) {
            TakeoverRoute.Grant -> antagonistWatch.leaveTakeover(id, GrantedTakeover(seat, host.id, TakeoverApprover.Queen, argued.case))
            TakeoverRoute.Keeper -> {
                antagonistWatch.leaveEscalation(id, Escalation(seat, host.id, argued.case))
                sentToKeeper = true
            }
            // Refused: the role is free for another to argue against.
            TakeoverRoute.Nothing -> held = withoutAttack(held, seat)
        }
        return held
    } finally {
        // Unless the keeper is deciding it, the case is over: the takeover (if granted) is applied first, and clears the rest.
        if (!sentToKeeper) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { antagonistWatch.leaveAttackEnded(id, seat) }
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
        for ((seat, hostId, plea) in watch.takeEscalations(run.id.value)) {
            val host = run.roleSnapshot.firstOrNull { it.id == hostId }
            // Not [takeoverRefusal]: a second case is counted by now, and it is that case the keeper is to decide.
            if (grantTakeover(run, host, TakeoverApprover.Keeper, plea, nowEpochMillis, seat) != null && host != null) {
                val id = antagonistTakeoverGateId(run.id.value, hostId.value, seat, casesPut(run, seat).coerceAtLeast(1))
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
        // A yes given and not yet applied when the app closed: the run still records the case it answers.
        for (attack in run.antagonistAttacks) {
            val id = antagonistTakeoverGateId(run.id.value, attack.hostRoleId.value, attack.seat, casesPut(run, attack.seat).coerceAtLeast(1))
            if (persistence.approvalGates.get(id)?.status == com.hereliesaz.geministrator.workflow.ApprovalGateStatus.Approved) {
                watch.watch(run.id.value, id.value)
            }
        }
        for (gateId in watch.watching(run.id.value)) {
            val gate = persistence.approvalGates.get(com.hereliesaz.geministrator.domain.ApprovalGateId(gateId)) ?: continue
            when (gate.status) {
                com.hereliesaz.geministrator.workflow.ApprovalGateStatus.Pending,
                com.hereliesaz.geministrator.workflow.ApprovalGateStatus.Applying -> Unit
                com.hereliesaz.geministrator.workflow.ApprovalGateStatus.Approved -> {
                    val host = takeoverGateHost(gateId, run.id.value)?.let { id -> next.roleSnapshot.firstOrNull { it.id.value == id } }
                    val seat = takeoverGateSeat(gateId, run.id.value) ?: 0
                    next = grantTakeover(next, host, TakeoverApprover.Keeper, gate.reason, nowEpochMillis, seat) ?: next
                    watch.unwatch(run.id.value, gateId)
                }
                com.hereliesaz.geministrator.workflow.ApprovalGateStatus.Rejected -> {
                    next = withoutAttack(next, takeoverGateSeat(gateId, run.id.value))
                    watch.unwatch(run.id.value, gateId)
                }
            }
        }
        return next
    }

    /**
     * The keeper's decision on the plea waiting for [run]: the one they were shown ([gateId]), or the first when none is named. False
     * when it no longer waits. The next [apply] acts on it.
     */
    suspend fun decide(run: WorkflowRun, approved: Boolean, nowEpochMillis: Long, gateId: String? = null): Boolean {
        val gate = persistence.approvalGates.unresolved(run.id)
            .filter { it.kind == com.hereliesaz.geministrator.workflow.ApprovalGateKind.AntagonistTakeover }
            .firstOrNull { gateId == null || it.id.value == gateId } ?: return false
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
internal suspend fun ApplicationRuntime.decideAntagonistTakeover(runId: String, approved: Boolean, gateId: String? = null): Boolean {
    val run = persistence.runs.get(com.hereliesaz.geministrator.domain.WorkflowRunId(runId)) ?: return false
    return TakeoverGates(persistence, antagonistWatch).decide(run, approved, Clock.System.now().toEpochMilliseconds(), gateId)
}
