package com.hereliesaz.geministrator.providers.cli

import kotlin.test.Test
import kotlin.test.assertTrue

class CliInstallScriptUpgradeTest {
    /** Without the upgrade, Termux's newer node cannot load the bootstrap's older libcrypto. */
    @Test
    fun anUpdatingInstallUpgradesBeforeItInstalls() {
        val script = CliRunScript.installScript("0123456789abcdef", CliRunScript.BASE_PACKAGES, null, update = true)!!
        val upgrade = script.indexOf("dist-upgrade")
        assertTrue(upgrade > 0 && upgrade < script.indexOf("install -y"))
    }
}
