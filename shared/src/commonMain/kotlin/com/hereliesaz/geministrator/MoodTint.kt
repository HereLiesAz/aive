package com.hereliesaz.geministrator

import androidx.compose.ui.graphics.Color
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.queen.QueenNote
import com.hereliesaz.geministrator.queen.QueenRelay

/**
 * The mood ring: a very faint wash on the glass (docs/BRANDING.md). It says only what the keeper needs to know at once, so a
 * surface with nothing of that kind has no wash. A creature's card takes its own trouble, the queen's card takes hers, and the
 * chat takes the whole swarm's.
 */
internal enum class Mood(private val hue: Color) {
    /** Broken or stopped. */
    Failing(Color(0xFFE5574F)),

    /** Nothing more happens here until the keeper acts. */
    Waiting(Color(0xFF6C9CFF)),

    /** Going wrong: trying again, or nothing moving. */
    Strained(Color(0xFFF0B25D)),
    ;

    val wash: Color get() = hue.copy(alpha = MOOD_WASH)
}

/** How strong a wash is. */
internal const val MOOD_WASH = 0.08f

/** The wash for [mood]; none where there is none. */
internal fun moodWash(mood: Mood?): Color = mood?.wash ?: Color.Transparent

/** A creature's card, the worst first: it failed or was fed by a septic producer; it waits on the keeper; it is trying again. */
internal fun creatureMood(taskRun: TaskRun?, needs: CreatureNeeds?): Mood? {
    val status = taskRun?.status
    return when {
        status == TaskRunStatus.Cancelled -> null
        status == TaskRunStatus.Failed || (needs?.septicInputs ?: 0) > 0 -> Mood.Failing
        taskRun != null && creatureNeedsYou(taskRun) -> Mood.Waiting
        status == TaskRunStatus.Retrying || (taskRun != null && taskRun.attempt > 1 && status != TaskRunStatus.Completed) -> Mood.Strained
        else -> null
    }
}

/** The queen's card: she lacks something she needs to do her work, or something she relays waits on the keeper. */
internal fun queenMood(notes: List<QueenNote>): Mood? = when {
    notes.any { it.voice.relay == QueenRelay.Missing } -> Mood.Failing
    notes.any { it.voice.relay == QueenRelay.Waits } -> Mood.Waiting
    else -> null
}

/**
 * The chat, for the whole swarm: it failed, or was stopped by a spend cap or the Nanny; nothing goes on until the keeper acts;
 * nothing has moved for a while ([stalledForMinutes]). A swarm the keeper rested themself has nothing to tell them.
 */
internal fun swarmMood(run: WorkflowRun?, stalledForMinutes: Int?): Mood? = when {
    run == null || run.status == WorkflowRunStatus.Completed || run.status == WorkflowRunStatus.Cancelled -> null
    run.status == WorkflowRunStatus.Failed || run.spendPause != null || run.globalPause != null -> Mood.Failing
    run.keeperPause != null -> null
    run.status == WorkflowRunStatus.AwaitingHuman -> Mood.Waiting
    stalledForMinutes != null -> Mood.Strained
    else -> null
}
