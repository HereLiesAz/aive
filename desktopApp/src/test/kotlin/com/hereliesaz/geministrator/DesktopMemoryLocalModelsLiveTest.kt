package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.DesktopOrtMemorySessionManager
import com.hereliesaz.geministrator.memory.EmbeddingAssociationLinkerMicroAgent
import com.hereliesaz.geministrator.memory.HostedMemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryMicroAgentPlatform
import com.hereliesaz.geministrator.memory.MemoryMicroAgentRole
import io.ktor.client.HttpClient
import io.ktor.client.engine.ProxyBuilder
import io.ktor.client.engine.cio.CIO
import io.ktor.client.engine.http
import io.ktor.http.Url
import java.io.File
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Downloads the memory vector model and runs it through the desktop engine; skipped unless
 * `AIVE_LIVE_MEMORY_MODELS=1`. The model is cached under `AIVE_LIVE_MEMORY_MODEL_DIR` (default
 * build/live-memory-models) so reruns do not download again.
 */
class DesktopMemoryLocalModelsLiveTest {
    @Test
    fun theInstalledVectorModelRunsThroughTheDesktopEngine() = runBlocking<Unit> {
        org.junit.Assume.assumeTrue("AIVE_LIVE_MEMORY_MODELS is not 1", System.getenv("AIVE_LIVE_MEMORY_MODELS") == "1")
        val root = File(System.getenv("AIVE_LIVE_MEMORY_MODEL_DIR") ?: "build/live-memory-models")
        HttpClient(CIO) {
            // CIO ignores the JVM proxy properties; honor HTTPS_PROXY when a sandbox routes through one.
            System.getenv("HTTPS_PROXY")?.takeIf(String::isNotBlank)?.let { proxy ->
                engine { this.proxy = ProxyBuilder.http(Url(proxy)) }
            }
        }.use { httpClient ->
            DesktopOrtMemorySessionManager().use { sessions ->
                val installer = DesktopMemoryModelInstaller(httpClient, root)
                val engines = DesktopMemoryEngineProvider(
                    HostedMemoryEngineProvider(MemoryMicroAgentPlatform.Linux),
                    installer,
                    sessions,
                )
                assertNotNull(installer.install())
                val model = assertIs<EmbeddingAssociationLinkerMicroAgent>(engines.localAgent(MemoryMicroAgentRole.AssociationLinker))
                val (thirty, sixty, theme) = model.embedTexts(
                    listOf("API timeout is configured for 30 seconds.", "API timeout is configured for 60 seconds.", "The UI uses a dark theme."),
                )
                fun alike(a: List<Float>, b: List<Float>) = a.zip(b).sumOf { (x, y) -> (x * y).toDouble() }
                assertTrue(alike(thirty, sixty) > alike(thirty, theme), "the two timeout notes are nearer each other")
            }
        }
    }
}
