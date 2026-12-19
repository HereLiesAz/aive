package com.hereliesaz.geministrator.control

import kotlinx.serialization.json.JsonObject

/**
 * The keeper desk's door into a running engine (`aive desk`, docs/MCP.md "A desk for the headless engine"): what a person at a terminal
 * can see and decide. It is reachable only through the desk routes of [ControlApi], which demand a second credential, kept in a file only
 * this user can read, in addition to the bearer token. The MCP bridge has no tool for any of it, and a host session is never given that
 * credential: a program that only holds the bridge's token can read and file requests but can never answer one.
 *
 * Every member that decides anything says no or yes to one thing the person was shown. Nothing here starts, widens or skips anything.
 */
interface DeskBridge {
    /** Everything waiting for the person, in plain words: host requests, joins, kit attaches, approvals. Read-only. */
    suspend fun state(): JsonObject = deskUnavailable()

    /** A desk says it is there (a heartbeat) and gets the same view as [state]. While one is attached, nothing is `unavailable` and nothing is declined for want of one. */
    suspend fun attach(): JsonObject = deskUnavailable()

    /** A desk says it is leaving. */
    suspend fun detach(): JsonObject = deskUnavailable()

    /** The person's yes or no to one waiting request. */
    suspend fun answer(id: String, yes: Boolean): JsonObject = deskUnavailable()

    /** The person removes a joined session. */
    suspend fun removeSession(sessionId: String): JsonObject = deskUnavailable()

    /** The person approves a creature waiting for approval in the open run. */
    suspend fun approve(runId: String, creatureId: String): JsonObject = deskUnavailable()

    companion object {
        /** A host with no desk wired: every member says there is none. */
        val None: DeskBridge = object : DeskBridge {}
    }
}

internal fun deskUnavailable(): Nothing =
    controlError(ControlErrorCode.Unavailable, "No keeper desk is switched on for this engine")
