package com.hereliesaz.geministrator.duplex

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.providers.ProviderArtifact
import com.hereliesaz.geministrator.workflow.ManagedSessionGateway
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.hereliesaz.geministrator.workflow.ManagedSessionRequest
import com.hereliesaz.geministrator.workflow.ManagedSessionStatus
import com.hereliesaz.geministrator.workflow.ProviderSelectionRequest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

/** Peer messages reach a live session once each, in order, and are acknowledged only after the session took them. */
class DuplexManagedSessionBridgeTest {
    /** The bridge server's inbox: unacknowledged envelopes are redelivered. */
    private class Inbox(vararg entries: Pair<String, String>) {
        private val queued = entries.mapIndexed { index, (kind, body) -> Triple(index + 1L, kind, body) }.toMutableList()
        val replies = mutableListOf<String>()
        val acknowledged = mutableListOf<Long>()

        private val client = HttpClient(
            MockEngine { request ->
                val call = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                val params = call.getValue("params").jsonObject
                val args = params.getValue("arguments").jsonObject
                val answer: JsonElement = when (params.getValue("name").jsonPrimitive.content) {
                    "duplex_receive" -> buildJsonArray { queued.forEach { add(envelope(it.first, it.second, it.third)) } }
                    "duplex_send" -> {
                        replies += args.getValue("body").jsonPrimitive.content
                        envelope(99L, "response", replies.last())
                    }
                    else -> {
                        val through = args.getValue("through").jsonPrimitive.long
                        acknowledged += through
                        queued.removeAll { it.first <= through }
                        buildJsonObject { put("acknowledged", 1) }
                    }
                }
                val reply = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", call.getValue("id"))
                    put("result", buildJsonObject {
                        put("content", buildJsonArray { add(buildJsonObject { put("type", "text"); put("text", answer.toString()) }) })
                    })
                }
                respond(reply.toString(), headers = headersOf(HttpHeaders.ContentType, "application/json"))
            },
        )
        val peer = DuplexMcpPeer(client, "https://bridge.example/mcp/a", "token")

        private fun envelope(seq: Long, kind: String, body: String): JsonObject = buildJsonObject {
            put("seq", seq)
            put("id", "m-$seq")
            put("from", "b")
            put("kind", kind)
            put("body", body)
            put("time", seq)
        }
    }

    private class Gateway : ManagedSessionGateway {
        val delivered = mutableListOf<String>()
        var accept = true

        override suspend fun externalMessage(handle: ManagedSessionHandle, message: String): ProviderActionResult {
            if (!accept) return ProviderActionResult.Rejected("busy")
            delivered += message
            return ProviderActionResult.Accepted
        }

        override suspend fun resolveProvider(selection: ProviderSelectionRequest): AgentProviderId = error("not used")
        override suspend fun createSession(request: ManagedSessionRequest): ManagedSessionHandle = error("not used")
        override suspend fun status(handle: ManagedSessionHandle): ManagedSessionStatus = ManagedSessionStatus.Running
        override suspend fun message(handle: ManagedSessionHandle, message: String): ProviderActionResult = error("a peer is never the keeper")
        override suspend fun approvePlan(handle: ManagedSessionHandle): ProviderActionResult = error("a peer cannot approve")
        override suspend fun artifacts(handle: ManagedSessionHandle): List<ProviderArtifact> = emptyList()
    }

    private val handle = ManagedSessionHandle(TaskRunId("task"), AgentProviderId("provider"), ProviderRunId("run"))

    @Test
    fun eachMessageIsDeliveredOnceInOrderAndARequestIsAnswered() = runBlocking {
        val inbox = Inbox("message" to "first", "event" to "news", "request" to "second")
        val gateway = Gateway()
        val bridge = DuplexManagedSessionBridge(inbox.peer, gateway, handle)

        assertEquals(2, bridge.drain())
        assertEquals(0, bridge.drain())

        assertEquals(listOf("first", "second"), gateway.delivered)
        assertEquals(listOf(1L, 2L, 3L), inbox.acknowledged)
        assertEquals(listOf("accepted by provider session"), inbox.replies)
    }

    @Test
    fun aRefusedMessageStaysQueuedAheadOfTheOnesAfterIt() = runBlocking {
        val inbox = Inbox("message" to "first", "message" to "second")
        val gateway = Gateway().apply { accept = false }
        val bridge = DuplexManagedSessionBridge(inbox.peer, gateway, handle)

        assertEquals(0, bridge.drain())
        assertEquals(emptyList(), inbox.acknowledged)

        gateway.accept = true
        assertEquals(2, bridge.drain())
        assertEquals(listOf("first", "second"), gateway.delivered)
    }
}
