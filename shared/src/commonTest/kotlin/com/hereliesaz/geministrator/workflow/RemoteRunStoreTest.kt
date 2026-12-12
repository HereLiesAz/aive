package com.hereliesaz.geministrator.workflow

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RemoteRunStoreTest {
    private fun run(id: String, message: String? = null) = ExternalExecutionRun(id, ExternalExecutionStatus.Running, message = message)

    @Test
    fun theOldestRunsAreDroppedPastTheLimit() = runBlocking<Unit> {
        val store = RemoteRunStore(keep = 2)
        store.put(run("a"))
        store.put(run("b"))
        store.put(run("c"))

        assertNull(store.get("a"))
        assertNotNull(store.get("b"))
        assertNotNull(store.get("c"))
    }

    @Test
    fun aRunPutAgainIsTheNewestAndKeepsItsLatestState() = runBlocking<Unit> {
        val store = RemoteRunStore(keep = 2)
        store.put(run("a", "first"))
        store.put(run("b"))
        store.put(run("a", "second"))
        store.put(run("c"))

        assertNull(store.get("b"), "b was the oldest once a moved to the newest")
        assertEquals("second", store.get("a")?.message)
    }
}
