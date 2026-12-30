package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.workflow.CognitiveEvent
import com.hereliesaz.geministrator.workflow.CognitiveEventKind

/*
 * What passes between creatures outside the workflow's own links, drawn as the hive's light (SpatialLights.kt): a note one creature sent
 * another, a creature chosen because a skill was asked for, and a dispute while it is being settled. Each light comes from one
 * recorded event or one dispute that is open at this moment. A note is not a dependency, so no strand is drawn for it.
 */

/** A dispute being settled at this moment: the run it is about and the roles of the two in dispute. */
internal data class DisputeInProgress(val caseKey: String, val runId: String, val parties: Set<String>)

/** One note as the light reads it, by the ids of the bodies: who sent it, who got it, when, and whether the receiver was chosen for a skill. */
internal data class NoteFlight(val from: String, val to: String, val atEpochMillis: Long, val chosen: Boolean)

/** How long a delivered note stays visible, and how long one trip from sender to receiver takes. The log is read every few seconds, so a trip repeats. */
internal const val NOTE_LIGHT_MILLIS = 12_000L
private const val NOTE_TRIP_MILLIS = 2_400L

/** The delivered notes of [events] between two creatures of [run]. A note that was refused or never confirmed is not drawn as delivered. */
internal fun noteFlights(run: WorkflowRun, events: List<CognitiveEvent>): List<NoteFlight> {
    if (events.none { it.run == run.id.value }) return emptyList()
    val bodies = run.taskRuns.entries.associate { (id, task) -> task.id.value to id.value }
    return events.filter { it.run == run.id.value && it.kind == CognitiveEventKind.NoteSent }.mapNotNull { event ->
        val from = bodies[event.fromTask] ?: return@mapNotNull null
        val to = bodies[event.toTask] ?: return@mapNotNull null
        if (from == to) null else NoteFlight(from, to, event.at, event.recruited)
    }
}

/** The bodies in a dispute of [run] that is being settled: the queen's, and each party's own where the run has given its role a task. */
internal fun bodiesInDispute(run: WorkflowRun, queenId: String, disputes: List<DisputeInProgress>): Set<String> {
    val mine = disputes.filter { it.runId == run.id.value }
    if (mine.isEmpty()) return emptySet()
    val parties = mine.flatMapTo(hashSetOf()) { it.parties }
    return run.taskRuns.filterValues { it.assignedRoleId?.value in parties }.keys.mapTo(linkedSetOf(queenId)) { it.value }
}

/**
 * The lights of [notes] and of the bodies [inDispute] at [nowMillis]: a violet light goes from sender to receiver, a chosen receiver glows
 * while its note is shown, and every body in a dispute glows steadily. With [reduced] motion nothing travels: the light stands at the receiver.
 */
internal fun collectiveLights(
    nowMillis: Long, bodies: List<SpatialRenderBody>, notes: List<NoteFlight>, inDispute: Set<String>, reduced: Boolean,
): List<SpatialLight> {
    if (notes.isEmpty() && inDispute.isEmpty()) return emptyList()
    val byId = bodies.associateBy { it.id }
    return buildList {
        for (note in notes) {
            val age = nowMillis - note.atEpochMillis
            if (age !in 0 until NOTE_LIGHT_MILLIS) continue
            val from = byId[note.from] ?: continue
            val to = byId[note.to] ?: continue
            val fading = 1f - age.toFloat() / NOTE_LIGHT_MILLIS
            val along = if (reduced) 1f else (age % NOTE_TRIP_MILLIS).toFloat() / NOTE_TRIP_MILLIS
            add(SpatialLight(pointAlong(listOf(from.position, to.position), along), .42f, .78f, .55f, 1f, 1.3f * fading))
            if (note.chosen) add(SpatialLight(to.position, to.radius * 2.8f, .78f, .55f, 1f, .9f * fading))
        }
        for (id in inDispute) byId[id]?.let { add(SpatialLight(it.position, it.radius * 2.8f, 1f, .35f, .3f, .8f)) }
    }
}

/** The frame's own lights and the [collective] ones, the strongest kept. */
internal fun mergedLights(frame: List<SpatialLight>, collective: List<SpatialLight>): List<SpatialLight> =
    if (collective.isEmpty()) frame else (frame + collective).sortedByDescending { it.strength }.take(MAX_SPATIAL_LIGHTS)
