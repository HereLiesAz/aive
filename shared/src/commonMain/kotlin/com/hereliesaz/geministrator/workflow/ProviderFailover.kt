package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.ErrorKind
import com.hereliesaz.geministrator.classifyError
import com.hereliesaz.geministrator.conclusiveRule
import com.hereliesaz.geministrator.cooldownRule
import com.hereliesaz.geministrator.failOverRule
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/*
 * Provider failover (docs/Orchestration_layer.md, Agent Router; docs/Keepers-Room.md).
 *
 * The rule: when more than one provider is connected and the keeper has left the choice to the app,
 * one provider failing must not stop the work. This file is the pure part of that rule: which
 * failures count, how long a failed provider is benched, which provider comes next, and what the
 * keeper is told. It changes only WHICH provider answers. It never approves anything, never widens
 * what a provider may see (only providers the keeper has connected are ever candidates) and never
 * touches HumanApproval or repository operations (docs/THREAT_MODEL.md).
 */

/** One provider's failure, kept so the keeper can be told exactly who failed and why. */
data class ProviderFailure(
    val providerId: String,
    val providerName: String,
    val kind: ErrorKind,
    val raw: String?,
)

/** Thrown when every connected provider failed; [message] names each one and what to do about it. */
class AllProvidersFailedException(val failures: List<ProviderFailure>) :
    RuntimeException(ProviderFailover.allFailedMessage(failures))

object ProviderFailover {
    /**
     * Whether a failure of [kind] is the provider's own, so another provider could do the same work.
     * Out of credit, a rejected key, rate limiting, being offline or timing out, and a provider-side
     * 5xx all are, and so is a reply cut off at the provider's output limit
     * ([ErrorKind.OutputTooLong]): another model may have a larger window. [ErrorKind.Other] is NOT: a malformed request, a refusal of this prompt's content
     * or any error we cannot place would fail the same way on every provider, and a retry elsewhere
     * would only spend the same content on a second service. [ErrorKind.NoAgent] is not a failure of
     * a provider at all (nothing connected can do the job).
     */
    fun shouldFailOver(kind: ErrorKind): Boolean =
        if (kind == ErrorKind.NativeCore) shouldFailOverInKotlin(kind) else failOverRule(kind)

    /** The Kotlin rule of [shouldFailOver]: the browser's, and the oracle the Rust port (`aive_rules::should_fail_over`) is tested against. */
    fun shouldFailOverInKotlin(kind: ErrorKind): Boolean = when (kind) {
        ErrorKind.KeyRejected,
        ErrorKind.OutOfCredit,
        ErrorKind.RateLimited,
        ErrorKind.Offline,
        ErrorKind.TimedOut,
        ErrorKind.ServerError,
        ErrorKind.Blocked,
        ErrorKind.OutputTooLong,
        // A request longer than this source takes: another source may take it.
        ErrorKind.InputTooLong,
        -> true
        // A malformed request fails the same way on every provider, exactly as Other did before it was told apart.
        // The app's own native core, not a provider: another provider would hit the same missing library.
        ErrorKind.NoAgent, ErrorKind.BadRequest, ErrorKind.NativeCore, ErrorKind.Other -> false
    }

    fun shouldFailOver(raw: String?): Boolean = shouldFailOver(classifyError(raw))

    /**
     * Whether a failure of [kind] is conclusive: the Source will fail the same way until the keeper acts (a rejected key, a spent balance), so
     * it is switched off rather than tried again each time. A rate limit, an outage or a timeout clears on its own and is not conclusive.
     */
    fun isConclusive(kind: ErrorKind): Boolean = if (kind == ErrorKind.NativeCore) false else conclusiveRule(kind)

    /** The Kotlin rule of [isConclusive]: the browser's, and the oracle for `aive_rules::is_conclusive`. */
    fun isConclusiveInKotlin(kind: ErrorKind): Boolean = kind == ErrorKind.KeyRejected || kind == ErrorKind.OutOfCredit

    /**
     * How long a provider that failed this way is passed over while another one can do the work.
     * A spent balance or a rejected key stays that way until the keeper acts, so those wait longest;
     * a rate limit or a provider-side hiccup clears on its own.
     */
    fun cooldownMillis(kind: ErrorKind): Long = cooldownMillis(kind, null, 0.0)

