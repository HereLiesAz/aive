package com.hereliesaz.geministrator.workflow

import kotlin.math.sqrt

/**
 * A bounded estimate of how well known one partner is to a sender, from the observed [CognitiveEvent]s only: notes sent and
 * notes the receiver acknowledged. It is a Beta(accepted+1, unanswered+1) summary, not a model of the partner's mind, and it
 * looks at no more than [PartnerUncertainty.WINDOW] of the newest events per partner (bounded, one level, never recursive).
 * Silence is not penalised: an unacknowledged note only leaves the partner less known. [uncertainty] is 1.0 for a partner never
 * written to and shrinks as notes are observed; it is a measure of how little is known, not of how good the partner is.
 */
internal data class PartnerEstimate(val toRole: String, val sent: Int, val acknowledged: Int) {
    val observations: Int get() = sent.coerceAtLeast(0)
    private val a: Double get() = acknowledged.coerceIn(0, observations) + 1.0
    private val b: Double get() = (observations - acknowledged.coerceIn(0, observations)) + 1.0

    /** Posterior mean of the acknowledgement rate. */
    val meanAcknowledged: Double get() = a / (a + b)

    /** Posterior standard deviation relative to the no-observation case (1/12 variance), in (0, 1]. */
    val uncertainty: Double get() = sqrt(a * b / ((a + b) * (a + b) * (a + b + 1.0)) / MAX_VARIANCE).coerceIn(0.0, 1.0)

    private companion object {
        const val MAX_VARIANCE = 1.0 / 12.0
    }
}

internal object PartnerUncertainty {
    const val WINDOW = 50

    /** What [fromRole] has observed of each partner, from [events] (oldest first). Only transport/receiver events count. */
    fun estimates(events: List<CognitiveEvent>, fromRole: String): Map<String, PartnerEstimate> =
        events.filter { it.fromRole == fromRole && it.kind == CognitiveEventKind.NoteSent ||
            it.toRole == fromRole && it.kind == CognitiveEventKind.NoteAcknowledged }
            .let { relevant ->
                val partners = relevant.map { if (it.fromRole == fromRole) it.toRole else it.fromRole }.distinct()
                partners.associateWith { partner ->
                    val mine = relevant.filter { (if (it.fromRole == fromRole) it.toRole else it.fromRole) == partner }.takeLast(WINDOW)
                    PartnerEstimate(
                        partner,
                        sent = mine.count { it.kind == CognitiveEventKind.NoteSent },
                        acknowledged = mine.count { it.kind == CognitiveEventKind.NoteAcknowledged },
                    )
                }
            }

    /** Uncertainty by partner for every id in [candidates]; a partner never observed is fully uncertain (1.0). */
    fun uncertaintyFor(estimates: Map<String, PartnerEstimate>, candidates: Collection<String>): Map<String, Double> =
        candidates.associateWith { estimates[it]?.uncertainty ?: 1.0 }
}
