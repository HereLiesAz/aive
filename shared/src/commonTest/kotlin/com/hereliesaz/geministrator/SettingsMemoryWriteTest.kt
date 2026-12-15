package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.ChatArchiveDocument
import com.hereliesaz.geministrator.memory.MemoryBanks
import com.hereliesaz.geministrator.memory.MemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettingsStore
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** The import and write-a-memory controls' logic (SettingsMemoryWrite.kt). */
class SettingsMemoryWriteTest {
    private fun controller() = MemoryLayerController(
        banks = MemoryBanks.inMemory(), settingsStore = MemoryLayerSettingsStore(MapSettings()),
        engineProvider = object : MemoryEngineProvider {},
        scope = CoroutineScope(Dispatchers.Unconfined), nowEpochMillis = { 1000L },
    )

    @Test
    fun failuresAreSortedIntoCasesThePersonCanBeTold() {
        assertEquals(ChatImportOutcome.MemoryOff, classifyImportFailure(IllegalStateException("Enable memory before importing history.")))
        assertEquals(ChatImportOutcome.TooLarge, classifyImportFailure(IllegalArgumentException("History exceeds 32 MiB; split the export.")))
        assertEquals(ChatImportOutcome.TooLarge, classifyImportFailure(IllegalArgumentException("History exceeds 20,000 messages; split the export.")))
        assertEquals(ChatImportOutcome.Empty, classifyImportFailure(IllegalArgumentException("No supported chat messages found.")))
        assertEquals(ChatImportOutcome.Unsupported, classifyImportFailure(IllegalArgumentException("Unsupported chat JSON structure: a.json")))
        assertEquals(ChatImportOutcome.Unsupported, classifyImportFailure(IllegalStateException("Unsupported history format: a.bin")))
        assertEquals(ChatImportOutcome.Interrupted, classifyImportFailure(RuntimeException("disk")))
    }

    @Test
    fun choosingNothingImportsNothing() = runBlocking {
        assertEquals(ChatImportOutcome.Cancelled, importChatHistory(controller(), null))
        assertEquals(ChatImportOutcome.Cancelled, importChatHistory(controller(), emptyList()))
    }

    @Test
    fun anUnreadableFileIsReportedNotThrown() = runBlocking {
        val outcome = importChatHistory(controller(), listOf(ChatArchiveDocument("a.bin", "x")))
        assertEquals(ChatImportOutcome.Unsupported, outcome)
    }

    @Test
    fun blankTextIsNotBankedAndNoBankIsSaid() = runBlocking {
        val layer = controller()
        assertEquals(WriteMemoryOutcome.Blank, writeMemoryByHand(layer, "   "))
        assertEquals(WriteMemoryOutcome.NoBank, writeMemoryByHand(layer, "Remember the blue door."))
    }
}