    /** The Kotlin rule of the kind's own cooldown, the part of [cooldownMillisInKotlin] that needs no text. */
    private fun kindCooldownMillis(kind: ErrorKind): Long = when (kind) {
        ErrorKind.OutOfCredit, ErrorKind.KeyRejected -> 30 * MINUTE
        ErrorKind.ServerError -> 2 * MINUTE
        ErrorKind.Blocked -> 5 * MINUTE
        ErrorKind.RateLimited, ErrorKind.TimedOut, ErrorKind.Offline -> MINUTE
        // The provider is healthy; this prompt was just too big for its window. No benching.
        ErrorKind.NoAgent, ErrorKind.OutputTooLong, ErrorKind.InputTooLong, ErrorKind.BadRequest, ErrorKind.NativeCore, ErrorKind.Other -> 0L
    }

    private const val MINUTE = 60_000L

    /** The longest a provider is passed over, whatever it asked for: an hour. */
    const val MAX_COOLDOWN_MILLIS = 60 * MINUTE

    private val retryAfterSeconds = Regex("""retry[ _-]?after\D{0,6}(\d{1,7})""", RegexOption.IGNORE_CASE)
    private val retryInSeconds = Regex("""retry in (\d{1,7}) ?(?:seconds?|secs?|s)\b""", RegexOption.IGNORE_CASE)

    /**
     * How long the provider itself asked to be left alone, read from the text of its failure: the `Retry-After` the transport
     * appends ("retry-after 30s"), an error body's `retry_after` field, or its sentence ("Please retry in 3600 seconds"). Null when none.
     * Pure.
     */
    fun retryAfterMillisIn(raw: String?): Long? {
        val text = raw ?: return null
        val seconds = (retryAfterSeconds.find(text) ?: retryInSeconds.find(text))?.groupValues?.get(1)?.toLongOrNull() ?: return null
        return seconds * 1000L
    }

    /**
     * How long to pass a provider over after it failed with [raw] as a [kind] failure: the cooldown its kind earns, stretched to
     * what the provider asked for when it said (a rate limit or an outage only; capped at [MAX_COOLDOWN_MILLIS]), plus up to a
     * quarter more by [jitter] (0..1) so several clients do not come back in the same second. Zero stays zero. Pure.
     */
    fun cooldownMillis(kind: ErrorKind, raw: String?, jitter: Double = 0.0): Long =
        if (kind == ErrorKind.NativeCore) 0L else cooldownRule(kind, raw, jitter)

    /** The Kotlin rule of [cooldownMillis]: the browser's, and the oracle for `aive_rules::cooldown_millis`. */
    fun cooldownMillisInKotlin(kind: ErrorKind, raw: String?, jitter: Double = 0.0): Long {
        val base = kindCooldownMillis(kind)
        if (base <= 0L) return 0L
        val asked = if (kind == ErrorKind.RateLimited || kind == ErrorKind.ServerError) retryAfterMillisIn(raw) else null
        val wait = minOf(maxOf(base, asked ?: 0L), MAX_COOLDOWN_MILLIS)
        return wait + (wait * 0.25 * jitter.coerceIn(0.0, 1.0)).toLong()
    }

    fun failureOf(providerId: String, providerName: String, raw: String?): ProviderFailure =
        ProviderFailure(providerId, providerName, classifyKeyless(providerId, raw), raw)

    /**
     * [classifyError], except that a 401 or 403 from a Source that works with no key is not a rejected key (there is none to reject):
     * it is a refusal of the network address or client ([ErrorKind.Blocked]), cooled down and never switched off. A reply that names
     * an API key stays a rejected key, since the keeper may have given one.
     */
    fun classifyKeyless(providerId: String, raw: String?): ErrorKind {
        val kind = classifyError(raw)
        if (kind != ErrorKind.KeyRejected) return kind
        val keyless = com.hereliesaz.geministrator.ProviderCatalog.entry(providerId)?.keyOptional == true
        val text = raw?.lowercase().orEmpty()
        return if (keyless && "api key" !in text && "api_key" !in text) ErrorKind.Blocked else kind
    }

