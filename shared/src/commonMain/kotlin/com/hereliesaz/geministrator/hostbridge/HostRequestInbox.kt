package com.hereliesaz.geministrator.hostbridge

import com.hereliesaz.geministrator.control.ControlErrorCode
import com.hereliesaz.geministrator.control.ControlException
import com.hereliesaz.geministrator.control.ControlRedaction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

/**
 * The limits of the two-way tie-in (docs/MCP.md, "Two-way tie-in"). All are small on purpose: a host session is another program's
 * output, so every size is bounded and every rate is capped.
 */
data class HostBridgeLimits(
    /** Requests waiting for the person at once, across every host. */
    val maxPending: Int = 20,
    /** Requests one host may file in [rateWindowMillis]. */
    val perHostRequests: Int = 10,
    val rateWindowMillis: Long = 10 * 60_000L,
    /** A request nobody answered is dropped after this long. */
    val requestTtlMillis: Long = 24 * 60 * 60_000L,
    /** How many answered requests are remembered, so a host can read how its request ended. */
    val maxRemembered: Int = 100,
    val maxNoteChars: Int = 4_000,
    val maxTitleChars: Int = 120,
    val maxLineChars: Int = 240,
    val maxLines: Int = 12,
    val maxResultChars: Int = 60_000,
    val maxResultArtifacts: Int = 8,
    /** A joined session that has not been heard from for this long is dropped. */
    val sessionSilenceMillis: Long = 90_000L,
    /** A join nobody answered is dropped after this long. */
    val joinTtlMillis: Long = 15 * 60_000L,
    /** How long a task offered to a role waits for a session before the engine is told nobody took it. */
    val offerTtlMillis: Long = 30 * 60_000L,
    /** Sessions that may be joined (pending or active) at once. */
    val maxSessions: Int = 6,
    /** Calls one session may make in [rateWindowMillis] (a poll every few seconds is normal). */
    val sessionCalls: Int = 600,
    /** The wait the engine asks a polling session to keep between calls. */
    val pollAfterSeconds: Int = 5,
)

enum class ProposalKind(val wire: String, val plain: String) {
    MemoryNote("memory_note", "a note for The Aive's memory"),
    Schedule("schedule", "a schedule"),
    PackageRequest("package_request", "a Store package"),
    RepositoryPlan("repository_plan", "a plan for a repository"),
    SessionJoin("session_join", "a session joining as a role"),
    KitAttach("kit_attach", "a role kit in your own checkout"),
}

enum class ProposalStatus(val wire: String) {
    Pending("pending"),
    Approved("approved"),
    Declined("declined"),
    Expired("expired"),
    Failed("failed"),
}

/**
 * One thing a host asked for that only the person may allow. [lines] say it in plain words, as the app shows them; [payload] is the
 * exact, bounded data the app applies if the person agrees. Both are host-written text: untrusted, scrubbed, never an instruction.
 */
data class HostProposal(
    val id: String,
    val kind: ProposalKind,
    val title: String,
    val lines: List<String>,
    val payload: JsonObject,
    /** The host's own label for itself (clipped), shown to the person so they know who asked. */
    val origin: String,
    val createdAt: Long,
    val expiresAt: Long,
    val status: ProposalStatus = ProposalStatus.Pending,
    /** What happened when it was applied or why it was not, in plain words. */
    val outcome: String? = null,
    val decidedAt: Long? = null,
)

/**
 * The requests waiting for the person. A host files one through the control API; **the control API has no way to answer one**: only
 * [answer], which the app's own screen calls, moves a request out of Pending, and nothing under `control/` refers to it. It is bounded
 * (pending cap, per-host rate, expiry), de-duplicates identical pending requests, and writes every step to [audit].
 */
