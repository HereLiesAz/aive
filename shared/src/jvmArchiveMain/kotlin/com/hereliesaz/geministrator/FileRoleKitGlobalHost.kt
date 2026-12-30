package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.azphalt.AzphaltTextAssetStore
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import com.hereliesaz.geministrator.providers.cli.OneRunKit
import com.hereliesaz.geministrator.providers.cli.OneRunKits
import com.hereliesaz.geministrator.providers.cli.RoleKit
import com.hereliesaz.geministrator.providers.cli.RoleKitGlobalHost
import com.hereliesaz.geministrator.providers.cli.RoleKitGlobalRole
import com.hereliesaz.geministrator.providers.cli.StoreRoleKit

/**
 * The global role-kit install, on a computer or in the phone's hidden Linux runtime: for the CLIs the keeper turned on ([enabled]) that have a
 * verified user-level place ([RoleKit.globalSupported]). [ready] is whether there is a home folder to write into.
 */
class FileRoleKitGlobalHost(
    private val engine: RoleKitGlobal,
    private val textAssets: AzphaltTextAssetStore,
    private val enabled: (String) -> Boolean,
    override val inRuntime: Boolean = false,
    private val ready: () -> Boolean = { true },
) : RoleKitGlobalHost {
    private fun providers(): List<String> = if (!ready()) emptyList() else CliAgentSpecs.all.map { it.id }.filter { enabled(it) && it in RoleKit.globalSupported }

    /** The roles in installed Store skill packages (see [StoreRoleKit]). */
    private suspend fun storeRoles(): List<RoleDefinition> = runCatchingCancellable {
        textAssets.installed().flatMap { (packageId, _) -> StoreRoleKit.roles(textAssets.files(packageId)) }
    }.getOrDefault(emptyList())

    private suspend fun allRoles(): List<RoleDefinition> = (RoleKitSource.all() + storeRoles()).distinctBy { it.id }

    private suspend fun role(id: String) = allRoles().firstOrNull { it.id.value == id }

    override suspend fun roles(): List<RoleKitGlobalRole> {
        val on = engine.installedRoles()
        val own = RoleKitSource.all()
        val store = storeRoles().filterNot { role -> own.any { it.id == role.id } }.distinctBy { it.id }
        val known = (own + store).map { RoleKit.slugOf(it) }.toSet()
        return own.map { RoleKitGlobalRole(it.id.value, it.name, RoleKit.slugOf(it) in on) } +
            store.map { RoleKitGlobalRole(it.id.value, it.name, RoleKit.slugOf(it) in on, fromStore = true) } +
            // Something written for a role that is gone (a Store package removed) is still listed, so it can still be removed.
            (on - known).filterNot { it.startsWith("plug-") }.sorted().map { RoleKitGlobalRole(it, it, true) }
    }

    override suspend fun preview(roleId: String): List<String> {
        val role = role(roleId) ?: return emptyList()
        return engine.describe(engine.targets(role, providers()))
    }

    override suspend fun install(roleId: String): List<String> {
        val role = role(roleId) ?: return listOf("That role was not found.")
        val targets = engine.targets(role, providers())
        if (targets.isEmpty()) return listOf("Nothing to write: no agent that is on has a place for it.")
        return engine.install(RoleKit.slugOf(role), targets)
    }

    override suspend fun useOnce(roleId: String): List<String> {
        val role = storeRoles().firstOrNull { it.id.value == roleId } ?: return listOf("That role was not found.")
        OneRunKits.choose(
            OneRunKit(role.name, RoleKit.slugOf(role)) { cli, mayEdit, place ->
                if (place == OneRunKit.Place.Home) RoleKit.globalFilesFor(cli, role, mayEdit) else RoleKit.filesFor(cli, role, mayEdit)
            },
        )
        return emptyList()
    }

    override suspend fun remove(roleId: String): List<String> {
        val slug = role(roleId)?.let { RoleKit.slugOf(it) } ?: RoleKit.slug(roleId)
        return engine.remove(slug).ifEmpty { listOf("Nothing was written for it.") }
    }

    override suspend fun check(roleId: String): List<String> {
        val slug = role(roleId)?.let { RoleKit.slugOf(it) } ?: RoleKit.slug(roleId)
        return engine.check(slug).ifEmpty { listOf("Nothing was written for it.") }
    }
}
