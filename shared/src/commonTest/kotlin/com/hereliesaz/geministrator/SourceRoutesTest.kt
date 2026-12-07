package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import com.hereliesaz.geministrator.providers.cli.CliAgentStatus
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

    private fun status(id: String, offered: Boolean = true, enabled: Boolean = false) = CliAgentStatus(
        spec = CliAgentSpecs.byId(id)!!, path = null, version = null, enabled = enabled, passKeys = false, offered = offered,
    )

    @Test
    fun anAgentWithNoVendorSourceIsASourceOfItsOwn() {
        val all = CliAgentSpecs.all.map { status(it.id) }
        val ids = standaloneCliAgents(all).map { it.spec.id }
        assertTrue("cli-qwen" in ids && "cli-amp" in ids && "cli-copilot" in ids)
        // The four a vendor Source already carries are not listed twice.
        listOf("cli-claude", "cli-codex", "cli-gemini", "cli-grok").forEach { assertTrue(it !in ids, it) }
    }

    @Test
    fun anAgentTheHostCannotRunIsNotListed() {
        // A phone has no route for some agents: they stay out of the picker (Settings says why).
        assertTrue(standaloneCliAgents(listOf(status("cli-aider", offered = false), status("cli-qwen"))).map { it.spec.id } == listOf("cli-qwen"))
    }

    @Test
    fun aListedAgentsPageHoldsTheAgentAndNothingElse() {
        val entry = ProviderCatalog.entry("cli-qwen")!!
        val routes = sourceRoutes(entry, canSaveKey = true, canConnectFree = true, localAgents = mapOf("cli-qwen" to "Qwen Code"))
        assertEquals(listOf(SourceRouteKind.LocalAgent), routes.map { it.kind })
        assertEquals("cli-qwen", routes.single().agentId)
        // Where the host does not know it, the page offers nothing rather than a free link or a key that does not apply.
        assertTrue(sourceRoutes(entry, canSaveKey = true, canConnectFree = true, localAgents = emptyMap()).isEmpty())
    }
}
