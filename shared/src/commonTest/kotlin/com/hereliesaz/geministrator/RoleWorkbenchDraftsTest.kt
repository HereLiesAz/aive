package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleExecutionSource
import com.hereliesaz.geministrator.domain.RoleSurface
import com.hereliesaz.geministrator.domain.ScriptLanguage
import com.hereliesaz.geministrator.domain.ScriptRunner
import com.hereliesaz.geministrator.domain.SpreadsheetFormat
import com.hereliesaz.geministrator.domain.SpreadsheetSource
import com.hereliesaz.geministrator.domain.SqlDatabaseSource
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.bench_problem_alias
import com.hereliesaz.geministrator.resources.bench_problem_chart
import com.hereliesaz.geministrator.resources.bench_problem_https
import com.hereliesaz.geministrator.resources.bench_problem_inline_xlsx
import com.hereliesaz.geministrator.resources.bench_problem_location
import com.hereliesaz.geministrator.resources.bench_problem_query
import com.hereliesaz.geministrator.resources.bench_problem_rows
import com.hereliesaz.geministrator.resources.bench_problem_taken
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoleWorkbenchDraftsTest {
    @Test
    fun everySourceComesBackAsItWas() {
        val sources = listOf(
            RoleExecutionSource.Agent,
            RoleExecutionSource.GitHubAction("lint.yml", "main", "task"),
            RoleExecutionSource.Script(ScriptLanguage.JavaScript, "return {};", ScriptRunner.LocalSandbox, "lint-docs"),
            RoleExecutionSource.Script(ScriptLanguage.JavaScript, "return {};", ScriptRunner.GitHubActions("run.yml")),
            RoleExecutionSource.Script(ScriptLanguage.Python, "print()", ScriptRunner.GitHubActions("run.yml", null, "a", "b", "c")),
        )
        for (source in sources) assertEquals(source, source.draft().source())
    }

    @Test
    fun aSourceWithSomethingMissingCannotBeKept() {
        assertNull(RoleWorkDraft(RoleWorkKind.Action).source())
        assertNull(RoleWorkDraft(RoleWorkKind.JavaScriptHere, script = " ").source())
        assertNull(RoleWorkDraft(RoleWorkKind.PythonOnGitHub, workflow = "run.yml").source())
        assertNull(RoleWorkDraft(RoleWorkKind.PythonOnGitHub, workflow = "run.yml", script = "print()", scriptInput = "").source())
    }

    @Test
    fun everySurfaceComesBackAsItWas() {
        val surfaces = listOf(
            RoleSurface.Spreadsheet("people", SpreadsheetSource.AppFile("people.csv"), writable = true, maxRows = 20),
            RoleSurface.Spreadsheet("typed", SpreadsheetSource.Inline("a,b\n1,2"), SpreadsheetFormat.Csv, firstRowHeaders = false),
            RoleSurface.Spreadsheet("mine", SpreadsheetSource.DocumentUri("file:///tmp/a.xlsx"), SpreadsheetFormat.Xlsx),
            RoleSurface.Spreadsheet("web", SpreadsheetSource.Https("https://example.com/a.csv")),
            RoleSurface.Spreadsheet("sheet", SpreadsheetSource.GoogleSheet("abc", "7")),
            RoleSurface.Sql("db", SqlDatabaseSource.AppDatabase("jobs"), query = "SELECT * FROM jobs", writable = true),
            RoleSurface.Sql("copy", SqlDatabaseSource.DocumentUri("file:///tmp/a.db"), query = "SELECT 1"),
            RoleSurface.Flowchart("process", source = "flowchart TD\nA --> B"),
        )
        for (surface in surfaces) assertEquals(surface, surface.draft().surface(emptySet()))
    }

    @Test
    fun aSurfaceSaysWhatIsInTheWay() {
        val sheet = SurfaceDraft(SurfaceKind.Spreadsheet, alias = "people", location = "people.csv")
        assertNull(sheet.problem(emptySet()))
        assertEquals(Res.string.bench_problem_alias, sheet.copy(alias = " ").problem(emptySet()))
        assertEquals(Res.string.bench_problem_taken, sheet.problem(setOf("people")))
        assertEquals(Res.string.bench_problem_location, sheet.copy(location = "").problem(emptySet()))
        assertEquals(Res.string.bench_problem_https, sheet.copy(from = SurfaceFrom.Https, location = "http://example.com").problem(emptySet()))
        assertEquals(Res.string.bench_problem_inline_xlsx, sheet.copy(from = SurfaceFrom.Inline, format = SpreadsheetFormat.Xlsx).problem(emptySet()))
        for (rows in listOf("", "0", "10001", "many")) assertEquals(Res.string.bench_problem_rows, sheet.copy(maxRows = rows).problem(emptySet()))
        assertEquals(Res.string.bench_problem_query, SurfaceDraft(SurfaceKind.Database, "db", location = "jobs").problem(emptySet()))
        assertEquals(Res.string.bench_problem_chart, SurfaceDraft(SurfaceKind.Flowchart, "process", chart = "not a chart").problem(emptySet()))
    }

    @Test
    fun onlyDataTheAppCanWriteIsOfferedToBeChanged() {
        assertTrue(SurfaceDraft(SurfaceKind.Spreadsheet, from = SurfaceFrom.Document).canBeWritten)
        assertFalse(SurfaceDraft(SurfaceKind.Spreadsheet, from = SurfaceFrom.Https).canBeWritten)
        assertTrue(SurfaceDraft(SurfaceKind.Database, from = SurfaceFrom.App).canBeWritten)
        assertFalse(SurfaceDraft(SurfaceKind.Database, from = SurfaceFrom.Document).canBeWritten)
        // Moved to a place that cannot be written, the switch it left on does not follow it.
        val moved = SurfaceDraft(SurfaceKind.Spreadsheet, "web", SurfaceFrom.Https, "https://example.com/a.csv", writable = true)
        assertEquals(false, (moved.surface(emptySet()) as RoleSurface.Spreadsheet).writable)
    }

    @Test
    fun aKeptSurfaceTakesTheOldOnesPlace() {
        val one = RoleSurface.Flowchart("one", source = "flowchart TD\nA --> B")
        val two = one.copy(alias = "two")
        assertEquals(listOf(one, two), listOf(one).keeping(null, two))
        assertEquals(listOf(two), listOf<RoleSurface>(one).keeping("one", two))
    }
}
