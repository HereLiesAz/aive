package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.sources_failure_key_rejected
import com.hereliesaz.geministrator.resources.sources_failure_rate_limited
import com.hereliesaz.geministrator.resources.sources_failure_sign_in_again
import com.hereliesaz.geministrator.resources.Res
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebSessionSourcesTest {
    private fun <T> withWebSessions(on: Boolean, block: () -> T): T {
        val before = ProviderCatalog.webSessionsAvailable
        ProviderCatalog.webSessionsAvailable = on
        try {
            return block()
        } finally {
            ProviderCatalog.webSessionsAvailable = before
        }
    }

    @Test
    fun `the web accounts are listed only where a session can be kept`() {
        withWebSessions(false) { ProviderCatalog.WEB_SESSION_IDS.forEach { assertNull(ProviderCatalog.entry(it)) } }
        withWebSessions(true) {
            ProviderCatalog.WEB_SESSION_IDS.forEach { id ->
                val entry = assertNotNull(ProviderCatalog.entry(id))
                assertTrue(entry.displayName.endsWith("(your account)"))
                // No key to type, and the page says it is not an official API.
                assertTrue(entry.credentialLabel.isBlank())
                assertTrue("not an official API" in entry.description)
            }
        }
    }

    @Test
    fun `a web account's page offers signing in, never a free connect or a key`() = withWebSessions(true) {
        val entry = assertNotNull(ProviderCatalog.entry(ProviderCatalog.CLAUDE_WEB_ID))
        val kinds = sourceRoutes(entry, canSaveKey = true, canConnectFree = true, localAgents = emptyMap(), canSignIn = true).map { it.kind }
        assertEquals(listOf(SourceRouteKind.WebSession), kinds)
        // Without a platform that can keep a session there is no way in.
        assertTrue(sourceRoutes(entry, canSaveKey = true, canConnectFree = true, localAgents = emptyMap(), canSignIn = false).isEmpty())
    }

    @Test
    fun `a vendor's own page points at its web account`() = withWebSessions(true) {
        val routes = sourceRoutes(
            assertNotNull(ProviderCatalog.entry(ProviderCatalog.ANTHROPIC_ID)),
            canSaveKey = true, canConnectFree = true, localAgents = mapOf("cli-claude" to "Claude Code"), canSignIn = true,
        )
        assertEquals(
            listOf(SourceRouteKind.LocalAgent, SourceRouteKind.WebAccountLink, SourceRouteKind.ApiKey),
            routes.map { it.kind },
        )
        assertEquals(ProviderCatalog.CLAUDE_WEB_ID, routes.single { it.kind == SourceRouteKind.WebAccountLink }.targetId)
        // A vendor with no chat site gets no such link.
        assertTrue(
            sourceRoutes(
                assertNotNull(ProviderCatalog.entry(ProviderCatalog.KILO_ID)),
                canSaveKey = true, canConnectFree = true, localAgents = emptyMap(), canSignIn = true,
            ).none { it.kind == SourceRouteKind.WebAccountLink },
        )
    }

    @Test
    fun `a web account is never connected by the keyless defaults`() = withWebSessions(true) {
        assertTrue(keylessSources().none { ProviderCatalog.isWebSession(it.id) })
        assertTrue(ProviderCatalog.firstRunFreeEntries().none { ProviderCatalog.isWebSession(it.id) })
    }

    @Test
    fun `an expired web session says sign in again, not key rejected`() = withWebSessions(true) {
        val account = assertNotNull(ProviderCatalog.entry(ProviderCatalog.CHATGPT_WEB_ID))
        assertEquals(Res.string.sources_failure_sign_in_again, failureLabelFor(account, ErrorKind.KeyRejected))
        assertEquals(Res.string.sources_failure_rate_limited, failureLabelFor(account, ErrorKind.RateLimited))
        assertEquals(Res.string.sources_failure_key_rejected, failureLabelFor(assertNotNull(ProviderCatalog.entry(ProviderCatalog.OPENAI_ID)), ErrorKind.KeyRejected))
    }
}
