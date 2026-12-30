package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.KitFile
import com.hereliesaz.geministrator.providers.cli.OneRunKit

/**
 * Puts a one-run kit ([OneRunKit]) into the home folder for as long as the steps using it run, for a phone, where the app does not see the copy
 * of the repository a CLI works in. The kit goes when the last step holding it ends. One the person installed already is left as it is.
 */
class OneRunHomeKits(private val engine: RoleKitGlobal) {
    private val holders = mutableMapOf<String, Int>()

    /** Writes [files] for [cli] and returns what was done; null when the kit is installed already, and there is then nothing to [release]. */
    @Synchronized
    fun hold(kit: OneRunKit, cli: String, files: List<KitFile>): List<String>? {
        val held = holders[kit.slug] ?: 0
        if (held == 0 && kit.slug in engine.installedRoles()) return null
        val said = engine.install(kit.slug, engine.targetsFor(cli, files))
        holders[kit.slug] = held + 1
        return said
    }

    @Synchronized
    fun release(kit: OneRunKit) {
        val left = (holders[kit.slug] ?: return) - 1
        if (left > 0) holders[kit.slug] = left else { holders.remove(kit.slug); engine.remove(kit.slug) }
    }
}
