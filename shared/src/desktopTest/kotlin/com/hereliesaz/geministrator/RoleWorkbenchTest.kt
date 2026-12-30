package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import com.hereliesaz.geministrator.domain.BudgetClass
import com.hereliesaz.geministrator.domain.BudgetClassesInUse
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleExecutionSource
import com.hereliesaz.geministrator.domain.RoleSurface
import com.hereliesaz.geministrator.domain.ScriptLanguage
import com.hereliesaz.geministrator.domain.ScriptRunner
import com.russhwolf.settings.MapSettings
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class RoleWorkbenchTest {
    private var kept = BuiltInRoles.Worker
    private val budgets = BudgetClassStore(MapSettings())
    private val bench = RoleWorkbench(
        load = { id -> kept.takeIf { it.id.value == id } },
        change = { _, edit -> kept = edit(kept); true },
        budgets = budgets,
    )

    @AfterTest
    fun putTheClassesBack() {
        BudgetClassesInUse.current = com.hereliesaz.geministrator.domain.BudgetClassSettings.Defaults
    }

    private fun ComposeUiTest.show(role: RoleDefinition = BuiltInRoles.Worker) {
        kept = role
        setContent {
            LoadAzphaltFonts()
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                RoleWorkbenchPages(role.id.value, bench, remember { mutableStateOf(null) })
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.tap(tag: String) {
        onNodeWithTag(tag).performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.type(label: String, text: String) {
        onNode(hasSetTextAction() and hasContentDescription(label)).performScrollTo().performTextReplacement(text)
        waitForIdle()
    }

    @Test
    fun aRoleIsGivenAScriptToDoItsWork() = runComposeUiTest {
        show()
        tap("role-work")
        tap("role-work-javascripthere")
        onNodeWithTag("role-work-keep").assertDoesNotExist()
        type("The script", "return { status: 'completed' };")
        tap("role-work-keep")
        assertEquals(RoleExecutionSource.Script(ScriptLanguage.JavaScript, "return { status: 'completed' };", ScriptRunner.LocalSandbox), kept.executionSource)
    }

    @Test
    fun theQueenStaysAnAgent() = runComposeUiTest {
        show(BuiltInRoles.Orchestrator)
        onNodeWithTag("role-surfaces").assertExists()
        onNodeWithTag("role-work").assertDoesNotExist()
    }

    @Test
    fun aSurfaceIsAddedAndRemoved() = runComposeUiTest {
        show()
        tap("role-surfaces")
        tap("role-surface-add-flowchart")
        onNodeWithTag("role-surface-keep").assertDoesNotExist()
        type("Name, such as customers", "process")
        type("Flowchart text that starts with: flowchart TD", "flowchart TD\nA --> B")
        tap("role-surface-keep")
        assertEquals(listOf<RoleSurface>(RoleSurface.Flowchart("process", source = "flowchart TD\nA --> B")), kept.surfaces)
        tap("role-surface-remove-process")
        assertEquals(1, kept.surfaces.size, "it asks first")
        tap("role-surface-remove-process-confirm")
        assertEquals(emptyList(), kept.surfaces)
    }

    @Test
    fun aBudgetClassIsChosenAndItsNumberSet() = runComposeUiTest {
        show()
        tap("role-budget")
        tap("role-budget-large")
        assertEquals(BudgetClass.Large, kept.budgetClass)
        type("Large, in tokens", "3,000,000")
        tap("budget-class-large-keep")
        assertEquals(3_000_000L, BudgetClassesInUse.current.large)
        type("A limit of its own", "5000")
        tap("role-budget-own-keep")
        assertEquals(5_000L, kept.tokenBudget)
    }
}
