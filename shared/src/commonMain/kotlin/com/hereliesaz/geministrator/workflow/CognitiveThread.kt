package com.hereliesaz.geministrator.workflow

/** One row of a note's thread, ready for a screen to draw: who, to whom, what kind of note, and how far it got. No wording is chosen here. */
internal data class CognitiveThreadRow(
    val noteId: String,
    val fromRole: String,
    val toRole: String,
    val intent: PeerIntent,
    val text: String,
    val sentAt: Long,
    /** The note this one answers; null for the first note of the thread. */
    val replyTo: String?,
    /** How many answers deep the note sits; the first note is 0. */
    val depth: Int,
    val outcome: CognitiveOutcome,
    val acknowledgedAt: Long?,
    /** Further causes it cited, as links to other notes (the thread still nests by [replyTo] alone). Only ids kept in this view are linked. */
    val alsoCauses: List<String> = emptyList(),
    /** The app chose the receiver for a skill the sender asked for ([CognitiveEvent.recruited]). */
    val recruited: Boolean = false,
    /** The run it was sent in; null when that was not recorded. */
    val run: String? = null,
)

/** How far a note got, from observed events only: nothing is said about whether it was read well or agreed with. */
internal enum class CognitiveOutcome { Sent, Rejected, Uncertain }

/** One further cause of a note as a screen draws it: the note cited, and whether it was sent in another run. */
internal data class FurtherCause(val note: CognitiveThreadRow, val otherRun: Boolean)

/** The notes [row] cites besides the one it answers, looked up in every thread at hand, in the order cited. */
internal fun furtherCauses(row: CognitiveThreadRow, threads: List<List<CognitiveThreadRow>>): List<FurtherCause> {
    if (row.alsoCauses.isEmpty()) return emptyList()
    val byId = threads.flatten().associateBy { it.noteId }
    return row.alsoCauses.mapNotNull { id -> byId[id]?.let { FurtherCause(it, it.run != null && row.run != null && it.run != row.run) } }
}

/** Folds the events of one thread (see [CognitiveEventLedger.thread]) into rows, in the order the notes were first seen. */
internal fun cognitiveThreadRows(events: List<CognitiveEvent>): List<CognitiveThreadRow> {
    val byNote = LinkedHashMap<String, MutableList<CognitiveEvent>>()
    for (event in events) byNote.getOrPut(event.noteId) { mutableListOf() }.add(event)
    val parents = byNote.mapValues { (_, list) -> list.firstNotNullOfOrNull { it.replyTo } }
    fun depthOf(id: String): Int {
        var depth = 0
        var current = parents[id]
        val seen = mutableSetOf(id)
        while (current != null && current in byNote && seen.add(current)) { depth++; current = parents[current] }
        return depth
    }
    return byNote.map { (id, list) ->
        val delivery = list.firstOrNull { it.kind != CognitiveEventKind.NoteAcknowledged } ?: list.first()
        CognitiveThreadRow(
            noteId = id, fromRole = delivery.fromRole, toRole = delivery.toRole, intent = delivery.intent, text = delivery.text,
            sentAt = delivery.at, replyTo = parents[id], depth = depthOf(id),
            outcome = when (delivery.kind) {
                CognitiveEventKind.NoteRejected -> CognitiveOutcome.Rejected
                CognitiveEventKind.NoteUncertain -> CognitiveOutcome.Uncertain
                else -> CognitiveOutcome.Sent
            },
            acknowledgedAt = list.firstOrNull { it.kind == CognitiveEventKind.NoteAcknowledged }?.at,
            alsoCauses = delivery.alsoCauses.filter { it in byNote && it != id },
            recruited = delivery.recruited, run = delivery.run,
        )
    }
}

/**
 * Groups [events] into threads, newest thread first: each thread is the rows from one first note (one that answers nothing, or answers a note
 * no longer kept) through its replies. At most [limit] threads are returned.
 */
internal fun cognitiveThreads(events: List<CognitiveEvent>, limit: Int = 8): List<List<CognitiveThreadRow>> {
    val rows = cognitiveThreadRows(events)
    val known = rows.map { it.noteId }.toSet()
    val children = rows.groupBy { it.replyTo }
    val roots = rows.filter { it.replyTo == null || it.replyTo !in known }
    fun walk(row: CognitiveThreadRow, seen: MutableSet<String>): List<CognitiveThreadRow> =
        if (!seen.add(row.noteId)) emptyList() else listOf(row) + children[row.noteId].orEmpty().flatMap { walk(it, seen) }
    return roots.map { walk(it, mutableSetOf()) }.sortedByDescending { thread -> thread.maxOf { it.sentAt } }.take(limit)
}

/** Observed tallies over a set of rows: notes still waiting per recipient role, and how many ended each way. No rate or quality is inferred. */
internal data class CognitiveQueueSummary(
    /** Sent notes with no acknowledgement yet, by recipient role (largest first, then role). */
    val waiting: List<Pair<String, Int>>,
    val answered: Int,
    val refused: Int,
    val uncertain: Int,
)

internal fun cognitiveQueueSummary(events: List<CognitiveEvent>): CognitiveQueueSummary {
    val rows = cognitiveThreadRows(events)
    val sent = rows.filter { it.outcome == CognitiveOutcome.Sent }
    return CognitiveQueueSummary(
        waiting = sent.filter { it.acknowledgedAt == null }.groupingBy { it.toRole }.eachCount().toList()
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first }),
        answered = sent.count { it.acknowledgedAt != null },
        refused = rows.count { it.outcome == CognitiveOutcome.Rejected },
        uncertain = rows.count { it.outcome == CognitiveOutcome.Uncertain },
    )
}

/**
 * What the observed peer notes say about one creature's role, from events only: notes it sent and how each ended, notes it received, and
 * notes sent to it that nothing has acknowledged yet. No rate, quality or mood is inferred; null counts are simply not shown.
 */
internal data class CreatureCollaboration(
    val sent: Int, val answered: Int, val refused: Int, val unconfirmed: Int, val received: Int, val waitingForIt: Int,
    /** Of those it received, the ones it was chosen for because the sender asked for a skill. */
    val calledIn: Int = 0,
) {
    val isEmpty: Boolean get() = sent == 0 && received == 0 && waitingForIt == 0
}

internal fun creatureCollaboration(roleId: String?, events: List<CognitiveEvent>): CreatureCollaboration {
    if (roleId == null) return CreatureCollaboration(0, 0, 0, 0, 0, 0)
    val rows = cognitiveThreadRows(events)
    val mine = rows.filter { it.fromRole == roleId }
    val toMe = rows.filter { it.toRole == roleId && it.outcome == CognitiveOutcome.Sent }
    return CreatureCollaboration(
        sent = mine.count { it.outcome == CognitiveOutcome.Sent },
        answered = mine.count { it.outcome == CognitiveOutcome.Sent && it.acknowledgedAt != null },
        refused = mine.count { it.outcome == CognitiveOutcome.Rejected },
        unconfirmed = mine.count { it.outcome == CognitiveOutcome.Uncertain },
        received = toMe.size,
        waitingForIt = toMe.count { it.acknowledgedAt == null },
        calledIn = toMe.count { it.recruited },
    )
}
