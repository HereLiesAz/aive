package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.EcologyValues
import com.hereliesaz.geministrator.PEER_EXPLORE_BUDGET
import com.hereliesaz.geministrator.PEER_MAX_PENDING
import com.hereliesaz.geministrator.PEER_PROVEN_BUDGET
import com.hereliesaz.geministrator.PEER_WAKES
import com.hereliesaz.geministrator.PEER_WAKE_COOLDOWN_SECONDS
import com.hereliesaz.geministrator.PEER_WAKE_WINDOW_MINUTES
import com.hereliesaz.geministrator.PEER_WEIGHT_CAPACITY
import com.hereliesaz.geministrator.PEER_WEIGHT_HISTORY
import com.hereliesaz.geministrator.PEER_WEIGHT_RELEVANCE
import com.hereliesaz.geministrator.orchestration.routingTextSimilarity

/** One eligible recipient with the observed facts attention scoring may use. */
data class PeerAttentionCandidate(
    val id: String,
    /** Role name and description: the expertise text compared with the note. */
    val expertiseText: String,
    /** Notes already waiting for this recipient. */
    val pendingNotes: Int = 0,
    /** Past notes this recipient accepted or acknowledged for the sender (observed, never inferred). */
    val acknowledgedCount: Int = 0,
    /** Past notes sent to this recipient that were never returned; informational, never penalised. */
    val unreturnedCount: Int = 0,
)

data class PeerAttentionScore(val id: String, val score: Double, val relevance: Double, val history: Double, val capacity: Double, val exploration: Double = 0.0)

/**
 * Pure, deterministic ranking of recipients for a peer note: relevance of the expertise text to the
 * note (the router's own embedder similarity), observed relationship history (saturating, so one
 * favourite cannot drown out relevance) and remaining capacity. Candidates at or over
 * [maxPending] are dropped. Ties break by id. The weights, budgets and limits here are what stands unless an agent queen
 * has set others ([EcologyValues]).
 */
object PeerAttention {
    const val MAX_PENDING = PEER_MAX_PENDING
    const val WEIGHT_RELEVANCE = PEER_WEIGHT_RELEVANCE / 100.0
    const val WEIGHT_HISTORY = PEER_WEIGHT_HISTORY / 100.0
    const val WEIGHT_CAPACITY = PEER_WEIGHT_CAPACITY / 100.0

    /**
     * The exploration budget: at most this much of a score may come from how little is known of a partner (see [PartnerUncertainty]),
     * so a relevant partner never heard from can edge ahead of a slightly more relevant familiar one, and relevance still dominates.
     */
    const val EXPLORATION_BUDGET = PEER_EXPLORE_BUDGET / 100.0

    /**
     * At most this much of a score comes from how a partner's finished work has turned out. It is multiplied by relevance, so it never lifts
     * an irrelevant partner, and a partner with no finished work is neither helped nor held back.
     */
    const val PROVEN_BUDGET = PEER_PROVEN_BUDGET / 100.0

    /**
     * [proven] is how each candidate's finished work has turned out, from -1 (it never held) to 1 (it always held); absent means unknown.
     * [uncertainty] is each candidate's 0..1 uncertainty; with [explorationBudget] > 0 it adds `budget * uncertainty * relevance`
     * to the score, so exploring only ever helps a partner that is relevant to the note. A zero budget or an empty map ranks exactly as before.
     */
    internal fun rank(
        noteText: String,
        candidates: List<PeerAttentionCandidate>,
        uncertainty: Map<String, Double> = emptyMap(),
        explorationBudget: Double = 0.0,
        proven: Map<String, Double> = emptyMap(),
        values: EcologyValues = EcologyValues(),
        maxPending: Int = values.peerMaxPending,
    ): List<PeerAttentionScore> =
        candidates.filter { it.pendingNotes < maxPending }.map { c ->
            val relevance = routingTextSimilarity(noteText, c.expertiseText).toDouble().coerceIn(0.0, 1.0)
            val acked = c.acknowledgedCount.coerceAtLeast(0)
            val history = acked / (acked + values.peerHistoryHalf.toDouble())
            val capacity = 1.0 - c.pendingNotes.coerceAtLeast(0).toDouble() / maxPending
            val explore = explorationBudget.coerceIn(0.0, 0.5) * (uncertainty[c.id] ?: 0.0).coerceIn(0.0, 1.0) * relevance
            val record = (values.peerProvenBudget / 100.0) * (proven[c.id] ?: 0.0).coerceIn(-1.0, 1.0) * relevance
            val score = (values.peerWeightRelevance / 100.0) * relevance + (values.peerWeightHistory / 100.0) * history +
                (values.peerWeightCapacity / 100.0) * capacity + explore + record
            PeerAttentionScore(c.id, score,
                relevance, history, capacity, explore)
        }.sortedWith(compareByDescending<PeerAttentionScore> { it.score }.thenBy { it.id })
}

/**
 * Bounded wake events: an idle specialist may be woken at most [maxWakes] times within [windowMillis]
 * and not again within [cooldownMillis] of its last wake. Pure over the wake timestamps given.
 */
object PeerWakePolicy {
    const val MAX_WAKES = PEER_WAKES
    const val WINDOW_MILLIS = PEER_WAKE_WINDOW_MINUTES * 60 * 1000L
    const val COOLDOWN_MILLIS = PEER_WAKE_COOLDOWN_SECONDS * 1000L

    fun mayWake(
        wakeTimes: List<Long>,
        nowMillis: Long,
        maxWakes: Int = MAX_WAKES,
        windowMillis: Long = WINDOW_MILLIS,
        cooldownMillis: Long = COOLDOWN_MILLIS,
    ): Boolean {
        val recent = wakeTimes.filter { nowMillis - it in 0 until windowMillis }
        if (recent.size >= maxWakes) return false
        val last = recent.maxOrNull() ?: return true
        return nowMillis - last >= cooldownMillis
    }
}
