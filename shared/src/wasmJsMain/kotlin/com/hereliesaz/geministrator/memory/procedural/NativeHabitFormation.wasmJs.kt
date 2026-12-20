package com.hereliesaz.geministrator.memory.procedural

// The browser cannot load a native library; it forms habits with HabitFormation, HabitSequences and HabitOffers (docs/NATIVE-LIBRARIES.md).
internal actual fun formHabitsNatively(traces: List<ProcedureTrace>, settings: HabitSettings): List<FormedHabit>? = null

internal actual fun formSequencesNatively(traces: List<ProcedureTrace>, settings: HabitSettings): List<FormedSequence>? = null

internal actual fun habitOfferTextNatively(
    traces: List<ProcedureTrace>,
    objective: String,
    nowEpochMillis: Long,
    settings: HabitSettings,
): NativeOfferText? = null

internal actual fun describeHabitsNatively(traces: List<ProcedureTrace>, nowEpochMillis: Long, settings: HabitSettings): List<String>? = null
