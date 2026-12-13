package com.hereliesaz.geministrator

import com.russhwolf.settings.MapSettings
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A Source switched off keeps its key and is used by nothing; switching it on needs no key. */
class ProviderEnablementTest {
    @AfterTest
    fun restore() {
        ProviderEnablement.useStore(null)
    }

    private fun fresh() = DurableUiStateStore(MapSettings()).also { ProviderEnablement.useStore(it) }

    @Test
    fun everySourceIsOnUntilItIsSwitchedOff() {
        fresh()
        assertTrue(ProviderEnablement.isEnabled("kilo"))
        ProviderEnablement.set("kilo", false)
        assertFalse(ProviderEnablement.isEnabled("kilo"))
        assertTrue(ProviderEnablement.isEnabled("openai"))
    }

    @Test
    fun switchedOffSourcesAreLeftOutOfWhatIsUsedButTheLinkIsKept() {
        fresh()
        val linked = mapOf("kilo" to "anonymous", "openai" to "sk-secret")
        ProviderEnablement.set("openai", false)
        assertEquals(mapOf("kilo" to "anonymous"), ProviderEnablement.usable(linked))
        // The map the keeper's stored links come from is untouched: switching on again needs no key.
        assertEquals(2, linked.size)
        ProviderEnablement.set("openai", true)
        assertEquals(linked, ProviderEnablement.usable(linked))
    }

    @Test
    fun theSwitchesSurviveARestart() {
        val store = fresh()
        ProviderEnablement.set("kilo", false)
        ProviderEnablement.set("llm7", false)
        // A new session over the same store reads them back.
        ProviderEnablement.useStore(store)
        assertEquals(setOf("kilo", "llm7"), ProviderEnablement.disabled)
    }

    @Test
    fun switchingOnForgetsTheFlag() {
        fresh()
        ProviderEnablement.set("kilo", false)
        ProviderEnablement.set("kilo", true)
        assertEquals(emptySet(), ProviderEnablement.disabled)
    }

    @Test
    fun aSourceThatFailedForGoodIsSwitchedOffAndOneThatMayRecoverIsNot() {
        fresh()
        fun failure(id: String, kind: ErrorKind) = com.hereliesaz.geministrator.workflow.ProviderFailure(id, id, kind, null)
        ProviderEnablement.switchOffAfter(failure("openai", ErrorKind.KeyRejected))
        ProviderEnablement.switchOffAfter(failure("anthropic", ErrorKind.OutOfCredit))
        ProviderEnablement.switchOffAfter(failure("kilo", ErrorKind.RateLimited))
        ProviderEnablement.switchOffAfter(failure("groq", ErrorKind.Offline))
        assertFalse(ProviderEnablement.isEnabled("openai"))
        assertFalse(ProviderEnablement.isEnabled("anthropic"))
        assertTrue(ProviderEnablement.isEnabled("kilo"))
        assertTrue(ProviderEnablement.isEnabled("groq"))
    }

    @Test
    fun theBenchTellsOfConclusiveFailuresOnly() {
        val told = mutableListOf<String>()
        val bench = com.hereliesaz.geministrator.workflow.ProviderBench(onConclusive = { told += it.providerId }) { 0L }
        bench.bench(com.hereliesaz.geministrator.workflow.ProviderFailure("a", "A", ErrorKind.KeyRejected, null))
        bench.bench(com.hereliesaz.geministrator.workflow.ProviderFailure("b", "B", ErrorKind.TimedOut, null))
        bench.bench(com.hereliesaz.geministrator.workflow.ProviderFailure("c", "C", ErrorKind.OutOfCredit, null))
        assertEquals(listOf("a", "c"), told)
    }
}
