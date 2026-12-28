package com.hereliesaz.geministrator.memory

import com.russhwolf.settings.MapSettings
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class MemorySettingsRebuildTest {
    /** A rebuild can take as long as a model takes to load; leaving the page meanwhile must not leave the saved choice unapplied. */
    @Test
    fun aSavedChoiceIsAppliedEvenWhenTheCallerLeavesDuringTheRebuild() = runBlocking {
        val loading = CountDownLatch(1)
        val loaded = CountDownLatch(1)
        val role = MemoryMicroAgentRole.SummarySynthesizer
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(), settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {
                override fun localAgent(role: MemoryMicroAgentRole): MemoryMicroAgent? {
                    loading.countDown()
                    loaded.await(10, TimeUnit.SECONDS)
                    return null
                }

                override fun unavailableReason(role: MemoryMicroAgentRole) = "too little memory"
            },
            scope = CoroutineScope(Dispatchers.Unconfined), nowEpochMillis = { 1000L },
        )
        val caller = launch(Dispatchers.Default) {
            controller.updateSettings { it.copy(engines = mapOf(role to MemoryStageEngine(kind = MemoryEngineKind.LocalModel))) }
        }
        loading.await(10, TimeUnit.SECONDS)
        caller.cancel()
        loaded.countDown()
        caller.join()
        assertEquals("too little memory", controller.engines.value.fallbacks[role])
    }

    @Test
    fun aRefusedEngineIsAskedForAgain() = runBlocking {
        var free = false
        val role = MemoryMicroAgentRole.SummarySynthesizer
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(), settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {
                // Why it last said no, as the contract has it: freeing memory changes nothing until it is asked again.
                private var refused: String? = null

                override fun localAgent(role: MemoryMicroAgentRole): MemoryMicroAgent? {
                    refused = "too little memory".takeUnless { free }
                    return if (free) ProgrammaticMemoryClerks.forRole(role) else null
                }

                override fun unavailableReason(role: MemoryMicroAgentRole) = refused
            },
            scope = CoroutineScope(Dispatchers.Unconfined), nowEpochMillis = { 1000L },
        )
        controller.updateSettings { it.copy(engines = mapOf(role to MemoryStageEngine(kind = MemoryEngineKind.LocalModel))) }
        assertEquals("too little memory", controller.engines.value.fallbacks[role])
        val refused = controller.engines.value
        controller.retryRefusedEngines()
        assertSame(refused, controller.engines.value)
        free = true
        controller.retryRefusedEngines()
        withTimeout(10_000) { controller.engines.first { role !in it.fallbacks } }
        Unit
    }
}
