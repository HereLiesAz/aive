package com.hereliesaz.geministrator.remote

import com.hereliesaz.geministrator.ApplicationRuntimeState
import com.hereliesaz.geministrator.ExternalWorkflowLaunchRequest
import com.hereliesaz.geministrator.LiveWorkflowPresentation
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.isTerminal
import com.hereliesaz.geministrator.events.WorkflowEvent
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * What one host of remote requests holds between a request's arrival and the runtime: the launches waiting for the runtime, how each
 * ended, and the status and events of the run now shown, which the host streams to watching clients. The host hands each launch back
 * through [complete] once it started or failed, and publishes the runtime's state ([publish]).
 *
 * The queue lives in memory only: it is lost with the process, holds at most [MAX_PENDING]
 * requests, and a request still queued [PENDING_TTL_MILLIS] after it arrived is dropped as expired
 * rather than launched long after the client asked. Every request ends in one [RemoteLaunchOutcome].
 *
 * While at least one client watches run events ([holdEventWatch]), the host also hands over the
 * shown run's timeline ([publishTimeline]), which becomes the ordered [runEvents] log.
 */
open class RemoteBridge(private val expiredMessage: String = EXPIRED_MESSAGE) {
    private val nextRequestId = AtomicLong(1)
    private val lock = Any()
    private val enqueuedAt = mutableMapOf<Long, Long>()
    private val pending = MutableStateFlow<List<ExternalWorkflowLaunchRequest>>(emptyList())
    private val status = MutableStateFlow<RemoteRunStatus?>(null)
    private val outcomeEvents = MutableSharedFlow<RemoteLaunchOutcome>(
        replay = MAX_PENDING,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private val shown = MutableStateFlow<LiveWorkflowPresentation?>(null)
    private val events = MutableStateFlow(RemoteRunEventLog.EMPTY)
    private val eventWatchCount = MutableStateFlow(0)

    /** Launch requests not yet handed to the runtime, oldest first. */
    val pendingLaunches: StateFlow<List<ExternalWorkflowLaunchRequest>> = pending.asStateFlow()

    /** The run the UI's runtime currently shows; null before any run is live. */
    val runStatus: StateFlow<RemoteRunStatus?> = status.asStateFlow()

    /** The typed, ordered events of the shown run, newest [RemoteRunEventLimits.RETAINED_EVENTS]. */
    val runEvents: StateFlow<RemoteRunEventLog> = events.asStateFlow()

    /** How many clients watch [runEvents]; the UI loads the run's timeline only while this is > 0. */
    val eventWatchers: StateFlow<Int> = eventWatchCount.asStateFlow()

    /** How queued launches ended; replays the most recent [MAX_PENDING] to new collectors. */
    val outcomes: SharedFlow<RemoteLaunchOutcome> = outcomeEvents.asSharedFlow()

    /** Queues a launch and returns its id, or null when [MAX_PENDING] requests are already waiting. */
    fun enqueue(
        projectName: String,
        objective: String,
        repository: RepositoryRef?,
        nowMillis: Long = System.currentTimeMillis(),
    ): Long? = synchronized(lock) {
        pruneExpiredLocked(nowMillis)
        if (pending.value.size >= MAX_PENDING) return@synchronized null
        val request = ExternalWorkflowLaunchRequest(nextRequestId.getAndIncrement(), projectName, objective, repository)
        enqueuedAt[request.requestId] = nowMillis
        pending.update { it + request }
        request.requestId
    }

    /** Ends [requestId]: started when [failure] is null, else failed with that reason. */
    fun complete(requestId: Long, failure: String?) {
        synchronized(lock) {
            if (enqueuedAt.remove(requestId) == null) return
            pending.update { queue -> queue.filterNot { it.requestId == requestId } }
            outcomeEvents.tryEmit(RemoteLaunchOutcome(requestId, started = failure == null, error = failure))
        }
    }

    /** Drops requests queued longer than [PENDING_TTL_MILLIS], reporting each as expired. */
    fun pruneExpired(nowMillis: Long = System.currentTimeMillis()) {
        synchronized(lock) { pruneExpiredLocked(nowMillis) }
    }

    /** The recorded outcome of [requestId], while it is among the most recent [MAX_PENDING]. */
    fun outcomeOf(requestId: Long): RemoteLaunchOutcome? = outcomes.replayCache.lastOrNull { it.requestId == requestId }

    private fun pruneExpiredLocked(nowMillis: Long) {
        val expired = enqueuedAt.filterValues { nowMillis - it >= PENDING_TTL_MILLIS }.keys
        if (expired.isEmpty()) return
        expired.forEach(enqueuedAt::remove)
        pending.update { queue -> queue.filterNot { it.requestId in expired } }
        expired.sorted().forEach {
            outcomeEvents.tryEmit(RemoteLaunchOutcome(it, started = false, error = expiredMessage))
        }
    }

    fun publish(state: ApplicationRuntimeState) {
        val live = state as? ApplicationRuntimeState.Live ?: return
        shown.value = live.presentation
        val run = live.presentation.run
        val tasks = run.taskRuns.values
        status.value = RemoteRunStatus(
            runId = run.id.value,
            objective = run.objective,
            status = run.status.name,
            tasksTotal = tasks.size,
            tasksDone = tasks.count { it.status.isTerminal() },
            progressMessage = tasks.lastOrNull { it.status == TaskRunStatus.Running }?.progressMessage,
        )
    }

    /**
     * The shown run's event [timeline], in order. A timeline of another run (the UI moved on
     * while it loaded) is ignored; the next state change brings the right one.
     */
    fun publishTimeline(timeline: List<WorkflowEvent>) {
        synchronized(lock) {
            val presentation = shown.value ?: return
            if (timeline.none { it.workflowRunId == presentation.run.id }) return
            events.value = events.value.advance(presentation.run, presentation.definition, timeline)
        }
    }

    /** Marks one client as watching [runEvents]; call the returned function, once, when it stops. */
    fun holdEventWatch(): () -> Unit {
        eventWatchCount.update { it + 1 }
        val released = AtomicBoolean(false)
        return { if (released.compareAndSet(false, true)) eventWatchCount.update { it - 1 } }
    }

    companion object {
        const val MAX_PENDING = 10
        const val PENDING_TTL_MILLIS = 60 * 60 * 1000L
        const val EXPIRED_MESSAGE = "The Aive was not opened within an hour, so the launch expired"
    }
}

/** How a queued launch ended: [started], or not with [error] saying why. */
data class RemoteLaunchOutcome(
    val requestId: Long,
    val started: Boolean,
    val error: String?,
)

data class RemoteRunStatus(
    val runId: String,
    val objective: String,
    val status: String,
    val tasksTotal: Int,
    val tasksDone: Int,
    val progressMessage: String?,
)

/** What a remote request can do; [RelayHostRouter] is tested against a fake of this. */
interface RemoteActions {
    /** Runs [prompt] headless; throws with a user-facing message when it cannot. */
    suspend fun prompt(prompt: String, providerId: String?, model: String?): String

