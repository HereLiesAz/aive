package com.hereliesaz.geministrator.providers.gguf

import com.hereliesaz.geministrator.azphalt.InstalledAzphaltModelFile
import com.hereliesaz.geministrator.azphalt.InstalledAzphaltModelPackage
import com.hereliesaz.geministrator.providers.MyEndpoints
import com.russhwolf.settings.MapSettings
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** A model's server from start to stop, with a small HTTP server in the place of llama.cpp's. */
class LlamaServerRunnerTest {
    private val root = Files.createTempDirectory("aive-gguf").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private class FakeServer(port: Int, answers: Boolean) : LlamaServer {
        @Volatile override var alive = answers
        private val http = if (!answers) null else HttpServer.create(InetSocketAddress("127.0.0.1", port), 0).apply {
            createContext("/health") { it.sendResponseHeaders(200, -1); it.close() }
            start()
        }
        override fun output() = "out of memory"
        override fun stop() { alive = false; http?.stop(0) }
    }

    private inner class Runner(var reason: String? = null, var free: Long? = null, var answers: Boolean = true) : LlamaServerRunner(root, scope) {
        val servers = mutableListOf<FakeServer>()
        val keys = mutableListOf<String>()
        override fun unavailableReason() = reason
        override fun availableMemoryBytes() = free
        override suspend fun prepare(say: (String) -> Unit) = Unit
        override suspend fun launchServer(model: RunnableGguf, port: Int, apiKey: String): LlamaServer {
            keys += apiKey
            return FakeServer(port, answers).also { servers += it }
        }
    }

    private val model = RunnableGguf(packageId = "com.example.model", name = "model", modelFile = "/m/model.gguf", projectorFile = null, sizeBytes = 1_000)

    @BeforeTest
    fun start() = MyEndpoints.useSettings(MapSettings())

    @AfterTest
    fun end() {
        scope.cancel()
        MyEndpoints.useSettings(MapSettings())
        root.deleteRecursively()
    }

    @Test
    fun aStartedModelIsAnEndpointUntilItIsStopped() = runBlocking<Unit> {
        val runner = Runner()
        val started = runner.start(model)
        assertEquals(runner.keys.single(), started.apiKey)
        assertEquals(48, started.apiKey.length)
        assertTrue(started.endpoint.baseUrl.startsWith("http://127.0.0.1:"))
        assertEquals(listOf(started.endpoint.providerId), MyEndpoints.all().map { it.providerId })
        assertIs<GgufRunState.Running>(runner.states.value[model.packageId])
        assertFailsWith<IllegalStateException> { runner.start(model) }

        runner.stop(model.packageId)
        assertTrue(MyEndpoints.all().isEmpty())
        assertTrue(runner.servers.none { it.alive })
    }

    @Test
    fun aServerThatEndsByItselfIsSaidAndItsEndpointGoes() = runBlocking<Unit> {
        val runner = Runner()
        runner.start(model)
        runner.servers.single().stop()
        val failed = withTimeout(10_000) { runner.states.first { it[model.packageId] is GgufRunState.Failed } }[model.packageId]
        assertTrue("out of memory" in assertIs<GgufRunState.Failed>(failed).reason)
        assertTrue(MyEndpoints.all().isEmpty())
    }

    @Test
    fun aServerThatNeverAnswersLeavesNoEndpoint() = runBlocking<Unit> {
        val runner = Runner(answers = false)
        val failure = assertFailsWith<IllegalStateException> { runner.start(model) }
        assertTrue("out of memory" in failure.message.orEmpty())
        assertTrue(MyEndpoints.all().isEmpty())
    }

    @Test
    fun nothingIsStartedWithoutTheProgramOrTheMemory() = runBlocking<Unit> {
        val runner = Runner(reason = "No llama.cpp.")
        assertEquals("No llama.cpp.", assertFailsWith<IllegalStateException> { runner.start(model) }.message)
        runner.reason = null
        runner.free = 1
        assertTrue("free memory" in assertFailsWith<IllegalStateException> { runner.start(model) }.message.orEmpty())
        assertTrue(runner.servers.isEmpty())
    }

    @Test
    fun anEndpointOfAnEarlierRunIsForgotten() {
        MyEndpoints.add(LocalGguf.endpointName("old"), LocalGguf.baseUrl(9), LocalGguf.MODEL_NAME)
        MyEndpoints.add("Mine", "http://127.0.0.1:11434/v1", "llama")
        Runner()
        assertEquals(listOf("Mine"), MyEndpoints.all().map { it.name })
    }

    @Test
    fun aPackagesModelIsFoundWhereTheStoreKeptIt() {
        val runner = Runner()
        fun installed(type: String, path: String) = InstalledAzphaltModelPackage(
            "com.example.model", "1.0.0", "https://store.example", listOf(InstalledAzphaltModelFile("id", type, null, path, "a", 7)), signed = true, installedAtEpochMillis = 1,
        )
        val found = assertNotNull(runner.runnable(installed("gguf", "p/1.0.0/asset-0/model.gguf")))
        assertEquals(File(root, "p/1.0.0/asset-0/model.gguf").absolutePath, found.modelFile)
        assertNull(runner.runnable(installed("model", "p/1.0.0/asset-0/model.litertlm")))
    }
}
