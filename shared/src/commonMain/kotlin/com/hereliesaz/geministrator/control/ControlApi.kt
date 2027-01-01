package com.hereliesaz.geministrator.control

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * The control API (docs/MCP.md): a token-protected JSON API over [ControlHost], platform-neutral;
 * the desktop serves it on loopback. Every request must come from a loopback address, name this
 * computer in `Host`, carry no browser `Origin`, and present `Authorization: Bearer <token>`.
 * Answers are `{"ok":true,"result":...}` or `{"ok":false,"error":{"code","message"}}`, and every
 * answer is scrubbed of the token and of key shapes ([ControlRedaction]).
 *
 * The only route that decides anything is `POST /approvals/{run}/{creature}/approve`, which answers only where the owner switched
 * remote approval on; no route rejects or releases a gate or lifts a spend stop. [routes] lists everything.
 */
class ControlApi(
    private val host: ControlHost,
    /**
     * The check of the desk key, which only the keeper's terminal passphrase unlocks; null where there is no desk. The desk routes
     * ([deskRoutes]) and the keeper's own ([keeperRoutes]) answer only a caller that sends the key (header `X-Aive-Desk`) **and** the
     * bearer token; they are not in [routes] and no MCP tool maps to them.
     * It stands before [token] so that a trailing lambda, `ControlApi(host) { token }`, still binds to [token]; pass it by name.
     */
    private val terminalLock: TerminalLock? = null,
    /** The bearer token; null or blank refuses every call. */
    private val token: () -> String?,
) {
    companion object {
        const val PREFIX = "/control/v1"
        const val MAX_BODY_BYTES = 256 * 1024
        const val OPENAI_MODELS = "/v1/models"
        const val OPENAI_CHAT = "/v1/chat/completions"
        private const val MAX_LIMIT = 500

        /** Every route the API serves. Nothing else is reachable. */
        val routes: List<ControlRoute> = listOf(
            ControlRoute(ControlMethod.GET, "/status", "status"),
            ControlRoute(ControlMethod.GET, "/hives", "list_hives"),
            ControlRoute(ControlMethod.GET, "/hives/{id}", "get_hive"),
            ControlRoute(ControlMethod.POST, "/hives", "create_hive", mutating = true),
            ControlRoute(ControlMethod.POST, "/hives/draft", "draft_hive"),
            ControlRoute(ControlMethod.PATCH, "/hives/{id}", "update_hive", mutating = true),
            ControlRoute(ControlMethod.DELETE, "/hives/{id}", "delete_hive", mutating = true, destructive = true),
            ControlRoute(ControlMethod.POST, "/hives/{id}/creatures", "add_creature", mutating = true),
            ControlRoute(ControlMethod.PATCH, "/hives/{id}/creatures/{cid}", "update_creature", mutating = true),
            ControlRoute(ControlMethod.DELETE, "/hives/{id}/creatures/{cid}", "remove_creature", mutating = true, destructive = true),
            ControlRoute(ControlMethod.GET, "/roles", "list_roles"),
            ControlRoute(ControlMethod.GET, "/roles/{id}", "get_role"),
            ControlRoute(ControlMethod.PUT, "/roles/{id}/provider", "set_role_provider", mutating = true),
            ControlRoute(ControlMethod.GET, "/runs", "list_runs"),
            ControlRoute(ControlMethod.GET, "/runs/{id}", "get_run"),
            ControlRoute(ControlMethod.GET, "/runs/{id}/events", "list_events"),
            ControlRoute(ControlMethod.POST, "/runs", "start_run", mutating = true),
            ControlRoute(ControlMethod.POST, "/runs/{id}/stop", "stop_run", mutating = true, destructive = true),
            ControlRoute(ControlMethod.GET, "/approvals", "list_approvals"),
            ControlRoute(ControlMethod.POST, "/approvals/{id}/{cid}/approve", "approve_creature", mutating = true),
            ControlRoute(ControlMethod.GET, "/providers", "list_providers"),
            ControlRoute(ControlMethod.GET, "/settings", "get_settings"),
            ControlRoute(ControlMethod.GET, "/sources", "list_sources"),
            ControlRoute(ControlMethod.GET, "/agents", "list_agents"),
            // Two-way tie-in for provider hosts (docs/MCP.md): every member of [HostBridge]; none of them decides anything.
            ControlRoute(ControlMethod.GET, "/schedules", "schedules_list"),
            ControlRoute(ControlMethod.POST, "/schedules/proposals", "schedule_propose", mutating = true),
            ControlRoute(ControlMethod.GET, "/packages", "packages_list"),
            ControlRoute(ControlMethod.GET, "/packages/{id}", "package_inspect"),
            ControlRoute(ControlMethod.POST, "/package-requests", "package_request", mutating = true),
            ControlRoute(ControlMethod.GET, "/repositories", "repositories_list"),
            ControlRoute(ControlMethod.GET, "/repositories/{id}", "repository_status"),
            ControlRoute(ControlMethod.POST, "/repositories/{id}/plans", "repository_plan", mutating = true),
            ControlRoute(ControlMethod.GET, "/proposals", "proposals_list"),
            ControlRoute(ControlMethod.GET, "/proposals/{id}", "proposal_get"),
            ControlRoute(ControlMethod.POST, "/sessions/join", "session_join", mutating = true),
            ControlRoute(ControlMethod.POST, "/sessions/{id}/status", "session_status"),
            ControlRoute(ControlMethod.POST, "/sessions/{id}/next-task", "session_next_task", mutating = true),
            ControlRoute(ControlMethod.POST, "/sessions/{id}/results", "session_submit_result", mutating = true),
            ControlRoute(ControlMethod.POST, "/sessions/{id}/changes", "session_submit_change", mutating = true),
            ControlRoute(ControlMethod.POST, "/sessions/{id}/read-file", "session_read_file", mutating = true),
            ControlRoute(ControlMethod.POST, "/sessions/{id}/ask", "session_ask", mutating = true),
            ControlRoute(ControlMethod.POST, "/sessions/{id}/leave", "session_leave", mutating = true),
            ControlRoute(ControlMethod.POST, "/sessions/{id}/kit-attach", "session_kit_attach", mutating = true),
        )

        const val DESK_HEADER = "X-Aive-Desk"

        /**
         * What `aive desk` uses (docs/MCP.md): the only routes that let a person answer a host's request through the API. Each needs the
         * desk key as well as the bearer token, and the MCP bridge has no tool for any of them.
         */
        val deskRoutes: List<ControlRoute> = listOf(
            ControlRoute(ControlMethod.GET, "/desk", "desk_state"),
            ControlRoute(ControlMethod.POST, "/desk/attach", "desk_attach", mutating = true),
            ControlRoute(ControlMethod.POST, "/desk/detach", "desk_detach", mutating = true),
            ControlRoute(ControlMethod.POST, "/desk/requests/{id}/answer", "desk_answer", mutating = true),
            ControlRoute(ControlMethod.POST, "/desk/sessions/{id}/remove", "desk_remove_session", mutating = true),
            ControlRoute(ControlMethod.POST, "/desk/approvals/{id}/{cid}/approve", "desk_approve", mutating = true),
        )

        /** The keeper's own actions ([KeeperBridge]): behind the desk key, and like the desk routes, no MCP tool maps to them. */
        val keeperRoutes: List<ControlRoute> = listOf(
            ControlRoute(ControlMethod.GET, "/keeper/runs/{id}", "keeper_run"),
            ControlRoute(ControlMethod.POST, "/keeper/runs", "keeper_start", mutating = true),
            ControlRoute(ControlMethod.POST, "/keeper/runs/{id}/pause", "keeper_pause", mutating = true),
            ControlRoute(ControlMethod.POST, "/keeper/runs/{id}/verdict", "keeper_judge", mutating = true),
            ControlRoute(ControlMethod.POST, "/keeper/runs/{id}/creatures/{cid}/reply", "keeper_reply", mutating = true),
            ControlRoute(ControlMethod.GET, "/keeper/runs/{id}/memories", "keeper_memories"),
            ControlRoute(ControlMethod.GET, "/keeper/runs/{id}/memories/{mid}", "keeper_note"),
            ControlRoute(ControlMethod.POST, "/keeper/runs/{id}/memories", "keeper_remember", mutating = true),
            ControlRoute(ControlMethod.POST, "/keeper/runs/{id}/train", "keeper_train", mutating = true),
            ControlRoute(ControlMethod.POST, "/keeper/schedules/{id}/on", "keeper_schedule", mutating = true),
            ControlRoute(ControlMethod.POST, "/keeper/schedules/{id}/run", "keeper_schedule_run", mutating = true),
            ControlRoute(ControlMethod.GET, "/keeper/device", "keeper_device"),
            ControlRoute(ControlMethod.POST, "/keeper/caps", "keeper_caps", mutating = true),
            ControlRoute(ControlMethod.POST, "/keeper/models/{id}", "keeper_model", mutating = true),
            ControlRoute(ControlMethod.POST, "/keeper/mcp/{id}/check", "keeper_mcp_check", mutating = true),
            ControlRoute(ControlMethod.DELETE, "/keeper/mcp/{id}", "keeper_mcp_forget", mutating = true),
            ControlRoute(ControlMethod.POST, "/keeper/compute", "keeper_compute", mutating = true),
        )

        private val json = Json { ignoreUnknownKeys = true }
        private val allowedHosts = setOf("127.0.0.1", "localhost", "[::1]")
    }

    suspend fun handle(
        method: String,
        rawPath: String,
        headers: Map<String, String>,
        body: String,
        caller: ControlCaller,
    ): ControlHttpResponse {
        val secret = token()
        val response = try {
            check(caller, headers, secret)
            if (body.length > MAX_BODY_BYTES) controlError(ControlErrorCode.TooLarge, "Request body is too large")
            val openAiPath = rawPath.substringBefore('?')
            if (openAiPath == OPENAI_MODELS || openAiPath == OPENAI_CHAT) {
                openAi(method.uppercase(), openAiPath, body)
            } else {
                val result = dispatch(method.uppercase(), rawPath, body, headers)
                ControlHttpResponse(200, envelope(ok = true, payload = result))
            }
        } catch (failure: ControlException) {
            fail(failure.code, failure.message, failure.details)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            fail(ControlErrorCode.Internal, "The app could not complete this request", null)
        }
        return finish(response, secret)
    }

    /** The OpenAI-compatible routes; [handle] has already applied the same loopback, Host and bearer checks. */
    private suspend fun openAi(method: String, path: String, body: String): ControlHttpResponse {
        val now = kotlin.time.Clock.System.now().epochSeconds
        return try {
            if (path == OPENAI_MODELS) {
                if (method != "GET") controlError(ControlErrorCode.MethodNotAllowed, "Method not allowed here")
                ControlHttpResponse(200, OpenAiCompat.modelsJson(now))
            } else {
                if (method != "POST") controlError(ControlErrorCode.MethodNotAllowed, "Method not allowed here")
                val call = OpenAiCompat.parseChatRequest(body)
                // The text is data from an external client: its origin is fixed here and it can only ever be advisory data, never a Keeper command.
                val inbound = com.hereliesaz.geministrator.gateway.InboundMessageEnvelope.fromPeer(
                    com.hereliesaz.geministrator.gateway.MessageOrigin.External("openai-api"), call.question)
                if (inbound.route() != com.hereliesaz.geministrator.gateway.GatewayRoute.DataOnly) {
                    controlError(ControlErrorCode.Forbidden, "That message is not accepted as data")
                }
                if (call.stream) {
                    val id = "chatcmpl-$now"
                    return ControlHttpResponse(200, "", contentType = "text/event-stream",
                        stream = { emit -> OpenAiCompat.streamChat(id, now, emit, call.includeUsage) { onText -> host.collectiveChat(call.conversationId, call.question, onText) } })
                }
                val reply = host.collectiveChat(call.conversationId, call.question)
                if (reply.answer.isNullOrBlank()) {
                    val why = reply.unavailable.joinToString().ifEmpty { "no participant answered" }
                    controlError(ControlErrorCode.Unavailable, "The collective could not answer: $why")
                }
                val id = "chatcmpl-" + reply.conversationId.filter { it.isLetterOrDigit() }.takeLast(16) + "-$now"
                ControlHttpResponse(200, OpenAiCompat.completionJson(id, now, reply))
            }
        } catch (failure: ControlException) {
            ControlHttpResponse(failure.code.http, OpenAiCompat.errorJson(failure.code, failure.message))
        }
    }

    /**
     * The refusal this request earns from who is asking alone (not this computer, a browser, the wrong Host, no
     * valid token), or null. A server calls it **before it reads the body**, so an unauthenticated caller costs
     * nothing but the headers; [handle] makes the same checks again.
     */
    fun refusalBeforeBody(headers: Map<String, String>, caller: ControlCaller): ControlHttpResponse? {
        val secret = token()
        return try {
            check(caller, headers, secret)
            null
        } catch (failure: ControlException) {
            finish(fail(failure.code, failure.message, failure.details), secret)
        }
    }

    private fun finish(response: ControlHttpResponse, secret: String?): ControlHttpResponse {
        val masked = listOfNotNull(secret)
        val scrubbed = ControlRedaction.scrubDocument(response.body, masked)
        val live = response.stream
        return response.copy(
            body = scrubbed,
            stream = if (live == null) null else { emit -> live { chunk -> emit(ControlRedaction.scrubDocument(chunk, masked)) } },
            headers = response.headers + if (response.status == 401) mapOf("WWW-Authenticate" to "Bearer") else emptyMap(),
        )
    }

    private fun check(caller: ControlCaller, headers: Map<String, String>, secret: String?) {
        if (!caller.isLoopback) controlError(ControlErrorCode.Forbidden, "Only this computer may use the control API")
        val lower = headers.mapKeys { it.key.lowercase() }
        if (lower["origin"] != null) controlError(ControlErrorCode.Forbidden, "Browser requests are refused")
        val hostName = lower["host"]?.trim().orEmpty().let { h ->
            if (h.startsWith("[")) h.substringBefore("]") + "]" else h.substringBefore(':')
        }
        if (hostName.lowercase() !in allowedHosts) controlError(ControlErrorCode.Forbidden, "Host is not this computer")
        val presented = lower["authorization"]?.trim()?.let { v ->
            if (v.length > 7 && v.substring(0, 7).equals("Bearer ", ignoreCase = true)) v.substring(7).trim() else null
        }
        if (secret.isNullOrBlank() || presented == null || !constantTimeEquals(secret, presented)) {
            controlError(ControlErrorCode.Unauthorized, "A valid bearer token is required")
        }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        var diff = a.length xor b.length
        for (i in 0 until maxOf(a.length, b.length)) {
            diff = diff or ((a.getOrElse(i) { '\u0000' }.code) xor (b.getOrElse(i) { '\u0001' }.code))
        }
        return diff == 0
    }

    private suspend fun dispatch(method: String, rawPath: String, body: String, headers: Map<String, String>): JsonElement {
        val path = rawPath.substringBefore('?')
        val query = parseQuery(rawPath.substringAfter('?', ""))
        if (path != PREFIX && !path.startsWith("$PREFIX/")) controlError(ControlErrorCode.NotFound, "Unknown path")
        val segments = path.removePrefix(PREFIX).trim('/').split('/').filter { it.isNotEmpty() }.map(::decode)
        val matched = (routes + deskRoutes + keeperRoutes).filter { match(it.pattern, segments) != null }
        if (matched.isEmpty()) controlError(ControlErrorCode.NotFound, "Unknown path")
        val route = matched.firstOrNull { it.method.name == method }
            ?: controlError(ControlErrorCode.MethodNotAllowed, "Method not allowed here")
        val p = match(route.pattern, segments)!!
        if (route.name.startsWith("desk_")) checkDesk(headers)
        if (route.name.startsWith("keeper_")) checkDesk(headers)
        fun obj(): JsonObject = parseObject(body)
        fun JsonObject.flag(name: String): Boolean =
            (this[name] as? JsonPrimitive)?.booleanOrNull ?: invalid("$name is required (true or false)")
        fun limit(default: Int) = (query["limit"]?.toIntOrNull() ?: default).coerceIn(1, MAX_LIMIT)
        return when (route.name) {
            "status" -> host.status()
            "list_hives" -> host.listHives()
            "get_hive" -> host.getHive(p.getValue("id"))
            "create_hive" -> host.createHive(obj())
            "draft_hive" -> host.draftHive(obj().string("prompt") ?: invalid("prompt is required"))
            "update_hive" -> host.updateHive(p.getValue("id"), obj())
            "delete_hive" -> host.deleteHive(p.getValue("id"))
            "add_creature" -> host.addCreature(p.getValue("id"), obj())
            "update_creature" -> host.updateCreature(p.getValue("id"), p.getValue("cid"), obj())
            "remove_creature" -> host.removeCreature(p.getValue("id"), p.getValue("cid"))
            "list_roles" -> host.listRoles()
            "get_role" -> host.getRole(p.getValue("id"))
            "set_role_provider" -> {
                val o = obj()
                if ("providerId" !in o) invalid("providerId is required (a provider id, or null to leave the choice to the app)")
                val value = o["providerId"]
                host.setRoleProvider(p.getValue("id"), if (value is JsonNull) null else (value as? JsonPrimitive)?.contentOrNull ?: invalid("providerId must be a string or null"))
            }
            "list_runs" -> host.listRuns(query["hive"], limit(50))
            "get_run" -> host.getRun(p.getValue("id"))
            "list_events" -> host.listEvents(p.getValue("id"), query["after"]?.toLongOrNull(), limit(200))
            "start_run" -> host.startRun(obj())
            "stop_run" -> host.stopRun(p.getValue("id"))
            "list_approvals" -> host.listApprovals()
            "approve_creature" -> {
                if (!host.remoteApprovalOn) {
                    controlError(ControlErrorCode.PolicyDenied, "Remote approval is off on this computer. The owner turns it on; until then approvals are decided in the app.")
                }
                host.approveCreature(p.getValue("id"), p.getValue("cid"))
            }
            "desk_state" -> host.deskBridge.state()
            "desk_attach" -> host.deskBridge.attach()
            "desk_detach" -> host.deskBridge.detach()
            "desk_answer" -> {
                val o = obj()
                val yes = (o["yes"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: invalid("yes is required (true or false)")
                host.deskBridge.answer(p.getValue("id"), yes)
            }
            "desk_remove_session" -> host.deskBridge.removeSession(p.getValue("id"))
            "desk_approve" -> host.deskBridge.approve(p.getValue("id"), p.getValue("cid"))
            "keeper_run" -> host.keeperBridge.run(p.getValue("id"))
            "keeper_start" -> host.keeperBridge.start(obj())
            "keeper_pause" -> host.keeperBridge.pause(p.getValue("id"), obj().flag("paused"))
            "keeper_judge" -> host.keeperBridge.judge(p.getValue("id"), obj().flag("good"))
            "keeper_reply" -> {
                val o = obj()
                host.keeperBridge.reply(
                    p.getValue("id"),
                    p.getValue("cid"),
                    o.string("questionKey") ?: invalid("questionKey is required"),
                    o.string("text") ?: invalid("text is required"),
                )
            }
            "keeper_memories" -> host.keeperBridge.memories(p.getValue("id"), query["q"].orEmpty(), query["offset"]?.toIntOrNull() ?: 0)
            "keeper_note" -> host.keeperBridge.note(p.getValue("id"), p.getValue("mid"))
            "keeper_remember" -> host.keeperBridge.remember(p.getValue("id"), obj().string("text") ?: invalid("text is required"))
            "keeper_train" -> {
                val o = obj()
                host.keeperBridge.train(
                    p.getValue("id"),
                    o.string("roleId") ?: invalid("roleId is required"),
                    o.string("domain") ?: invalid("domain is required"),
                )
            }
            "keeper_schedule" -> host.keeperBridge.setSchedule(p.getValue("id"), obj().flag("on"))
            "keeper_schedule_run" -> host.keeperBridge.runSchedule(p.getValue("id"))
            "keeper_device" -> host.keeperBridge.device()
            "keeper_caps" -> host.keeperBridge.setCaps(obj())
            "keeper_model" -> host.keeperBridge.setModel(p.getValue("id"), obj())
            "keeper_mcp_check" -> host.keeperBridge.checkMcpServer(p.getValue("id"))
            "keeper_mcp_forget" -> host.keeperBridge.forgetMcpServer(p.getValue("id"))
            "keeper_compute" -> host.keeperBridge.shareCompute(obj().flag("share"))
            "list_providers" -> host.listProviders()
            "get_settings" -> host.settings()
            "list_sources" -> host.listSources()
            "list_agents" -> host.listAgents()
            "schedules_list" -> host.hostBridge.schedulesList()
            "schedule_propose" -> host.hostBridge.scheduleProposal(obj())
            "packages_list" -> host.hostBridge.packagesList(query["query"].orEmpty())
            "package_inspect" -> host.hostBridge.packageInspect(p.getValue("id"))
            "package_request" -> host.hostBridge.packageRequest(obj())
            "repositories_list" -> host.hostBridge.repositoriesList()
            "repository_status" -> host.hostBridge.repositoryStatus(p.getValue("id"))
            "repository_plan" -> host.hostBridge.repositoryPlan(p.getValue("id"), obj())
            "proposals_list" -> host.hostBridge.proposalsList()
            "proposal_get" -> host.hostBridge.proposalGet(p.getValue("id"))
            "session_join" -> host.hostBridge.sessionJoin(obj())
            "session_status" -> host.hostBridge.sessionStatus(p.getValue("id"), obj())
            "session_next_task" -> host.hostBridge.sessionNextTask(p.getValue("id"), obj())
            "session_submit_result" -> host.hostBridge.sessionSubmitResult(p.getValue("id"), obj())
            "session_submit_change" -> host.hostBridge.sessionSubmitChange(p.getValue("id"), obj())
            "session_read_file" -> host.hostBridge.sessionReadFile(p.getValue("id"), obj())
            "session_ask" -> host.hostBridge.sessionAsk(p.getValue("id"), obj())
            "session_leave" -> host.hostBridge.sessionLeave(p.getValue("id"), obj())
            "session_kit_attach" -> host.hostBridge.sessionKitAttach(p.getValue("id"), obj())
            else -> controlError(ControlErrorCode.NotFound, "Unknown path")
        }
    }

    /** The desk key, checked by [terminalLock]: 403 while no passphrase is set, 401 for a wrong key, 503 where there is no desk. */
    private fun checkDesk(headers: Map<String, String>) {
        val lock = terminalLock ?: controlError(ControlErrorCode.Unavailable, "No keeper desk is switched on for this engine")
        if (!lock.isSet) {
            controlError(
                ControlErrorCode.Forbidden,
                "No terminal passphrase is set. Set one in the app (This device, Control API); for aive serve, run 'aive desk --set-passphrase'.",
            )
        }
        val sent = headers.entries.firstOrNull { it.key.equals(DESK_HEADER, ignoreCase = true) }?.value?.trim()
        if (sent.isNullOrEmpty() || !lock.opens(sent)) controlError(ControlErrorCode.Unauthorized, "A valid desk key is required")
    }

    private fun invalid(message: String): Nothing = controlError(ControlErrorCode.InvalidArgument, message)

    private fun match(pattern: String, segments: List<String>): Map<String, String>? {
        val parts = pattern.trim('/').split('/')
        if (parts.size != segments.size) return null
        val out = HashMap<String, String>()
        for ((i, part) in parts.withIndex()) {
            if (part.startsWith("{")) out[part.trim('{', '}')] = segments[i]
            else if (part != segments[i]) return null
        }
        return out
    }

    private fun parseObject(body: String): JsonObject {
        if (body.isBlank()) return JsonObject(emptyMap())
        return try {
            json.parseToJsonElement(body) as? JsonObject ?: invalid("The body must be a JSON object")
        } catch (e: ControlException) {
            throw e
        } catch (_: Exception) {
            invalid("The body is not valid JSON")
        }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun parseQuery(raw: String): Map<String, String> =
        raw.split('&').filter { it.contains('=') }.associate { decode(it.substringBefore('=')) to decode(it.substringAfter('=')) }

    private fun decode(value: String): String {
        if ('%' !in value && '+' !in value) return value
        val out = StringBuilder()
        val bytes = ArrayList<Byte>()
        fun flush() {
            if (bytes.isNotEmpty()) { out.append(bytes.toByteArray().decodeToString()); bytes.clear() }
        }
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%' && i + 2 < value.length) {
                val hex = value.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) { bytes.add(hex.toByte()); i += 3; continue }
            }
            flush()
            out.append(if (c == '+') ' ' else c)
            i++
        }
        flush()
        return out.toString()
    }

    private fun envelope(ok: Boolean, payload: JsonElement): String =
        buildJsonObject {
            put("ok", ok)
            put("result", payload)
        }.toString()

    private fun fail(code: ControlErrorCode, message: String, details: JsonObject?): ControlHttpResponse =
        ControlHttpResponse(
            code.http,
            buildJsonObject {
                put("ok", false)
                put(
                    "error",
                    buildJsonObject {
                        put("code", code.wire)
                        put("message", message)
                        if (details != null) put("details", details)
                    },
                )
            }.toString(),
        )
}

internal fun jsonArrayOf(items: List<JsonElement>): JsonArray = JsonArray(items)
