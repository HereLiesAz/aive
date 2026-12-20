package com.hereliesaz.geministrator.memory

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MemoryLayerSettingsTest {
    @Test
    fun settingsStoredBeforeTheFormationSettingsExistedLoadWithTheDefaults() {
        val map = MapSettings()
        map.putString(MemoryLayerSettingsStore.DEFAULT_KEY, """{"enabled":true,"proceduralTraceCaptureEnabled":true}""")
        val loaded = MemoryLayerSettingsStore(map).state.value
        assertEquals(com.hereliesaz.geministrator.memory.procedural.HabitFormationSettings(), loaded.habitFormation)
        assertEquals(3, loaded.habitFormation.minRuns)
        assertEquals(0.40, loaded.habitFormation.minSkeletonShare)
        assertEquals(8, loaded.habitFormation.runsPerClass)
    }

    @Test
    fun theKeepersFormationSettingsAreStoredAndReloaded() {
        val map = MapSettings()
        MemoryLayerSettingsStore(map).update { it.copy(habitFormation = com.hereliesaz.geministrator.memory.procedural.HabitFormationSettings(minRuns = 5, minSkeletonShare = 0.5, runsPerClass = 10)) }
        assertEquals(5, MemoryLayerSettingsStore(map).state.value.habitFormation.minRuns)
    }

    @Test
    fun defaultsAreAllProgrammatic() {
        val assembly = MemoryLayerSettings().assembleAgents(object : MemoryEngineProvider {})
        assertTrue(assembly.resolved.values.all { it == MemoryEngineKind.Programmatic })
        assertTrue(assembly.agents.all { it is ProgrammaticMemoryMicroAgent })
        assertTrue(assembly.fallbacks.isEmpty())
    }

    private val offersLocalEmbedder = object : MemoryEngineProvider {
        override fun defaultEngine(role: MemoryMicroAgentRole): MemoryEngineKind? =
            if (role == MemoryMicroAgentRole.AssociationLinker) MemoryEngineKind.LocalModel else null
    }

    @Test
    fun aPlatformsDefaultAppliesWhenTheKeeperChoseNothing() {
        // The platform offers the local embedder but cannot build it here: it is tried (so the reason shows) and the clerk stays programmatic.
        val assembly = MemoryLayerSettings().assembleAgents(offersLocalEmbedder)
        assertEquals(setOf(MemoryMicroAgentRole.AssociationLinker), assembly.fallbacks.keys)
    }

    @Test
    fun theKeepersOwnChoiceBeatsAPlatformsDefault() {
        val settings = MemoryLayerSettings().withEngine(MemoryMicroAgentRole.AssociationLinker, MemoryStageEngine(MemoryEngineKind.Programmatic))
        val assembly = settings.assembleAgents(offersLocalEmbedder)
        assertTrue(assembly.fallbacks.isEmpty())
        assertEquals(MemoryEngineKind.Programmatic, assembly.resolved.getValue(MemoryMicroAgentRole.AssociationLinker))
    }

    @Test
    fun unavailableEnginesFallBackWithAReason() {
        val settings = MemoryLayerSettings()
            .withEngine(MemoryMicroAgentRole.SummarySynthesizer, MemoryStageEngine(MemoryEngineKind.LocalModel))
            .withEngine(MemoryMicroAgentRole.Sectioner, MemoryStageEngine(MemoryEngineKind.HostedModel, providerId = "llm7"))
        val assembly = settings.assembleAgents(object : MemoryEngineProvider {})
        assertEquals(MemoryEngineKind.Programmatic, assembly.resolved.getValue(MemoryMicroAgentRole.SummarySynthesizer))
        assertEquals(setOf(MemoryMicroAgentRole.SummarySynthesizer, MemoryMicroAgentRole.Sectioner), assembly.fallbacks.keys)
    }

    @Test
    fun hostedStageRunsThroughTheStructuredContract() = runBlocking {
        val prompts = mutableListOf<String>()
        val provider = object : MemoryEngineProvider {
            override fun hostedAgent(role: MemoryMicroAgentRole, engine: MemoryStageEngine) =
                HostedMemoryGenerativeRuntime.agent(role, engine, MemoryMicroAgentPlatform.Linux) { prompt ->
                    prompts += prompt
                    """{"sections":[],"nodes":[],"links":[]}"""
                }
        }
        val settings = MemoryLayerSettings()
            .withEngine(MemoryMicroAgentRole.Sectioner, MemoryStageEngine(MemoryEngineKind.HostedModel, providerId = "kilo"))
        val assembly = settings.assembleAgents(provider)
        assertEquals(MemoryEngineKind.HostedModel, assembly.resolved.getValue(MemoryMicroAgentRole.Sectioner))

        val store = InMemoryMemoryStore()
        val layer = AgentMemoryLayer.createWithMicroAgents(store, assembly.agents, settings.policy)
        layer.queue.enqueueSession(
            MemorySessionEnvelope("s", userPrompt = "Remember the hosted path.", parts = emptyList(), closedAtEpochMillis = 1),
        )
        while (layer.consolidateOne(1) != MemoryConsolidationResult.Idle) Unit
        assertEquals(1, prompts.size)
        assertTrue("ROLE: Sectioner" in prompts.single())
    }

    @Test
    fun associationCannotBeHosted() {
        assertFailsWith<IllegalArgumentException> {
            MemoryLayerSettings().withEngine(
                MemoryMicroAgentRole.AssociationLinker,
                MemoryStageEngine(MemoryEngineKind.HostedModel),
            )
        }
    }

    @Test
    fun storePersistsAndPublishes() {
        val settings = MapSettings()
        val store = MemoryLayerSettingsStore(settings)
        store.update { it.copy(subgraphRecall = true).withEngine(MemoryMicroAgentRole.CategoryClassifier, MemoryStageEngine(MemoryEngineKind.LocalModel)) }
        assertTrue(store.state.value.subgraphRecall)
        val reopened = MemoryLayerSettingsStore(settings).state.value
        assertEquals(MemoryEngineKind.LocalModel, reopened.engineFor(MemoryMicroAgentRole.CategoryClassifier).kind)
        assertTrue(reopened.subgraphRecall)
    }

    @Test
    fun settingsStoredBeforeRetentionWasRemovedStillLoadAndNothingIsRemovedByThem() {
        val settings = MapSettings()
        // An earlier version stored a raw-history cap. It is ignored now: there is no retention, so nothing ages out.
        settings.putString(
            MemoryLayerSettingsStore.DEFAULT_KEY,
            """{"enabled":true,"consolidationPaused":true,"rawRetention":{"mode":"CapByAge","maxAgeMillis":1},"rawRetentionByProject":{"p":{"mode":"CapBySize","maxCharacters":5}}}""",
        )
        val store = MemoryLayerSettingsStore(settings)
        assertEquals(false, store.unreadable.value)
    }

    @Test
    fun settingsStoredWithTheRemovedPauseKeyStillLoadAndTheKeyIsDroppedOnTheNextSave() {
        val settings = MapSettings()
        // An earlier version had a Pause consolidation switch. There is none now: the layer consolidates by itself, so the key is ignored.
        settings.putString(
            MemoryLayerSettingsStore.DEFAULT_KEY,
            """{"enabled":true,"consolidationPaused":true,"subgraphRecall":true}""",
        )
        val store = MemoryLayerSettingsStore(settings)
        assertEquals(false, store.unreadable.value)
        assertEquals(true, store.state.value.subgraphRecall)
        store.update { it.copy(subgraphRecall = false) }
        assertEquals(false, settings.getString(MemoryLayerSettingsStore.DEFAULT_KEY, "").contains("consolidationPaused"))
        assertEquals(false, MemoryLayerSettingsStore(settings).state.value.subgraphRecall)
    }

    @Test
    fun unreadableSettingsFailSafeAndAreNotOverwrittenUntilTheKeeperChangesThem() {
        val settings = MapSettings()
        val stored = """{"enabled":true,"engines":"""
        settings.putString(MemoryLayerSettingsStore.DEFAULT_KEY, stored)

        val store = MemoryLayerSettingsStore(settings)

        // The layer is always on, so it runs on the defaults meanwhile; the stored text is left as it is.
        assertTrue(store.unreadable.value)
        assertEquals(stored, settings.getString(MemoryLayerSettingsStore.DEFAULT_KEY, ""))

        // The keeper's first explicit change replaces it, but what was there is kept.
        store.update { it.copy(subgraphRecall = true) }
        assertEquals(false, store.unreadable.value)
        assertEquals(stored, settings.getString(MemoryLayerSettingsStore.UNREADABLE_BACKUP_KEY, ""))
        assertTrue(MemoryLayerSettingsStore(settings).state.value.subgraphRecall)
    }

    @Test
    fun settingsStoredWithMemoryOffOrHabitLearningOffStillLoadAndAreIgnored() {
        val settings = MapSettings()
        // Earlier versions had a Remember switch and a Learn habits switch. Neither exists: memory and habit learning are always on.
        settings.putString(
            MemoryLayerSettingsStore.DEFAULT_KEY,
            """{"enabled":false,"proceduralTraceCaptureEnabled":false,"subgraphRecall":true}""",
        )
        val store = MemoryLayerSettingsStore(settings)
        assertEquals(false, store.unreadable.value)
        assertEquals(true, store.state.value.subgraphRecall)
        store.update { it.copy(subgraphRecall = false) }
        val saved = settings.getString(MemoryLayerSettingsStore.DEFAULT_KEY, "")
        assertEquals(false, saved.contains("\"enabled\"") || saved.contains("proceduralTraceCaptureEnabled"))
    }
}
