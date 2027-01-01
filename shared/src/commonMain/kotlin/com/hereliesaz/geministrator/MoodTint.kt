package com.hereliesaz.geministrator

import androidx.compose.ui.graphics.Color
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.queen.QueenNote
import com.hereliesaz.geministrator.queen.QueenRelay
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.Serializable

/**
 * The mood ring: a very faint wash on the glass (docs/BRANDING.md). A creature's card takes its own trouble and the queen's
 * card hers, only what the keeper needs to know at once; the chat takes the whole swarm's Echo.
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

/** How strong a card's wash is. */
internal const val MOOD_WASH = 0.08f

/** The chat's wash at the hive's full Echo. */
internal const val CHAT_WASH = 0.10f

internal val EchoHue = Color(0xFF9B6BFF)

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
 * The chat, for the whole swarm: violet, deepening with the hive's Echo. Half of it is the creatures' own cumulative Echo
 * ([echo], hundredths), half is how few different Sources can answer ([reachableSources]). None without a run or a count.
 * If the native core cannot load there is no wash; the swarm view already says why.
 */
internal fun hiveEchoWash(run: WorkflowRun?, echo: Map<RoleDefinitionId, Int>, reachableSources: Int?, values: EcologyValues = EcologyValues()): Color {
    val tasks = run?.definitionSnapshot?.tasks ?: return Color.Transparent
    if (reachableSources == null) return Color.Transparent
    val readings = tasks.mapNotNull { run.taskRuns[it.id]?.assignedRoleId ?: it.roleId }.distinct().mapNotNull(echo::get)
    val percent = try {
        askQueenRules<HiveEchoing, Int>("signals.hiveEcho", HiveEchoing(readings, reachableSources, values.echoSeptic))
    } catch (_: NativeCoreUnavailable) {
        return Color.Transparent
    }
    return EchoHue.copy(alpha = CHAT_WASH * percent / 100f)
}

@Serializable
private data class HiveEchoing(val readings: List<Int>, val sources: Int, val septic: Int)
