package com.hereliesaz.geministrator

import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest

class SourceAccountSignInTest {
    private class Fake(val answer: (String?) -> String?) : SourceAccountSignIn {
        override fun offers(sourceId: String) = true
        override suspend fun begin(sourceId: String) = SourceAccountChallenge("https://example.org/auth", null)
        override suspend fun finish(sourceId: String, pasted: String?) = answer(pasted)
    }

    @Test
    fun aCredentialIsKeptUnderTheSourceItWasIssuedFor() = runTest {
        val kept = mutableMapOf<String, String>()
        val outcome = finishSourceSignIn(Fake { "key-for-$it" }, "openrouter", "  abc ") { id, key -> kept[id] = key; true }
        assertEquals(SourceAccountOutcome.SignedIn, outcome)
        assertEquals(mapOf("openrouter" to "key-for-abc"), kept)
    }

    @Test
    fun anUnapprovedSignInKeepsNothingAndIsNotAFailure() = runTest {
        var saves = 0
        assertEquals(SourceAccountOutcome.Pending, finishSourceSignIn(Fake { null }, "huggingface", null) { _, _ -> saves++; true })
        assertEquals(0, saves)
    }

    @Test
    fun aRefusalAndAFullStoreAreToldApart() = runTest {
        assertEquals(SourceAccountOutcome.Failed, finishSourceSignIn(Fake { error("expired") }, "openrouter", "x") { _, _ -> true })
        assertEquals(SourceAccountOutcome.NotKept, finishSourceSignIn(Fake { "key" }, "openrouter", "x") { _, _ -> false })
    }

    @Test
    fun aCancelledWaitPropagates() = runTest {
        assertFailsWith<CancellationException> {
            finishSourceSignIn(Fake { throw CancellationException("left the page") }, "openrouter", "x") { _, _ -> true }
        }
    }
}
