package com.hereliesaz.geministrator.memory

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

private const val WORKFLOW = "wf"

/** A phone's ANR trace showed the main thread parked inside the cue recall, so the store is read where Default says, never on the caller. */
class MemoryCueRecallOffCallerThreadTest {
    @Test
    fun directChatTagsReadTheStoreOffTheCallingThread() {
        val reader = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val inner = rustMemoryStore()
        val store = object : MemoryStore by inner {
            override suspend fun read(): MemorySnapshot { reader += Thread.currentThread().name; return inner.read() }
            override suspend fun tagsByWords(words: Collection<String>): List<MemoryNode> {
                reader += Thread.currentThread().name
                return inner.tagsByWords(words)
            }
        }
        runBlocking { MemoryConsolidationQueue(inner).enqueueSession(
            MemorySessionEnvelope("a", workflowRunId = WORKFLOW, userPrompt = "Replace the settings store with SQLDelight because commits re-encode everything.",
                parts = emptyList(), closedAtEpochMillis = 1L)) }
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf(WORKFLOW to store)), settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {}, scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L }, pause = {},
        )
        val caller = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "cue-caller") }
        try {
            runBlocking(caller.asCoroutineDispatcher()) {
                controller.promptContextProvider.directChatTags(listOf(WORKFLOW), "role", "settings store SQLDelight commits")
            }
        } finally { caller.shutdown() }
        assertTrue(reader.isNotEmpty(), "the message's words were looked up")
        assertTrue(reader.none { it == "cue-caller" }, "the store was read on the calling thread: $reader")
    }
}
