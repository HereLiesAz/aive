package com.hereliesaz.geministrator

import androidx.compose.runtime.staticCompositionLocalOf
import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether the workspace agent (the coding agent that works a linked local repository) may change files. Off by
 * default: it plans, applies its change in an isolated worktree and commits a checkpoint, as it always has. While
 * read-only is on it still reads the repository and plans, and stops before anything is written or committed. The switch is in
 * Evolve › Local agents, where the platform has this agent ([LocalWorkspaceAgentMode]).
 */
object WorkspaceAgentMode {
    const val READ_ONLY_KEY: String = "aive.workspace-agent.read-only.v1"

    private val settings: Settings? by lazy { runCatching { Settings() }.onFailure { com.hereliesaz.geministrator.log.AppLog.record("WorkspaceAgentMode", "Settings are not available, so the read-only choice will not be kept: ${it::class.simpleName}") }.getOrNull() }
    private val state: MutableStateFlow<Boolean> by lazy {
        MutableStateFlow(runCatching { settings?.getBoolean(READ_ONLY_KEY, false) }.onFailure { com.hereliesaz.geministrator.log.AppLog.record("WorkspaceAgentMode", "The saved read-only choice could not be read: ${it::class.simpleName}") }.getOrNull() ?: false)
    }

    val readOnly: StateFlow<Boolean> get() = state

    fun setReadOnly(value: Boolean) {
        state.value = value
        // The switch holds for this session even if it cannot be kept; say so in the log.
        runCatching { settings?.putBoolean(READ_ONLY_KEY, value) }.onFailure {
            com.hereliesaz.geministrator.log.AppLog.record("WorkspaceAgentMode", "The read-only choice could not be saved: ${it.message ?: it::class.simpleName}")
        }
    }
}

/** The mode of the platform's workspace agent, or null where there is none (Android): the switch is offered only where it does something. */
val LocalWorkspaceAgentMode = staticCompositionLocalOf<WorkspaceAgentMode?> { null }
