package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import com.hereliesaz.geministrator.providers.cli.CliAgentStatus
import com.hereliesaz.geministrator.providers.cli.CliTestResult
import kotlin.test.Test
import kotlin.test.assertEquals

class CliRowStateTest {
    private val missing = CliAgentStatus(CliAgentSpecs.Claude, path = null, version = null, enabled = false, passKeys = false)
    private val failed = CliTestResult(false, "npm exit 1", 0, 1)

    @Test
    fun theRowSaysWhetherItIsInstalledFailedOrMissing() {
        assertEquals(CliRowState.NotInstalled, cliRowState(missing, installing = false))
        assertEquals(CliRowState.Installing, cliRowState(missing, installing = true))
        assertEquals(CliRowState.InstallFailed, cliRowState(missing.copy(lastTest = failed), installing = false))
        assertEquals(CliRowState.CannotInstall, cliRowState(missing.copy(canInstall = false), installing = false))
        val there = missing.copy(path = "/usr/bin/claude")
        assertEquals(CliRowState.Off, cliRowState(there, installing = false))
        assertEquals(CliRowState.On, cliRowState(there.copy(enabled = true), installing = false))
        assertEquals(CliRowState.TestFailed, cliRowState(there.copy(enabled = true, lastTest = failed), installing = false))
    }
}