    /** "is out of credit", "rejected its key"... for a sentence starting with the provider's name. */
    fun reasonPhrase(kind: ErrorKind): String = when (kind) {
        ErrorKind.OutOfCredit -> "is out of credit"
        ErrorKind.KeyRejected -> "rejected its key"
        ErrorKind.RateLimited -> "is rate limited"
        ErrorKind.Offline -> "could not be reached"
        ErrorKind.TimedOut -> "took too long to answer"
        ErrorKind.ServerError -> "is having trouble"
        ErrorKind.Blocked -> "refused the request"
        ErrorKind.NoAgent -> "cannot do this work"
        ErrorKind.OutputTooLong -> "ran out of room for its answer"
        ErrorKind.InputTooLong -> "cannot take a request this long"
        ErrorKind.BadRequest -> "did not accept the request"
        ErrorKind.NativeCore -> "could not run because the app's native core did not load"
        ErrorKind.Other -> "failed"
    }

    /** What the keeper can do about [kind]. */
    fun fixFor(kind: ErrorKind): String = when (kind) {
        ErrorKind.OutOfCredit -> "Add credits in its billing settings."
        ErrorKind.KeyRejected -> "Replace its key under Sources."
        ErrorKind.RateLimited -> "Wait a minute."
        ErrorKind.Offline -> "Check your internet connection."
        ErrorKind.TimedOut, ErrorKind.ServerError -> "Try again in a moment."
        ErrorKind.Blocked -> "Its free tier limits by network address; try again later or from another network."
        ErrorKind.OutputTooLong -> "Try a shorter description, or a source with a larger limit."
        ErrorKind.InputTooLong -> "Use a source that takes longer requests, or shorten the task."
        ErrorKind.NativeCore -> "Reinstall The Aive, or build its native library (docs/NATIVE-LIBRARIES.md)."
        ErrorKind.NoAgent, ErrorKind.BadRequest, ErrorKind.Other -> "Check it under Sources."
    }

    /** The plain note shown when work moved on: not an error. */
    fun note(failure: ProviderFailure, continuedWith: String): String =
        "${failure.providerName} ${reasonPhrase(failure.kind)}; continued with $continuedWith."

    /** How [allFailedMessage] begins, so a caller that holds only the text can tell it from any other failure. */
    const val ALL_FAILED_PREFIX = "Every connected source failed, so this stopped."

    /** Every provider that failed, and the fixing action for each. */
    fun allFailedMessage(failures: List<ProviderFailure>): String {
        val distinct = failures.distinctBy { it.providerId }
        if (distinct.isNotEmpty() && distinct.all { it.kind == ErrorKind.OutputTooLong }) {
            return "The plan was too long for the source's output limit (tried " +
                distinct.joinToString(", ") { it.providerName } +
                "). Try a shorter description, or a source with a larger limit."
        }
        val lines = distinct.joinToString(" ") { "${it.providerName} ${reasonPhrase(it.kind)}. ${fixFor(it.kind)}" }
        return "$ALL_FAILED_PREFIX $lines"
    }

    /** A creature the keeper pinned to a provider stays there; it says so and offers the switch. */
    fun pinnedMessage(failure: ProviderFailure): String =
        "${failure.providerName} ${reasonPhrase(failure.kind)}. This creature is set to use it, so it did not " +
            "switch to another source. ${fixFor(failure.kind)} Or choose another source for this creature, " +
            "or set it to choose automatically."

    /**
     * The provider to try next: the first of [candidates] (already in the router's order, already
     * limited to providers connected and able to staff the role) that has not been tried in this
     * piece of work, healthy ones before benched ones. A benched provider is still a last resort, so
     * a keeper who has just added credit is not locked out for the whole cooldown, and a keeper with
     * one provider connected sees no change at all.
     */
    fun <T> nextCandidate(
        candidates: List<T>,
        idOf: (T) -> String,
        tried: Set<String>,
        isBenched: (String) -> Boolean,
    ): T? {
        val remaining = candidates.filter { idOf(it) !in tried }
        return remaining.firstOrNull { !isBenched(idOf(it)) } ?: remaining.firstOrNull()
    }
}

/**
 * Which providers are passed over for now, and the last failure each one had. Not thread-safe:
 * callers hold their own lock (the registry does).
 */
