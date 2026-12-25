package com.hereliesaz.geministrator.hostbridge

import com.hereliesaz.geministrator.control.ControlErrorCode
import com.hereliesaz.geministrator.control.ControlException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class SessionState(val wire: String) {
    /** Joined and waiting for the person to answer in the app. Gets no work. */
    Waiting("waiting_for_you"),
    Active("active"),
    Left("left"),
    /** The person removed it. Its id cannot join again. */
    Revoked("removed"),
    /** The person said no. Its id cannot join again. */
    Declined("declined"),
    /** It stopped answering. */
    TimedOut("timed_out"),
}

/** One provider session (a Claude Code, Codex or Gemini window, say) that asked to work as a role. [key] is shown to the host once and never listed. */
data class ExternalSession(
    val id: String,
    val key: String,
    val hostLabel: String,
    val hostKind: String,
    val roleId: String,
    val roleName: String,
    val state: SessionState,
    val askedAt: Long,
    val lastSeenAt: Long,
    val approvedAt: Long? = null,
    val joinRequestId: String,
    val tasksTaken: Int = 0,
    val resultsSent: Int = 0,
    /** Plain words about a role kit attached into the person's own checkout for this session, or null. */
    val kitAttachment: String? = null,
)

/** A piece of material given to the session with a task; [untrusted] is set for anything that came from outside the person's own writing. */
data class OfferContext(val label: String, val text: String, val untrusted: Boolean)

enum class OfferState { Queued, Claimed, Done, Cancelled }

/** Where the app applies the changes a session submits for a step that writes a repository: the repository's name, the app's own branch and the commit it is based on. */
data class RepoWriteInfo(val repositoryName: String, val branch: String, val baseCommit: String)

/** A step the engine assigned to a role, waiting for a session of that role to take it. */
data class TaskOffer(
    val offerId: String,
    val roleId: String,
    val title: String,
    val objective: String,
    val roleInstructions: String,
    val acceptance: List<String>,
    val context: List<OfferContext>,
    val offeredAt: Long,
    val state: OfferState = OfferState.Queued,
    val claimedBy: String? = null,
    val claimedAt: Long? = null,
    /** How many times it was handed out; a second hand-out is the last. */
    val attempts: Int = 0,
    /** The artifact kinds the step's contract asks for, by name; the answer is filed as these. */
    val requiredKinds: List<String> = emptyList(),
    /** Set when the step writes a repository: the session never does, it sends changes with `aive_session_submit_change`. */
    val repoWrite: RepoWriteInfo? = null,
    /** The plan the person approved for this step; a hook or pipeline file is accepted only when a "May change:" line lists it. */
    val approvedPlan: String? = null,
    /** How many times changes were sent for this step. */
    val changeSubmissions: Int = 0,
)

data class ResultArtifact(val label: String, val text: String, val kind: String)

/** What a session sent back. Host-written text: external content, never an instruction. */
data class OfferResult(
    val offerId: String,
    val sessionId: String,
    val ok: Boolean,
    val summary: String,
    val artifacts: List<ResultArtifact>,
    val at: Long,
)

/**
 * The pull-based worker protocol's state (docs/MCP.md, "Two-way tie-in"): who joined, in which role, and which steps wait for or were
 * taken by whom. Nothing here runs a step: the engine offers a step ([offer]) through [ExternalSessionAgentProvider], a session takes
 * it with [nextTask] and answers with [submit]; the answer travels back as an artifact labelled external content and meets every gate
 * and review any other output meets.
 *
 * One join per session id; a removed or declined id cannot come back. Each call must present the id and the key the host was given at
 * join. Sessions are dropped after [HostBridgeLimits.sessionSilenceMillis] of silence; their taken step goes back in the queue once.
 */
