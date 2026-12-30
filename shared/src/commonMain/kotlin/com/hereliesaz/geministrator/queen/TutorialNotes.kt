package com.hereliesaz.geministrator.queen

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What the queen says in Messages while she follows a keeper through the tutorial. Each is a closed fact (a count or a yes/no), never
 * text from a model: the words are string resources ([QueenVoice.TutorialProgress] and the others), so saying one costs no model call.
 */
@Serializable
sealed interface TutorialSay {
    /** The keeper has done [done] of [total] steps. Said at Helpful only (see [tutorialNotesFor]). */
    @Serializable
    @SerialName("Progress")
    data class Progress(val done: Int, val total: Int) : TutorialSay

    /** The keeper answered that they were lost: the next lessons are smaller and she asks sooner. */
    @Serializable
    @SerialName("Slower")
    data object Slower : TutorialSay

    /** The tour is over. [reached] is [com.hereliesaz.geministrator.intro.TutorialReach]'s reading of the keeper's answers and what the app saw. */
    @Serializable
    @SerialName("Finished")
    data class Finished(val reached: Boolean) : TutorialSay
}

@Serializable
private data class TutorialKnown(val id: String, val voice: String)

@Serializable
private data class TutorialAfterAsk(val known: List<TutorialKnown>, val runId: String, val say: TutorialSay)

/** The known lines that stay, by place, and the line that goes after them. */
@Serializable
private data class TutorialKept(val keep: List<Int>, val note: LifecycleNote)

@Serializable
private data class TutorialShownAsk(val voices: List<String>, val level: String)

/**
 * [known] (a run's tutorial lines) with [say] added (pure). A repeat of the same line replaces it, the closing line takes the
 * progress line's place, and at most four are kept.
 */
fun tutorialNotesAfter(known: List<QueenNote>, runId: String, say: TutorialSay): List<QueenNote> {
    val kept = askQueenRules<TutorialAfterAsk, TutorialKept>(
        "lifecycle.tutorialNotesAfter",
        TutorialAfterAsk(known.map { TutorialKnown(it.id, it.voice.name) }, runId, say),
    )
    return kept.keep.map { known[it] } + kept.note.note()
}

/** What of a run's tutorial lines shows at [level]: the progress line is Helpful's (Quiet keeps to the slower line and the closing line). */
fun tutorialNotesFor(notes: List<QueenNote>, level: QueenLevel): List<QueenNote> {
    if (notes.isEmpty()) return notes
    return askQueenRules<TutorialShownAsk, List<Int>>("lifecycle.tutorialNotesShown", TutorialShownAsk(notes.map { it.voice.name }, level.name))
        .map { notes[it] }
}
