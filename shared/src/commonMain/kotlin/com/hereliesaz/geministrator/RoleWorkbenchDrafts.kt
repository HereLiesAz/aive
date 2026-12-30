package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleExecutionSource
import com.hereliesaz.geministrator.domain.RoleSurface
import com.hereliesaz.geministrator.domain.ScriptLanguage
import com.hereliesaz.geministrator.domain.ScriptRunner
import com.hereliesaz.geministrator.domain.SpreadsheetFormat
import com.hereliesaz.geministrator.domain.SpreadsheetSource
import com.hereliesaz.geministrator.domain.SqlDatabaseSource
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.bench_from_app
import com.hereliesaz.geministrator.resources.bench_from_document
import com.hereliesaz.geministrator.resources.bench_from_google
import com.hereliesaz.geministrator.resources.bench_from_https
import com.hereliesaz.geministrator.resources.bench_from_inline
import com.hereliesaz.geministrator.resources.bench_problem_alias
import com.hereliesaz.geministrator.resources.bench_problem_chart
import com.hereliesaz.geministrator.resources.bench_problem_https
import com.hereliesaz.geministrator.resources.bench_problem_inline_xlsx
import com.hereliesaz.geministrator.resources.bench_problem_location
import com.hereliesaz.geministrator.resources.bench_problem_query
import com.hereliesaz.geministrator.resources.bench_problem_rows
import com.hereliesaz.geministrator.resources.bench_problem_taken
import com.hereliesaz.geministrator.resources.bench_surface_database
import com.hereliesaz.geministrator.resources.bench_surface_flowchart
import com.hereliesaz.geministrator.resources.bench_surface_spreadsheet
import com.hereliesaz.geministrator.resources.bench_work_action
import com.hereliesaz.geministrator.resources.bench_work_agent
import com.hereliesaz.geministrator.resources.bench_work_js_device
import com.hereliesaz.geministrator.resources.bench_work_js_github
import com.hereliesaz.geministrator.resources.bench_work_python_github
import com.hereliesaz.geministrator.workflow.MermaidFlowchartParser
import com.hereliesaz.geministrator.workflow.writableSurface
import org.jetbrains.compose.resources.StringResource

/*
 * What the keeper has typed about how a role does its work and what it reads (RoleWorkbench.kt), before it is kept. A draft holds text; it
 * becomes the domain's own type only when nothing is missing.
 */

/** The ways a role's work can be done (docs/architecture/ROLE_EXECUTION_SOURCES.md). Python has no sandbox on a device. */
internal enum class RoleWorkKind(val title: StringResource, val onGitHub: Boolean, val script: Boolean) {
    Agent(Res.string.bench_work_agent, false, false),
    Action(Res.string.bench_work_action, true, false),
    JavaScriptHere(Res.string.bench_work_js_device, false, true),
    JavaScriptOnGitHub(Res.string.bench_work_js_github, true, true),
    PythonOnGitHub(Res.string.bench_work_python_github, true, true),
}

internal data class RoleWorkDraft(
    val kind: RoleWorkKind, val workflow: String = "", val ref: String = "", val script: String = "", val operation: String = "",
    val contextInput: String = "aive_context", val scriptInput: String = "aive_script", val languageInput: String = "aive_language",
) {
    /** The source this draft describes; null while something it needs is blank. */
    fun source(): RoleExecutionSource? {
        if (kind.onGitHub && (workflow.isBlank() || contextInput.isBlank())) return null
        if (kind.script && script.isBlank()) return null
        if (kind.onGitHub && kind.script && (scriptInput.isBlank() || languageInput.isBlank())) return null
        val branch = ref.trim().ifEmpty { null }
        val name = operation.trim().ifEmpty { null }
        fun onGitHub() = ScriptRunner.GitHubActions(workflow.trim(), branch, contextInput.trim(), scriptInput.trim(), languageInput.trim())
        return when (kind) {
            RoleWorkKind.Agent -> RoleExecutionSource.Agent
            RoleWorkKind.Action -> RoleExecutionSource.GitHubAction(workflow.trim(), branch, contextInput.trim())
            RoleWorkKind.JavaScriptHere -> RoleExecutionSource.Script(ScriptLanguage.JavaScript, script, ScriptRunner.LocalSandbox, name)
            RoleWorkKind.JavaScriptOnGitHub -> RoleExecutionSource.Script(ScriptLanguage.JavaScript, script, onGitHub(), name)
            RoleWorkKind.PythonOnGitHub -> RoleExecutionSource.Script(ScriptLanguage.Python, script, onGitHub(), name)
        }
    }
}

internal fun RoleExecutionSource.draft(): RoleWorkDraft = when (this) {
    RoleExecutionSource.Agent -> RoleWorkDraft(RoleWorkKind.Agent)
    is RoleExecutionSource.GitHubAction -> RoleWorkDraft(RoleWorkKind.Action, workflow = workflow, ref = ref.orEmpty(), contextInput = contextInput)
    is RoleExecutionSource.Script -> when (val where = runner) {
        ScriptRunner.LocalSandbox -> RoleWorkDraft(RoleWorkKind.JavaScriptHere, script = source, operation = operationName.orEmpty())
        is ScriptRunner.GitHubActions -> RoleWorkDraft(
            when (language) {
                ScriptLanguage.JavaScript -> RoleWorkKind.JavaScriptOnGitHub
                ScriptLanguage.Python -> RoleWorkKind.PythonOnGitHub
            },
            workflow = where.workflow, ref = where.ref.orEmpty(), script = source, operation = operationName.orEmpty(),
            contextInput = where.contextInput, scriptInput = where.scriptInput, languageInput = where.languageInput,
        )
    }
}

