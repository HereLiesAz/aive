package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import java.io.File
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** A keyed read that meets a record it cannot decode says the bank is corrupt, as a whole-bank read does, not a raw serialization error. */
class SqlMemoryStoreKeyedCorruptionTest {
    @Test
    fun anUndecodableNodeRowIsACorruptBank() {
        val file = File.createTempFile("aive-corrupt", ".db").apply { deleteOnExit() }
        runBlocking {
            val store = desktopSqlMemoryStore(file)
            val node = MemoryNode(MemoryNodeId("n"), MemoryNodeKind.Phrase, "keystore", createdAtEpochMillis = 1L)
            store.commit(store.read().revision, MemoryStoreMutation(nodesToAdd = listOf(node)))
            (store as? ClosableMemoryStore)?.close()
        }
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { it.createStatement().executeUpdate("UPDATE memory_node SET body = '{not json'") }
        runBlocking {
            val store = desktopSqlMemoryStore(file)
            assertFailsWith<MemoryStoreCorruptionException> { store.nodesByIds(listOf(MemoryNodeId("n"))) }
            (store as? ClosableMemoryStore)?.close()
        }
    }
}
