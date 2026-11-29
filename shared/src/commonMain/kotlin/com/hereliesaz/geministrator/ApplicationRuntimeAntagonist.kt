package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TakeoverApprover
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.queen.AntagonistReply
import com.hereliesaz.geministrator.queen.CollectiveVoice
import com.hereliesaz.geministrator.queen.MAX_TAKEOVER_PLEAS
import com.hereliesaz.geministrator.queen.answerCollectively
import com.hereliesaz.geministrator.queen.antagonistReviewDue
import com.hereliesaz.geministrator.queen.antagonistReviewPrompt
import com.hereliesaz.geministrator.queen.askWithin
import com.hereliesaz.geministrator.queen.grantTakeover
import com.hereliesaz.geministrator.queen.parseAntagonistReply
import com.hereliesaz.geministrator.queen.queenPersuaded
import com.hereliesaz.geministrator.queen.takeoverPleaQuestion
import com.hereliesaz.geministrator.queen.takeoverRefusal
import com.hereliesaz.geministrator.queen.withReview
import com.hereliesaz.geministrator.workflow.WorkflowRuntimeState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

private const val REVIEW_TIMEOUT_MILLIS = 90_000L
private const val ANTAGONIST_VOICE = "Antagonist"
private const val QUEEN_VOICE = "Queen"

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

    suspend fun begin(runId: String): Boolean = lock.withLock { inFlight.add(runId) }
    suspend fun end(runId: String) = lock.withLock { inFlight.remove(runId) }
    suspend fun leaveReview(runId: String, reply: AntagonistReply, final: Boolean) =
        lock.withLock { reviews.getOrPut(runId) { mutableListOf() }.add(reply to final) }
    suspend fun leaveTakeover(runId: String, host: RoleDefinitionId, by: TakeoverApprover, plea: String) =
        lock.withLock { takeovers[runId] = Triple(host, by, plea) }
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
    if (run !== state.run) persistence.runs.put(run)
    val settled = run.status == com.hereliesaz.geministrator.domain.WorkflowRunStatus.Completed ||
        run.status == com.hereliesaz.geministrator.domain.WorkflowRunStatus.Failed ||
        run.status == com.hereliesaz.geministrator.domain.WorkflowRunStatus.Cancelled
    if (antagonistReviewDue(run) && antagonistWatch.begin(run.id.value)) {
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
    val (models, roles) = trainingModels()
    models ?: return
    val voice = models.voices[BuiltInRoles.Antagonist.id.value] ?: return
    val refusal = run.takeover?.let { "This run already has its one takeover." }
    val prompt = antagonistReviewPrompt(run, roles, refusal, final, com.hereliesaz.geministrator.workflow.SessionActivityFeeds.Shared.feeds.value)
    val reply = askWithin(voice, prompt, REVIEW_TIMEOUT_MILLIS, models.mayCall)?.let(::parseAntagonistReply) ?: return
    antagonistWatch.leaveReview(run.id.value, reply, final)
    val roleId = reply.takeoverRoleId ?: return
    val host = run.roleSnapshot.firstOrNull { it.id.value == roleId }
    if (takeoverRefusal(run, host) != null || host == null || !antagonistWatch.plead(run.id.value)) return
    // Rhetoracracy: the case is put to the queen; she is persuaded or not as she reports it, and nobody scores it.
    val answer = answerCollectively(
        question = takeoverPleaQuestion(host.name, reply),
        history = "",
        specialists = listOf(CollectiveVoice(ANTAGONIST_VOICE, voice), CollectiveVoice(QUEEN_VOICE, models.queen)),
        facilitator = CollectiveVoice("Facilitator", models.queen),
        admit = { _, _ -> models.mayCall() },
        timeBudgetMillis = REVIEW_TIMEOUT_MILLIS,
    )
    if (queenPersuaded(answer, ANTAGONIST_VOICE, QUEEN_VOICE)) {
        antagonistWatch.leaveTakeover(run.id.value, host.id, TakeoverApprover.Queen, reply.case.ifBlank { reply.findings })
    }
}
