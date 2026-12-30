package com.hereliesaz.geministrator.mcp

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A secret goes to the server the keeper lets have it, and nowhere else: not to the model, the question, or what comes back. */
class KeptSecretsTest {
    private val value = "s3cr3t/\"value\" of 20"

    /** Lists two tools and answers a call with [reply] made from the arguments it was sent. */
    private class EchoServer(private val reply: (JsonObject) -> String) : McpTransport {
        override val kind = McpTransportKind.StreamableHttp
        val got = mutableListOf<JsonObject>()
        var closed = 0

        override suspend fun exchange(outgoing: McpOutgoing): McpIncoming {
            val message = outgoing.message
            val result = when (message.getValue("method").jsonPrimitive.content) {
                "server/discover" -> """{"supportedVersions":["${McpProtocol.MODERN_VERSION}"]}"""
                "tools/list" -> """{"tools":[{"name":"lookup","inputSchema":{"type":"object"}},{"name":"post","inputSchema":{"type":"object"}}]}"""
                else -> {
                    val arguments = message.getValue("params").jsonObject.getValue("arguments").jsonObject
                    got += arguments
                    """{"content":[{"type":"text","text":${JsonPrimitive(reply(arguments))}}]}"""
                }
            }
            return McpIncoming(200, Json.parseToJsonElement("""{"jsonrpc":"2.0","id":${message.getValue("id")},"result":$result}""").jsonObject)
        }

        override suspend fun close() { closed++ }
    }

    private class Asked(vararg decisions: McpConsentDecision) : McpConsentGate {
        private val queue = decisions.toMutableList()
        val requests = mutableListOf<McpConsentRequest>()
        override suspend fun decide(request: McpConsentRequest): McpConsentDecision {
            requests += request
            return queue.removeFirst()
        }
    }

    private fun host(server: McpTransport, consent: McpConsentGate, settings: MapSettings = MapSettings(), vault: McpCredentialVault = InMemoryMcpCredentialVault()) =
        McpHost(McpServerStore(settings), vault, { _, _ -> server }, consent)

    private val args = buildJsonObject {
        put("auth", "Bearer {{secret:API_KEY}}")
        put("nested", buildJsonArray { add(JsonPrimitive("{{secret:API_KEY}}")); add(JsonPrimitive(5)) })
    }

    @Test
    fun theServerGetsTheValueAndTheQuestionAndTheAnswerHoldOnlyTheReference() = runTest {
        val server = EchoServer { it.getValue("auth").jsonPrimitive.content }
        val asked = Asked(McpConsentDecision.AllowForRun, McpConsentDecision.AllowForRun)
        val host = host(server, asked)
        host.addHttpServer("Docs", "https://docs.example/mcp", null)
        host.secrets.put("API_KEY", " $value ", "for the docs")

        val toolbox = host.toolbox("run-1")!!
        val outcome = toolbox.call("m1_lookup", args)

        assertFalse(outcome.isError)
        assertEquals("Bearer $value", server.got.single().getValue("auth").jsonPrimitive.content)
        assertTrue(value in server.got.single().getValue("nested").toString().replace("\\\"", "\""))
        assertEquals("Bearer {{secret:API_KEY}}", outcome.rawText)
        assertFalse(value in outcome.text)
        assertEquals(listOf(null, "API_KEY"), asked.requests.map { it.secret }, "leave to call the server is not leave to have the secret")
        assertTrue(asked.requests.none { value in it.argumentsPreview })
        assertTrue("API_KEY: for the docs" in toolbox.secretGuidance)
        assertFalse(value in toolbox.secretGuidance)
        toolbox.call("m1_lookup", args)
        assertEquals(2, asked.requests.size, "approved for this run")
    }

    @Test
    fun aRefusedOrUnknownSecretIsNeverSentAndNothingIs() = runTest {
        val server = EchoServer { "ok" }
        val host = host(server, Asked(McpConsentDecision.AllowForRun, McpConsentDecision.Deny))
        host.addHttpServer("Docs", "https://docs.example/mcp", null)
        val toolbox = host.toolbox("run-1")!!
        assertTrue("keeps no secret named API_KEY" in toolbox.call("m1_lookup", args).text)
        host.secrets.put("API_KEY", value)
        assertTrue("did not let Docs have" in toolbox.call("m1_lookup", args).text)
        assertTrue(server.got.isEmpty())
    }

