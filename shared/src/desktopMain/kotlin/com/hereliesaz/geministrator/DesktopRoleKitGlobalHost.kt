package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.azphalt.AzphaltTextAssetStore
import com.hereliesaz.geministrator.azphalt.SettingsAzphaltTextAssetStore
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import com.hereliesaz.geministrator.providers.cli.StoreRoleKit
import com.hereliesaz.geministrator.providers.cli.RoleKit
import com.hereliesaz.geministrator.providers.cli.RoleKitGlobalHost
import com.hereliesaz.geministrator.providers.cli.RoleKitGlobalRole

/** The desktop's global role-kit install: for the CLIs the keeper turned on that have a verified user-level place ([RoleKit.globalSupported]). */
class DesktopRoleKitGlobalHost(
    private val engine: RoleKitGlobal = RoleKitGlobal(),
    private val settings: CliAgentSettings = CliAgentSettings(),
    private val textAssets: AzphaltTextAssetStore = SettingsAzphaltTextAssetStore(runCatching { com.russhwolf.settings.Settings() }.getOrElse { com.hereliesaz.geministrator.persistence.InMemorySettings() }),
) : RoleKitGlobalHost {
    private fun providers(): List<String> = CliAgentSpecs.all.map { it.id }.filter { settings.enabled(it) && it in RoleKit.globalSupported }

    /** The app's own roles, and the roles in installed Store skill kits (`kit/<slug>.md`, see [StoreRoleKit]). */
    private suspend fun allRoles(): List<RoleDefinition> {
        val store = runCatching {
            textAssets.installed().flatMap { (packageId, _) -> StoreRoleKit.roles(textAssets.files(packageId)) }
        }.getOrDefault(emptyList())
        return (RoleKitSource.all() + store).distinctBy { it.id }
    }

    private suspend fun role(id: String) = allRoles().firstOrNull { it.id.value == id }

    override suspend fun roles(): List<RoleKitGlobalRole> {
        val on = engine.installedRoles()
        val roles = allRoles()
        val known = roles.map { RoleKit.slugOf(it) }.toSet()
        // Something written for a role that is gone (a Store package removed) is still listed, so it can still be removed.
        return roles.map { RoleKitGlobalRole(it.id.value, it.name, RoleKit.slugOf(it) in on) } + (on - known).filterNot { it.startsWith("plug-") }.sorted().map { RoleKitGlobalRole(it, it, true) }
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

    override suspend fun remove(roleId: String): List<String> {
        val slug = role(roleId)?.let { RoleKit.slugOf(it) } ?: RoleKit.slug(roleId)
        return engine.remove(slug).ifEmpty { listOf("Nothing was written for it.") }
    }

    override suspend fun check(roleId: String): List<String> {
        val slug = role(roleId)?.let { RoleKit.slugOf(it) } ?: RoleKit.slug(roleId)
        return engine.check(slug).ifEmpty { listOf("Nothing was written for it.") }
    }
}
