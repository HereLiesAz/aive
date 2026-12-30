package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.hereliesaz.geministrator.domain.BudgetClass
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleSurface
import com.hereliesaz.geministrator.domain.SpreadsheetFormat
import com.hereliesaz.geministrator.domain.effectiveBudgetClass
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.bench_add_database
import com.hereliesaz.geministrator.resources.bench_add_flowchart
import com.hereliesaz.geministrator.resources.bench_add_spreadsheet
import com.hereliesaz.geministrator.resources.bench_alias
import com.hereliesaz.geministrator.resources.bench_app_database
import com.hereliesaz.geministrator.resources.bench_app_file
import com.hereliesaz.geministrator.resources.bench_branch
import com.hereliesaz.geministrator.resources.bench_budget
import com.hereliesaz.geministrator.resources.bench_budget_bad
import com.hereliesaz.geministrator.resources.bench_budget_born
import com.hereliesaz.geministrator.resources.bench_budget_class_field
import com.hereliesaz.geministrator.resources.bench_budget_classes
import com.hereliesaz.geministrator.resources.bench_budget_classes_lead
import com.hereliesaz.geministrator.resources.bench_budget_large
import com.hereliesaz.geministrator.resources.bench_budget_medium
import com.hereliesaz.geministrator.resources.bench_budget_none
import com.hereliesaz.geministrator.resources.bench_budget_own
import com.hereliesaz.geministrator.resources.bench_budget_own_lead
import com.hereliesaz.geministrator.resources.bench_budget_row
import com.hereliesaz.geministrator.resources.bench_budget_small
import com.hereliesaz.geministrator.resources.bench_budget_start
import com.hereliesaz.geministrator.resources.bench_budget_start_of
import com.hereliesaz.geministrator.resources.bench_chart
import com.hereliesaz.geministrator.resources.bench_choose_file
import com.hereliesaz.geministrator.resources.bench_context_input
import com.hereliesaz.geministrator.resources.bench_document
import com.hereliesaz.geministrator.resources.bench_format
import com.hereliesaz.geministrator.resources.bench_format_auto
import com.hereliesaz.geministrator.resources.bench_google_id
import com.hereliesaz.geministrator.resources.bench_google_tab
import com.hereliesaz.geministrator.resources.bench_headers
import com.hereliesaz.geministrator.resources.bench_https
import com.hereliesaz.geministrator.resources.bench_inline
import com.hereliesaz.geministrator.resources.bench_inputs
import com.hereliesaz.geministrator.resources.bench_language_input
import com.hereliesaz.geministrator.resources.bench_operation
import com.hereliesaz.geministrator.resources.bench_query
import com.hereliesaz.geministrator.resources.bench_remove
import com.hereliesaz.geministrator.resources.bench_remove_question
import com.hereliesaz.geministrator.resources.bench_rows
import com.hereliesaz.geministrator.resources.bench_script
import com.hereliesaz.geministrator.resources.bench_script_input
import com.hereliesaz.geministrator.resources.bench_surfaces
import com.hereliesaz.geministrator.resources.bench_surfaces_lead
import com.hereliesaz.geministrator.resources.bench_surfaces_none
import com.hereliesaz.geministrator.resources.bench_surfaces_row
import com.hereliesaz.geministrator.resources.bench_work
import com.hereliesaz.geministrator.resources.bench_work_agent_lead
import com.hereliesaz.geministrator.resources.bench_work_unfinished
import com.hereliesaz.geministrator.resources.bench_workflow
import com.hereliesaz.geministrator.resources.bench_writable
import com.hereliesaz.geministrator.resources.card_applies_later
import com.hereliesaz.geministrator.resources.card_keep
import com.hereliesaz.geministrator.resources.card_kept
import com.hereliesaz.geministrator.resources.card_not_kept
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/*
 * The pages behind a creature's Role tab: how the role's work is done (its execution source), what it can read and write (its surfaces), and
 * its budget class. Each page keeps one thing at a time, on the role as it is stored, for runs that start after.
 */

/** What the pages need from the app. */
internal class RoleWorkbench(
    /** The role as it is kept, not as the run on screen took it; null when it is gone. */
    val load: suspend (roleId: String) -> RoleDefinition?,
    /** Applies a change to the role as it is kept at that moment; false when it could not be kept. */
    val change: suspend (roleId: String, edit: (RoleDefinition) -> RoleDefinition) -> Boolean,
    /** The numbers behind the budget classes, shared by every role. */
    val budgets: BudgetClassStore,
    /** Picks a file for a surface; null where the platform has no picker, and its address is typed. */
    val files: RoleSurfaceFilePicker? = null,
)

