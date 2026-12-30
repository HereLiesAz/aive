package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.ErrorKind
import com.hereliesaz.geministrator.classifyError
import com.hereliesaz.geministrator.failureStatusDetail
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The longest a provider is passed over, whatever it asked for (`aive_rules`): an hour. */
private const val MAX_COOLDOWN_MILLIS = 60 * 60_000L

/** Honest classification and cooldown for the free Sources: real replies seen from LLM7, OVHcloud and BlockRun on 2026-12-15. */
class ProviderCooldownTest {
    private val blockrun = "Unable to generate compatible chat response: HTTP 429: " +
        """{"error":{"message":"Free model capacity exhausted - retry shortly","type":"rate_limit_error","code":"FREE_MODEL_FAILED"}} (retry-after 30s)"""
    private val llm7 = "HTTP 429: " +
        """{"error":{"message":"Your free token allowance has been reached. Please retry in 3600 seconds.","type":"insufficient_quota","code":"quota_exceeded","retry_after":3600}}"""

    @Test
    fun requestProblemsAreNeverReadAsRateLimitOrOutage() {
        listOf(
            "HTTP 404: {\"error\":{\"code\":\"model_not_found\"}}",
            "HTTP 422: {\"detail\":\"messages: field required\"}",
            "HTTP 405 Method Not Allowed",
        ).forEach {
            val kind = classifyError(it)
            assertNotEquals(ErrorKind.RateLimited, kind, it)
            assertNotEquals(ErrorKind.ServerError, kind, it)
        }
        assertEquals(ErrorKind.BadRequest, classifyError("HTTP 400: model_unavailable"))
    }

    @Test
    fun realLimitsAreRateLimitedAndOutagesAreServerErrors() {
        assertEquals(ErrorKind.RateLimited, classifyError(blockrun))
        assertEquals(ErrorKind.RateLimited, classifyError(llm7))
        assertEquals(ErrorKind.RateLimited, classifyError("HTTP 429: {\"message\":\"API rate limit exceeded\"} (retry-after 300s)"))
        assertEquals(ErrorKind.ServerError, classifyError("HTTP 503: upstream unavailable"))
    }

    @Test
    fun theProvidersOwnWaitIsRead() {
        assertEquals(30_000L, ProviderFailover.retryAfterMillisIn(blockrun))
        assertEquals(3_600_000L, ProviderFailover.retryAfterMillisIn(llm7))
        assertEquals(1_000L, ProviderFailover.retryAfterMillisIn("Too many requests. Please retry in 1 seconds."))
        assertNull(ProviderFailover.retryAfterMillisIn("HTTP 500: boom"))
        assertNull(ProviderFailover.retryAfterMillisIn(null))
    }

    @Test
    fun aRateLimitIsBenchedForAsLongAsTheProviderAskedWithinAnHour() {
        // Asked for less than the floor: the floor holds.
        assertEquals(60_000L, ProviderFailover.cooldownMillis(ErrorKind.RateLimited, blockrun))
        // Asked for an hour: an hour.
        assertEquals(MAX_COOLDOWN_MILLIS, ProviderFailover.cooldownMillis(ErrorKind.RateLimited, llm7))
        // Asked for more than an hour: still an hour.
        assertEquals(MAX_COOLDOWN_MILLIS, ProviderFailover.cooldownMillis(ErrorKind.RateLimited, "429 retry-after 999999s"))
        // A bad request is not benched at all, whatever the text says.
        assertEquals(0L, ProviderFailover.cooldownMillis(ErrorKind.BadRequest, "HTTP 400 retry in 100 seconds"))
    }

    @Test
    fun jitterOnlyAddsUpToAQuarter() {
        assertEquals(60_000L, ProviderFailover.cooldownMillis(ErrorKind.RateLimited, null, 0.0))
        assertEquals(75_000L, ProviderFailover.cooldownMillis(ErrorKind.RateLimited, null, 1.0))
        assertEquals(75_000L, ProviderFailover.cooldownMillis(ErrorKind.RateLimited, null, 7.0))
    }

    @Test
    fun aBenchHoldsARateLimitedSourceForItsRetryAfterAndPrefersOthers() {
        var clock = 0L
        val bench = ProviderBench(now = { clock }, jitter = { 0.0 })
        bench.bench(ProviderFailover.failureOf("llm7", "LLM7", llm7))
        bench.bench(ProviderFailover.failureOf("kilo", "Kilo Gateway", "HTTP 503: upstream"))
        clock = 5 * 60_000L
        assertTrue(bench.isBenched("llm7"), "LLM7 asked for an hour")
        assertFalse(bench.isBenched("kilo"), "a 503 is benched two minutes")
        val next = ProviderFailover.nextCandidate(listOf("llm7", "kilo", "ovh"), { it }, emptySet(), bench::isBenched)
        assertEquals("kilo", next)
        clock = 61 * 60_000L
        assertFalse(bench.isBenched("llm7"))
    }

    @Test
    fun theStatusLineSaysWhatTheSourceReallyReplied() {
        assertEquals("HTTP 429: Free model capacity exhausted - retry shortly", failureStatusDetail(blockrun))
        assertEquals("HTTP 429: API rate limit exceeded", failureStatusDetail("HTTP 429: {\n  \"message\":\"API rate limit exceeded\",\n \"request_id\":\"x\"}"))
        assertEquals("HTTP 404", failureStatusDetail("Unable to generate: HTTP 404"))
        assertEquals("connection reset", failureStatusDetail("connection reset"))
        assertNull(failureStatusDetail(null))
        assertNull(failureStatusDetail("  "))
        assertTrue(failureStatusDetail("HTTP 500: " + "x".repeat(500))!!.length <= 100)
    }
}
