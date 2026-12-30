package com.hereliesaz.geministrator.mcp

import com.hereliesaz.geministrator.NativeAsyncRuntime
import com.hereliesaz.geministrator.net.ChildProcessEnvironment
import uniffi.aive_ffi.McpServerException
import uniffi.aive_ffi.NativeMcpServer
import uniffi.aive_ffi.NativeRuntime
import java.io.File

/**
 * A local MCP server over stdio (desktop): the keeper's command started as a fixed argument list,
 * never through a shell, in the user's home folder. One JSON-RPC message per line each way; its
 * stderr is kept only to quote in an error. The process runs with the keeper's own permissions, which
 * is why adding one is the keeper's explicit act and its tools still need consent per run.
 *
 * The process, its pipes and the waiting calls are Rust's (`aive-runtime::mcp::McpStdioClient`,
 * docs/RUST-RUNTIME-DESIGN.md section 3b). Cancelling [exchange] tells the server to stop working on
 * that request; [close] ends the server and everything it started.
 */
class McpStdioTransport private constructor(private val server: NativeMcpServer) : McpTransport {
    override val kind: McpTransportKind = McpTransportKind.Stdio

    override suspend fun exchange(outgoing: McpOutgoing): McpIncoming {
        // JSON from kotlinx.serialization never contains a raw newline.
        val answer = orProtocolFailure { server.exchange(outgoing.message.toString().encodeToByteArray()) }
            ?: return McpIncoming(null, null)
        return McpIncoming(null, McpJsonRpc.parse(answer) ?: throw McpProtocolException("The MCP server's answer could not be read"))
    }

    /** Runs to its end even if the caller is cancelled. A later [exchange] is refused, and closing twice does no harm. */
    override suspend fun close() = server.stop()

    companion object {
        /** Starts [command] directly (no shell); throws when it cannot be started. */
        fun start(
            command: List<String>,
            workingDirectory: File = File(System.getProperty("user.home")),
            inheritedEnvironment: Map<String, String> = System.getenv(),
            secrets: Map<String, String> = emptyMap(),
        ): McpStdioTransport = start(NativeAsyncRuntime.get(), command, workingDirectory, inheritedEnvironment, secrets)

        internal fun start(
            runtime: NativeRuntime,
            command: List<String>,
            workingDirectory: File,
            inheritedEnvironment: Map<String, String>,
            secrets: Map<String, String> = emptyMap(),
        ): McpStdioTransport {
            McpCommandLine.requireUsable(command)
            // The server gets the same allowlisted environment a CLI agent gets, not everything the app was started with
            // (API keys, repository tokens), and the secrets the keeper gave this server. A secret never replaces an allowlisted variable (PATH).
            val environment = secrets + ChildProcessEnvironment.allowed(inheritedEnvironment)
            val directory = workingDirectory.takeIf(File::isDirectory)?.path
            return McpStdioTransport(orProtocolFailure { runtime.startMcpServer(command, directory, environment) })
        }

        private inline fun <T> orProtocolFailure(call: () -> T): T = try {
            call()
        } catch (failure: McpServerException) {
            throw McpProtocolException(
                when (failure) {
                    is McpServerException.Failed -> failure.reason
                    is McpServerException.Stopped -> "The MCP server process stopped"
                },
            )
        }
    }
}

/** The desktop's [McpStdioLauncher]. */
object DesktopMcpStdioLauncher : McpStdioLauncher {
    override fun launch(command: List<String>, secrets: Map<String, String>): McpTransport = McpStdioTransport.start(command, secrets = secrets)
}