internal enum class SurfaceKind(val title: StringResource) {
    Spreadsheet(Res.string.bench_surface_spreadsheet), Database(Res.string.bench_surface_database), Flowchart(Res.string.bench_surface_flowchart),
}

/** Where a surface's data is kept. */
internal enum class SurfaceFrom(val title: StringResource) {
    App(Res.string.bench_from_app), Document(Res.string.bench_from_document), Inline(Res.string.bench_from_inline),
    Https(Res.string.bench_from_https), Google(Res.string.bench_from_google),
}

/** The places a [SurfaceKind]'s data can be. A flowchart is typed in. */
internal fun SurfaceKind.places(): List<SurfaceFrom> = when (this) {
    SurfaceKind.Spreadsheet -> SurfaceFrom.entries
    SurfaceKind.Database -> listOf(SurfaceFrom.App, SurfaceFrom.Document)
    SurfaceKind.Flowchart -> emptyList()
}

internal data class SurfaceDraft(
    val kind: SurfaceKind, val alias: String = "", val from: SurfaceFrom = SurfaceFrom.App,
    /** The file's or database's name, its document's address, the text itself, the web address or the Google Sheet's ID, as [from] says. */
    val location: String = "",
    val sheetTab: String = "0", val format: SpreadsheetFormat = SpreadsheetFormat.Auto, val headers: Boolean = true,
    val writable: Boolean = false, val maxRows: String = "1000",
    /** The query that reads a database. */
    val query: String = "",
    val chart: String = "",
) {
    /** Whether this surface could be written to at all; only then is it asked about. */
    val canBeWritten: Boolean get() = assembled(rows = 1, writable = true).writableSurface()

    /** The first thing in the way of keeping it, in words; null when it can be kept. [others] are the names already in use. */
    fun problem(others: Set<String>): StringResource? {
        val rows = maxRows.trim().toIntOrNull()
        return when {
            alias.isBlank() -> Res.string.bench_problem_alias
            alias.trim() in others -> Res.string.bench_problem_taken
            kind == SurfaceKind.Flowchart ->
                Res.string.bench_problem_chart.takeIf { runCatching { MermaidFlowchartParser.parse(chart) }.isFailure }
            location.isBlank() -> Res.string.bench_problem_location
            from == SurfaceFrom.Https && !location.trim().startsWith("https://", ignoreCase = true) -> Res.string.bench_problem_https
            from == SurfaceFrom.Inline && format == SpreadsheetFormat.Xlsx -> Res.string.bench_problem_inline_xlsx
            kind == SurfaceKind.Database && query.isBlank() -> Res.string.bench_problem_query
            rows == null || rows !in 1..MAX_ROWS -> Res.string.bench_problem_rows
            else -> null
        }
    }

    /** The surface this draft describes; null while [problem] says why not. */
    fun surface(others: Set<String>): RoleSurface? =
        if (problem(others) != null) null else assembled(maxRows.trim().toIntOrNull() ?: 1, writable && canBeWritten)

    private fun assembled(rows: Int, writable: Boolean): RoleSurface {
        val name = alias.trim()
        val place = if (from == SurfaceFrom.Inline) location else location.trim()
        return when (kind) {
            SurfaceKind.Spreadsheet -> RoleSurface.Spreadsheet(
                name,
                when (from) {
                    SurfaceFrom.App -> SpreadsheetSource.AppFile(place)
                    SurfaceFrom.Document -> SpreadsheetSource.DocumentUri(place)
                    SurfaceFrom.Inline -> SpreadsheetSource.Inline(place)
                    SurfaceFrom.Https -> SpreadsheetSource.Https(place)
                    SurfaceFrom.Google -> SpreadsheetSource.GoogleSheet(place, sheetTab.trim().ifEmpty { "0" })
                },
                format, headers, writable, rows,
            )
            SurfaceKind.Database -> RoleSurface.Sql(
                name, if (from == SurfaceFrom.Document) SqlDatabaseSource.DocumentUri(place) else SqlDatabaseSource.AppDatabase(place),
                query = query.trim(), writable = writable, maxRows = rows,
            )
            SurfaceKind.Flowchart -> RoleSurface.Flowchart(name, source = chart)
        }
    }

    companion object { const val MAX_ROWS = 10_000 }
}

internal fun RoleSurface.draft(): SurfaceDraft = when (this) {
    is RoleSurface.Spreadsheet -> {
        val shared = SurfaceDraft(SurfaceKind.Spreadsheet, alias, format = format, headers = firstRowHeaders, writable = writable, maxRows = "$maxRows")
        when (val at = source) {
            is SpreadsheetSource.AppFile -> shared.copy(from = SurfaceFrom.App, location = at.name)
            is SpreadsheetSource.Inline -> shared.copy(from = SurfaceFrom.Inline, location = at.text)
            is SpreadsheetSource.DocumentUri -> shared.copy(from = SurfaceFrom.Document, location = at.uri)
            is SpreadsheetSource.Https -> shared.copy(from = SurfaceFrom.Https, location = at.url)
            is SpreadsheetSource.GoogleSheet -> shared.copy(from = SurfaceFrom.Google, location = at.spreadsheetId, sheetTab = at.gid)
        }
    }
    is RoleSurface.Sql -> {
        val shared = SurfaceDraft(SurfaceKind.Database, alias, writable = writable, maxRows = "$maxRows", query = query)
        when (val at = source) {
            is SqlDatabaseSource.AppDatabase -> shared.copy(from = SurfaceFrom.App, location = at.name)
            is SqlDatabaseSource.DocumentUri -> shared.copy(from = SurfaceFrom.Document, location = at.uri)
        }
    }
    is RoleSurface.Flowchart -> SurfaceDraft(SurfaceKind.Flowchart, alias, chart = source)
}
