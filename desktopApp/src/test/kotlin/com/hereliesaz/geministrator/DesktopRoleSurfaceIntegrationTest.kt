package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleSurface
import com.hereliesaz.geministrator.domain.SpreadsheetFormat
import com.hereliesaz.geministrator.domain.SpreadsheetSource
import com.hereliesaz.geministrator.domain.SqlDatabaseSource
import com.hereliesaz.geministrator.workflow.AiveSurfaceMutation
import com.hereliesaz.geministrator.workflow.AiveSurfaceMutationOperation
import com.hereliesaz.geministrator.workflow.RoleSurfaceRuntimeRegistry
import com.hereliesaz.geministrator.workflow.XlsxCodec
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class DesktopRoleSurfaceIntegrationTest {
    private lateinit var root: File
    private lateinit var requested: MutableList<String>
    private lateinit var integration: DesktopRoleSurfaceIntegration

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("aive-role-surfaces-test").toFile()
        requested = mutableListOf()
        val client = HttpClient(MockEngine { request ->
            requested += request.url.toString()
            respond("id,name\n1,Ada\n", HttpStatusCode.OK)
        })
        integration = DesktopRoleSurfaceIntegration(client, File(root, "surfaces"))
    }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun runtime() = RoleSurfaceRuntimeRegistry(listOf(integration))

    private fun csv(name: String = "people.csv", writable: Boolean = true, headers: Boolean = true) =
        RoleSurface.Spreadsheet("people", SpreadsheetSource.AppFile(name), writable = writable, firstRowHeaders = headers)

    private fun append(vararg rows: Map<String, String?>) =
        AiveSurfaceMutation("people", AiveSurfaceMutationOperation.AppendRows, rows.toList())

    @Test
    fun supportsSpreadsheetAndSqlButNotFlowcharts() {
        assertTrue(integration.supports(csv()))
        assertTrue(integration.supports(RoleSurface.Sql("db", SqlDatabaseSource.AppDatabase("x"), query = "select 1")))
        assertFalse(integration.supports(RoleSurface.Flowchart("f", source = "graph TD; A-->B")))
    }

    @Test
    fun anAppSpreadsheetThatDoesNotExistYetResolvesEmpty() = runBlocking<Unit> {
        val envelope = integration.resolve(csv())

        assertEquals("spreadsheet", envelope.kind)
        assertEquals(emptyList(), envelope.table!!.rows)
        assertEquals(mapOf("format" to "csv", "source" to "app-file"), envelope.metadata)
        assertTrue(envelope.writable)
    }

    @Test
    fun appendRowsWritesCsvAndAReplayedKeyDoesNotAppendAgain() = runBlocking<Unit> {
        val surface = csv()
        integration.apply(surface, append(mapOf("id" to "1", "name" to "Ada")), "run:0")
        integration.apply(surface, append(mapOf("id" to "2", "name" to "Grace")), "run:1")
        // The step is replayed: both keys were applied already.
        integration.apply(surface, append(mapOf("id" to "1", "name" to "Ada")), "run:0")
        integration.apply(surface, append(mapOf("id" to "2", "name" to "Grace")), "run:1")

        val table = integration.resolve(surface).table!!

        assertEquals(listOf("id", "name"), table.columns)
        assertEquals(
            listOf(mapOf("id" to "1", "name" to "Ada"), mapOf("id" to "2", "name" to "Grace")),
            table.rows,
        )
        assertEquals("id,name", File(root, "surfaces/spreadsheets/people.csv").readLines().first())
    }

    @Test
    fun theReplayMarkerSurvivesANewIntegrationOverTheSameFolder() = runBlocking<Unit> {
        val surface = csv()
        integration.apply(surface, append(mapOf("id" to "1")), "run:0")

        val reopened = DesktopRoleSurfaceIntegration(HttpClient(MockEngine { respond("", HttpStatusCode.OK) }), File(root, "surfaces"))
        reopened.apply(surface, append(mapOf("id" to "1")), "run:0")

        assertEquals(1, reopened.resolve(surface).table!!.rows.size)
    }

    @Test
    fun replaceRowsReplacesAndTsvIsTabSeparated() = runBlocking<Unit> {
        val surface = RoleSurface.Spreadsheet("people", SpreadsheetSource.AppFile("people"), format = SpreadsheetFormat.Tsv, writable = true)
        integration.apply(surface, append(mapOf("a" to "1", "b" to "2")), "k:0")
        integration.apply(
            surface,
            AiveSurfaceMutation("people", AiveSurfaceMutationOperation.ReplaceRows, listOf(mapOf("a" to "9", "b" to "8"))),
            "k:1",
        )

        assertEquals("a\tb\n9\t8", File(root, "surfaces/spreadsheets/people.tsv").readText().trim().replace("\r\n", "\n"))
        assertEquals(listOf(mapOf("a" to "9", "b" to "8")), integration.resolve(surface).table!!.rows)
    }

    @Test
    fun xlsxAppFileRoundTripsThroughTheSharedCodec() = runBlocking<Unit> {
        val surface = csv("people.xlsx")
        integration.apply(surface, append(mapOf("id" to "1", "name" to "A & B")), "x:0")
        integration.apply(surface, append(mapOf("id" to "2", "name" to "Grace")), "x:1")

        val envelope = integration.resolve(surface)

        assertEquals("xlsx", envelope.metadata["format"])
        assertEquals(
            listOf(mapOf("id" to "1", "name" to "A & B"), mapOf("id" to "2", "name" to "Grace")),
            envelope.table!!.rows,
        )
        val parsed = XlsxCodec.parse(File(root, "surfaces/spreadsheets/people.xlsx").readBytes(), true, 10)
        assertEquals(2, parsed.rows.size)
    }

    @Test
    fun aFilePathAndAFileUriAreBothOpenedAndWritten() = runBlocking<Unit> {
        val file = File(root, "picked.csv").also { it.writeText("id,name\n1,Ada\n") }
        for (uri in listOf(file.absolutePath, file.toURI().toString())) {
            val surface = RoleSurface.Spreadsheet("people", SpreadsheetSource.DocumentUri(uri), writable = true)
            assertEquals(listOf(mapOf("id" to "1", "name" to "Ada")), integration.resolve(surface).table!!.rows)
        }
        val surface = RoleSurface.Spreadsheet("people", SpreadsheetSource.DocumentUri(file.toURI().toString()), writable = true)
        integration.apply(surface, append(mapOf("id" to "2", "name" to "Grace")), "doc:0")

        assertEquals(2, integration.resolve(surface).table!!.rows.size)
        assertTrue(file.readText().contains("Grace"))
    }

    @Test
    fun aDocumentUriOfAnotherSchemeIsRefused() {
        val surface = RoleSurface.Spreadsheet("people", SpreadsheetSource.DocumentUri("content://media/external/1.csv"))

        val failure = assertFailsWith<IllegalStateException> { runBlocking { integration.resolve(surface) } }

        assertTrue("Unsupported document location" in failure.message.orEmpty())
    }

    @Test
    fun inlineAndNetworkSpreadsheetsAreReadOnly() {
        val inline = RoleSurface.Spreadsheet("people", SpreadsheetSource.Inline("id\n1"), writable = true)
        val network = RoleSurface.Spreadsheet("people", SpreadsheetSource.Https("https://example.test/people.csv"), writable = true)

        assertFailsWith<IllegalArgumentException> { runBlocking { integration.apply(inline, append(mapOf("id" to "2")), "i:0") } }
        assertFailsWith<IllegalArgumentException> { runBlocking { integration.apply(network, append(mapOf("id" to "2")), "n:0") } }
        assertFailsWith<IllegalArgumentException> {
            runBlocking { integration.apply(csv(writable = false), append(mapOf("id" to "2")), "w:0") }
        }
    }

    @Test
    fun inlineSpreadsheetsParseAndCannotBeXlsx() = runBlocking<Unit> {
        val tsv = RoleSurface.Spreadsheet("people", SpreadsheetSource.Inline("id\tname\n1\tAda"))
        assertEquals(listOf(mapOf("id" to "1", "name" to "Ada")), integration.resolve(tsv).table!!.rows)
        assertEquals("tsv", integration.resolve(tsv).metadata["format"])

        val xlsx = RoleSurface.Spreadsheet("people", SpreadsheetSource.Inline("x"), format = SpreadsheetFormat.Xlsx)
        assertFailsWith<IllegalArgumentException> { integration.resolve(xlsx) }
    }

    @Test
    fun httpsSpreadsheetsAreFetchedAndPlainHttpIsRefused() = runBlocking<Unit> {
        val https = RoleSurface.Spreadsheet("people", SpreadsheetSource.Https("https://example.test/people.csv"))
        assertEquals(listOf(mapOf("id" to "1", "name" to "Ada")), integration.resolve(https).table!!.rows)
        assertEquals(listOf("https://example.test/people.csv"), requested)

        val http = RoleSurface.Spreadsheet("people", SpreadsheetSource.Https("http://example.test/people.csv"))
        assertFailsWith<IllegalArgumentException> { integration.resolve(http) }
        assertEquals(1, requested.size)

        val sheet = RoleSurface.Spreadsheet("people", SpreadsheetSource.GoogleSheet("abc123", gid = "5"))
        integration.resolve(sheet)
        assertEquals("https://docs.google.com/spreadsheets/d/abc123/export?format=csv&gid=5", requested.last())
    }

    @Test
    fun aFileNameCannotEscapeTheSpreadsheetFolder() = runBlocking<Unit> {
        val surface = csv("../../outside")
        integration.apply(surface, append(mapOf("id" to "1")), "esc:0")

        val written = File(root, "surfaces/spreadsheets").listFiles().orEmpty().map { it.name }
        assertEquals(1, written.size)
        assertFalse(File(root, "outside.csv").exists())
        assertFalse(File(root, "surfaces/outside.csv").exists())
    }

    // ---- SQL ----

    private fun sql(query: String, name: String = "inventory.db", writable: Boolean = true, maxRows: Int = 1_000) =
        RoleSurface.Sql("db", SqlDatabaseSource.AppDatabase(name), query = query, writable = writable, maxRows = maxRows)

    private fun execute(statement: String) =
        AiveSurfaceMutation("db", AiveSurfaceMutationOperation.ExecuteSql, sql = statement)

    @Test
    fun anAppDatabaseIsCreatedMutatedAndQueried() = runBlocking<Unit> {
        val surface = sql("select id, name from item order by id")
        assertFailsWith<Exception> { integration.resolve(surface) } // no table yet; the empty file was still made
        assertTrue(File(root, "surfaces/databases/inventory.db").isFile)

        integration.apply(surface, execute("create table item (id integer primary key, name text, note text, raw blob)"), "sql:0")
        integration.apply(surface, execute("insert into item values (1, 'bolt', null, x'0aff')"), "sql:1")
        integration.apply(surface, execute("insert into item values (2, 'nut', 'm4', null)"), "sql:2")
        // Replayed: each statement was applied under its key already, so nothing is inserted twice.
        integration.apply(surface, execute("insert into item values (1, 'bolt', null, x'0aff')"), "sql:1")

        val envelope = integration.resolve(sql("select * from item order by id"))

        assertEquals("sql", envelope.kind)
        assertEquals(listOf("id", "name", "note", "raw"), envelope.table!!.columns)
        assertEquals(
            listOf(
                mapOf("id" to "1", "name" to "bolt", "note" to null, "raw" to "0aff"),
                mapOf("id" to "2", "name" to "nut", "note" to "m4", "raw" to null),
            ),
            envelope.table!!.rows,
        )
        assertFalse(envelope.table!!.truncated)
        assertEquals(mapOf("dialect" to "sqlite", "source" to "app-database", "query" to "select * from item order by id"), envelope.metadata)
    }

    @Test
    fun aQueryStopsAtMaxRowsAndSaysSo() = runBlocking<Unit> {
        val surface = sql("select 1")
        integration.apply(surface, execute("create table n (v integer)"), "t:0")
        integration.apply(surface, execute("insert into n values (1), (2), (3)"), "t:1")

        val table = integration.resolve(sql("select v from n order by v", maxRows = 2)).table!!

        assertEquals(2, table.rows.size)
        assertTrue(table.truncated)
    }

    @Test
    fun aFailedStatementRollsBackAndLeavesNoMarker() = runBlocking<Unit> {
        val surface = sql("select 1")
        integration.apply(surface, execute("create table n (v integer primary key)"), "r:0")
        integration.apply(surface, execute("insert into n values (1)"), "r:1")

        assertFailsWith<Exception> { integration.apply(surface, execute("insert into n values (1)"), "r:2") }
        // The key was not recorded, so a corrected retry under the same key still runs.
        integration.apply(surface, execute("insert into n values (2)"), "r:2")

        assertEquals(2, integration.resolve(sql("select v from n")).table!!.rows.size)
    }

    @Test
    fun theReadPathCannotWrite() = runBlocking<Unit> {
        val surface = sql("select 1")
        integration.apply(surface, execute("create table n (v integer)"), "ro:0")

        assertFailsWith<Exception> { integration.resolve(sql("insert into n values (1)")) }
        assertFailsWith<Exception> { integration.resolve(sql("drop table n")) }

        assertEquals(0, integration.resolve(sql("select * from n")).table!!.rows.size)
    }

    @Test
    fun readOnlySurfacesAndImportedDatabasesAreNotMutated() = runBlocking<Unit> {
        assertFailsWith<IllegalArgumentException> {
            integration.apply(sql("select 1", writable = false), execute("create table n (v integer)"), "p:0")
        }
        val file = File(root, "picked.db")
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { c ->
            c.createStatement().use { it.execute("create table t (v text)") }
            c.createStatement().use { it.execute("insert into t values ('hello')") }
        }
        val imported = RoleSurface.Sql("db", SqlDatabaseSource.DocumentUri(file.absolutePath), query = "select v from t", writable = true)

        assertFailsWith<IllegalArgumentException> { integration.apply(imported, execute("drop table t"), "p:1") }
        assertEquals(listOf(mapOf("v" to "hello")), integration.resolve(imported).table!!.rows)
        assertTrue(file.isFile, "the picked database is read through a copy and left in place")
        assertEquals("hello", DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { c ->
            c.createStatement().use { s -> s.executeQuery("select v from t").use { it.next(); it.getString(1) } }
        })
    }

    @Test
    fun theAppsOwnDatabasesAreNotAvailableToASurface() {
        val surface = sql("select 1", name = "aive-workflows.db")

        assertFailsWith<IllegalArgumentException> { runBlocking { integration.resolve(surface) } }
        assertFailsWith<IllegalArgumentException> { runBlocking { integration.apply(surface, execute("select 1"), "a:0") } }
    }

    @Test
    fun blankOrWrongMutationsAreRefused() {
        val book = csv()
        assertFailsWith<IllegalArgumentException> {
            runBlocking { integration.apply(book, execute("select 1"), "b:0") }
        }
        assertFailsWith<IllegalArgumentException> {
            runBlocking { integration.apply(sql("select 1"), execute("   "), "b:1") }
        }
        assertFailsWith<IllegalArgumentException> {
            runBlocking { integration.apply(sql("select 1"), append(mapOf("id" to "1")), "b:2") }
        }
    }

    @Test
    fun theRegistryAppliesMutationsOnceAcrossReplays() = runBlocking<Unit> {
        val surface = csv()
        val mutations = listOf(append(mapOf("id" to "1")), append(mapOf("id" to "2")))

        runtime().apply(listOf(surface), mutations, "local-js:t:1")
        runtime().apply(listOf(surface), mutations, "local-js:t:1")

        assertEquals(2, runtime().resolve(listOf(surface)).single().table!!.rows.size)
        assertNull(runtime().resolve(listOf(surface)).single().flowchart)
    }

    @Test
    fun reservedNames() {
        assertTrue(isReservedAppDatabaseName("aive-workflows.db"))
        assertTrue(isReservedAppDatabaseName("AIVE-memory.db"))
        assertFalse(isReservedAppDatabaseName("inventory.db"))
        assertFalse(isReservedAppDatabaseName("customers.sqlite"))
    }
}
