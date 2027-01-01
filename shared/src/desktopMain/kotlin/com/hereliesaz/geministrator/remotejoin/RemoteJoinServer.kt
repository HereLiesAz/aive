package com.hereliesaz.geministrator.remotejoin

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.runBlocking

/** The bounds of the listener. Every one is small on purpose; none can be raised from outside. */
data class RemoteJoinLimits(
    val maxConnections: Int = 8,
    val maxPerAddress: Int = 2,
    val readTimeoutMillis: Int = 10_000,
    val requestDeadlineMillis: Long = 30_000L,
    val maxHeaderBytes: Int = 8 * 1024,
    val maxBodyBytes: Int = 200_000,
)

/**
 * The separate listener that lets a host session on another computer join (docs/THREAT_MODEL.md, "Joining from another computer"). It is
 * never the control API's loopback socket: its own port, TLS only (1.2 and 1.3, no client certificates asked for), and the address
 * allowlist is checked **before the TLS handshake** so a refused address costs one accept and one close. Each connection serves one
 * request and closes; a connection cap, a per-address cap, a read timeout and a deadline bound everything, and the request parser
 * ([MiniHttp]) caps headers and body. It serves only [RemoteJoinHandler]'s small route set.
 *
 * [socketFactory] exists for tests, which run the same code over a plain socket; the app always gives it a TLS one.
 */
class RemoteJoinServer(
    private val handler: RemoteJoinHandler,
    private val allowlist: IpAllowlist,
    private val audit: (String) -> Unit,
    private val limits: RemoteJoinLimits = RemoteJoinLimits(),
    private val now: () -> Long = System::currentTimeMillis,
    private val bindAddress: InetAddress = InetAddress.getByAddress(ByteArray(4)),
    private val socketFactory: (port: Int) -> ServerSocket,
) {
    private var server: ServerSocket? = null
    private var pool: ExecutorService? = null
    private var watchdog: ScheduledExecutorService? = null
    private val open = AtomicInteger(0)
    private val perAddress = ConcurrentHashMap<String, AtomicInteger>()
    private val lastRefusalNote = ConcurrentHashMap<String, Long>()
    private val live = ConcurrentHashMap.newKeySet<Socket>()

    val connections: Int get() = open.get()
    val running: Boolean get() = server?.isClosed == false
    val port: Int get() = server?.localPort ?: 0

    @Synchronized
    fun start(port: Int): Int {
        check(server == null) { "Already listening" }
        val socket = socketFactory(port)
        server = socket
        val executor = Executors.newFixedThreadPool(limits.maxConnections) { r -> Thread(r, "aive-remote-join").apply { isDaemon = true } }
        pool = executor
        val timer = ScheduledThreadPoolExecutor(1) { r -> Thread(r, "aive-remote-join-deadline").apply { isDaemon = true } }
            .apply { removeOnCancelPolicy = true }
        watchdog = timer
        Thread({ acceptLoop(socket, executor, timer) }, "aive-remote-join-accept").apply { isDaemon = true }.start()
        audit("remote join is on, port ${socket.localPort}")
        return socket.localPort
    }

    /** One tap: stops accepting and closes every open connection. */
    @Synchronized
    fun stop() {
        val s = server ?: return
        server = null
        runCatching { s.close() }
        // Iterated in place: copying a set that connections are leaving can throw NoSuchElementException.
        live.forEach { runCatching { it.close() } }
        pool?.shutdownNow()
        pool = null
        watchdog?.shutdownNow()
        watchdog = null
        audit("remote join is off")
    }

    private fun acceptLoop(socket: ServerSocket, executor: ExecutorService, timer: ScheduledExecutorService) {
        while (!socket.isClosed) {
            val client = try { socket.accept() } catch (_: Exception) { break }
            val address = client.inetAddress
            val key = address.hostAddress.substringBefore('%')
            if (!allowlist.allows(address)) { refuse(client, key, "is not on the allowed list"); continue }
            if (open.get() >= limits.maxConnections) { refuse(client, key, "was turned away: too many connections"); continue }
            val mine = perAddress.getOrPut(key) { AtomicInteger(0) }
            if (mine.incrementAndGet() > limits.maxPerAddress) { mine.decrementAndGet(); refuse(client, key, "was turned away: too many connections from it"); continue }
            open.incrementAndGet()
            live += client
            try {
                executor.execute { serve(client, key, mine, timer) }
            } catch (_: Exception) {
                open.decrementAndGet(); mine.decrementAndGet(); live -= client; runCatching { client.close() }
            }
        }
    }

    private fun refuse(client: Socket, key: String, why: String) {
        runCatching { client.close() }
        // One line per address every ten seconds, so a scan cannot fill the log.
        val t = now()
        val last = lastRefusalNote[key]
        if (last == null || t - last > 10_000L) {
            lastRefusalNote[key] = t
            if (lastRefusalNote.size > 500) lastRefusalNote.clear()
            audit("a connection from $key $why")
        }
    }

    private fun serve(client: Socket, key: String, mine: AtomicInteger, timer: ScheduledExecutorService) {
        try {
            client.soTimeout = limits.readTimeoutMillis
            client.tcpNoDelay = true
            val deadline = System.nanoTime() + limits.requestDeadlineMillis * 1_000_000L
            // The read timeout restarts with every byte and the parser is not reached until the handshake ends, so a peer that
            // trickles one is only stopped by closing the socket under it. Disarmed once the request is read.
            val cut = timer.schedule(Runnable { runCatching { client.close() } }, limits.requestDeadlineMillis, TimeUnit.MILLISECONDS)
            val response = try {
                val request = try {
                    if (client is SSLSocket) client.startHandshake()
                    MiniHttp.readRequest(client.getInputStream(), limits.maxHeaderBytes, limits.maxBodyBytes, deadline)
                } finally {
                    cut.cancel(false)
                }
                val answer = runBlocking { handler.handle(request, key) }
                MiniHttp.write(answer.status, answer.body)
            } catch (refused: HttpRefused) {
                MiniHttp.write(refused.status, MiniHttp.errorJson("invalid_argument", refused.message.orEmpty()))
            }
            client.getOutputStream().write(response)
            client.getOutputStream().flush()
        } catch (_: Exception) {
            // A handshake that failed, a client that left or timed out: nothing to say to it.
        } finally {
            // The slot is given back before the socket closes: a client that reconnects the moment it sees the close must
            // not find its finished connection still counted against it.
            live -= client
            open.decrementAndGet()
            mine.decrementAndGet()
            runCatching { client.close() }
        }
    }

    companion object {
        /** A TLS listener on [port] (0 picks a free one) that asks for no client certificate and offers only TLS 1.2 and 1.3. */
        fun tlsFactory(context: SSLContext, bind: InetAddress = InetAddress.getByAddress(ByteArray(4))): (Int) -> ServerSocket = { port ->
            val s = context.serverSocketFactory.createServerSocket() as javax.net.ssl.SSLServerSocket
            s.reuseAddress = true
            s.enabledProtocols = arrayOf("TLSv1.3", "TLSv1.2").filter { it in s.supportedProtocols }.toTypedArray()
            s.needClientAuth = false
            s.bind(InetSocketAddress(bind, port), 16)
            s
        }
    }
}
