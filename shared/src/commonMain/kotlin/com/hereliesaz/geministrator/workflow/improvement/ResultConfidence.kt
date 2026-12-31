package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.byAgent
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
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

/** A place of a result: the model each completed line of it reported, null where it did not. */
@Serializable
internal data class PlaceLines(val name: String, val lines: List<String?>)

/** The places [run]'s agents completed: steps sharing a place are its lines, and a step with none is a place of its own. */
internal fun placeLines(definition: WorkflowDefinition, run: WorkflowRun, models: Map<TaskDefinitionId, String>): List<PlaceLines> =
    definition.tasks
        .filter { task ->
            run.taskRuns[task.id]?.let { it.status == TaskRunStatus.Completed && it.assignedRoleId != null && it.byAgent } == true
        }
        .groupBy { task -> task.place?.let { true to it } ?: (false to task.id.value) }
        .map { (_, lines) -> PlaceLines(lines.first().place ?: lines.first().name, lines.map { models[it.id] }) }

@Serializable
private data class ConfidenceAsk(val echo: List<Int>, val places: List<PlaceLines>)

/**
 * How much there was to go on behind a result (`evolution.confidence`): what Echo leaves of 100, from the Echo, in
 * hundredths, of whoever did each step, raised where different models reached one place without hearing each other.
 * Null where no Echo is known.
 */
internal fun confidenceFromEcho(echo: List<Int>, places: List<PlaceLines> = emptyList()): Int? =
    askQueenRules("evolution.confidence", ConfidenceAsk(echo, places))

/** A result something was since said about: its confidence, and whether it has held. */
@Serializable
private data class JudgedConfidence(val confidence: Int, val held: Boolean)

@Serializable
internal data class HeldOf(val held: Int, val of: Int)

/** How the less and the more confident results have held: the check of the confidence against what happens. */
@Serializable
internal data class ConfidenceChecked(val lower: HeldOf, val upper: HeldOf)

/**
 * Confidence against what happened (`evolution.checked`), over the results something was said about: your latest verdict,
 * or else a standing doubt. A result nobody said anything of is left out. Null when there is nothing to compare.
 */
internal fun QueenScoreState.confidenceChecked(doubted: Set<String>): ConfidenceChecked? {
    val judged = confidences.associate { it.runId to it.confidence }.mapNotNull { (runId, confidence) ->
        val held = verdictOn(runId) ?: if (runId in doubted) false else null
        held?.let { JudgedConfidence(confidence, it) }
    }
    return askQueenRules<List<JudgedConfidence>, ConfidenceChecked?>("evolution.checked", judged)
}

/** The confidence last recorded for [runId]'s result, or null. */
internal fun QueenScoreState.confidenceOf(runId: String): Int? = confidences.lastOrNull { it.runId == runId }?.confidence
