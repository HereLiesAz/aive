package com.hereliesaz.geministrator.providers.cli

import androidx.compose.runtime.compositionLocalOf

/** A plugin that was installed: [slug] is how the manifest files it, [label] what to call it. */
data class PluginSourceInstalled(val slug: String, val label: String)

/** One hook or server of the waiting plugin that may be installed if the person approves it: [line] says all it does. */
data class PluginChoice(val id: String, val line: String)

/** What looking inside a plugin found: the summary, what may be approved one by one, and whether its text can be used for one run. */
data class PluginLook(val lines: List<String>, val choices: List<PluginChoice> = emptyList(), val forOneRun: Boolean = false)

/**
 * Plugins from a vendor marketplace or a git repository, pinned to one commit (docs/Local-CLI-Agents.md, "Role kits"). Null where the host
 * cannot fetch one. Looking inside fetches the commit read-only and runs nothing; install writes the skills, agents and commands that carry
 * nothing that runs by itself, and each hook and server the person approved, with the plugin's files each of them uses. They go in files and folders
 * named `aive-plug-` or, where an agent keeps them in one settings file, in that file.
 */
interface PluginSourceHost {
    /** Whether the folders are in the phone's hidden Linux runtime, where only The Aive starts the agents. */
    val inRuntime: Boolean get() = false

    /** Reads the `marketplace.json` of [url] at the full 40-character [commit] and says which plugins it lists and where each is. */
    suspend fun marketplace(url: String, commit: String): Marketplace

    /** Fetches and reads the plugin at [folder] of [url] at the full 40-character [commit], keeps it as the one waiting, and says what is in it in plain words. */
    suspend fun inspect(url: String, commit: String, folder: String): PluginLook

    /** What installing the waiting plugin with the [approved] hooks and servers would write and where, one line each; empty when it would write nothing. */
    suspend fun preview(approved: Set<String>): List<String>

    /** Writes the waiting plugin's files and the [approved] hooks and servers (asked and answered yes by the screen). */
    suspend fun install(approved: Set<String>): List<String>

    /** Keeps the waiting plugin's skills, agents and commands for the next run, and installs nothing. */
    suspend fun useOnce(): List<String>

    suspend fun installed(): List<PluginSourceInstalled>
    suspend fun remove(slug: String): List<String>
    suspend fun check(slug: String): List<String>
}

val LocalPluginSourceHost = compositionLocalOf<PluginSourceHost?> { null }
