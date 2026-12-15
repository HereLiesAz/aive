package com.hereliesaz.geministrator.queen

/**
 * Keeper-facing notes about how a dispute was deliberated. Advisory: they ask nothing and block nothing. One stable id per case, so
 * the same case never says the same thing twice; participant text is a bounded, control-stripped slot, never part of her sentence.
 */

/** One note for [caseKey] listing, in their own words, the participants who reported being persuaded; null when none did. */
internal fun persuasionNote(runId: String, caseKey: String, reports: List<PersuasionReport>): QueenNote? {
    if (reports.isEmpty()) return null
    val said = reports.takeLast(4).joinToString("; ") { "${queenSlot(it.partyId, 24)}: ${queenSlot(it.argument, 120)}" }
    return QueenNote(id = queenNoteId(runId, "persuaded", caseKey), voice = QueenVoice.DisputePersuaded, args = listOf(said))
}

/** The note that the rotated [facilitator] had no model here, so the queen's model spoke the proposal; one per case. */
internal fun facilitatorFallbackNote(runId: String, caseKey: String, facilitator: String): QueenNote =
    QueenNote(id = queenNoteId(runId, "facilitator-fallback", caseKey), voice = QueenVoice.DisputeQueenSpoke, args = listOf(queenSlot(facilitator)))
