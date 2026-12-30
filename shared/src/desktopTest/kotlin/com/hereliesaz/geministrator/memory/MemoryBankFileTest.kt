package com.hereliesaz.geministrator.memory

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A bank named by an earlier version, for a workflow whose id is not ASCII, is found and never lost ([memoryBankFile]). */
class MemoryBankFileTest {
    private val workflow = "Ünï \uD83D\uDE00"
    private val directory = createTempDirectory("aive-bank-names").toFile()
    private val former = File(directory, "${formerMemoryBankFileStem(workflow)}.db")
    private val current = File(directory, "${memoryBankFileStem(workflow)}.db")

    @Test
    fun aBankUnderItsFormerNameIsMovedWithItsLog() {
        former.writeText("bank")
        File(former.path + "-wal").writeText("log")
        assertEquals(current, memoryBankFile(directory, workflow))
        assertEquals("bank", current.readText())
        assertEquals("log", File(current.path + "-wal").readText())
        assertFalse(former.exists())
    }

    @Test
    fun readingMovesNothing() {
        former.writeText("bank")
        assertEquals(former, memoryBankFile(directory, workflow, readOnly = true))
        assertTrue(former.isFile)
        assertFalse(current.exists())
    }

    @Test
    fun aBankAlreadyUnderTheNewNameIsNotReplaced() {
        former.writeText("old")
        current.writeText("new")
        assertEquals(current, memoryBankFile(directory, workflow))
        assertEquals("new", current.readText())
        assertEquals("old", former.readText())
    }
}