class ProviderBench @OptIn(ExperimentalTime::class) constructor(
    /** Told of each conclusive failure ([ProviderFailover.isConclusive]) as it is benched: the app switches that Source off. */
    private val onConclusive: (ProviderFailure) -> Unit = {},
    /** 0..1: how much of the extra quarter of jitter a cooldown gets. */
    private val jitter: () -> Double = { kotlin.random.Random.nextDouble() },
    // Last, so `ProviderBench { now }` (a test's clock) still means the clock.
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val until = HashMap<String, Long>()
    private val last = HashMap<String, ProviderFailure>()

    /** Passes [failure]'s provider over for the cooldown its kind earns. A non-failover failure is only remembered. */
    fun bench(failure: ProviderFailure) {
        last[failure.providerId] = failure
        val cooldown = ProviderFailover.cooldownMillis(failure.kind, failure.raw, jitter())
        if (cooldown > 0) until[failure.providerId] = now() + cooldown
        if (ProviderFailover.isConclusive(failure.kind)) onConclusive(failure)
    }

    fun isBenched(providerId: String): Boolean {
        val deadline = until[providerId] ?: return false
        if (now() >= deadline) {
            until.remove(providerId)
            return false
        }
        return true
    }

    fun lastFailure(providerId: String): ProviderFailure? = last[providerId]

    /** A provider that just worked is healthy again. */
    fun clear(providerId: String) {
        until.remove(providerId)
        last.remove(providerId)
    }
}

/** A line saying work moved to another provider, with when it happened. */
data class FailoverNote(val text: String, val atEpochMillis: Long)

/**
 * Carries failover notes from the code that switched providers (the planner, the swarm draft) up to
 * the screen showing that work's status, as [com.hereliesaz.geministrator.orchestration.LaunchProgress]
 * does for launch progress. With none installed, reporting is a no-op.
 */
class FailoverNotes(private val sink: (String) -> Unit) : AbstractCoroutineContextElement(Key) {
    fun report(note: String) = sink(note)

    companion object Key : CoroutineContext.Key<FailoverNotes>
}

/** Reports [note] to the enclosing [FailoverNotes], if any. */
suspend fun reportFailoverNote(note: String) {
    coroutineContext[FailoverNotes]?.report(note)
}

/**
 * Keeps automatic choice inside the request limits a keyless Source's catalog text states (Kilo: 200 an hour,
 * OVHcloud: 2 a minute, each per IP address): a Source that has had its share in the window is passed over, as a
 * benched one is, until the window moves on. A Source whose text names no number is not paced here; only the
 * rate-limit answers it sends back bench it. Not thread-safe: the registry holds its lock.
 */
@OptIn(ExperimentalTime::class)
class KeylessPacer(
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val limitOf: (String) -> com.hereliesaz.geministrator.ProviderCatalog.KeylessRateLimit? =
        com.hereliesaz.geministrator.ProviderCatalog::keylessRateLimit,
) {
    private val starts = HashMap<String, ArrayList<Long>>()

    /** True when [providerId] may be given another request now. */
    fun hasRoom(providerId: String): Boolean {
        val limit = limitOf(providerId) ?: return true
        val recent = starts[providerId] ?: return true
        val cutoff = now() - limit.windowMillis
        recent.removeAll { it <= cutoff }
        return recent.size < limit.requests
    }

    /** Counts a request given to [providerId]. */
    fun record(providerId: String) {
        if (limitOf(providerId) == null) return
        starts.getOrPut(providerId) { ArrayList() }.add(now())
    }

    /** How long until [providerId] may be given another request: 0 when it has room now, else until its oldest counted request leaves the window. */
    fun waitMillis(providerId: String): Long {
        val limit = limitOf(providerId) ?: return 0L
        val recent = starts[providerId] ?: return 0L
        val current = now()
        recent.removeAll { it <= current - limit.windowMillis }
        if (recent.size < limit.requests) return 0L
        return recent[recent.size - limit.requests] + limit.windowMillis - current
    }
}

/** What a request that must keep a Source's limit does next: go now, wait its turn, or give up because the turn is too far off. */
sealed interface PaceTurn {
    data object Go : PaceTurn

    data class Wait(val millis: Long) : PaceTurn

    data object TooLong : PaceTurn
}

