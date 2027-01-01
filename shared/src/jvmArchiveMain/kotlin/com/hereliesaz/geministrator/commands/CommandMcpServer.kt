package com.hereliesaz.geministrator.commands

import com.hereliesaz.geministrator.a2a.A2aHttpResponse
import com.hereliesaz.geministrator.a2a.LoopbackA2aHttp
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Where one command-line agent's run finds the command tool, and the token only that run has. Closing it ends both. */
class CommandMcpSession(val url: String, val token: String, private val end: () -> Unit) : AutoCloseable {
    override fun close() = end()
}

/**
 * The command tool as an MCP server on this device's loopback address (streamable HTTP, answers only), for the
 * command-line agents. Each run has its own token, which says who is asking and where its commands run. Nothing here
 * runs anything: a call goes to [CommandBridge.run], which asks first. A run that ends takes its waiting question with it.
 */
class CommandMcpServer(private val bridge: CommandBridge) : AutoCloseable {
    private class Run(val caller: CommandCaller, val folder: String, val job: Job)

    private val runs = ConcurrentHashMap<String, Run>()
    private val random = SecureRandom()
    private var http: LoopbackA2aHttp? = null

    @Synchronized
    private fun host(): LoopbackA2aHttp = http ?: LoopbackA2aHttp.serving(
        refuseBeforeBody = { method, path, headers, _ -> refusal(method, path, headers) },
        respond = { _, _, headers, body, _ -> answer(headers, body) },
        threads = THREADS,
    ).also { http = it }

    /** Lets [caller] call the tool, its commands run in [folder], until the session is closed. Null where no command can run. */
    fun open(caller: CommandCaller, folder: String): CommandMcpSession? {
        if (!bridge.shell.available) return null
        val token = ByteArray(32).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val port = host().port
        // A command that throws must not end the run's later ones.
        val run = Run(caller, folder, SupervisorJob())
        runs[token] = run
        return CommandMcpSession("http://127.0.0.1:$port$PATH", token) {
            runs.remove(token)
            run.job.cancel()
        }
    }

    override fun close() {
        runs.values.forEach { it.job.cancel() }
        runs.clear()
        synchronized(this) {
            http?.close()
            http = null
        }
    }

    private fun run(headers: Map<String, String>): Run? {
        val given = headers.entries.firstOrNull { it.key.equals("authorization", ignoreCase = true) }?.value?.removePrefix("Bearer ")
        return given?.let(runs::get)
    }

    private fun refusal(method: String, path: String, headers: Map<String, String>): A2aHttpResponse? = when {
        // A browser page names its origin. No agent's client does.
        headers.keys.any { it.equals("origin", ignoreCase = true) } -> A2aHttpResponse(403, """{"error":"forbidden"}""")
        path != PATH -> A2aHttpResponse(404, """{"error":"not found"}""")
        run(headers) == null -> A2aHttpResponse(401, """{"error":"unauthorized"}""")
        method != "POST" -> A2aHttpResponse(405, """{"error":"POST only"}""")
        else -> null
    }

    /** One JSON-RPC message. Internal so that the protocol can be checked without a socket. */
    internal suspend fun answer(headers: Map<String, String>, body: String): A2aHttpResponse {
        val run = run(headers) ?: return A2aHttpResponse(401, """{"error":"unauthorized"}""")
        val message = runCatching { Json.parseToJsonElement(body) as JsonObject }.getOrNull()
            ?: return error(JsonNull, -32700, "Parse error")
        // A notification, or an answer to something never asked: nothing to say.
        val id = message["id"] ?: return A2aHttpResponse(202, "")
        val params = message["params"] as? JsonObject
        return when ((message["method"] as? JsonPrimitive)?.content) {
            "initialize" -> result(
                id,
                buildJsonObject {
                    put("protocolVersion", (params?.get("protocolVersion") as? JsonPrimitive)?.content ?: PROTOCOL_VERSION)
                    putJsonObject("capabilities") { putJsonObject("tools") {} }
                    putJsonObject("serverInfo") {
                        put("name", CommandBridge.SERVER_NAME)
                        put("version", "1")
                    }
                },
            )
            "ping" -> result(id, buildJsonObject {})
            "tools/list" -> result(
                id,
                buildJsonObject {
                    putJsonArray("tools") {
                        add(
                            buildJsonObject {
                                put("name", CommandBridge.TOOL_NAME)
                                put("description", bridge.description())
                                put("inputSchema", COMMAND_INPUT_SCHEMA)
                            },
                        )
                    }
                },
            )
            "tools/call" -> call(run, id, params)
            else -> error(id, -32601, "Method not found")
        }
    }

    private suspend fun call(run: Run, id: JsonElement, params: JsonObject?): A2aHttpResponse {
        if ((params?.get("name") as? JsonPrimitive)?.content != CommandBridge.TOOL_NAME) return error(id, -32602, "Unknown tool")
        val command = commandArgument(params["arguments"] as? JsonObject ?: JsonObject(emptyMap()))
        val answer = try {
            CoroutineScope(run.job).async { bridge.run(run.caller, command, run.folder) }.await()
        } catch (_: CancellationException) {
            CommandAnswer("Not run: the agent's run ended.", isError = true)
        } catch (failure: Exception) {
            CommandAnswer("Not run: ${failure.message ?: failure::class.simpleName}", isError = true)
        }
        return result(
            id,
            buildJsonObject {
                putJsonArray("content") {
                    add(
                        buildJsonObject {
                            put("type", "text")
                            put("text", answer.text)
                        },
                    )
                }
                put("isError", answer.isError)
            },
        )
    }

    private fun result(id: JsonElement, result: JsonObject) = A2aHttpResponse(
        200,
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }.toString(),
    )

    private fun error(id: JsonElement, code: Int, message: String) = A2aHttpResponse(
        200,
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            putJsonObject("error") {
                put("code", code)
                put("message", message)
            }
        }.toString(),
    )

    private companion object {
        const val PATH = "/mcp"
        const val PROTOCOL_VERSION = "2025-06-18"
        const val THREADS = 16
    }
}
