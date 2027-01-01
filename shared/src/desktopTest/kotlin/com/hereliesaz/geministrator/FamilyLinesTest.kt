package com.hereliesaz.geministrator

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.keeperName
import com.hereliesaz.geministrator.workflow.improvement.Descent
import com.hereliesaz.geministrator.workflow.improvement.DescentPair
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Who descends from whom, as Evolve shows it. */
class FamilyLinesTest {
    private val founder = BuiltInRoles.all[0]
    private val other = BuiltInRoles.all[1]
    private val clone = founder.copy(id = RoleDefinitionId("hatch-1"), name = "Copy", parents = listOf(founder.id), enabled = false)
    private val grandchild = clone.copy(id = RoleDefinitionId("hatch-2"), parents = listOf(clone.id), keeperInstructions = "Be brief.")
    private val births = listOf(
        Descent(clone.id.value, listOf(founder.id.value), runId = "1", bornAtEpochMillis = 1L),
        Descent(grandchild.id.value, listOf(clone.id.value), runId = "2", bornAtEpochMillis = 2L),
    )
    private val roles = listOf(founder, other, clone, grandchild)

    @Test
    fun aLineIsFollowedBackAndACloneIsSeenToDrift() {
        val book = familyBook(births, roles)
        assertEquals(listOf("hatch-2", "hatch-1"), book.members.map { it.id })
        val newest = book.members.first()
        assertEquals(listOf(listOf("hatch-1"), listOf(founder.id.value)), newest.line)
        assertEquals(listOf("hatch-1", founder.id.value), newest.drift.map { it.from })
        assertEquals(listOf(FamilyDifference.YourInstructions), newest.drift.first().differs)
        assertTrue(book.members.last().drift.single().differs.isEmpty())
        // Two of one name are numbered, the older first.
        assertEquals("Copy 1", book.names["hatch-1"])
        assertEquals("Copy 2", book.names["hatch-2"])
        assertEquals(founder.keeperName(), book.names[founder.id.value])
    }

    @Test
    fun parentsLikenessIsWhatTheLedgerKept() {
        val child = founder.copy(id = RoleDefinitionId("hatch-3"), parents = listOf(founder.id, other.id))
        val born = Descent(
            child.id.value, listOf(founder.id.value, other.id.value),
            listOf(DescentPair(founder.id.value, other.id.value, 60, listOf("model:m", "source:p", "tool:t"))), "3", 3L,
        )
        val pair = familyBook(listOf(born), listOf(founder, other, child)).members.single().pairs.single()
        assertEquals(60, pair.share)
        assertEquals(FamilyCommon(sources = listOf("p"), models = listOf("m"), tools = listOf("t")), pair.common)
    }

    @Test
    fun nothingBornGivesNoLines() {
        assertEquals(FamilyBook(), familyBook(emptyList(), listOf(founder, other)))
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun theLinesAreOpenedFromDecisionsAndFollowed() = androidx.compose.ui.test.runComposeUiTest {
        val actions = WorldPlaceActions(runs = { emptyList() }, openRun = {}, train = { _, _ -> false }, family = { familyBook(births, roles) })
        setContent { LoadAzphaltFonts(); WorldPlacePanel(HudPlace.Evolve, actions, null, null, null, onClose = {}) }
        onNodeWithTag("evolve-open-family").performClick()
        onNodeWithText("Copy 2").assertIsDisplayed()
        onNodeWithTag("family-follow-hatch-2").performClick()
        onNodeWithTag("family-follow-hatch-2").assertDoesNotExist()
        onNodeWithTag("family-back").performClick()
        onNodeWithTag("family-follow-hatch-2").assertExists()
    }
}
