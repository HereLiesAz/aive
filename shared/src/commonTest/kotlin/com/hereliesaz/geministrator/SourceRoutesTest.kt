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
        // No agent host here, and nowhere to keep a key: nothing is offered, and the page says so.
        assertTrue(sourceRoutes(entry(ProviderCatalog.OPENAI_ID), canSaveKey = false, canConnectFree = false, localAgents = emptyMap()).isEmpty())
        // An agent the device does not know is not offered.
        assertTrue(sourceRoutes(entry(ProviderCatalog.GEMINI_ID), canSaveKey = true, canConnectFree = true, localAgents = agents).none { it.kind == SourceRouteKind.LocalAgent })
    }

    @Test
    fun anAccountSignInStandsBeforeTheKeyAndOnlyWhereTheDeviceHasOne() {
        val openRouter = entry(ProviderCatalog.OPENROUTER_ID)
        fun kinds(signIn: Boolean, keep: Boolean = true) =
            sourceRoutes(openRouter, canSaveKey = keep, canConnectFree = true, localAgents = emptyMap(), canAccountSignIn = signIn).map { it.kind }
        assertEquals(listOf(SourceRouteKind.AccountSignIn, SourceRouteKind.ApiKey), kinds(signIn = true).takeLast(2))
        assertTrue(SourceRouteKind.AccountSignIn !in kinds(signIn = false))
        // Nowhere to keep the credential: nothing to sign in for.
        assertTrue(SourceRouteKind.AccountSignIn !in kinds(signIn = true, keep = false))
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
        listOf("cli-claude", "cli-codex", "cli-gemini", "cli-antigravity", "cli-grok", "cli-kilo").forEach { assertTrue(it !in ids, it) }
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

    @Test
    fun aVendorsPageOwnsItsKeyItsAccountItsFreeLinkAndItsAgents() {
        assertEquals(listOf("anthropic", "claude-web", "cli-claude"), vendorIds(ProviderCatalog.ANTHROPIC_ID))
        assertEquals(listOf("openai", "chatgpt-web", "chatgpt-guest", "cli-codex"), vendorIds(ProviderCatalog.OPENAI_ID))
        assertEquals(listOf("gemini", "gemini-web", "google-ai-mode", "antigravity-agent", "cli-gemini", "cli-antigravity"), vendorIds(ProviderCatalog.GEMINI_ID))
        assertEquals(listOf("xai", "grok-web", "cli-grok"), vendorIds(ProviderCatalog.XAI_ID))
        assertEquals(listOf("kilo", "cli-kilo"), vendorIds(ProviderCatalog.KILO_ID))
    }

    @Test
    fun guestChatsAreWaysInOnTheirVendorsPage() {
        assertEquals(listOf("perplexity", "perplexity-web", "perplexity-guest"), vendorIds(ProviderCatalog.PERPLEXITY_ID))
        assertEquals(ProviderCatalog.OPENAI_ID, vendorOf(ProviderCatalog.CHATGPT_GUEST_ID))
    }

    @Test
    fun theWaysInAreNotRowsOfTheirOwnAndTheVendorIsNone() {
        assertEquals(ProviderCatalog.ANTHROPIC_ID, vendorOf(ProviderCatalog.CLAUDE_WEB_ID))
        assertEquals(ProviderCatalog.ANTHROPIC_ID, vendorOf("cli-claude"))
        assertEquals(ProviderCatalog.GEMINI_ID, vendorOf(ProviderCatalog.GOOGLE_AI_MODE_ID))
        assertEquals(ProviderCatalog.GEMINI_ID, vendorOf("cli-antigravity"))
        assertEquals(ProviderCatalog.KILO_ID, vendorOf("cli-kilo"))
        assertEquals(null, vendorOf(ProviderCatalog.ANTHROPIC_ID), "a vendor is its own row")
        assertEquals(null, vendorOf(ProviderCatalog.GROQ_ID))
        assertEquals(null, vendorOf("cli-qwen"))
    }

    @Test
    fun everyWayInToAVendorIsOnItsPageWhereTheDeviceCanTakeIt() {
        val everyAgent = CliAgentSpecs.all.associate { it.id to it.displayName }
        for (vendor in SOURCE_VENDORS) {
            val entry = entry(vendor)
            val routes = sourceRoutes(entry, canSaveKey = true, canConnectFree = true, localAgents = everyAgent, canSignIn = true)
            // Each of the vendor's agents has a route of its own.
            assertEquals(cliAgentsFor(vendor), routes.filter { it.kind == SourceRouteKind.LocalAgent }.mapNotNull { it.agentId }, vendor)
            // Its signed-in account, where there is one and the platform offers web accounts at all, is a route (drawn on this page).
            assertEquals(webAccountFor(vendor)?.takeIf { ProviderCatalog.entry(it) != null }, routes.singleOrNull { it.kind == SourceRouteKind.WebAccountLink }?.targetId, vendor)
            // And a key, where the vendor takes one.
            assertEquals(takesKey(entry), routes.any { it.kind == SourceRouteKind.ApiKey }, vendor)
            // Every member Source the catalog has is a route (Google's search route depends on the platform offering it).
            memberSourcesOf(vendor).filter { ProviderCatalog.entry(it) != null && !ProviderCatalog.isWebSession(it) }
                .forEach { member -> assertTrue(routes.any { it.targetId == member && it.kind == SourceRouteKind.KeylessMember }, "$vendor lacks $member") }
        }
    }
}
