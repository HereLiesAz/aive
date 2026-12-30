package com.hereliesaz.geministrator.queen

import kotlinx.serialization.Serializable

/** What the queen found missing. A closed set: the keeper's words for each live in string resources, never in run text. */
enum class MissingKind {
    NoSource, NoPlanner, NoReviewer, PairBroken, SameSource,

    // The reviewer was not asked (see missingForSkippedReviewer): its model has no price under a dollar cap, the hourly cap has no room, the Source has no room, or no second Source.
    ReviewerSkippedNoPrice, ReviewerSkippedOverCap, ReviewerSkippedNoRoom, ReviewerSkippedNoSecondSource,

    // Her own model was needed (the tutorial's start, a dispute) and there was no usable Source for it.
    QueenAway,
}

/** Where the keeper goes to get it: an existing place, never a new one. */
enum class MissingFix { ConnectSource, EnableRole, EditRole, RaiseCap }

/** One missing thing. [detail] is a role name or a short rule, never model text. */
@Serializable
data class Missing(val kind: MissingKind, val detail: String?, val fix: MissingFix)

@Serializable
private data class MissingPlanningAsk(val linkedSourceIds: List<String>, val plannerPin: String?, val reviewerPin: String?)

/**
 * What is missing for the queen to plan and review (pure; no model needed): no linked Source at all, or a planner
 * and reviewer that would both run on the same Source (only role independence then, a second Source would be a truer
 * second opinion). [linkedSourceIds] are the Sources that can answer; the pins are the roles' own choices, or null.
 */
fun missingForPlanning(linkedSourceIds: List<String>, plannerPin: String?, reviewerPin: String?): List<Missing> =
    askQueenRules("planning.missingForPlanning", MissingPlanningAsk(linkedSourceIds, plannerPin, reviewerPin))

@Serializable
private data class MissingNotesAsk(val runId: String, val missing: List<Missing>, val level: QueenLevel)

/** The existing places a note about a missing thing leads to. */
private enum class MissingLink { Connections, Roster, Limits }

@Serializable
private data class MissingNoteView(val id: String, val voice: QueenVoice, val args: List<String>, val link: MissingLink)

/**
 * What she says once in Messages about [missing]: one note per missing thing, with a link to the existing place
 * where it is fixed. The advice that a second Source would give a truer second opinion is only for Helpful; the
 * rest block her work and are always said. Stable ids, so the same state gives the same notes.
 */
internal fun missingNotes(runId: String, missing: List<Missing>, level: QueenLevel): List<QueenNote> =
    askQueenRules<MissingNotesAsk, List<MissingNoteView>>("planning.missingNotes", MissingNotesAsk(runId, missing, level))
        .map { note ->
            val link = when (note.link) {
                MissingLink.Connections -> QueenLink.Connections
                MissingLink.Roster -> QueenLink.Roster
                MissingLink.Limits -> QueenLink.Limits
            }
            QueenNote(note.id, note.voice, note.args, link)
        }

/**
 * What she adds to a run's [known] missing things when her own model is needed (the tutorial's start) and none is usable:
 * one [MissingKind.QueenAway] line, leading to Connections. Nothing when she already said there is no Source ([MissingKind.NoSource]
 * or [MissingKind.QueenAway]), so it is said once per run and never repeated.
 */
fun missingWhenQueenAway(known: List<Missing>): List<Missing> =
    known + listOfNotNull(askQueenRules<List<Missing>, Missing?>("planning.missingWhenQueenAway", known))
