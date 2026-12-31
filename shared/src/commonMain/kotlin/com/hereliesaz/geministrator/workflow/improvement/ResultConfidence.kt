package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.Serializable

/*
 * The second number on a result (docs/Procedural-Ecosystem.md, section 4, "Confidence is a second score"): how much
 * there was to go on when it was believed. Echo lowers it (the owner, 2026-12-30). It is kept in the score ledger and
 * shown to you; no agent is sent it, it changes no score, and it is not a memory's `confidence` and never feeds it.
 */

/** One result's confidence, 0 to 100, as it was when the swarm ended [ended] ([endedSignature]). */
@Serializable
data class ResultConfidence(
    val runId: String,
    val ended: String,
    val confidence: Int,
    val atEpochMillis: Long,
)

@Serializable
private data class ConfidenceAsk(val echo: List<Int>)

/**
 * What Echo leaves of 100 (`evolution.confidence`), from the Echo, in hundredths, of whoever did each step of a result.
 * Null where none is known.
 */
internal fun confidenceFromEcho(echo: List<Int>): Int? = askQueenRules("evolution.confidence", ConfidenceAsk(echo))

/** The confidence last recorded for [runId]'s result, or null. */
internal fun QueenScoreState.confidenceOf(runId: String): Int? = confidences.lastOrNull { it.runId == runId }?.confidence
