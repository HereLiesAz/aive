package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.CreatureSet
import com.hereliesaz.geministrator.CreatureSetBook
import com.hereliesaz.geministrator.EcologyEpoch
import com.hereliesaz.geministrator.EcologyValueBook
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.hereliesaz.geministrator.persistence.readQuarantining
import com.hereliesaz.geministrator.persistence.refuseIfUnreadable
import com.hereliesaz.geministrator.withPlatformLock
import com.russhwolf.settings.Settings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One thing the queen did herself, or asked for and was refused. */
@Serializable
internal data class QueenAct(
    val atEpochMillis: Long,
    val runId: String,
    val change: QueenChange,
    /** Null when it was done. */
    val refused: QueenRefusalReason? = null,
    /** What the app said when it could not apply a change she may make. */
    val detail: String = "",
)

@Serializable
private data class AuthorityState(
    val acts: List<QueenAct> = emptyList(),
    val epochs: List<EcologyEpoch> = emptyList(),
    /** Per run, the steps that had ended when she was last asked. */
    val turns: Map<String, Int> = emptyMap(),
    /** Per run, when the rest she called began, so that only that one is hers to lift. */
    val rests: Map<String, Long> = emptyMap(),
    /** Her settings of creatures' Echo and reserve. */
    val creatureSets: List<CreatureSet> = emptyList(),
)

/**
 * The record of what the queen changed herself and the values she set, kept across starts. Acts, value epochs and creature
 * settings are only added to.
 */
internal class AuthorityBook(settings: Settings) {
    private val settings: Settings = ChunkedStringSettings.unbounded(settings)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var state: AuthorityState =
        this.settings.readQuarantining(KEY) { json.decodeFromString(AuthorityState.serializer(), it) } ?: AuthorityState()

    init {
        install(state)
    }

    private fun install(kept: AuthorityState) {
        EcologyValueBook.install(kept.epochs)
        CreatureSetBook.install(kept.creatureSets)
    }

    private fun change(edit: (AuthorityState) -> AuthorityState): Unit = withPlatformLock(this) {
        val next = edit(state)
        if (next != state) {
            settings.refuseIfUnreadable(KEY) { json.decodeFromString(AuthorityState.serializer(), it) }
            settings.putString(KEY, json.encodeToString(AuthorityState.serializer(), next))
            state = next
            install(next)
        }
    }

    fun acts(runId: String): List<QueenAct> = withPlatformLock(this) { state.acts.filter { it.runId == runId } }

    fun add(act: QueenAct) = change { it.copy(acts = it.acts + act) }

    fun setValue(name: String, number: Int, atEpochMillis: Long) = change {
        val values = it.epochs.lastOrNull()?.values.orEmpty() + (name to number)
        it.copy(epochs = it.epochs + EcologyEpoch(atEpochMillis, values))
    }

    fun setCreature(set: CreatureSet) = change { it.copy(creatureSets = it.creatureSets + set) }

    /** True, once, when more steps of [runId] have ended than at the last look. Fewer (a step sent round again) is noted. */
    fun turnDue(runId: String, ended: Int): Boolean = withPlatformLock(this) {
        val last = state.turns[runId] ?: 0
        if (ended != last) change { it.copy(turns = it.turns + (runId to ended)) }
        ended > last
    }

    fun hadTurn(runId: String): Boolean = withPlatformLock(this) { runId in state.turns }

    fun rested(runId: String, sinceEpochMillis: Long) = change { it.copy(rests = it.rests + (runId to sinceEpochMillis)) }

    /** Whether the pause of [runId] that began at [sinceEpochMillis] is the rest she called. */
    fun restIsHers(runId: String, sinceEpochMillis: Long?): Boolean =
        sinceEpochMillis != null && withPlatformLock(this) { state.rests[runId] == sinceEpochMillis }

    private companion object {
        const val KEY = "aive.queen-authority.v1"
    }
}