/** The turn for a Source that needs [waitMillis] more, when no more than [remainingMillis] may still be waited. Pure. */
fun paceTurn(waitMillis: Long, remainingMillis: Long): PaceTurn = when {
    waitMillis <= 0L -> PaceTurn.Go
    waitMillis > remainingMillis -> PaceTurn.TooLong
    else -> PaceTurn.Wait(waitMillis)
}

/** The longest one queen call waits for a Source's turn: more than a minute, so a Source limited to 2 a minute always has a turn within it. */
const val QUEEN_PACE_CALL_MILLIS = 90_000L

/** The most a whole dispute waits for Sources' turns in all. Her wait, not the keeper's. */
const val QUEEN_PACE_TOTAL_MILLIS = 10 * 60_000L

/**
 * One [KeylessPacer] shared by everyone who calls a Source (the registry's creatures and the queen's own calls), under one [lock]
 * (the registry's), so their requests are counted together and a Source's limit is kept once, by the same rules.
 */
class KeylessPacing(private val pacer: KeylessPacer, private val lock: kotlinx.coroutines.sync.Mutex) {
    /**
     * Waits for [providerId]'s turn, then counts the request. Returns the milliseconds waited, or null, having counted nothing,
     * when the turn is more than [maxWaitMillis] away in all. A Source with no stated limit goes at once. A cancelled wait propagates.
     */
    suspend fun await(providerId: String, maxWaitMillis: Long): Long? {
        var waited = 0L
        while (true) {
            val turn = lock.withLock {
                val decided = paceTurn(pacer.waitMillis(providerId), maxWaitMillis - waited)
                if (decided is PaceTurn.Go) pacer.record(providerId)
                decided
            }
            when (turn) {
                PaceTurn.Go -> return waited
                PaceTurn.TooLong -> return null
                is PaceTurn.Wait -> {
                    kotlinx.coroutines.delay(turn.millis)
                    waited += turn.millis
                }
            }
        }
    }
}

/**
 * The candidates automatic choice may use now, in order of preference: healthy keyed providers, then healthy keyless
 * ones with room under their limit, then benched keyed ones, then the rest. The first non-empty group wins, so a keyed
 * provider the keeper added is always ahead of a keyless gateway, and a keyless one is the last resort, never an
 * equal in the spread. With no keyless candidate it is the old rule: the healthy ones while any exists.
 */
internal fun <T> preferKeyedThenKeyless(
    candidates: List<Pair<com.hereliesaz.geministrator.providers.AgentProvider, T>>,
    isBenched: (String) -> Boolean,
    hasRoom: (String) -> Boolean,
): List<Pair<com.hereliesaz.geministrator.providers.AgentProvider, T>> {
    val healthy = candidates.filter { !isBenched(it.first.id.value) }
    val benched = candidates.filter { isBenched(it.first.id.value) }
    val (keylessHealthy, keyedHealthy) = healthy.partition { it.first.keyless }
    val (keylessBenched, keyedBenched) = benched.partition { it.first.keyless }
    return listOf(
        keyedHealthy,
        keylessHealthy.filter { hasRoom(it.first.id.value) },
        keyedBenched,
        keylessHealthy + keylessBenched,
    ).firstOrNull { it.isNotEmpty() } ?: candidates
}

/**
 * Candidates in the keeper's own order (Sources › Enabled, dragged): every one that is not benched and, if keyless, still has room
 * under its limit goes first, in [placed] order, then the benched and the over-limit ones, also in that order. Nothing is dropped,
 * so a keeper who put a keyless gateway above their paid key is obeyed while it can answer, and it falls to the next when it cannot.
 */
internal fun <T> keeperOrdered(
    candidates: List<Pair<com.hereliesaz.geministrator.providers.AgentProvider, T>>,
    placed: List<String>,
    isBenched: (String) -> Boolean,
    hasRoom: (String) -> Boolean,
): List<Pair<com.hereliesaz.geministrator.providers.AgentProvider, T>> {
    val ordered = com.hereliesaz.geministrator.orderBy(placed, candidates) { it.first.id.value }
    val (ready, resting) = ordered.partition { (provider, _) ->
        val id = provider.id.value
        !isBenched(id) && (!provider.keyless || hasRoom(id))
    }
    return ready + resting
}
