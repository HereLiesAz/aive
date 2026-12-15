package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.ErrorKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A keyless Source has no key to reject: a 401 or 403 from it is a refusal of the address or client, cooled down, never switched off. */
class KeylessBlockedTest {
    @Test
    fun a403FromAKeylessGatewayIsBlockedNotARejectedKey() {
        listOf("kilo", "llm7", "ovhcloud", "blockrun").forEach { id ->
            assertEquals(ErrorKind.Blocked, ProviderFailover.classifyKeyless(id, "HTTP 403: Forbidden"), id)
            assertEquals(ErrorKind.Blocked, ProviderFailover.classifyKeyless(id, "HTTP 401 Unauthorized"), id)
        }
    }

    @Test
    fun aKeyedSourceStillHasItsKeyRejected() {
        assertEquals(ErrorKind.KeyRejected, ProviderFailover.classifyKeyless("anthropic", "HTTP 401 Unauthorized"))
    }

    @Test
    fun aKeylessSourceThatNamesAnApiKeyKeepsItsKeyRejection() {
        assertEquals(ErrorKind.KeyRejected, ProviderFailover.classifyKeyless("kilo", "HTTP 401: Invalid API key"))
    }

    @Test
    fun blockedFailsOverCoolsDownAndIsNotConclusive() {
        assertTrue(ProviderFailover.shouldFailOver(ErrorKind.Blocked))
        assertFalse(ProviderFailover.isConclusive(ErrorKind.Blocked))
        assertTrue(ProviderFailover.cooldownMillis(ErrorKind.Blocked) > 0)
        var switchedOff = 0
        val bench = ProviderBench(onConclusive = { switchedOff++ }, jitter = { 0.0 }) { 0L }
        bench.bench(ProviderFailover.failureOf("llm7", "LLM7", "HTTP 403: Forbidden"))
        assertTrue(bench.isBenched("llm7"))
        assertEquals(0, switchedOff)
    }
}
