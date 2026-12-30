package com.hereliesaz.geministrator.azphalt

import com.hereliesaz.geministrator.mcp.McpStreamableHttpTransport
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** The `mcp` block of a `kind: "mcp"` package (azphalt spec/mcp-server.md): how to reach one or more MCP servers. */
@Serializable
data class AzphaltMcp(
    val inputs: List<AzphaltLlmInput> = emptyList(),
    val servers: List<AzphaltMcpServer> = emptyList(),
)

@Serializable
data class AzphaltMcpServer(
    val id: String,
    val local: JsonElement? = null,
    val remote: AzphaltMcpRemote? = null,
)

@Serializable
data class AzphaltMcpRemote(
    val type: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
)

/** One server of a package that The Aive can connect to: its address and, when it takes a token, the input that asks for it. */
data class AzphaltMcpConnection(val id: String, val url: String, val tokenInput: AzphaltLlmInput?)

/**
 * Reads the `mcp` block for the one transport the Store's hosts can use, a remote Streamable HTTP server. A program the package would
 * start on the device (`local`) is never started from a package, so a server that has only that is refused in words.
 */
object AzphaltMcpPackages {
    private const val MAX_SERVERS = 8
    private val json = Json { ignoreUnknownKeys = true }
    private val bearerInput = Regex("""^Bearer \$\{input:([^}]{1,128})\}$""", RegexOption.IGNORE_CASE)

    /** The connections [manifest] declares. Throws [IllegalArgumentException] saying what is wrong when it cannot be used as it stands. */
    fun connections(manifest: AzphaltManifest): List<AzphaltMcpConnection> {
        require(manifest.kind == "mcp") { "Package ${manifest.id} is kind ${manifest.kind}, not mcp" }
        require(
            listOf(
                manifest.entry, manifest.runtime, manifest.capabilities, manifest.contributes, manifest.app, manifest.pack, manifest.skill,
                manifest.script, manifest.composable, manifest.workflow, manifest.role, manifest.llm,
            ).all { it == null } && manifest.assets.isNullOrEmpty(),
        ) { "MCP server package ${manifest.id} carries blocks an mcp package must not" }
        val block = try {
            json.decodeFromJsonElement(AzphaltMcp.serializer(), requireNotNull(manifest.mcp) { "Package ${manifest.id} has no mcp block" })
        } catch (malformed: SerializationException) {
            throw IllegalArgumentException("Package ${manifest.id} has an mcp block that cannot be read", malformed)
        }
        require(block.servers.size in 1..MAX_SERVERS) { "Package ${manifest.id} must declare 1 to $MAX_SERVERS servers" }
        require(block.servers.map(AzphaltMcpServer::id).let { ids -> ids.all(String::isNotBlank) && ids.distinct().size == ids.size }) {
            "Package ${manifest.id} must give each server its own id"
        }
        return block.servers.map { server -> connection(server, block.inputs) }
    }

    private fun connection(server: AzphaltMcpServer, inputs: List<AzphaltLlmInput>): AzphaltMcpConnection {
        val remote = requireNotNull(server.remote) { "Its server ${server.id} is a program that runs on a device, which The Aive does not start from a package" }
        require(remote.type == "http") { "Its server ${server.id} uses the ${remote.type} connection, which The Aive does not support" }
        val url = remote.url.trim()
        require(url.startsWith("https://", ignoreCase = true)) { "Its server ${server.id} does not use HTTPS" }
        McpStreamableHttpTransport.requireUsableEndpoint(url)
        val other = remote.headers.keys.filterNot { it.equals("Authorization", ignoreCase = true) }
        require(other.isEmpty()) { "Its server ${server.id} needs the header ${other.first()}, which The Aive cannot send" }
        val token = remote.headers.values.firstOrNull()?.let { value ->
            val id = requireNotNull(bearerInput.matchEntire(value.trim())?.groupValues?.get(1)) {
                "Its server ${server.id} must take its token as a bearer token the user types"
            }
            requireNotNull(inputs.firstOrNull { it.id == id }) { "Its server ${server.id} names an undeclared input $id" }
        }
        return AzphaltMcpConnection(server.id, url, token)
    }
}
