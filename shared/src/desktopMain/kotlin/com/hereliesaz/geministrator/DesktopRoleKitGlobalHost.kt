package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import com.hereliesaz.geministrator.providers.cli.RoleKit
import com.hereliesaz.geministrator.providers.cli.RoleKitGlobalHost
import com.hereliesaz.geministrator.providers.cli.RoleKitGlobalRole

/** The desktop's global role-kit install: for the CLIs the keeper turned on that have a verified user-level place ([RoleKit.globalSupported]). */
class DesktopRoleKitGlobalHost(
    private val engine: RoleKitGlobal = RoleKitGlobal(),
    private val settings: CliAgentSettings = CliAgentSettings(),
) : RoleKitGlobalHost {
    private fun providers(): List<String> = CliAgentSpecs.all.map { it.id }.filter { settings.enabled(it) && it in RoleKit.globalSupported }

    private suspend fun role(id: String) = RoleKitSource.all().firstOrNull { it.id.value == id }

    override suspend fun roles(): List<RoleKitGlobalRole> {
        val on = engine.installedRoles()
        return RoleKitSource.all().map { RoleKitGlobalRole(it.id.value, it.name, RoleKit.slugOf(it) in on) }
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
        val role = role(roleId) ?: return listOf("That role was not found.")
        return engine.remove(RoleKit.slugOf(role)).ifEmpty { listOf("Nothing was written for it.") }
    }

    override suspend fun check(roleId: String): List<String> {
        val role = role(roleId) ?: return listOf("That role was not found.")
        return engine.check(RoleKit.slugOf(role)).ifEmpty { listOf("Nothing was written for it.") }
    }
}
