package com.hereliesaz.geministrator.mcpbridge

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

/** `aive-cli mcp` offers what this bridge offers: its table is `tools.json`, and a change here is made there too. */
class RustToolTableTest {
    private val rust = Json.parseToJsonElement(File("../rust/crates/aive-runtime/src/mcp/tools.json").readText()).jsonObject

    private fun strings(values: Collection<String>) = JsonArray(values.map { JsonPrimitive(it) })

    private fun row(tool: Tool): JsonObject = buildJsonObject {
        put("name", tool.name)
        put("description", tool.description)
        put("method", tool.method)
        put("path", tool.path)
        put("properties", tool.properties)
        put("required", strings(tool.required))
        put("query", strings(tool.query))
        put("readOnly", tool.readOnly)
        put("destructive", tool.destructive)
        put("idempotent", tool.idempotent)
    }

    private fun rows(resources: List<Triple<String, String, String>>) = JsonArray(
        resources.map { (uri, name, route) -> buildJsonObject { put("uri", uri); put("name", name); put("route", route) } },
    )

    @Test
    fun theToolsAreTheSameInTheSameOrder() {
        val theirs = rust.getValue("tools").jsonArray.map { it.jsonObject }
        assertEquals(Tools.all.map { it.name }, theirs.map { it.getValue("name").jsonPrimitive.content })
        Tools.all.zip(theirs).forEach { (tool, row) -> assertEquals(row(tool), row, tool.name) }
    }

    @Test
    fun theResourcesAndTemplatesAreTheSame() {
        assertEquals(rows(McpServer.resources), rust.getValue("resources"))
        assertEquals(rows(McpServer.templates), rust.getValue("templates"))
    }
}
