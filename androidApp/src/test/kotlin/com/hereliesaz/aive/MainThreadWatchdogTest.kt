package com.hereliesaz.aive

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the watchdog says of a stall: where the main thread is, which of the app's other threads are busy, and the heap. */
class MainThreadWatchdogTest {
    private fun frame(cls: String, method: String) = StackTraceElement(cls, method, "F.kt", 7)

    @Test
    fun theReportNamesTheMainThreadsCallAndTheAppsOtherBusyThreads() {
        val main = arrayOf(frame("com.hereliesaz.geministrator.SpatialHiveField", "draw"), frame("android.os.Looper", "loop"))
        val builder = Thread({}, "DefaultDispatcher-worker-3")
        val unrelated = Thread({}, "binder")
        val all = mapOf(
            builder to arrayOf(frame("com.hereliesaz.geministrator.SpatialMeshBuilder", "vertex")),
            unrelated to arrayOf(frame("android.os.Binder", "execTransact")),
        )
        val text = MainThreadWatchdog.describe(5_000, main, all, Runtime.getRuntime())
        assertTrue(text.startsWith("Main thread stalled for 5000 ms."))
        assertTrue("at com.hereliesaz.geministrator.SpatialHiveField.draw" in text)
        assertTrue("DefaultDispatcher-worker-3" in text && "SpatialMeshBuilder.vertex" in text)
        assertFalse("binder" in text, "a thread with none of the app's frames is left out")
    }
}
