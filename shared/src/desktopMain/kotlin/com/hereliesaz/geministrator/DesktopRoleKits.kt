package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.azphalt.SettingsAzphaltTextAssetStore
import com.hereliesaz.geministrator.persistence.InMemorySettings
import com.hereliesaz.geministrator.providers.cli.PluginSourceHost
import com.hereliesaz.geministrator.providers.cli.RoleKitGlobalHost

/** What this computer writes into the agents' own user folders. Role kits and plugins share one engine, so they never write its manifest at once. */
object DesktopRoleKits {
    val engine: RoleKitGlobal by lazy { RoleKitGlobal() }

    fun host(): RoleKitGlobalHost = FileRoleKitGlobalHost(
        engine = engine,
        textAssets = SettingsAzphaltTextAssetStore(runCatching { com.russhwolf.settings.Settings() }.getOrElse { InMemorySettings() }),
        enabled = CliAgentSettings()::enabled,
    )

    fun plugins(): PluginSourceHost = FilePluginSourceHost(engine, PluginFetch { DesktopPluginRepository(it) })
}
