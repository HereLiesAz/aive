package com.hereliesaz.geministrator.providers.cli

import androidx.compose.runtime.compositionLocalOf

/** A plugin that was installed: [slug] is how the manifest files it, [label] what to call it. */
data class PluginSourceInstalled(val slug: String, val label: String)

/**
 * Plugins from a vendor marketplace or a git repository, pinned to one commit (docs/Local-CLI-Agents.md, "Role kits"). Null where the host
 * cannot run programs. Looking inside fetches the commit read-only and runs nothing; install writes only skills and agents that carry nothing
 * that runs, into Claude Code's own folders, under names starting `aive-plug-`.
 */
interface PluginSourceHost {
    /** Fetches and reads the plugin at [folder] of [url] at the full 40-character [commit], keeps it as the one waiting, and says what is in it in plain words. */
    suspend fun inspect(url: String, commit: String, folder: String): List<String>

    /** What installing the waiting plugin would write and where, one line each. */
    suspend fun preview(): List<String>

    /** Writes the waiting plugin's copied files (asked and answered yes by the screen). */
    suspend fun install(): List<String>

    suspend fun installed(): List<PluginSourceInstalled>
    suspend fun remove(slug: String): List<String>
    suspend fun check(slug: String): List<String>
}

val LocalPluginSourceHost = compositionLocalOf<PluginSourceHost?> { null }
