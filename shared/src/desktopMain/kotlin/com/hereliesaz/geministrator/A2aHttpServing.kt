package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.a2a.A2aCaller
import com.hereliesaz.geministrator.a2a.A2aHttpResponse
import com.hereliesaz.geministrator.a2a.A2aProviderInfo
import com.hereliesaz.geministrator.a2a.A2aServer
import com.hereliesaz.geministrator.a2a.A2aWorkflowHost
import com.hereliesaz.geministrator.a2a.a2aProviderInfos
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.activeRoles
import com.hereliesaz.geministrator.domain.resolveRoleCollection
import com.sun.net.httpserver.HttpExchange
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.runBlocking

/** What the A2A server reads of a running engine: the desktop app's, or the headless one's. [runtime] is null until it exists. */
class RuntimeA2aHost(private val runtime: () -> ApplicationRuntime?) : A2aWorkflowHost {
    override suspend fun run(runId: String): Pair<WorkflowRun, WorkflowDefinition?>? {
        val active = runtime() ?: return null
        val run = active.persistence.runs.get(WorkflowRunId(runId)) ?: return null
        return run to active.persistence.definitions.get(run.workflowDefinitionId)
    }

    // Without a runtime nothing can launch yet; the queue waits for it, so not busy.
    override suspend fun busy(): Boolean = runtime()?.hasUnfinishedActiveRun() ?: false

    override suspend fun cancel(runId: String): Boolean = runtime()?.cancelActiveRun(WorkflowRunId(runId)) ?: false

    override suspend fun roles(): List<RoleDefinition> {
        val active = runtime() ?: return emptyList()
        return activeRoles(resolveRoleCollection(active.persistence.roles.all()))
    }

    // The registry holds only the providers linked here. Id, name and capabilities, nothing else.
    override suspend fun providers(): List<A2aProviderInfo> = runtime()?.providerRegistry?.a2aProviderInfos().orEmpty()
}

/** [A2aServer] over the JDK's HTTP server, the same for every host that listens. */
object A2aHttpServing {
    private val random = SecureRandom()

    /** A bearer token: 32 random bytes, base64url without padding. */
    fun newToken(): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** Answers one request with [core] and closes the exchange. */
    fun serve(core: A2aServer, exchange: HttpExchange) {
        try {
            val headers = exchange.requestHeaders.entries.associate { (name, values) -> name to values.firstOrNull().orEmpty() }
            val remote = exchange.remoteAddress?.address
            val caller = A2aCaller(
                address = remote?.hostAddress.orEmpty(),
                isLoopback = remote?.isLoopbackAddress == true,
            )
            val path = exchange.requestURI.rawPath
            // Who is asking, the Host and the token are judged from the headers; a refused caller's body is never read.
            val refused = core.refusalBeforeBody(exchange.requestMethod, path, headers, caller)
            val response = when {
                refused != null -> refused
                HttpRequestGuard.declaresTooLarge(exchange, A2aServer.MAX_BODY_BYTES) -> A2aHttpResponse(413, """{"error":"request too large"}""")
                else -> {
                    val bytes = HttpRequestGuard.readBody(exchange, A2aServer.MAX_BODY_BYTES)
                    if (bytes.size > A2aServer.MAX_BODY_BYTES) {
                        A2aHttpResponse(413, """{"error":"request too large"}""")
                    } else {
                        runCatching {
                            runBlocking {
                                core.handle(exchange.requestMethod, path, headers, bytes.decodeToString(), caller)
                            }
                        }.getOrElse {
                            A2aHttpResponse(500, """{"error":"internal error"}""")
                        }
                    }
                }
            }
            val body = response.body.encodeToByteArray()
            exchange.responseHeaders.add("Content-Type", "${response.contentType}; charset=utf-8")
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.responseHeaders.add("X-Content-Type-Options", "nosniff")
            response.headers.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
            exchange.sendResponseHeaders(response.status, if (body.isEmpty()) -1L else body.size.toLong())
            if (body.isNotEmpty()) exchange.responseBody.write(body)
        } finally {
            exchange.close()
        }
    }
}
