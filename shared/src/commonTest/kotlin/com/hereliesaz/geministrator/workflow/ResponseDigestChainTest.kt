package com.hereliesaz.geministrator.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ResponseDigestChainTest {
    @Test
    fun verifiesValidChainAndDetectsTamperingOrReordering() {
        val chain = ResponseDigestChain("session-1")
        val first = chain.record("first response")
        val second = chain.record("second response")

        assertEquals(1L, first.sequence)
        assertEquals(2L, second.sequence)
        assertTrue(ResponseDigestChain.verify("session-1", listOf(first, second)))
        assertFalse(ResponseDigestChain.verify("session-1", listOf(second, first)))
        assertFalse(ResponseDigestChain.verify("session-1", listOf(first, second.copy(payloadSha256 = "f".repeat(64)))))
        assertFalse(ResponseDigestChain.verify("other-session", listOf(first, second)))
    }

    @Test
    fun rejectsExactReplayWhenEnabled() {
        val chain = ResponseDigestChain("session-2")
        chain.record("duplicate", rejectExactReplay = true)
        assertFailsWith<IllegalStateException> {
            chain.record("duplicate", rejectExactReplay = true)
        }
    }
}
