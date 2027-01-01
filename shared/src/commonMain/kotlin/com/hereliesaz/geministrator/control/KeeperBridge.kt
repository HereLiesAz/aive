package com.hereliesaz.geministrator.control

import kotlinx.serialization.json.JsonObject

/**
 * What only the keeper may do to a running engine from a terminal (`aive-cli`, docs/CLI.md): pause and judge a swarm, answer what a
 * creature asked, and start a swarm with files or a repository. It is reachable only through the keeper routes of [ControlApi], which
 * demand the same second credential as the desk, kept in a file only this user can read. The MCP bridge has no tool for any of it and is
 * never given that credential. A program already running as the keeper can read the file (docs/THREAT_MODEL.md).
 *
 * Nothing here approves, rejects or releases a gate, lifts a spend stop, installs anything or reads a secret.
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

    companion object {
        /** A host with nothing wired: every member says so. */
        val None: KeeperBridge = object : KeeperBridge {}
    }
}

internal fun keeperUnavailable(): Nothing =
    controlError(ControlErrorCode.Unavailable, "This engine takes no keeper actions from outside")
