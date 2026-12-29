package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger
import com.hereliesaz.geministrator.memory.procedural.HabitReplayPlanner
import com.hereliesaz.geministrator.persistence.habitReplayLedgerPath

/** The app's one replay ledger, in a file of its own, and the planner that reads it. */
internal object HabitReplayHost {
    val ledger: HabitReplayLedger by lazy {
        HabitReplayLedger(habitReplayLedgerPath()) { MemoryRuntimeBridge.habitFormationSettings() }
            .also { ledger ->
                ledger.problem.value?.let { appLog("Habits", "The replay ledger cannot be read, so nothing replays: $it") }
                MemoryRuntimeBridge.replayLedger = ledger
            }
    }

    val planner: HabitReplayPlanner by lazy { HabitReplayPlanner(ledger) { MemoryRuntimeBridge.habitLearningOn() } }
}
