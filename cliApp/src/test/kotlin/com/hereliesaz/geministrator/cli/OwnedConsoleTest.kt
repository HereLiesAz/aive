package com.hereliesaz.geministrator.cli

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class OwnedConsoleTest {
    private fun asked(op: String, vararg more: Pair<String, String>) =
        JsonObject(mapOf("op" to JsonPrimitive(op)) + more.associate { it.first to JsonPrimitive(it.second) })

    @Test
    fun itOffersWhatCanBeDoneAndRefusesWhatIsNotThere(): Unit = runBlocking {
        val directory = Files.createTempDirectory("aive-console-").toFile()
        try {
            HeadlessEngine.open(directory, emptyMap()).use { engine ->
                val console = OwnedConsole(engine, describe = { _, _ -> emptyList() }, stamp = { it.joinToString() })
                val items = console.handle(asked("open"), "", "").getValue("items").jsonArray
                assertTrue(items.any { it.jsonObject["do"]?.jsonObject?.get("op")?.jsonPrimitive?.content == "goal" })
                assertEquals(JsonArray(emptyList()), console.handle(asked("swarms"), "", "")["items"])
                assertFailsWith<IllegalArgumentException> { console.handle(asked("swarm", "run" to "none"), "", "") }
                assertFailsWith<IllegalArgumentException> { console.handle(asked("plan"), "", "") }
                assertFailsWith<IllegalArgumentException> { console.handle(asked("goal"), "  ", "") }
                assertFailsWith<IllegalArgumentException> { console.handle(asked("import"), "relative.ive", "") }
            }
        } finally {
            directory.deleteRecursively()
        }
    }
}
