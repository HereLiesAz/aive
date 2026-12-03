package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SourceRoutesTest {
    private fun entry(id: String) = ProviderCatalog.entries.first { it.id == id }
    private val agents = mapOf("cli-claude" to "Claude Code", "cli-codex" to "Codex")

    @Test
    fun aVendorWithAnAgentOffersItBetweenFreeAndAKey() {
        val kinds = sourceRoutes(entry(ProviderCatalog.ANTHROPIC_ID), canSaveKey = true, canConnectFree = true, localAgents = agents).map { it.kind }
        assertEquals(listOf(SourceRouteKind.LocalAgent, SourceRouteKind.ApiKey), kinds)
    }

    @Test
    fun aKeylessSourceOffersAFreeLinkFirst() {
        val free = ProviderCatalog.entries.first { it.keyOptional && cliAgentsFor(it.id).isEmpty() }
        val routes = sourceRoutes(free, canSaveKey = true, canConnectFree = true, localAgents = agents)
        assertEquals(SourceRouteKind.Keyless, routes.first().kind)
    }

    @Test
    fun aRouteTheDeviceCannotTakeIsNotListed() {
        // No agent host here (a browser), and nowhere to keep a key: nothing is offered, and the page says so.
        assertTrue(sourceRoutes(entry(ProviderCatalog.OPENAI_ID), canSaveKey = false, canConnectFree = false, localAgents = emptyMap()).isEmpty())
        // An agent the device does not know is not offered.
        assertTrue(sourceRoutes(entry(ProviderCatalog.GEMINI_ID), canSaveKey = true, canConnectFree = true, localAgents = agents).none { it.kind == SourceRouteKind.LocalAgent })
    }

    @Test
    fun theAgentsAreTheSameVendorsOwn() {
        assertEquals(listOf("cli-claude"), cliAgentsFor(ProviderCatalog.ANTHROPIC_ID))
        assertEquals(listOf("cli-codex"), cliAgentsFor(ProviderCatalog.OPENAI_ID))
        assertTrue(cliAgentsFor(ProviderCatalog.GROQ_ID).isEmpty())
    }
}
