package com.hereliesaz.geministrator.hostbridge

import androidx.compose.runtime.compositionLocalOf

/** What the Host desk shows about letting a program on another computer join (Settings › Local agents). */
data class RemoteJoinState(
    val running: Boolean,
    val port: Int,
    /** SHA-256 of the certificate, as colon-separated hex, for the other computer to pin. Null until the listener has one. */
    val fingerprint: String?,
    /** The one-time code the other computer enters, or null when none is valid. */
    val pairingCode: String?,
    val codeSecondsLeft: Long,
    /** The addresses allowed to connect, as the person wrote them. Empty means private networks only. */
    val allowlist: String,
    /** The plain-words lines of what the listener did lately, newest first. */
    val recent: List<String>,
    /** Why it could not start or what is wrong, in plain words; null when all is well. */
    val problem: String?,
    val connections: Int,
)

/**
 * The opt-in listener that lets a host session on **another computer** join (docs/THREAT_MODEL.md, "Joining from another computer").
 * Off by default and off again every time the app starts. Only the Host desk drives it: the control API has no route to it.
 */
interface RemoteJoinControl {
    suspend fun state(): RemoteJoinState

    /** True when [allowlist] lets in addresses outside private networks, which needs an extra confirm before [start]. */
    fun allowsPublicAddresses(allowlist: String): Boolean

    /** Why [allowlist] cannot be used, in plain words, or null when it is fine. */
    fun allowlistProblem(allowlist: String): String?

    /** Starts listening. [confirmedPublic] must be true when [allowsPublicAddresses]. Returns plain words. */
    suspend fun start(allowlist: String, port: Int, confirmedPublic: Boolean): String

    /** One tap: stops listening and closes every connection. Sessions that joined this way are removed too. */
    suspend fun stop(): String

    /** A fresh one-time code; the old one stops working. */
    suspend fun newCode(): String

    /** What to put in the other computer's bridge settings: host, port and the pin, with placeholders where its own value goes. No secret. */
    suspend fun bridgeConfig(): String
}

/** The remote join control the Host desk shows. Null where the app cannot serve another computer (everywhere but the desktop). */
val LocalRemoteJoin = compositionLocalOf<RemoteJoinControl?> { null }