/** The rows and what they lead to. [openTag] is the page on show, held by the tab so that it can stand aside. */
@Composable
internal fun RoleWorkbenchPages(roleId: String, bench: RoleWorkbench, openTag: MutableState<String?>) {
    var revision by remember(roleId) { mutableIntStateOf(0) }
    val role by produceState<RoleDefinition?>(null, roleId, revision) {
        value = try {
            bench.load(roleId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            appLog("RoleWorkbench", "Reading a role failed: ${failure.message}")
            null
        }
    }
    val now = role?.takeIf { it.id.value == roleId } ?: return
    val scope = rememberLoggedScope()
    // Said on the page that asked for it.
    var outcome by remember(roleId, openTag.value) { mutableStateOf<Boolean?>(null) }
    val keep: ((RoleDefinition) -> RoleDefinition) -> Unit = { edit ->
        outcome = null
        scope.launch {
            val kept = try {
                bench.change(roleId, edit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                appLog("RoleWorkbench", "Keeping a role failed: ${failure.message}")
                false
            }
            if (kept) revision++
            outcome = kept
        }
    }
    val said: @Composable () -> Unit = {
        Text(stringResource(Res.string.card_applies_later), style = hudCaps(9))
        outcome?.let {
            Text(stringResource(if (it) Res.string.card_kept else Res.string.card_not_kept), style = hudCaps(9), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
    val classNow = now.effectiveBudgetClass()
    SubScreens(
        listOfNotNull(
            // The queen plans and judges, which only an agent can do.
            MenuScreen(stringResource(Res.string.bench_work), stringResource(now.executionSource.draft().kind.title), "role-work") {
                WorkPage(now, keep); said()
            }.takeIf { now.id != BuiltInRoles.Orchestrator.id },
            MenuScreen(
                stringResource(Res.string.bench_surfaces),
                if (now.surfaces.isEmpty()) stringResource(Res.string.bench_surfaces_none) else stringResource(Res.string.bench_surfaces_row, now.surfaces.joinToString { it.alias }),
                "role-surfaces",
            ) { SurfacesPage(now, bench.files, keep); said() },
            MenuScreen(
                stringResource(Res.string.bench_budget),
                now.tokenBudget?.let { stringResource(Res.string.bench_budget_row, it.toString()) } ?: stringResource(classNow.title()), "role-budget",
            ) { BudgetPage(now, bench.budgets, keep); said() },
        ),
        openTag = openTag,
    )
}

/** Agent, action or script, and what the choice needs. */
@Composable
private fun WorkPage(role: RoleDefinition, keep: ((RoleDefinition) -> RoleDefinition) -> Unit) {
    var draft by remember(role) { mutableStateOf(role.executionSource.draft()) }
    var inputs by remember(role) { mutableStateOf(false) }
    Column {
        for (kind in RoleWorkKind.entries) Choice(stringResource(kind.title), draft.kind == kind, "role-work-${kind.name.lowercase()}") { draft = draft.copy(kind = kind) }
        if (draft.kind == RoleWorkKind.Agent) Text(stringResource(Res.string.bench_work_agent_lead), style = deviceDim)
        if (draft.kind.onGitHub) {
            Field(draft.workflow, Res.string.bench_workflow, "role-work-file") { draft = draft.copy(workflow = it) }
            Field(draft.ref, Res.string.bench_branch, "role-work-branch") { draft = draft.copy(ref = it) }
        }
        if (draft.kind.script) {
            Field(draft.script, Res.string.bench_script, "role-work-script") { draft = draft.copy(script = it) }
            Field(draft.operation, Res.string.bench_operation, "role-work-operation") { draft = draft.copy(operation = it) }
        }
        if (draft.kind.onGitHub) {
            // The starting workflow already uses the usual names, so they are shown only when asked for.
            if (!inputs) HudAction(stringResource(Res.string.bench_inputs), { inputs = true }, tag = "role-work-inputs") else {
                Field(draft.contextInput, Res.string.bench_context_input, "role-work-context") { draft = draft.copy(contextInput = it) }
                if (draft.kind.script) {
                    Field(draft.scriptInput, Res.string.bench_script_input, "role-work-script-input") { draft = draft.copy(scriptInput = it) }
                    Field(draft.languageInput, Res.string.bench_language_input, "role-work-language-input") { draft = draft.copy(languageInput = it) }
                }
            }
        }
        val source = draft.source()
        if (source == null) Text(stringResource(Res.string.bench_work_unfinished), style = deviceDim)
        else if (source != role.executionSource) HudAction(
            stringResource(Res.string.card_keep), { keep { it.copy(executionSource = source) } }, glyph = HudGlyph.Check, tag = "role-work-keep",
        )
    }
}

/** The role's surfaces: each opens to be changed or removed, and one of each kind can be added. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SurfacesPage(role: RoleDefinition, files: RoleSurfaceFilePicker?, keep: ((RoleDefinition) -> RoleDefinition) -> Unit) {
    // The one being written, and the name it is kept under (null while it is new).
    var draft by remember(role) { mutableStateOf<SurfaceDraft?>(null) }
    var editing by remember(role) { mutableStateOf<String?>(null) }
    val writing = draft
    if (writing != null) {
        PageHeader(writing.alias.ifBlank { stringResource(writing.kind.title) }, tag = "role-surface-back") { draft = null }
        SurfaceForm(writing, role.surfaces.map { it.alias }.filter { it != editing }.toSet(), files, { draft = it }) { surface ->
            val old = editing
            keep { now -> now.copy(surfaces = now.surfaces.keeping(old, surface)) }
        }
        return
    }
    Column {
        Text(stringResource(Res.string.bench_surfaces_lead), style = deviceDim)
        for (surface in role.surfaces) {
            NavRow(surface.alias, stringResource(surface.draft().kind.title), { editing = surface.alias; draft = surface.draft() }, tag = "role-surface-${surface.alias}")
            ConfirmAction(
                stringResource(Res.string.bench_remove), stringResource(Res.string.bench_remove_question, surface.alias), "role-surface-remove-${surface.alias}",
            ) { keep { now -> now.copy(surfaces = now.surfaces.filterNot { it.alias == surface.alias }) } }
        }
        FlowRow {
            for (kind in SurfaceKind.entries) HudAction(
                stringResource(
                    when (kind) {
                        SurfaceKind.Spreadsheet -> Res.string.bench_add_spreadsheet
                        SurfaceKind.Database -> Res.string.bench_add_database
                        SurfaceKind.Flowchart -> Res.string.bench_add_flowchart
                    },
                ),
                { editing = null; draft = SurfaceDraft(kind) }, glyph = HudGlyph.Plus, tag = "role-surface-add-${kind.name.lowercase()}",
            )
        }
    }
}

/** These surfaces with [surface] in the place of the one named [old], or at the end when it is new. */
internal fun List<RoleSurface>.keeping(old: String?, surface: RoleSurface): List<RoleSurface> =
    if (none { it.alias == old }) this + surface else map { if (it.alias == old) surface else it }

@Composable
private fun SurfaceForm(
    draft: SurfaceDraft, others: Set<String>, files: RoleSurfaceFilePicker?, onChange: (SurfaceDraft) -> Unit, onKeep: (RoleSurface) -> Unit,
) {
    val scope = rememberLoggedScope()
    Column {
        Field(draft.alias, Res.string.bench_alias, "role-surface-alias") { onChange(draft.copy(alias = it)) }
        // What was typed for one place says nothing about another.
        for (from in draft.kind.places()) Choice(stringResource(from.title), draft.from == from, "role-surface-from-${from.name.lowercase()}") {
            if (from != draft.from) onChange(draft.copy(from = from, location = ""))
        }
        if (draft.kind == SurfaceKind.Flowchart) {
            Field(draft.chart, Res.string.bench_chart, "role-surface-chart") { onChange(draft.copy(chart = it)) }
        } else {
            val place = when (draft.from) {
                SurfaceFrom.App -> if (draft.kind == SurfaceKind.Database) Res.string.bench_app_database else Res.string.bench_app_file
                SurfaceFrom.Document -> Res.string.bench_document
                SurfaceFrom.Inline -> Res.string.bench_inline
                SurfaceFrom.Https -> Res.string.bench_https
                SurfaceFrom.Google -> Res.string.bench_google_id
            }
            Field(draft.location, place, "role-surface-location") { onChange(draft.copy(location = it)) }
            if (draft.from == SurfaceFrom.Document && files != null) HudAction(stringResource(Res.string.bench_choose_file), {
                scope.launch {
                    val picked = if (draft.kind == SurfaceKind.Database) files.chooseSqliteDatabase() else files.chooseSpreadsheet()
                    if (picked != null) onChange(draft.copy(location = picked))
                }
            }, tag = "role-surface-choose")
            if (draft.from == SurfaceFrom.Google) Field(draft.sheetTab, Res.string.bench_google_tab, "role-surface-tab") { onChange(draft.copy(sheetTab = it)) }
            if (draft.kind == SurfaceKind.Database) {
                Field(draft.query, Res.string.bench_query, "role-surface-query") { onChange(draft.copy(query = it)) }
            } else {
                HudCaption(stringResource(Res.string.bench_format))
                for (format in SpreadsheetFormat.entries) Choice(
                    if (format == SpreadsheetFormat.Auto) stringResource(Res.string.bench_format_auto) else format.name.uppercase(),
                    draft.format == format, "role-surface-format-${format.name.lowercase()}",
                ) { onChange(draft.copy(format = format)) }
                DeviceSwitch(stringResource(Res.string.bench_headers), draft.headers, "role-surface-headers") { onChange(draft.copy(headers = it)) }
            }
            Field(draft.maxRows, Res.string.bench_rows, "role-surface-rows") { onChange(draft.copy(maxRows = it)) }
            if (draft.canBeWritten) DeviceSwitch(stringResource(Res.string.bench_writable), draft.writable, "role-surface-writable") { onChange(draft.copy(writable = it)) }
        }
        val problem = draft.problem(others)
        val surface = draft.surface(others)
        if (problem != null) Text(stringResource(problem), style = deviceDim)
        else if (surface != null) HudAction(stringResource(Res.string.card_keep), { onKeep(surface) }, glyph = HudGlyph.Check, tag = "role-surface-keep")
    }
}

/** The class the role runs under, a limit of its own, and what the classes come to for every role. */
@Composable
private fun BudgetPage(role: RoleDefinition, store: BudgetClassStore, keep: ((RoleDefinition) -> RoleDefinition) -> Unit) {
    var classes by remember { mutableStateOf(store.classes) }
    Column {
        val start = role.copy(budgetClass = null).effectiveBudgetClass()
        Choice(
            if (start == null) stringResource(Res.string.bench_budget_none) else stringResource(Res.string.bench_budget_start_of, stringResource(start.title())),
            role.budgetClass == null, "role-budget-start",
        ) { if (role.budgetClass != null) keep { it.copy(budgetClass = null) } }
        for (each in BudgetClass.entries) Choice(
            stringResource(Res.string.bench_budget_start, stringResource(each.title()), classes.tokensFor(each).toString()),
            role.budgetClass == each, "role-budget-${each.name.lowercase()}",
        ) { if (role.budgetClass != each) keep { it.copy(budgetClass = each) } }
        // What stands over the class, said where the class is chosen.
        role.geneticTokenCap?.takeIf { role.tokenBudget == null }?.let { Text(stringResource(Res.string.bench_budget_born, it.toString()), style = deviceDim) }
        HudCaption(stringResource(Res.string.bench_budget_own))
        Text(stringResource(Res.string.bench_budget_own_lead), style = deviceDim)
        TokenField(role.tokenBudget?.toString().orEmpty(), stringResource(Res.string.bench_budget_own), "role-budget-own") { tokens ->
            keep { it.copy(tokenBudget = tokens) }
        }
        HudCaption(stringResource(Res.string.bench_budget_classes))
        Text(stringResource(Res.string.bench_budget_classes_lead), style = deviceDim)
        for (each in BudgetClass.entries) {
            TokenField(classes.tokensFor(each).toString(), stringResource(Res.string.bench_budget_class_field, stringResource(each.title())), "budget-class-${each.name.lowercase()}") { tokens ->
                store.set(each, tokens)
                classes = store.classes
            }
        }
    }
}

/** A number of tokens. Keep shows once it differs from what is [kept] and can be read; blank is null, which puts back what stands without it. */
@Composable
private fun TokenField(kept: String, label: String, tag: String, onKeep: (Long?) -> Unit) {
    var text by remember(kept) { mutableStateOf(kept) }
    Text(label, style = deviceDim)
    HudField(text, { text = it }, label, label, modifier = Modifier.testTag(tag))
    if (text.trim() != kept) when (val read = parseBudgetClassInput(text)) {
        BudgetClassInput.Invalid -> Text(stringResource(Res.string.bench_budget_bad), style = deviceDim)
        BudgetClassInput.Default -> HudAction(stringResource(Res.string.card_keep), { onKeep(null); text = kept }, glyph = HudGlyph.Check, tag = "$tag-keep")
        is BudgetClassInput.Tokens -> HudAction(stringResource(Res.string.card_keep), { onKeep(read.tokens) }, glyph = HudGlyph.Check, tag = "$tag-keep")
    }
}

private fun BudgetClass?.title(): StringResource = when (this) {
    BudgetClass.Small -> Res.string.bench_budget_small
    BudgetClass.Medium -> Res.string.bench_budget_medium
    BudgetClass.Large -> Res.string.bench_budget_large
    null -> Res.string.bench_budget_none
}

@Composable
private fun Field(value: String, label: StringResource, tag: String, onChange: (String) -> Unit) {
    val words = stringResource(label)
    // The hint goes once something is typed, so the name stands above it.
    if (value.isNotEmpty()) Text(words, style = hudCaps(9))
    HudField(value, onChange, words, words, modifier = Modifier.testTag(tag))
}

@Composable
private fun Choice(label: String, chosen: Boolean, tag: String, onSelect: () -> Unit) {
    ChoiceItem(chosen, onSelect, label, tag = tag) { Text(label, color = HudInk) }
}
