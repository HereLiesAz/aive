package com.hereliesaz.geministrator.queen

import kotlinx.serialization.Serializable

/**
 * Keeper-facing notes about how a dispute was deliberated. Advisory: they ask nothing and block nothing. One stable id per case, so
 * the same case never says the same thing twice; participant text is a bounded, control-stripped slot, never part of her sentence.
 */

@Serializable
private data class DisputePersuadedAsk(val runId: String, val caseKey: String, val reports: List<PersuasionReport>)

@Serializable
private data class DisputeFallbackAsk(val runId: String, val caseKey: String, val facilitator: String)

/** One note for [caseKey] listing, in their own words, the participants who reported being persuaded; null when none did. */
internal fun persuasionNote(runId: String, caseKey: String, reports: List<PersuasionReport>): QueenNote? =
    askQueenRules<DisputePersuadedAsk, DisputeNote?>("dispute.persuaded", DisputePersuadedAsk(runId, caseKey, reports))?.note()

/** The note that the rotated [facilitator] had no model here, so the queen's model spoke the proposal; one per case. */
internal fun facilitatorFallbackNote(runId: String, caseKey: String, facilitator: String): QueenNote =
    askQueenRules<DisputeFallbackAsk, DisputeNote>("dispute.fallbackNote", DisputeFallbackAsk(runId, caseKey, facilitator)).note()
