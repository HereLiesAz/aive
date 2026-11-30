package com.hereliesaz.geministrator.workflow

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The XLSX reader and writer both JVM targets share (compiled into `androidMain` and `desktopMain`). */
class XlsxCodecTest {
    @Test
    fun xlsxRoundTripPreservesHeadersRowsAndEscapedText() {
        val columns = listOf("name", "notes")
        val rows = listOf(
            mapOf("name" to "Ada", "notes" to "A & B < C"),
            mapOf("name" to "Grace", "notes" to "quoted \"value\""),
        )

        val bytes = XlsxCodec.serialize(
            columns = columns,
            rows = rows,
            firstRowHeaders = true,
        )
        val table = XlsxCodec.parse(
            bytes = bytes,
            firstRowHeaders = true,
            maxRows = 100,
        )

        assertEquals(columns, table.columns)
        assertEquals(rows, table.rows)
        assertFalse(table.truncated)
    }

    @Test
    fun xlsxParserHonorsRowLimit() {
        val bytes = XlsxCodec.serialize(
            columns = listOf("id"),
            rows = (1..5).map { mapOf("id" to it.toString()) },
            firstRowHeaders = true,
        )

        val table = XlsxCodec.parse(bytes, firstRowHeaders = true, maxRows = 2)

        assertEquals(2, table.rows.size)
        assertEquals(true, table.truncated)
    }

    @Test
    fun withoutHeadersColumnsAreNumbered() {
        val bytes = XlsxCodec.serialize(listOf("a", "b"), listOf(mapOf("a" to "1", "b" to "2")), firstRowHeaders = false)

        val table = XlsxCodec.parse(bytes, firstRowHeaders = false, maxRows = 10)

        assertEquals(listOf("column_1", "column_2"), table.columns)
        assertEquals(listOf(mapOf("column_1" to "1", "column_2" to "2")), table.rows)
    }

    @Test
    fun emptySheetIsAnEmptyTable() {
        val table = XlsxCodec.parse(XlsxCodec.serialize(emptyList(), emptyList(), firstRowHeaders = true), true, 10)

        assertEquals(emptyList(), table.columns)
        assertEquals(emptyList(), table.rows)
    }

    @Test
    fun readsSharedStringsAndKeepsDuplicateHeadersApart() {
        val sheet = """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""" +
            """<row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>0</v></c></row>""" +
            """<row r="2"><c r="A2" t="s"><v>1</v></c><c r="C2"><v>7</v></c></row>""" +
            """</sheetData></worksheet>"""
        val shared = """<?xml version="1.0"?><sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""" +
            """<si><t>name</t></si><si><t>Ada</t></si></sst>"""

        val table = XlsxCodec.parse(zip("xl/worksheets/sheet1.xml" to sheet, "xl/sharedStrings.xml" to shared), true, 10)

        assertEquals(listOf("name", "name_2", "column_3"), table.columns)
        assertEquals(listOf(mapOf("name" to "Ada", "name_2" to null, "column_3" to "7")), table.rows)
    }

    @Test
    fun refusesADocumentTypeDeclaration() {
        val sheet = """<?xml version="1.0"?><!DOCTYPE x [<!ENTITY e "boom">]><worksheet><sheetData/></worksheet>"""

        assertFailsWith<Exception> { XlsxCodec.parse(zip("xl/worksheets/sheet1.xml" to sheet), true, 10) }
    }

    @Test
    fun refusesAnArchiveThatExpandsPastTheLimit() {
        val bomb = zip("xl/worksheets/sheet1.xml" to "a".repeat(13 * 1024 * 1024))

        val failure = assertFailsWith<IllegalArgumentException> { XlsxCodec.parse(bomb, true, 10) }

        assertTrue("too large" in failure.message.orEmpty())
    }

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.encodeToByteArray())
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
