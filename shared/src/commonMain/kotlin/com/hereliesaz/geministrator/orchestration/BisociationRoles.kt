package com.hereliesaz.geministrator.orchestration

import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Which roles the bisociation gate asks (docs/Bisociation.md), the keeper's to set in Settings. All five writing and rhetoric roles at first;
 * a role switched off is simply not asked, and a plan with none of them asked has no `R-bisociation` line. Kept on this device. The logic of
 * the gate stays in [Bisociation]; this holds only the list.
 */
object BisociationRoles {
    const val STORAGE_KEY: String = "aive.bisociation.roles.v1"

    /** The five roles that write or argue: what the gate asks until the keeper chooses. */
    val DEFAULT: Set<String> = setOf("writer", "scriptwriter", "comms-drafter", "lesson-writer", "technical-writer-starter")

    private val settings: Settings? by lazy { runCatching { Settings() }.getOrNull() }
    private val json = Json

    private val state: MutableStateFlow<Set<String>> by lazy { MutableStateFlow(read()) }

    /** The roles asked now. */
    val enabled: StateFlow<Set<String>> get() = state

    /** Asks (or stops asking) [roleId]. Only the five default roles can be switched. */
    fun set(roleId: String, on: Boolean) {
        if (roleId !in DEFAULT) return
        state.value = if (on) state.value + roleId else state.value - roleId
        runCatching { settings?.putString(STORAGE_KEY, json.encodeToString(ListSerializer(String.serializer()), state.value.sorted())) }
    }

    private fun read(): Set<String> {
        val stored = runCatching { settings?.getStringOrNull(STORAGE_KEY) }.getOrNull() ?: return DEFAULT
        return runCatching { json.decodeFromString(ListSerializer(String.serializer()), stored).filter { it in DEFAULT }.toSet() }.getOrDefault(DEFAULT)
    }

    /** A role id said as words: `comms-drafter` as "Comms drafter". */
    fun displayName(roleId: String): String = roleId.replace('-', ' ').replaceFirstChar { it.uppercase() }
}
