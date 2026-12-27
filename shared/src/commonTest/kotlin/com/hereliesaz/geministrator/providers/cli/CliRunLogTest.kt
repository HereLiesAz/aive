package com.hereliesaz.geministrator.providers.cli

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CliRunLogTest {
    @Test
    fun theLogKeepsWhatWasPrintedAndLeavesOutEmptyStreams() {
        val log = CliRunLog.compose(listOf("agent: Codex"), listOf("stdout" to "hello", "stderr" to ""))
        assertTrue("agent: Codex" in log && "==== stdout ====" in log && "hello" in log)
        assertFalse("stderr" in log)
    }
}