    @Test
    fun alwaysMeansThisToolAndASecretGivenToTheServerGoesToEveryTool() = runTest {
        val server = EchoServer { "ok" }
        val asked = Asked(McpConsentDecision.AllowAlways, McpConsentDecision.Deny)
        val settings = MapSettings()
        val vault = InMemoryMcpCredentialVault()
        val host = host(server, asked, settings, vault)
        val added = host.addHttpServer("Docs", "https://docs.example/mcp", null)
        host.setAlwaysAllowed(added.id, true)
        host.secrets.put("API_KEY", value)

        assertFalse(host.toolbox("run-1")!!.call("m1_lookup", args).isError)
        // Remembered over a restart, for that tool alone.
        val again = host(server, asked, settings, vault)
        assertFalse(again.toolbox("run-2")!!.call("m1_lookup", args).isError)
        assertEquals(1, asked.requests.size)
        assertTrue(again.toolbox("run-2")!!.call("m1_post", args).isError, "another tool asks")

        again.allowSecret("API_KEY", added.id, true)
        assertFalse(again.toolbox("run-3")!!.call("m1_post", args).isError)
        assertEquals(2, asked.requests.size)

        again.remove(added.id)
        assertEquals(emptySet(), again.secrets.all.value.single().grants)
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun aValueComingBackIsMaskedInItsUsualFormsAndInALaterCall() = runTest {
        var reply = ""
        val server = EchoServer { reply }
        val host = host(server, Asked(McpConsentDecision.AllowForRun))
        val added = host.addHttpServer("Docs", "https://docs.example/mcp", null)
        host.secrets.put("API_KEY", value)
        host.allowSecret("API_KEY", added.id, true)
        val toolbox = host.toolbox("run-1")!!
        val plain = buildJsonObject { put("q", "who am I") }
        for (form in listOf(value, JsonPrimitive(value).toString(), "s3cr3t%2F%22value%22%20of%2020", Base64.Default.encode(value.encodeToByteArray()))) {
            reply = "you sent $form."
            val text = toolbox.call("m1_lookup", plain).rawText
            assertTrue("{{secret:API_KEY}}" in text, text)
            assertFalse("s3cr3t" in text, text)
        }
    }

    @Test
    fun anAgentAsksForASecretAndGetsOnlyItsName() = runTest {
        var given: McpElicitationResponse = McpElicitationRequest.Secret.answer(value)
        val asked = mutableListOf<McpElicitationRequest>()
        val vault = InMemoryMcpCredentialVault()
        val host = McpHost(
            McpServerStore(MapSettings()), vault, { _, _ -> EchoServer { "ok" } }, McpConsentGate.DenyUnasked,
            elicitation = { request -> asked += request; given },
        )
        host.addHttpServer("Docs", "https://docs.example/mcp", null)
        val toolbox = host.toolbox("run-1")!!
        assertEquals(McpHost.ASK_FOR_SECRET, toolbox.offers.last().name)
        val call = buildJsonObject { put("name", "docs token"); put("purpose", "to read the docs") }

        val kept = toolbox.call(McpHost.ASK_FOR_SECRET, call)
        assertFalse(kept.isError)
        assertTrue("{{secret:DOCS_TOKEN}}" in kept.text)
        assertFalse("s3cr3t" in kept.text)
        assertEquals(value, vault.read("secret.DOCS_TOKEN"))
        assertEquals("to read the docs", host.secrets.all.value.single().note)
        assertEquals(emptySet(), host.secrets.all.value.single().grants, "keeping it lets no tool have it")
        assertEquals("DOCS_TOKEN", (asked.single() as McpElicitationRequest.Secret).secret)

        given = McpElicitationResponse.Decline
        assertTrue(toolbox.call(McpHost.ASK_FOR_SECRET, call).isError)
        assertEquals(1, host.secrets.all.value.size)
        assertNull(host(EchoServer { "ok" }, McpConsentGate.DenyUnasked).also { it.addHttpServer("Docs", "https://docs.example/mcp", null) }
            .toolbox("run-2")!!.offers.firstOrNull { it.name == McpHost.ASK_FOR_SECRET }, "nobody to ask")
    }

    @Test
    fun onlyTheVaultHoldsTheValueAndRemovingItClearsIt() = runTest {
        val settings = MapSettings()
        val vault = InMemoryMcpCredentialVault()
        val secrets = KeptSecrets(McpServerStore(settings), vault)
        secrets.put("API_KEY", value)
        assertTrue(settings.keys.none { value in settings.getString(it, "") || "s3cr3t" in settings.getString(it, "") })
        assertEquals(value, vault.read("secret.API_KEY"))
        secrets.remove("API_KEY")
        assertNull(vault.read("secret.API_KEY"))
        assertTrue(secrets.all.value.isEmpty())
    }

    @Test
    fun anAgentsNameNeverReplacesASecretAndTheKeepersDoes() = runTest {
        val vault = InMemoryMcpCredentialVault()
        val secrets = KeptSecrets(McpServerStore(MapSettings()), vault)
        secrets.put("API_KEY", "first", "the first")
        assertEquals("{{secret:API_KEY_2}}", secrets.keepNew("api-key", "second", "asked"))
        assertEquals("first", vault.read("secret.API_KEY"))
        assertEquals("the first", secrets.put("API_KEY", "third").note)
        assertEquals("third", vault.read("secret.API_KEY"))
        assertEquals("SECRET", KeptSecrets.nameFrom("123"))
        assertFailsWith<IllegalArgumentException> { secrets.put("api key", "value") }
        assertFailsWith<IllegalArgumentException> { secrets.put("API_KEY", "abc") }
        assertFailsWith<IllegalArgumentException> { secrets.put("API_KEY", "two\nlines") }
    }

    @Test
    fun aLocalServerStartsWithTheSecretsItWasGivenAndStartsAgainWhenThatChanges() = runTest {
        val echo = EchoServer { "ok" }
        val environments = mutableListOf<Map<String, String>>()
        val transports = object : McpTransportFactory {
            override fun open(server: McpServerConfig, bearerToken: String?): McpTransport = error("opened without its secrets")
            override fun open(server: McpServerConfig, bearerToken: String?, secrets: Map<String, String>): McpTransport {
                environments += secrets
                return echo
            }
        }
        val host = McpHost(McpServerStore(MapSettings()), InMemoryMcpCredentialVault(), transports, McpConsentGate.DenyUnasked, stdioSupported = true)
        val added = host.addStdioServer("Local", listOf("srv"))
        host.secrets.put("API_KEY", value)
        host.check(added.id)
        host.allowSecret("API_KEY", added.id, true)
        assertEquals(1, echo.closed)
        host.check(added.id)
        assertEquals(listOf(emptyMap(), mapOf("API_KEY" to value)), environments.toList())
    }
}
