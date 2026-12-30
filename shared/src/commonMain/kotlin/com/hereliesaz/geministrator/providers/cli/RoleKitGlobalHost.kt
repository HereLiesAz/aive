package com.hereliesaz.geministrator.providers.cli

import androidx.compose.runtime.compositionLocalOf

/**
 * One role in Evolve › Local agents › Role kits: [installed] is whether a global install of its kit is in place (off until the keeper turns it
 * on); [fromStore] is whether it came in a Store package, which can also be used for one run without being installed.
 */
data class RoleKitGlobalRole(val roleId: String, val name: String, val installed: Boolean, val fromStore: Boolean = false)

/**
 * The per-role, opt-in install of a role's kit into each vendor CLI's own user config (docs/Local-CLI-Agents.md, "Role kits"). Null
 * where the host cannot run programs (the screen is then not offered). Every method returns plain-words lines to show.
 */
interface RoleKitGlobalHost {
    /** Whether the folders are in the phone's hidden Linux runtime, where only The Aive starts the agents. */
    val inRuntime: Boolean get() = false

    suspend fun roles(): List<RoleKitGlobalRole>

    /** What turning the role on would write, and where, one line each; empty when no CLI that is on has a verified place for it. */
    suspend fun preview(roleId: String): List<String>

    /** Writes it (the screen has asked and been answered yes) and says what was done. */
    suspend fun install(roleId: String): List<String>

    /** Keeps a Store kit for the next run ([OneRunKits]) and installs nothing. */
    suspend fun useOnce(roleId: String): List<String>

    /** Deletes exactly what the manifest says was written for the role. */
    suspend fun remove(roleId: String): List<String>

    /** Whether each thing written is still as written. */
    suspend fun check(roleId: String): List<String>
}

val LocalRoleKitGlobalHost = compositionLocalOf<RoleKitGlobalHost?> { null }
