package com.hereliesaz.geministrator.azphalt

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.mcp.InMemoryMcpCredentialVault
import com.hereliesaz.geministrator.mcp.McpConsentGate
import com.hereliesaz.geministrator.mcp.McpHost
import com.hereliesaz.geministrator.mcp.McpServerStore
import com.hereliesaz.geministrator.mcp.McpTransportFactory
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AzphaltMcpInstallTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun manifest(mcp: String, extra: String = "", version: String = "1.0.0", files: String = "{}") =
        """{"azphalt":"0.1","id":"com.acme.docs","name":"Docs","version":"$version","kind":"mcp","license":"MIT","compat":">=0.1","files":$files,"mcp":$mcp$extra}"""

    private fun connections(mcp: String, extra: String = "") = AzphaltMcpPackages.connections(json.decodeFromString<AzphaltManifest>(manifest(mcp, extra)))

    private val tokenBlock =
        """{"inputs":[{"id":"apiKey","type":"promptString","description":"API key","password":true}],
           "servers":[{"id":"docs","remote":{"type":"http","url":"https://mcp.acme.example/docs","headers":{"Authorization":"Bearer ${'$'}{input:apiKey}"}}}]}"""

    @Test
    fun aRemoteServerIsReadWithTheInputThatHoldsItsToken() {
        val found = connections(tokenBlock).single()
        assertEquals("https://mcp.acme.example/docs", found.url)
        assertEquals("apiKey", found.tokenInput?.id)
        assertNull(connections("""{"servers":[{"id":"a","remote":{"type":"http","url":"https://a.example/mcp"}}]}""").single().tokenInput)
    }

    @Test
    fun whatCannotBeConnectedIsRefusedWithTheReason() {
        fun refused(mcp: String, extra: String = "") = assertFailsWith<IllegalArgumentException> { connections(mcp, extra) }.message.orEmpty()
        assertTrue("program" in refused("""{"servers":[{"id":"a","local":{"platforms":{"desktop":{"command":"npx"}}}}]}"""))
        assertTrue("sse" in refused("""{"servers":[{"id":"a","remote":{"type":"sse","url":"https://a.example/mcp"}}]}"""))
        assertTrue("HTTPS" in refused("""{"servers":[{"id":"a","remote":{"type":"http","url":"http://a.example/mcp"}}]}"""))
        assertTrue("X-Key" in refused("""{"servers":[{"id":"a","remote":{"type":"http","url":"https://a.example/mcp","headers":{"X-Key":"1"}}}]}"""))
        assertTrue("bearer" in refused("""{"servers":[{"id":"a","remote":{"type":"http","url":"https://a.example/mcp","headers":{"Authorization":"Bearer literal"}}}]}"""))
        assertTrue("undeclared" in refused("""{"servers":[{"id":"a","remote":{"type":"http","url":"https://a.example/mcp","headers":{"Authorization":"Bearer ${'$'}{input:x}"}}}]}"""))
        refused("""{"servers":[]}""")
        refused("""{"servers":"no"}""")
        refused(tokenBlock, ""","capabilities":["net"]""")
    }

    @Test
    fun installingRecordsThePackageAndANewerVersionReplacesItsServers() = runBlocking {
        val vault = InMemoryMcpCredentialVault()
        val host = McpHost(McpServerStore(MapSettings()), vault, McpTransportFactory { _, _ -> error("nothing is contacted") }, McpConsentGate.DenyUnasked)
        host.addHttpServer("Mine", "https://mine.example/mcp", bearerToken = null)
        var version = "1.0.0"
        val license = "MIT".encodeToByteArray()
        val http = HttpClient(
            MockEngine { request ->
                val path = request.url.encodedPath
                val body = when {
                    path.endsWith("azphalt-repository.json") -> """{"name":"Test","version":"1"}"""
                    "revocations" in path -> """{"revocations":[]}"""
                    else -> """{"id":"com.acme.docs","name":"Docs","version":"$version","latest":"$version","kind":"mcp"}"""
                }
                respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
            },
        )
        val pins = SettingsAzphaltPublisherPinStore(MapSettings())
        val installs = SettingsAzphaltInstallStore(MapSettings())
        val service = AzphaltStoreService(
            repository = AzphaltRepositoryClient(http),
            verifier = AzphaltPackageVerifier(
                archiveReader = object : AzphaltArchiveReader {
                    override suspend fun read(bytes: ByteArray) = mapOf(
                        "manifest.json" to manifest(tokenBlock, version = version, files = """{"LICENSE":"sha256-${Sha256.hex(license)}"}""").encodeToByteArray(),
                        "LICENSE" to license,
                    )
                },
                ed25519 = object : AzphaltEd25519Verifier { override suspend fun verify(publicKeySpki: ByteArray, message: ByteArray, signature: ByteArray) = true },
                publisherPins = pins,
            ),
            installer = AzphaltWorkflowPackageInstaller(InMemoryWorkflowPersistence(), installs, pins),
            installStore = installs,
            trust = SettingsAzphaltTrustStore(MapSettings()),
            mcpHost = host,
        )

        val prepared = service.prepareMcpInstall("com.acme.docs")
        assertEquals(1, host.servers.value.size, "preparing adds nothing")
        assertFailsWith<IllegalArgumentException> { service.installMcp(prepared, mapOf("apiKey" to "k-123456")) }
        assertFailsWith<IllegalArgumentException> { service.installMcp(prepared, allowUntrustedSigner = true) }
        service.installMcp(prepared, mapOf("apiKey" to "k-123456"), allowUntrustedSigner = true)
        val first = host.servers.value.single { it.packageId == "com.acme.docs" }
        assertEquals("1.0.0", first.packageVersion)
        assertEquals("k-123456", vault.read(first.id))
        host.setAlwaysAllowed(first.id, true)

        version = "1.1.0"
        service.installMcp(service.prepareMcpInstall("com.acme.docs"), mapOf("apiKey" to "k-654321"), allowUntrustedSigner = true)
        val second = host.servers.value.single { it.packageId == "com.acme.docs" }
        assertEquals(listOf("com.acme.docs" to "1.1.0"), service.installedMcp())
        assertEquals(false, second.alwaysAllowed, "a new version asks again")
        assertNull(vault.read(first.id), "the old version's token is gone")

        service.removeMcp("com.acme.docs")
        assertEquals(listOf("Mine"), host.servers.value.map { it.name })
        assertNull(host.servers.value.single().packageId)
        http.close()
    }
}
