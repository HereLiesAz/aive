package com.hereliesaz.geministrator.remotejoin

import com.hereliesaz.geministrator.hostbridge.HostBridgeEngine
import com.hereliesaz.geministrator.hostbridge.RemoteJoinControl
import com.hereliesaz.geministrator.hostbridge.RemoteJoinState
import java.io.File
import java.net.InetAddress
import java.util.prefs.Preferences

/**
 * Drives the remote join listener from the Host desk (docs/THREAT_MODEL.md, "Joining from another computer"). Off by default and off every
 * time the app starts: only the address list and port are remembered, never "on". Nothing but the Host desk calls it; the control API has
 * no route to it.
 */
class DesktopRemoteJoin(
    private val bridge: HostBridgeEngine,
    private val dir: File = File(System.getProperty("user.home"), ".aive/host-bridge/remote"),
    private val now: () -> Long = System::currentTimeMillis,
    private val audit: (String) -> Unit = { com.hereliesaz.geministrator.log.AppLog.record("remote-join", it) },
    private val preferences: () -> Preferences = { Preferences.userRoot().node("com/hereliesaz/aive/remote-join") },
    private val env: Map<String, String> = System.getenv(),
    private val limits: RemoteJoinLimits = RemoteJoinLimits(),
    /** Test seam: the listener's socket factory for a given certificate. */
    private val socketFactory: (JoinCertificate, InetAddress) -> ((Int) -> java.net.ServerSocket) = { cert, bind -> RemoteJoinServer.tlsFactory(cert.sslContext, bind) },
) : RemoteJoinControl {
    private val prefs by lazy(preferences)
    private val codes = PairingCodes(now)
    private var server: RemoteJoinServer? = null
    private var handler: RemoteJoinHandler? = null
    private var certificate: JoinCertificate? = null
    private var problem: String? = null
    private var recentLines: List<String> = emptyList()

    private fun note(line: String) {
        val clean = com.hereliesaz.geministrator.control.ControlRedaction.scrub(line).take(240)
        synchronized(this) { recentLines = (recentLines + clean).takeLast(60) }
        audit(clean)
    }

    override suspend fun state(): RemoteJoinState = synchronized(this) {
        val s = server
        RemoteJoinState(
            running = s?.running == true,
            port = s?.port?.takeIf { it > 0 } ?: savedPort(),
            fingerprint = certificate?.fingerprint,
            pairingCode = if (s?.running == true) codes.current() else null,
            codeSecondsLeft = codes.secondsLeft(),
            allowlist = savedAllowlist(),
            recent = recentLines.takeLast(12).reversed(),
            problem = problem,
            connections = s?.connections ?: 0,
        )
    }

    override fun allowsPublicAddresses(allowlist: String): Boolean = try { IpAllowlist.allowsPublic(allowlist) } catch (_: IllegalArgumentException) { false }

    override fun allowlistProblem(allowlist: String): String? = try { IpAllowlist.parse(allowlist); null } catch (e: IllegalArgumentException) { e.message ?: "That list of addresses cannot be read" }

    override suspend fun start(allowlist: String, port: Int, confirmedPublic: Boolean): String {
        if (synchronized(this) { server?.running == true }) return "It is already on."
        allowlistProblem(allowlist)?.let { problem = it; return it }
        if (allowsPublicAddresses(allowlist) && !confirmedPublic) {
            return "That list lets in addresses outside your own networks. Confirm that on purpose, or leave the list empty to allow your own networks only."
        }
        if (port !in 1024..65535) return "Choose a port between 1024 and 65535."
        val list = IpAllowlist.parse(allowlist)
        val cert = try {
            val keystore = env["AIVE_REMOTE_JOIN_KEYSTORE"]?.takeIf { it.isNotBlank() }
            if (keystore != null) {
                // The person's own certificate: its password is read from a file they name, never typed into the app or kept by it.
                val passFile = env["AIVE_REMOTE_JOIN_KEYSTORE_PASSWORD_FILE"]?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("AIVE_REMOTE_JOIN_KEYSTORE is set but AIVE_REMOTE_JOIN_KEYSTORE_PASSWORD_FILE is not")
                JoinCertificates.fromKeystore(File(keystore), File(passFile).readText().trim().toCharArray(), selfSigned = false)
            } else JoinCertificates.selfSigned(dir)
        } catch (e: Exception) {
            problem = e.message ?: "The certificate could not be made"
            return problem.orEmpty()
        }
        val h = RemoteJoinHandler(bridge, codes, now, ::note)
        val s = RemoteJoinServer(h, list, ::note, limits, now, socketFactory = socketFactory(cert, InetAddress.getByAddress(ByteArray(4))))
        val bound = try { s.start(port) } catch (e: Exception) {
            problem = "It could not listen on port $port (${e.message?.take(80) ?: "is it in use?"})"
            return problem.orEmpty()
        }
        synchronized(this) { server = s; handler = h; certificate = cert; problem = null }
        runCatching { prefs.put("allowlist", allowlist.take(400)); prefs.putInt("port", bound) }
        codes.issue()
        note("remote join was switched on from the Host desk (allowed: ${if (allowlist.isBlank()) "your own networks" else allowlist.take(120)})")
        return "On, port $bound. Give the other computer the pairing code and the fingerprint shown here."
    }

    override suspend fun stop(): String {
        val (s, h) = synchronized(this) { server to handler }
        if (s == null) return "It is off."
        s.stop()
        codes.withdraw()
        // Sessions that joined from another computer end with the listener.
        h?.remoteSessionIds()?.forEach { runCatching { bridge.remove(it) } }
        synchronized(this) { server = null; handler = null }
        note("remote join was switched off from the Host desk")
        return "Off. Connections are closed and the sessions that joined this way are removed."
    }

    override suspend fun newCode(): String {
        if (synchronized(this) { server?.running != true }) return "Turn it on first."
        val code = codes.issue()
        note("a new pairing code was made")
        return "A new code is ready: $code. The old one no longer works."
    }

    override suspend fun bridgeConfig(): String {
        val s = state()
        val address = JoinCertificates.localNames().firstOrNull { it.count { c -> c == '.' } == 3 && it.all { c -> c.isDigit() || c == '.' } && !it.startsWith("127.") } ?: "<this computer's address>"
        return buildString {
            appendLine("Set these on the other computer, in the environment of its aive-mcp bridge (no secret is in this text):")
            appendLine("  AIVE_REMOTE_HOST=$address")
            appendLine("  AIVE_REMOTE_PORT=${s.port}")
            appendLine("  AIVE_REMOTE_PIN_SHA256=${s.fingerprint ?: "<shown here once it is on>"}")
            appendLine("  AIVE_REMOTE_PAIRING_CODE=<the code shown on this desk, set just before it joins>")
        }.trimEnd()
    }

    private fun savedPort(): Int = runCatching { prefs.getInt("port", DEFAULT_PORT) }.getOrDefault(DEFAULT_PORT)
    private fun savedAllowlist(): String = runCatching { prefs.get("allowlist", "") }.getOrDefault("")

    companion object {
        const val DEFAULT_PORT = 41244
    }
}
