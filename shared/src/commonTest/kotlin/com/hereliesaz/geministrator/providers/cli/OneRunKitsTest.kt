package com.hereliesaz.geministrator.providers.cli

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class OneRunKitsTest {
    private val kit = OneRunKit("Poet", "store-poet") { cli, _, _ -> if (cli == "cli-codex") listOf(KitFile("AGENTS.md", "x", KitFileKind.Whole)) else emptyList() }

    @AfterTest
    fun putAside() = OneRunKits.putAside()

    private fun take(run: String, cli: String = "cli-codex") = OneRunKits.take(run, cli, mayEdit = false, place = OneRunKit.Place.Project)

    @Test
    fun everyStepOfTheFirstRunGetsItAndNoOtherRunDoes() {
        OneRunKits.choose(kit)
        assertNotNull(take("run-1"))
        assertNotNull(take("run-1"))
        assertNull(take("run-2"))
        assertEquals("run-1", OneRunKits.state.value?.claimedBy)
    }

    @Test
    fun anAgentItHasNothingForDoesNotTakeIt() {
        OneRunKits.choose(kit)
        assertNull(take("run-1", "cli-goose"))
        assertNull(OneRunKits.state.value?.claimedBy)
        assertNotNull(take("run-2"))
    }

    @Test
    fun puttingItAsideEndsIt() {
        OneRunKits.choose(kit)
        OneRunKits.putAside()
        assertNull(take("run-1"))
    }
}