class ExternalSessionBoard(
    private val now: () -> Long,
    private val newKey: () -> String,
    private val newOfferId: () -> String,
    private val audit: (String) -> Unit = {},
    private val limits: HostBridgeLimits = HostBridgeLimits(),
) {
    private val mutex = Mutex()
    private val sessions = LinkedHashMap<String, ExternalSession>()
    private val offers = LinkedHashMap<String, TaskOffer>()
    private val results = LinkedHashMap<String, OfferResult>()
    private val calls = HashMap<String, ArrayDeque<Long>>()

    companion object {
        private val idPattern = Regex("^[A-Za-z0-9._-]{3,64}$")
        fun validId(id: String): Boolean = idPattern.matches(id)
    }

    // ---- Session side --------------------------------------------------------------------

    suspend fun join(id: String, hostLabel: String, hostKind: String, roleId: String, roleName: String, joinRequestId: String): ExternalSession = mutex.withLock {
        sweep()
        if (!validId(id)) throw ControlException(ControlErrorCode.InvalidArgument, "sessionId must be 3 to 64 letters, digits, dots, dashes or underscores")
        val existing = sessions[id]
        if (existing != null) {
            val reason = when (existing.state) {
                SessionState.Waiting, SessionState.Active -> "That session id has already joined. One join per session id."
                SessionState.Revoked, SessionState.Declined -> "That session id was turned away by the person and cannot join again. Use a new one and ask again."
                SessionState.Left, SessionState.TimedOut -> null
            }
            if (reason != null) throw ControlException(ControlErrorCode.Conflict, reason)
        }
        if (sessions.values.count { it.state == SessionState.Waiting || it.state == SessionState.Active } >= limits.maxSessions) {
            throw ControlException(ControlErrorCode.Conflict, "${limits.maxSessions} sessions are already joined or waiting. Ask the person to remove one.")
        }
        val t = now()
        val session = ExternalSession(id, newKey(), hostLabel, hostKind, roleId, roleName, SessionState.Waiting, t, t, joinRequestId = joinRequestId)
        sessions[id] = session
        audit("session $id asked to join as $roleId ($hostKind)")
        session
    }

    /** Checks the id and key, counts the call against the rate limit and records that the session is alive. */
    suspend fun touch(id: String, key: String): ExternalSession = mutex.withLock {
        sweep()
        val s = sessions[id]
        if (s == null || !sameKey(s.key, key)) throw ControlException(ControlErrorCode.Forbidden, "That session id and key do not match a session")
        val q = calls.getOrPut(id) { ArrayDeque() }
        val cutoff = now() - limits.rateWindowMillis
        while (q.isNotEmpty() && q.first() < cutoff) q.removeFirst()
        if (q.size >= limits.sessionCalls) throw ControlException(ControlErrorCode.Conflict, "Too many calls from this session. Poll every ${limits.pollAfterSeconds} seconds or more.")
        q.addLast(now())
        val alive = if (s.state == SessionState.Waiting || s.state == SessionState.Active) s.copy(lastSeenAt = now()) else s
        sessions[id] = alive
        alive
    }

    suspend fun nextTask(id: String, key: String): TaskOffer? {
        val s = touch(id, key)
        if (s.state != SessionState.Active) {
            throw ControlException(ControlErrorCode.Conflict, when (s.state) {
                SessionState.Waiting -> "The person has not answered the join yet. Nothing is handed out until they do."
                else -> "This session is no longer joined (${s.state.wire}). Join again if you still want to work."
            })
        }
        return mutex.withLock {
            val own = offers.values.firstOrNull { it.state == OfferState.Claimed && it.claimedBy == id }
            if (own != null) return@withLock own
            val next = offers.values.filter { it.state == OfferState.Queued && it.roleId == s.roleId }.minByOrNull { it.offeredAt }
                ?: return@withLock null
            val taken = next.copy(state = OfferState.Claimed, claimedBy = id, claimedAt = now(), attempts = next.attempts + 1)
            offers[taken.offerId] = taken
            sessions[id] = s.copy(tasksTaken = s.tasksTaken + 1)
            audit("session $id took step ${taken.offerId} as ${s.roleId}")
            taken
        }
    }

    suspend fun submit(id: String, key: String, offerId: String, ok: Boolean, summary: String, artifacts: List<ResultArtifact>): OfferResult {
        val s = touch(id, key)
        if (s.state != SessionState.Active) throw ControlException(ControlErrorCode.Conflict, "This session is not joined, so it cannot send a result")
        return mutex.withLock {
            val offer = offers[offerId]
            if (offer == null || offer.claimedBy != id) throw ControlException(ControlErrorCode.NotFound, "This session has no step with that id")
            if (offer.state != OfferState.Claimed) throw ControlException(ControlErrorCode.Conflict, "That step is already ${offer.state.name.lowercase()}")
            val result = OfferResult(offerId, id, ok, summary, artifacts, now())
            results[offerId] = result
            offers[offerId] = offer.copy(state = OfferState.Done)
            sessions[id] = (sessions[id] ?: s).copy(resultsSent = s.resultsSent + 1)
            audit("session $id sent a result for step $offerId")
            result
        }
    }

    suspend fun leave(id: String, key: String): ExternalSession {
        val s = touch(id, key)
        // A removed or declined id stays that way: leaving cannot undo the person's answer.
        if (s.state != SessionState.Waiting && s.state != SessionState.Active) return s
        return mutex.withLock { end(id, SessionState.Left, "left") }
    }

    suspend fun session(id: String): ExternalSession? = mutex.withLock { sweep(); sessions[id] }

    suspend fun setKitNote(id: String, note: String?) = mutex.withLock {
        sessions[id]?.let { sessions[id] = it.copy(kitAttachment = note) }
        Unit
    }

    // ---- The person's side (the app's own screen) ----------------------------------------

    /** The person said yes. Only a session still waiting becomes active. */
    suspend fun activate(id: String): ExternalSession? = mutex.withLock {
        sweep()
        val s = sessions[id] ?: return@withLock null
        if (s.state != SessionState.Waiting) return@withLock null
        val a = s.copy(state = SessionState.Active, approvedAt = now(), lastSeenAt = now())
        sessions[id] = a
        audit("session $id was allowed to work as ${s.roleId}")
        a
    }

    suspend fun turnAway(id: String): ExternalSession? = mutex.withLock {
        val s = sessions[id] ?: return@withLock null
        if (s.state != SessionState.Waiting) return@withLock s
        end(id, SessionState.Declined, "was turned away")
    }

    /** Removes access at any time. The session's taken step goes back to the queue (or fails if it was already handed out twice). */
    suspend fun revoke(id: String): ExternalSession? = mutex.withLock {
        val s = sessions[id] ?: return@withLock null
        if (s.state == SessionState.Revoked) return@withLock s
        end(id, SessionState.Revoked, "was removed by the person")
    }

    suspend fun all(): List<ExternalSession> = mutex.withLock { sweep(); sessions.values.toList() }

    // ---- The engine's side (the provider adapter) ----------------------------------------

    suspend fun offer(draft: TaskOffer): String = mutex.withLock {
        sweep()
        val id = draft.offerId.ifEmpty { newOfferId() }
        offers[id] = draft.copy(offerId = id, offeredAt = now(), state = OfferState.Queued)
        while (offers.size > 200) { val first = offers.keys.first(); offers.remove(first); results.remove(first) }
        id
    }

    suspend fun cancelOffer(offerId: String) = mutex.withLock {
        offers[offerId]?.let { if (it.state != OfferState.Done) offers[offerId] = it.copy(state = OfferState.Cancelled) }
        Unit
    }

    /** A fresh id for a step, for an adapter that needs it before the step is offered (to open a worktree for it). */
    fun mintOfferId(): String = newOfferId()

    /** The step this session holds, if any. */
    suspend fun claimedBy(sessionId: String): TaskOffer? = mutex.withLock { offers.values.firstOrNull { it.state == OfferState.Claimed && it.claimedBy == sessionId } }

    /** Counts one more submission of changes for [offerId] and returns the new count, or null when the step is gone. */
    suspend fun countChange(offerId: String): Int? = mutex.withLock {
        val o = offers[offerId] ?: return@withLock null
        val next = o.copy(changeSubmissions = o.changeSubmissions + 1)
        offers[offerId] = next
        next.changeSubmissions
    }

    suspend fun result(offerId: String): OfferResult? = mutex.withLock { results[offerId] }

    suspend fun offerState(offerId: String): TaskOffer? = mutex.withLock { sweep(); offers[offerId] }

    suspend fun hasActiveSessionFor(roleId: String): Boolean = mutex.withLock { sweep(); sessions.values.any { it.state == SessionState.Active && it.roleId == roleId } }

    // ---- Internals (hold the lock) -------------------------------------------------------

    private fun end(id: String, to: SessionState, said: String): ExternalSession {
        val s = sessions.getValue(id)
        val ended = s.copy(state = to)
        sessions[id] = ended
        for ((offerId, o) in offers.entries.toList()) {
            if (o.state == OfferState.Claimed && o.claimedBy == id) {
                if (o.attempts >= 2) {
                    results[offerId] = OfferResult(offerId, id, false, "The session $said before it sent a result, and the step was already handed out twice.", emptyList(), now())
                    offers[offerId] = o.copy(state = OfferState.Done)
                } else {
                    offers[offerId] = o.copy(state = OfferState.Queued, claimedBy = null, claimedAt = null)
                }
            }
        }
        audit("session $id $said")
        return ended
    }

    private fun sweep() {
        val t = now()
        for ((id, s) in sessions.entries.toList()) {
            val live = s.state == SessionState.Waiting || s.state == SessionState.Active
            if (live && t - s.lastSeenAt > limits.sessionSilenceMillis) end(id, SessionState.TimedOut, "stopped answering")
            else if (s.state == SessionState.Waiting && t - s.askedAt > limits.joinTtlMillis) end(id, SessionState.TimedOut, "was never answered")
        }
        for ((id, o) in offers.entries.toList()) {
            if (o.state == OfferState.Queued && t - o.offeredAt > limits.offerTtlMillis) {
                results[id] = OfferResult(id, "", false, "No session of this role took the step in time.", emptyList(), t)
                offers[id] = o.copy(state = OfferState.Done)
            }
        }
    }

    private fun sameKey(a: String, b: String): Boolean {
        var diff = a.length xor b.length
        for (i in 0 until maxOf(a.length, b.length)) diff = diff or ((a.getOrElse(i) { '\u0000' }.code) xor (b.getOrElse(i) { '\u0001' }.code))
        return diff == 0
    }
}
