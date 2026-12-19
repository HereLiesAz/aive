package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.PluginInspection
import com.hereliesaz.geministrator.providers.cli.PluginKit
import com.hereliesaz.geministrator.providers.cli.PluginSourceHost
import com.hereliesaz.geministrator.providers.cli.PluginSourceInstalled

/** The desktop's plugin source: a pinned, read-only git fetch, a plain-words summary, and a copy of declared skills and agents only. */
class DesktopPluginSourceHost(
    private val engine: RoleKitGlobal = RoleKitGlobal(),
    private val fetcher: suspend (String, String, String) -> PluginFetched = { u, c, f -> PluginFetch().fetch(u, c, f) },
) : PluginSourceHost {
    @Volatile private var waiting: PluginInspection? = null

    override suspend fun inspect(url: String, commit: String, folder: String): List<String> {
        waiting = null
        val found = runCatching { fetcher(url, commit, folder).let { PluginKit.inspect(it.files, it.otherPaths) } }
        return found.fold({ waiting = it; it.lines() }, { listOf("Could not look inside it: ${it.message}") })
    }

    override suspend fun preview(): List<String> {
        val plugin = waiting ?: return emptyList()
        val targets = engine.targetsFor("cli-claude", PluginKit.claudeFiles(plugin))
        return if (targets.isEmpty()) listOf("Nothing in it can be copied.") else engine.describe(targets)
    }

    override suspend fun install(): List<String> {
        val plugin = waiting ?: return listOf("Look inside a plugin first.")
        val targets = engine.targetsFor("cli-claude", PluginKit.claudeFiles(plugin))
        if (targets.isEmpty()) return listOf("Nothing in it can be copied.")
        return engine.install(PluginKit.slugOf(plugin), targets).also { waiting = null }
    }

    override suspend fun installed(): List<PluginSourceInstalled> =
        engine.installedRoles().filter { it.startsWith("plug-") }.sorted().map { PluginSourceInstalled(it, it.removePrefix("plug-")) }

    override suspend fun remove(slug: String): List<String> = engine.remove(slug).ifEmpty { listOf("Nothing was written for it.") }
    override suspend fun check(slug: String): List<String> = engine.check(slug).ifEmpty { listOf("Nothing was written for it.") }
}
