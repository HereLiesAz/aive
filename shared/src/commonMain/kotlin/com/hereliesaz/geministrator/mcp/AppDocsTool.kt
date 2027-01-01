package com.hereliesaz.geministrator.mcp

import com.hereliesaz.geministrator.AppDocs
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** [AppDocs.READ_TOOL] as a model is offered it; [folder] is where the same pages are. */
internal fun appDocsOffer(folder: String) = McpToolOffer(
    name = AppDocs.READ_TOOL,
    description = "[The Aive] Reads The Aive's own documentation, which you may do without asking. The same files are in the folder " +
        "$folder. Call with no path for the list of pages, then with a page's path.",
    inputSchema = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("path") {
                put("type", "string")
                put("description", "A page from the list, such as docs/README.md. Leave out for the list.")
            }
            putJsonObject("offset") {
                put("type", "integer")
                put("description", "Where to continue from, as the last reply said.")
            }
        }
    },
    serverId = McpHost.OWN_SERVER_ID,
    serverName = McpHost.OWN_SERVER_NAME,
    toolName = AppDocs.READ_TOOL,
    destructive = false,
)

/** What a call of [AppDocs.READ_TOOL] with [arguments] returns. */
internal fun readAppDoc(arguments: JsonObject): String {
    // A number by the schema, so not a string argument.
    val offset = (arguments["offset"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
    return AppDocs.read(arguments.mcpString("path").orEmpty(), offset)
}

/**
 * The app's own documentation as a whole toolbox, for a model that has no other tool; null until the pages are written. Reading
 * them asks no permission and brings nothing in from outside.
 */
fun appDocsToolbox(): McpToolbox? {
    val folder = AppDocs.location ?: return null
    return object : McpToolbox {
        override val offers = listOf(appDocsOffer(folder))

        override suspend fun call(offerName: String, arguments: JsonObject): McpToolOutcome =
            if (offerName == AppDocs.READ_TOOL) {
                McpToolOutcome(offerName, McpHost.OWN_SERVER_ID, McpHost.OWN_SERVER_NAME, offerName, readAppDoc(arguments), isError = false)
            } else {
                McpToolOutcome(offerName, "", "", offerName, "No tool named $offerName was offered.", isError = true)
            }
    }
}
