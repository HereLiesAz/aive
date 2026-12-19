package com.hereliesaz.geministrator.control

import kotlinx.serialization.json.JsonObject

/**
 * The two-way tie-in for provider hosts (docs/MCP.md, "Two-way tie-in"): what the control API can ask of the part of the app that
 * serves other agents' sessions. It sits behind [ControlHost.hostBridge] so every route still passes the loopback, Host, Origin and
 * bearer-token checks of [ControlApi]; there is no second door.
 *
 * Rules every member keeps (the implementation is `hostbridge/HostBridgeEngine`):
 *  - Nothing here decides anything. A member that would change the app only *proposes*: it files a request that waits in the app for
 *    the person, who answers it there. No member answers a request, and none can reach a key store or a gate.
 *  - Everything a host sends is untrusted text. It is clipped, scrubbed of key shapes, labelled external content, and never used as
 *    an instruction.
 *  - Answers are bounded and carry no key.
 *
 * A host that has not wired a part answers [ControlErrorCode.Unavailable] with a plain sentence, which is what [None] does.
 */
interface HostBridge {
    // ---- Memory ----
    suspend fun memorySearch(query: String, limit: Int): JsonObject = hostUnavailable("Memory")
    suspend fun memoryRead(id: String): JsonObject = hostUnavailable("Memory")
    suspend fun memoryPropose(body: JsonObject): JsonObject = hostUnavailable("Memory")

    // ---- Schedules ----
    suspend fun schedulesList(): JsonObject = hostUnavailable("Schedules")
    suspend fun scheduleProposal(body: JsonObject): JsonObject = hostUnavailable("Schedules")

    // ---- Store packages ----
    suspend fun packagesList(query: String): JsonObject = hostUnavailable("The Store")
    suspend fun packageInspect(id: String): JsonObject = hostUnavailable("The Store")
    suspend fun packageRequest(body: JsonObject): JsonObject = hostUnavailable("The Store")

    // ---- Repository work ----
    suspend fun repositoriesList(): JsonObject = hostUnavailable("Repositories")
    suspend fun repositoryStatus(id: String): JsonObject = hostUnavailable("Repositories")
    suspend fun repositoryPlan(id: String, body: JsonObject): JsonObject = hostUnavailable("Repositories")

    // ---- What this host has asked for ----
    suspend fun proposalsList(): JsonObject = hostUnavailable("Requests")
    suspend fun proposalGet(id: String): JsonObject = hostUnavailable("Requests")

    // ---- A host session working as a role ----
    suspend fun sessionJoin(body: JsonObject): JsonObject = hostUnavailable("Sessions")
    suspend fun sessionStatus(sessionId: String, body: JsonObject): JsonObject = hostUnavailable("Sessions")
    suspend fun sessionNextTask(sessionId: String, body: JsonObject): JsonObject = hostUnavailable("Sessions")
    suspend fun sessionSubmitResult(sessionId: String, body: JsonObject): JsonObject = hostUnavailable("Sessions")
    suspend fun sessionSubmitChange(sessionId: String, body: JsonObject): JsonObject = hostUnavailable("Sessions")
    suspend fun sessionLeave(sessionId: String, body: JsonObject): JsonObject = hostUnavailable("Sessions")
    suspend fun sessionKitAttach(sessionId: String, body: JsonObject): JsonObject = hostUnavailable("Sessions")

    companion object {
        /** A host with nothing wired: every member answers that the part is not available. */
        val None: HostBridge = object : HostBridge {}
    }
}

internal fun hostUnavailable(part: String): Nothing =
    controlError(ControlErrorCode.Unavailable, "$part is not available to hosts on this computer")
