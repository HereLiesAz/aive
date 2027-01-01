package com.hereliesaz.geministrator.control

import kotlinx.serialization.json.JsonObject

/**
 * What only the keeper may do to a running engine from a terminal (`aive-cli`, docs/CLI.md): pause and judge a swarm, answer what a
 * creature asked, start a swarm with files or a repository, read and add to its memory, start training, turn schedules on or off, and
 * change the spend caps, model choices, MCP servers and compute sharing of this device. It is reachable only through the keeper routes of [ControlApi], which
 * demand the same second credential as the desk, kept in a file only this user can read. The MCP bridge has no tool for any of it and is
 * never given that credential. A program already running as the keeper can read the file (docs/THREAT_MODEL.md).
 *
 * Nothing here approves, rejects or releases a gate, lifts a spend stop, installs or adopts anything, adds an MCP server or lets one
 * run unasked, or reads a secret.
 */
interface KeeperBridge {
    /** How a swarm stands: paused, judged, and what its creatures ask. Read-only. */
    suspend fun run(runId: String): JsonObject = keeperUnavailable()

    /** Starts a saved hive with attached text files and a repository, either optional. */
    suspend fun start(spec: JsonObject): JsonObject = keeperUnavailable()

    /** Paused, nothing new starts; what is running finishes. */
    suspend fun pause(runId: String, paused: Boolean): JsonObject = keeperUnavailable()

    /** The keeper's verdict on an ended swarm, given or changed. */
    suspend fun judge(runId: String, good: Boolean): JsonObject = keeperUnavailable()

    /** The keeper's words to a creature's open question; [questionKey] refuses a stale one. */
    suspend fun reply(runId: String, creatureId: String, questionKey: String, text: String): JsonObject = keeperUnavailable()

    /** The swarm's memories, newest first from [offset]; with [query], the notes that hold it. Read-only. */
    suspend fun memories(runId: String, query: String, offset: Int): JsonObject = keeperUnavailable()

    /** One note of the swarm's Memory Web. Read-only. */
    suspend fun note(runId: String, noteId: String): JsonObject = keeperUnavailable()

    /** The keeper's own memory, banked into the swarm's bank. Nothing is ever forgotten. */
    suspend fun remember(runId: String, text: String): JsonObject = keeperUnavailable()

    /** Starts a training swarm for a role, from the swarm's project. Adopting what it hatches stays in the app. */
    suspend fun train(runId: String, roleId: String, domain: String): JsonObject = keeperUnavailable()

    suspend fun setSchedule(id: String, on: Boolean): JsonObject = keeperUnavailable()

    suspend fun runSchedule(id: String): JsonObject = keeperUnavailable()

    /** The spend caps, model choices, MCP servers and compute sharing, as far as this engine has them. Read-only. */
    suspend fun device(): JsonObject = keeperUnavailable()

    /** `{runUsd?, hourlyUsd?}`: a key that is there is changed, and null clears it. */
    suspend fun setCaps(spec: JsonObject): JsonObject = keeperUnavailable()

    /** `{model?, thinking?}` for a Source: a key that is there is changed, and null puts back its usual one. */
    suspend fun setModel(sourceId: String, spec: JsonObject): JsonObject = keeperUnavailable()

    /** Connects to a server already added and lists its tools. */
    suspend fun checkMcpServer(id: String): JsonObject = keeperUnavailable()

    suspend fun forgetMcpServer(id: String): JsonObject = keeperUnavailable()

    suspend fun shareCompute(on: Boolean): JsonObject = keeperUnavailable()

    companion object {
        /** A host with nothing wired: every member says so. */
        val None: KeeperBridge = object : KeeperBridge {}
    }
}

/** This device's place in the compute pool, as the app holds it. No key, token or pairing code passes through. */
interface KeeperCompute {
    fun view(): JsonObject

    fun share(on: Boolean)
}

internal fun keeperUnavailable(): Nothing =
    controlError(ControlErrorCode.Unavailable, "This engine takes no keeper actions from outside")
