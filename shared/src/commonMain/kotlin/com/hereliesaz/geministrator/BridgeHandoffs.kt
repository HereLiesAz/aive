package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.memory.HandoffSignal
import com.hereliesaz.geministrator.workflow.CognitiveEvent
import com.hereliesaz.geministrator.workflow.CognitiveEventKind
import com.hereliesaz.geministrator.workflow.PeerIntent

/**
 * The handoffs between [run]'s specialists, from the notes they sent each other ([notes], `CognitiveEventLedger`), for the stalled-handoff card
 * (docs/Memory-Web.md). Two specialists' round trips are counted since their work last moved: since a task of either was completed ([events]),
 * or since one of them gave the other a verdict or a resolution. A round trip is a note one way and a note back, however many notes each sent
 * before the other answered. Each side's notes in the web are those its tasks were given and those made from its work ([signals]).
 *
 * A specialist is named by its task in the world, as the hive's creatures are: the first of its tasks that is not completed, else its first.
 */
internal fun handoffSignals(run: WorkflowRun, notes: List<CognitiveEvent>, events: List<WorkflowEvent>, signals: RunSignals): List<HandoffSignal> {
    val tasksByRole = run.taskRuns.values.filter { it.assignedRoleId != null }.groupBy { it.assignedRoleId!!.value }
    val completed = events.filterIsInstance<TaskCompleted>().filter { it.workflowRunId == run.id }
    val said = notes.filter {
        it.runId == run.id.value && it.kind == CognitiveEventKind.NoteSent && it.fromRole != it.toRole && it.fromRole in tasksByRole && it.toRole in tasksByRole
    }.sortedBy { it.at }

    fun notesOf(role: String): List<String> {
        val tasks = tasksByRole.getValue(role).mapTo(HashSet()) { it.taskDefinitionId }
        return (signals.uses.filter { it.task in tasks }.map { it.sporeId } + tasks.flatMap { signals.released[it].orEmpty() }).distinct().sorted()
    }

    fun creatureOf(role: String): String {
        val tasks = tasksByRole.getValue(role).map { it.taskDefinitionId }.sortedBy { it.value }
        val done = completed.mapTo(HashSet()) { it.taskDefinitionId }
        return (tasks.firstOrNull { it !in done } ?: tasks.first()).value
    }

    return said.groupBy { listOf(it.fromRole, it.toRole).sorted() }.map { (pair, between) ->
        val (first, second) = pair
        val tasks = pair.flatMapTo(HashSet()) { role -> tasksByRole.getValue(role).map { it.taskDefinitionId } }
        val moved = maxOf(
            completed.filter { it.taskDefinitionId in tasks }.maxOfOrNull { it.occurredAtEpochMillis } ?: Long.MIN_VALUE,
            between.filter { it.intent == PeerIntent.Verdict || it.intent == PeerIntent.Resolution }.maxOfOrNull { it.at } ?: Long.MIN_VALUE,
        )
        val since = between.filter { it.at > moved }
        // Each stretch of notes going one way is one hand over; two of them are there and back.
        val turns = since.indices.count { it == 0 || since[it].fromRole != since[it - 1].fromRole }
        HandoffSignal(creatureOf(first), creatureOf(second), roundTrips = turns / 2, progressed = since.isEmpty(), firstNotes = notesOf(first), secondNotes = notesOf(second))
    }.sortedWith(compareBy({ it.first }, { it.second }))
}