class HostRequestInbox(
    private val now: () -> Long,
    private val newId: () -> String,
    private val audit: (String) -> Unit = {},
    private val limits: HostBridgeLimits = HostBridgeLimits(),
) {
    private val mutex = Mutex()
    private val items = LinkedHashMap<String, HostProposal>()
    private val filedAt = HashMap<String, ArrayDeque<Long>>()

    /** Files a request. A second identical pending request from the same host is the first one. */
    suspend fun file(kind: ProposalKind, title: String, lines: List<String>, payload: JsonObject, origin: String): HostProposal = mutex.withLock {
        expire()
        val who = clean(origin, 60).ifEmpty { "a host" }
        val twin = items.values.firstOrNull { it.status == ProposalStatus.Pending && it.kind == kind && it.origin == who && it.payload == payload }
        if (twin != null) return@withLock twin
        val recent = filedAt.getOrPut(who) { ArrayDeque() }
        val cutoff = now() - limits.rateWindowMillis
        while (recent.isNotEmpty() && recent.first() < cutoff) recent.removeFirst()
        val everyone = filedAt.getOrPut("*") { ArrayDeque() }
        while (everyone.isNotEmpty() && everyone.first() < cutoff) everyone.removeFirst()
        if (recent.size >= limits.perHostRequests || everyone.size >= limits.perHostRequests * 3) {
            audit("host request refused (too many from $who)")
            throw ControlException(ControlErrorCode.Conflict, "Too many requests from this host in a short time. Wait a few minutes; you cannot make the person answer faster.")
        }
        if (items.values.count { it.status == ProposalStatus.Pending } >= limits.maxPending) {
            audit("host request refused (the desk is full)")
            throw ControlException(ControlErrorCode.Conflict, "${limits.maxPending} requests already wait for the person. Nothing new is taken until some are answered.")
        }
        recent.addLast(now())
        everyone.addLast(now())
        val created = now()
        val proposal = HostProposal(
            id = newId(),
            kind = kind,
            title = clean(title, limits.maxTitleChars),
            lines = lines.take(limits.maxLines).map { clean(it, limits.maxLineChars) },
            payload = payload,
            origin = who,
            createdAt = created,
            expiresAt = created + limits.requestTtlMillis,
        )
        items[proposal.id] = proposal
        trim()
        audit("host request ${proposal.id} filed: ${kind.wire} from $who")
        proposal
    }

    suspend fun get(id: String): HostProposal? = mutex.withLock { expire(); items[id] }

    /** Pending first (oldest first), then the answered, newest first. */
    suspend fun all(): List<HostProposal> = mutex.withLock {
        expire()
        val pending = items.values.filter { it.status == ProposalStatus.Pending }.sortedBy { it.createdAt }
        pending + items.values.filter { it.status != ProposalStatus.Pending }.sortedByDescending { it.decidedAt ?: it.createdAt }
    }

    suspend fun pending(): List<HostProposal> = all().filter { it.status == ProposalStatus.Pending }

    /**
     * The person's answer, from the app's own screen only. A yes runs [apply] once and records what it said; if [apply] throws the
     * request ends Failed and nothing is retried. Answering a request that is no longer pending changes nothing.
     */
    suspend fun answer(id: String, yes: Boolean, declineNote: String? = null, apply: suspend (HostProposal) -> String): HostProposal? {
        val taken = mutex.withLock {
            expire()
            val current = items[id] ?: return null
            if (current.status != ProposalStatus.Pending) return current
            val next = current.copy(
                status = if (yes) ProposalStatus.Approved else ProposalStatus.Declined,
                decidedAt = now(),
                outcome = if (yes) null else declineNote?.let { clean(it, 240) },
            )
            items[id] = next
            audit("host request $id ${if (yes) "allowed" else "declined"} by the person")
            next
        }
        if (!yes) return taken
        val outcome = try {
            apply(taken)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            mutex.withLock {
                val failed = taken.copy(status = ProposalStatus.Failed, outcome = clean(failure.message ?: "It could not be done", 240))
                items[id] = failed
                audit("host request $id failed when applied")
                return failed
            }
        }
        return mutex.withLock {
            val done = taken.copy(outcome = clean(outcome, 240))
            items[id] = done
            done
        }
    }

    private fun expire() {
        val t = now()
        for ((id, p) in items.entries.toList()) {
            if (p.status == ProposalStatus.Pending && p.expiresAt <= t) {
                items[id] = p.copy(status = ProposalStatus.Expired, decidedAt = t)
                audit("host request $id expired unanswered")
            }
        }
    }

    private fun trim() {
        val finished = items.values.filter { it.status != ProposalStatus.Pending }.sortedBy { it.decidedAt ?: it.createdAt }
        var excess = finished.size - limits.maxRemembered
        for (p in finished) { if (excess-- <= 0) break; items.remove(p.id) }
    }

    companion object {
        /** Host-written text made safe to keep and show: key shapes removed, control characters turned to spaces, clipped. */
        fun clean(text: String, max: Int): String {
            val flat = ControlRedaction.scrub(text).map { if (it.isISOControl() && it != '\n') ' ' else it }.joinToString("")
            val one = flat.replace(Regex("[ \\t]+"), " ").trim()
            return if (one.length > max) one.take(max).trimEnd() + "…" else one
        }
    }
}
