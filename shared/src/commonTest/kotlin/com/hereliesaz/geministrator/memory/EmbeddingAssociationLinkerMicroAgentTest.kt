package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.HeldWhileUsed
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EmbeddingAssociationLinkerMicroAgentTest {
    @Test
    fun aTextIsEmbeddedOnceAndEveryTextGetsItsOwnVector() = runBlocking {
        val runtime = FakeEmbeddingRuntime()
        val embedder = embedder(runtime)

        val first = embedder.embedTexts(listOf("wait 30 seconds", "the weather", "wait 30 seconds"))
        assertEquals(listOf(listOf(1f, 0f), listOf(0f, 1f), listOf(1f, 0f)), first)
        assertEquals(listOf("wait 30 seconds", "the weather"), runtime.lastTexts, "a repeated text is asked for once")
    }

    @Test
    fun whatIsEmbeddedIsRememberedOnlyWhileTheModelIsLoaded() = runBlocking {
        val runtime = FakeEmbeddingRuntime()
        val embedder = embedder(runtime)
        embedder.whileLoaded {
            embedder.embedTexts(listOf("the weather"))
            assertEquals(listOf(listOf(0f, 1f), listOf(0.99f, 0.01f)), embedder.embedTexts(listOf("the weather", "wait 60 seconds")))
            assertEquals(listOf("wait 60 seconds"), runtime.lastTexts, "a text already embedded is not asked for again")
        }
        embedder.embedTexts(listOf("the weather"))
        assertEquals(3, runtime.embedCalls, "nothing is held once it is done")
        assertEquals(1, runtime.held, "the runtime keeps the model for the whole of the work")
    }

    @Test
    fun aThingIsLetGoWhenItsLastUserIsDoneEvenIfThatOneFailed() = runBlocking {
        var released = 0
        val thing = HeldWhileUsed { released++ }
        thing.use {
            thing.use { }
            assertEquals(0, released, "someone still uses it")
        }
        assertEquals(1, released)
        assertFailsWith<IllegalStateException> { thing.use<Unit> { error("the model failed") } }
        assertEquals(2, released)
    }

    @Test
    fun moreTextsThanTheCacheHoldsAllComeBack() = runBlocking {
        val texts = (1..5).map { "UserRepository $it" }
        assertEquals(texts.map { listOf(1f, 0f) }, embedder(FakeEmbeddingRuntime(), maxCached = 2).embedTexts(texts))
    }

    private fun embedder(runtime: FakeEmbeddingRuntime, maxCached: Int = 4_096) = EmbeddingAssociationLinkerMicroAgent(
        model = MemoryMicroAgentModelSpec(
            modelId = "minilm-association",
            requirements = MemoryModelRequirements.embeddings(),
        ),
        runtime = runtime,
        maxCachedEmbeddings = maxCached,
    )

    private class FakeEmbeddingRuntime : MemoryEmbeddingInferenceRuntime {
        override val platform = MemoryMicroAgentPlatform.Linux
        override val computePreference = MemoryComputePreference.AUTO
        override val capabilityDetector = object : HardwareCapabilityDetector {
            override suspend fun discover(): List<MemoryComputeDevice> = listOf(
                MemoryComputeDevice("CPUExecutionProvider", "CPU", MemoryComputeDeviceType.CPU),
            )
        }
        var embedCalls: Int = 0
        var held: Int = 0

        override suspend fun whileLoaded(work: suspend () -> Unit) {
            held++
            work()
        }

        var lastTexts: List<String> = emptyList()

        override suspend fun isAvailable(
            model: MemoryMicroAgentModelSpec,
            artifact: MemoryMicroAgentArtifact,
        ): Boolean = artifact.platform == platform

        override suspend fun embed(request: MemoryEmbeddingInferenceRequest): MemoryEmbeddingInferenceResult {
            embedCalls += 1
            lastTexts = request.texts
            val vectors = request.texts.map { text ->
                when {
                    "30 seconds" in text -> listOf(1f, 0f)
                    "60 seconds" in text -> listOf(0.99f, 0.01f)
                    "UserRepository" in text -> listOf(1f, 0f)
                    "weather" in text.lowercase() -> listOf(0f, 1f)
                    else -> listOf(0.5f, 0.5f)
                }
            }
            return MemoryEmbeddingInferenceResult(vectors = vectors)
        }
    }
}
