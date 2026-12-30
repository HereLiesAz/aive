package com.hereliesaz.geministrator.providers.gguf

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalGgufTest {
    @Test
    fun `the model is the gguf that is not a part of a model`() {
        val names = listOf("mmproj-LFM3-Omni-F16.gguf", "tokenizer-LFM3.gguf", "LFM3-Omni-2B-Q4_K_M.gguf", "README.md", "vocoder.gguf")
        assertEquals("LFM3-Omni-2B-Q4_K_M.gguf", LocalGguf.pickModel(names))
        assertEquals("mmproj-LFM3-Omni-F16.gguf", LocalGguf.pickProjector(names))
        assertNull(LocalGguf.pickModel(listOf("mmproj-x.gguf", "notes.txt")))
        assertNull(LocalGguf.pickProjector(listOf("model.gguf")))
        // A path's folder names do not hide a model whose folder is named for its projector.
        assertEquals("mmproj-folder/model.gguf", LocalGguf.pickModel(listOf("mmproj-folder/model.gguf")))
    }

    @Test
    fun `the server listens on loopback only and never carries its key in an argument`() {
        val args = LocalGguf.serverArguments("/m/model.gguf", "/m/mmproj.gguf", 41234, threads = 4)
        assertEquals("127.0.0.1", args[args.indexOf("--host") + 1])
        assertEquals("41234", args[args.indexOf("--port") + 1])
        assertEquals("/m/mmproj.gguf", args[args.indexOf("--mmproj") + 1])
        assertEquals("4096", args[args.indexOf("-c") + 1])
        assertTrue(args.none { it.contains("key", ignoreCase = true) })
        assertFalse("--mmproj" in LocalGguf.serverArguments("/m/model.gguf", null, 1, 2))
    }

    @Test
    fun `without a number of threads the server chooses`() {
        assertFalse("-t" in LocalGguf.serverArguments("/m/model.gguf", null, 1, threads = null))
    }

    @Test
    fun `threads leave a core for the app and stop at six`() {
        assertEquals(1, LocalGguf.threadsFor(1))
        assertEquals(3, LocalGguf.threadsFor(4))
        assertEquals(6, LocalGguf.threadsFor(16))
    }

    @Test
    fun `a model that will not fit is said so with the numbers`() {
        val gb = 1024L * 1024 * 1024
        assertNull(LocalGguf.memoryProblem(1 * gb, 4 * gb))
        val problem = assertNotNull(LocalGguf.memoryProblem(3 * gb, 2 * gb))
        assertTrue("free memory" in problem && "4.6 GB" in problem && "2.1 GB" in problem, problem)
    }

    @Test
    fun `an endpoint name keeps the package's name and fits the endpoint limit`() {
        val name = LocalGguf.endpointName("A very long model package name that goes on and on")
        assertTrue(name.endsWith(LocalGguf.ENDPOINT_SUFFIX))
        assertTrue(name.length <= 40)
        assertEquals("http://127.0.0.1:9/v1", LocalGguf.baseUrl(9))
    }
}
