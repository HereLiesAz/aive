package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.KitFile
import com.hereliesaz.geministrator.providers.cli.Marketplace
import com.hereliesaz.geministrator.providers.cli.MarketplaceKit
import com.hereliesaz.geministrator.providers.cli.OneRunKit
import com.hereliesaz.geministrator.providers.cli.OneRunKits
import com.hereliesaz.geministrator.providers.cli.PluginChoice
import com.hereliesaz.geministrator.providers.cli.PluginInspection
import com.hereliesaz.geministrator.providers.cli.PluginKit
import com.hereliesaz.geministrator.providers.cli.PluginLook
import com.hereliesaz.geministrator.providers.cli.PluginSourceHost
import com.hereliesaz.geministrator.providers.cli.PluginSourceInstalled
import com.hereliesaz.geministrator.providers.cli.PluginTree
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Plugins from a git repository, on a computer or in the phone's hidden Linux runtime ([inRuntime]): a pinned, read-only git fetch, a plain-words
 * summary, a copy of the skills, agents and commands that carry nothing that runs by itself, and the hooks and servers the person approved one by
 * one, each with the plugin's files it uses. An approval is for what was looked at: the files written are the ones that were read then.
 */
class FilePluginSourceHost(
    private val engine: RoleKitGlobal,
    override val inRuntime: Boolean = false,
    private val marketplaces: suspend (String, String) -> PluginTree,
    private val fetcher: suspend (String, String, String) -> PluginTree,
) : PluginSourceHost {
    constructor(engine: RoleKitGlobal, fetch: PluginFetch, inRuntime: Boolean = false) :
        this(engine, inRuntime, { url, commit -> fetch.fetchOnly(url, commit, MarketplaceKit.PATHS.toSet()) }, fetch::fetch)

    @Volatile private var waiting: PluginInspection? = null

    override suspend fun marketplace(url: String, commit: String): Marketplace =
        runCatchingCancellable { MarketplaceKit.read(marketplaces(url, commit).files.mapValues { it.value.text() }, url, commit) }
            .getOrElse { Marketplace("", emptyList(), "Could not read it: ${it.message}") }

    override suspend fun inspect(url: String, commit: String, folder: String): PluginLook {
        waiting = null
        val found = runCatchingCancellable {
            val tree = fetcher(url, commit, folder)
            withContext(Dispatchers.Default) { PluginKit.inspect(tree, terminal = !inRuntime, placed = engine::placed) }
        }
            .getOrElse { return PluginLook(listOf("Could not look inside it: ${it.message}")) }
        waiting = found
        return PluginLook(found.lines(), found.runners.filter { it.approvable }.map { PluginChoice(it.id, it.asked) }, forOneRun = found.copiedItems.isNotEmpty())
    }

    /** Everything to write for [plugin], each file with the CLI it is for. */
    private fun targets(plugin: PluginInspection, approved: Set<String>): List<RoleKitGlobalTarget> {
        val files: List<Pair<String, KitFile>> = plugin.clis.flatMap { cli -> PluginKit.filesFor(plugin, cli).map { cli to it } } +
            plugin.clis.flatMap { cli -> PluginKit.runnerFiles(plugin, cli, approved).map { cli to it } }
        return files.distinctBy { it.second.relativePath }.flatMap { (cli, file) -> engine.targetsFor(cli, listOf(file)) }
    }

    override suspend fun preview(approved: Set<String>): List<String> {
        val plugin = waiting ?: return emptyList()
        return engine.describe(targets(plugin, approved))
    }

    override suspend fun install(approved: Set<String>): List<String> {
        val plugin = waiting ?: return listOf("Look inside a plugin first.")
        val targets = targets(plugin, approved)
        if (targets.isEmpty()) return listOf("Nothing in it can be copied.")
        val slug = PluginKit.slugOf(plugin)
        // What an earlier install wrote and this one does not (a hook no longer approved, a skill that is gone) is taken away first.
        val stale = engine.removeExcept(slug, targets.map { it.file.path }.toSet())
        return (stale + engine.install(slug, targets)).also { waiting = null }
    }

    override suspend fun useOnce(): List<String> {
        val plugin = waiting ?: return listOf("Look inside a plugin first.")
        if (plugin.copiedItems.isEmpty()) return listOf("Nothing in it can be copied.")
        OneRunKits.choose(OneRunKit(plugin.name, PluginKit.slugOf(plugin)) { cli, _, place -> PluginKit.filesFor(plugin, cli, project = place == OneRunKit.Place.Project) })
        return emptyList()
    }

    override suspend fun installed(): List<PluginSourceInstalled> =
        engine.installedRoles().filter { it.startsWith("plug-") }.sorted().map { PluginSourceInstalled(it, it.removePrefix("plug-")) }

    override suspend fun remove(slug: String): List<String> = engine.remove(slug).ifEmpty { listOf("Nothing was written for it.") }
    override suspend fun check(slug: String): List<String> = engine.check(slug).ifEmpty { listOf("Nothing was written for it.") }
}
