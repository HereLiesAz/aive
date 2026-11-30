package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettings
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.FormedSequence
import com.hereliesaz.geministrator.memory.procedural.HabitInvocation
import com.hereliesaz.geministrator.memory.procedural.HabitLog
import com.hereliesaz.geministrator.memory.procedural.HabitLogEntry
import com.hereliesaz.geministrator.memory.procedural.HabitOffers
import com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger
import com.hereliesaz.geministrator.memory.procedural.HabitReplayPlanner
import com.hereliesaz.geministrator.memory.procedural.HabitStepReplay
import com.hereliesaz.geministrator.memory.procedural.ProcedureDeliberationOutcome
import com.hereliesaz.geministrator.memory.procedural.ReplayStatus
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.memory_habits
import com.hereliesaz.geministrator.resources.memory_habits_add_failed
import com.hereliesaz.geministrator.resources.memory_habits_add_to
import com.hereliesaz.geministrator.resources.memory_habits_added
import com.hereliesaz.geministrator.resources.memory_habits_alternative
import com.hereliesaz.geministrator.resources.memory_habits_alternative_operation
import com.hereliesaz.geministrator.resources.memory_habits_close
import com.hereliesaz.geministrator.resources.memory_habits_find
import com.hereliesaz.geministrator.resources.memory_habits_flag
import com.hereliesaz.geministrator.resources.memory_habits_hint
import com.hereliesaz.geministrator.resources.memory_habits_learning
import com.hereliesaz.geministrator.resources.memory_habits_log_copied
import com.hereliesaz.geministrator.resources.memory_habits_log_copy
import com.hereliesaz.geministrator.resources.memory_habits_log_copy_failed
import com.hereliesaz.geministrator.resources.memory_habits_log_empty
import com.hereliesaz.geministrator.resources.memory_habits_log_hide
import com.hereliesaz.geministrator.resources.memory_habits_log_recent
import com.hereliesaz.geministrator.resources.memory_habits_log_show
import com.hereliesaz.geministrator.resources.memory_habits_no_authored
import com.hereliesaz.geministrator.resources.memory_habits_no_match
import com.hereliesaz.geministrator.resources.memory_habits_none
import com.hereliesaz.geministrator.resources.memory_habits_not_recorded
import com.hereliesaz.geministrator.resources.memory_habits_note
import com.hereliesaz.geministrator.resources.memory_habits_off
import com.hereliesaz.geministrator.resources.memory_habits_override
import com.hereliesaz.geministrator.resources.memory_habits_propose
import com.hereliesaz.geministrator.resources.memory_habits_propose_sequence
import com.hereliesaz.geministrator.resources.memory_habits_proposed
import com.hereliesaz.geministrator.resources.memory_habits_recorded
import com.hereliesaz.geministrator.resources.memory_habits_refused
import com.hereliesaz.geministrator.resources.memory_habits_replace
import com.hereliesaz.geministrator.resources.memory_habits_replay_approve
import com.hereliesaz.geministrator.resources.memory_habits_replay_approved
import com.hereliesaz.geministrator.resources.memory_habits_replay_quarantined
import com.hereliesaz.geministrator.resources.memory_habits_replay_revoke
import com.hereliesaz.geministrator.resources.memory_habits_replay_step_line
import com.hereliesaz.geministrator.resources.memory_habits_replay_summary
import com.hereliesaz.geministrator.resources.memory_habits_replay_text_line
import com.hereliesaz.geministrator.resources.memory_habits_replay_unapproved
import com.hereliesaz.geministrator.resources.memory_habits_sequence_line
import com.hereliesaz.geministrator.resources.memory_habits_sequences
import com.hereliesaz.geministrator.resources.memory_habits_stands
import com.hereliesaz.geministrator.resources.memory_habits_stats
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/** The app's one replay ledger and planner, kept with the other durable UI state. */
internal object HabitReplayHost {
    private const val KEY = "procedural.habit-replay.v1"

    val ledger: HabitReplayLedger by lazy {
        HabitReplayLedger(
            load = { DurableUiState.store.getString(KEY) },
            save = { DurableUiState.store.putString(KEY, it) },
        ).also { MemoryRuntimeBridge.replayLedger = it }
    }

    val planner: HabitReplayPlanner by lazy { HabitReplayPlanner(ledger) { MemoryRuntimeBridge.habitLearningOn() } }
}
