package com.hereliesaz.geministrator.hostbridge

import com.hereliesaz.geministrator.control.ControlErrorCode
import com.hereliesaz.geministrator.control.ControlException
import com.hereliesaz.geministrator.control.DeskBridge
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The keeper desk of a headless engine: a screen at a terminal answers what hosts asked for, through the control API's desk routes (which
 * need a second credential, see [DeskBridge]). While a desk has said it is there within [presenceMillis], [attached] is true, so the
 * engine tells hosts a person is at a screen and applies no unattended policy.
 */
class KeeperDeskGate(
    private val desk: HostDesk,
    private val now: () -> Long,
    /** What waits for approval in the open run, as the control API lists it (read-only). */
    private val approvals: suspend () -> JsonElement = { JsonNull },
    /** Approves one creature in the open run; the engine refuses one that is not waiting. */
    private val approveCreature: suspend (runId: String, creatureId: String) -> String = { _, _ -> throw ControlException(ControlErrorCode.Unavailable, "Approvals are not available here") },
    private val declineAfterMillis: Long? = null,
    private val audit: (String) -> Unit = {},
    private val presenceMillis: Long = 15_000L,
) : DeskBridge {
    @Volatile
    private var lastSeen: Long? = null

    /** True while a desk has called [attach] within [presenceMillis]. */
    fun attached(): Boolean = lastSeen?.let { now() - it < presenceMillis } == true

    override suspend fun state(): JsonObject = view()

    override suspend fun attach(): JsonObject {
        val first = !attached()
        lastSeen = now()
        if (first) audit("a keeper desk attached")
        return view()
    }

    override suspend fun detach(): JsonObject {
        val was = attached()
        lastSeen = null
        if (was) audit("the keeper desk left")
        return buildJsonObject { put("attached", false) }
    }

    override suspend fun answer(id: String, yes: Boolean): JsonObject {
        // Only a desk that is there answers: a stale credential in a script cannot say yes to something nobody is looking at.
        if (!attached()) throw ControlException(ControlErrorCode.Conflict, "Attach the desk first: answers come only from a desk that is open")
        val said = desk.answer(id, yes)
        return buildJsonObject { put("said", said) }
    }

    override suspend fun removeSession(sessionId: String): JsonObject {
        if (!attached()) throw ControlException(ControlErrorCode.Conflict, "Attach the desk first: answers come only from a desk that is open")
        return buildJsonObject { put("said", desk.remove(sessionId)) }
    }

    override suspend fun approve(runId: String, creatureId: String): JsonObject {
        if (!attached()) throw ControlException(ControlErrorCode.Conflict, "Attach the desk first: answers come only from a desk that is open")
        val said = approveCreature(runId, creatureId)
        audit("the keeper desk approved creature $creatureId in run $runId")
        return buildJsonObject { put("said", said) }
    }

    private suspend fun view(): JsonObject = buildJsonObject {
        put("attached", attached())
        put("declineAfterSeconds", declineAfterMillis?.let { JsonPrimitive(it / 1000) } ?: JsonNull)
        put("requests", buildJsonArray {
            desk.waiting().forEach { w ->
                add(buildJsonObject {
                    put("id", w.id); put("kind", w.kind); put("title", w.title); put("origin", w.origin)
                    put("lines", JsonArray(w.lines.map { JsonPrimitive(it) }))
                })
            }
        })
        put("sessions", buildJsonArray {
            desk.sessions().forEach { s ->
                add(buildJsonObject {
                    put("id", s.id); put("label", s.label); put("role", s.roleName); put("state", s.state)
                    put("tasksTaken", s.tasksTaken); put("resultsSent", s.resultsSent)
                    s.kitNote?.let { put("kit", it) }
                })
            }
        })
        put("approvals", runCatching { approvals() }.getOrDefault(JsonNull))
        put("recent", JsonArray(desk.recent().take(20).map { JsonPrimitive(it) }))
    }
}