    /**
     * Queues a workflow for the runtime and returns its launch id; throws
     * [IllegalArgumentException] with a user-facing message when the request is invalid, or
     * [IllegalStateException] when the queue is full.
     */
    fun launchWorkflow(projectName: String?, objective: String?, repositoryUrl: String?): Long
}

/** Validates a launch request, then queues it with [enqueue] (which returns null when full). */
fun queueRemoteLaunch(
    projectName: String?,
    objective: String?,
    repositoryUrl: String?,
    enqueue: (projectName: String, objective: String, repository: RepositoryRef?) -> Long?,
): Long {
    val cleanObjective = objective?.trim().orEmpty()
    val cleanProjectName = projectName?.trim().orEmpty()
    val url = repositoryUrl?.takeIf(String::isNotBlank)
    val repository = gitHubRepositoryRef(url)
    require(cleanObjective.isNotEmpty()) { "Objective is required" }
    require(cleanProjectName.isNotEmpty()) { "Project name is required" }
    require(url == null || repository != null) { "Only https://github.com/owner/name repositories are supported" }
    return enqueue(cleanProjectName, cleanObjective, repository)
        ?: error("${RemoteBridge.MAX_PENDING} launches are already waiting")
}

/** `https://github.com/owner/name[.git]` as a [RepositoryRef]; null for anything else. */
fun gitHubRepositoryRef(url: String?): RepositoryRef? {
    val match = Regex("""^https://github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\.git)?/?$""")
        .find(url?.trim().orEmpty()) ?: return null
    val (owner, name) = match.destructured
    return RepositoryRef(owner = owner, name = name, source = RepositorySource.GitHub, remoteUrl = "https://github.com/$owner/$name")
}
