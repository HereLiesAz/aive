package com.hereliesaz.geministrator.providers.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class KitPiecesTest {
    private val mine = """{"theme":"dark","hooks":{"Stop":[{"hooks":[{"type":"command","command":"mine"}]}]},"mcpServers":{"own":{"command":"o","timeout":1.50}}}"""
    private val piece = """{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"theirs"}]}],"SessionStart":[{"hooks":[]}]},"mcpServers":{"aive-plug-a-b":{"command":"b"}}}"""

    @Test
    fun aJsonPieceIsAddedAfterWhatIsThereAndTakenOutExactly() {
        val with = KitPieces.add(KitFileKind.JsonPiece, mine, piece)!!
        assertEquals(PieceState.Ok, KitPieces.state(KitFileKind.JsonPiece, with, piece))
        assertTrue(with.indexOf("mine") < with.indexOf("theirs") && "1.50" in with)
        val without = KitPieces.remove(KitFileKind.JsonPiece, with, piece)!!
        assertEquals(Json.parseToJsonElement(mine), Json.parseToJsonElement(without))
        assertEquals(PieceState.Missing, KitPieces.state(KitFileKind.JsonPiece, without, piece))
    }

    @Test
    fun aChangedServerStillGoesAndAChangedHookIsLeft() {
        val with = KitPieces.add(KitFileKind.JsonPiece, mine, piece)!!.replace("theirs", "edited").replace("\"b\"", "\"c\"")
        assertEquals(PieceState.Changed, KitPieces.state(KitFileKind.JsonPiece, with, piece))
        val left = KitPieces.remove(KitFileKind.JsonPiece, with, piece)!!
        assertTrue("edited" in left && "aive-plug-a-b" !in left)
    }

    @Test
    fun aFileThatIsNotPlainJsonOrHasTheNameAlreadyIsLeftAlone() {
        assertNull(KitPieces.add(KitFileKind.JsonPiece, "// a note\n{}", piece))
        assertNull(KitPieces.add(KitFileKind.JsonPiece, """{"mcpServers":{"aive-plug-a-b":{}}}""", piece))
        assertNull(KitPieces.add(KitFileKind.JsonPiece, """{"hooks":[]}""", piece))
        val fresh = KitPieces.add(KitFileKind.JsonPiece, "", piece)!!
        assertTrue(KitPieces.isEmpty(KitFileKind.JsonPiece, KitPieces.remove(KitFileKind.JsonPiece, fresh, piece)!!))
    }

    @Test
    fun aTomlPieceGoesAtTheEndAndTheFileIsThenAsItWas() {
        val toml = "[mcp_servers.aive-plug-a-b]\ncommand = \"b\"\n[mcp_servers.aive-plug-a-b.env]\n\"K\" = \"v\"\n"
        val config = "model = \"x\"\n\n[mcp_servers.own]\ncommand = \"o\"\n"
        val with = KitPieces.add(KitFileKind.TomlPiece, config, toml)!!
        assertEquals(config + "\n" + toml, with)
        assertEquals(config, KitPieces.remove(KitFileKind.TomlPiece, with, toml))
        assertNull(KitPieces.add(KitFileKind.TomlPiece, with, toml), "not twice")
        assertNull(KitPieces.add(KitFileKind.TomlPiece, "mcp_servers = { a = { command = \"a\" } }\n", toml))
        val rewritten = with.replace("command = \"b\"", "command = \"c\"") + "\n[tools]\nx = 1\n"
        assertEquals(PieceState.Changed, KitPieces.state(KitFileKind.TomlPiece, rewritten, toml))
        val left = KitPieces.remove(KitFileKind.TomlPiece, rewritten, toml)!!
        assertTrue("aive-plug" !in left && "\"K\"" !in left && "[tools]\nx = 1" in left && "[mcp_servers.own]\ncommand = \"o\"" in left, left)
    }
}
