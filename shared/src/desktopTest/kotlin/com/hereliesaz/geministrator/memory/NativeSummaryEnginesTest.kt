package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NativeSummaryEnginesTest {
    private class Engine(val directory: String) : NativeSummaryEngine {
        var closed = false
        override fun close() {
            closed = true
        }
    }

    @Test
    fun theEngineLoadsOnceFromTheInstalledDirectoryAndIsHeld() {
        val loads = mutableListOf<String>()
        val engines = NativeSummaryEngines({ "/models/a" }, { "libonnxruntime.so" }) { directory, library ->
            assertEquals("libonnxruntime.so", library)
            loads += directory
            Engine(directory)
        }
        val first = engines.engine()
        assertSame(first, engines.engine())
        assertEquals(listOf("/models/a"), loads)
    }

    @Test
    fun nothingInstalledIsNoEngineAndRemovalFreesTheHeldModel() {
        var installed: String? = "/models/a"
        val engines = NativeSummaryEngines({ installed }, { "ort" }) { directory, _ -> Engine(directory) }
        val held = engines.engine() as Engine
        installed = null
        assertNull(engines.engine())
        assertTrue(held.closed)
        installed = "/models/a"
        assertTrue((engines.engine() as Engine) !== held)
    }

    @Test
    fun aReinstalledDirectoryReplacesTheModelAndAFailedLoadIsNotSwallowed() {
        var installed: String? = "/models/a"
        var fail = false
        val engines = NativeSummaryEngines({ installed }, { "ort" }) { directory, _ ->
            if (fail) throw IllegalStateException("will not load")
            Engine(directory)
        }
        val first = engines.engine() as Engine
        installed = "/models/b"
        val second = engines.engine() as Engine
        assertTrue(first.closed)
        assertEquals("/models/b", second.directory)
        fail = true
        installed = "/models/c"
        assertFailsWith<IllegalStateException> { engines.engine() }
        assertTrue(second.closed)
        engines.release()
    }

    @Test
    fun releaseFreesTheModelAndIsHarmlessWhenNothingIsHeld() {
        val engines = NativeSummaryEngines({ "/m" }, { "ort" }) { directory, _ -> Engine(directory) }
        engines.release()
        val engine = engines.engine() as Engine
        engines.release()
        assertTrue(engine.closed)
    }

    @Test
    fun aModelThatDoesNotFitIsNotLoadedAndSaysWhy() {
        var free = false
        var loads = 0
        val engines = NativeSummaryEngines({ "/m" }, { "ort" }, refusal = { if (free) null else "too little memory" }) { directory, _ ->
            loads++
            Engine(directory)
        }
        assertNull(engines.engine())
        assertEquals("too little memory", engines.refused)
        assertEquals(0, loads)
        free = true
        assertTrue(engines.engine() != null)
        assertNull(engines.refused)
    }
}
