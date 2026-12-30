package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SwarmReviewTest {
    private val creatures = listOf("planner", "builder", "checker")

    private fun run(owed: Boolean = true, attempt: Int = 1) = WorkflowRun(
        id = WorkflowRunId("r1"),
        projectId = ProjectId("p"),
        workflowDefinitionId = WorkflowDefinitionId("d"),
        objective = "ship it",
        status = WorkflowRunStatus.Cancelled,
        taskRuns = creatures.associate { role ->
            val id = TaskDefinitionId(role)
            id to TaskRun(
                id = TaskRunId("r1-$role"), taskDefinitionId = id, status = TaskRunStatus.Completed,
                assignedRoleId = RoleDefinitionId(role), attempt = attempt,
            )
        },
        createdAtEpochMillis = 1,
        updatedAtEpochMillis = 2,
        reviewOwed = owed,
    )

    private fun reviewed(poor: Boolean): QueenScoreState {
        val (judged, order) = parseSwarmReview(
            "RESULT: ${if (poor) "poor" else "good"}\nbuilder | held\nchecker | partly\nplanner | missed",
            creatures,
        )!!
        return QueenScoreState(reviews = listOf(owedReview(run()).copy(order = order, poor = judged)))
    }

    private fun points(marks: SwarmMarks) = marks.pointsOf("r1").mapKeys { it.key.value }

    @Test
    fun aSwarmLeftUnreviewedCostsEveryCreatureTen() {
        val marks = QueenScoreState().swarmMarks(listOf(run()))
        assertEquals(mapOf("builder" to -10, "checker" to -10, "planner" to -10), points(marks))
        assertTrue(marks.marks.getValue("r1").values.all { it.why == null })
    }

    @Test
    fun aSwarmFromBeforeReviewsOwesNone() {
        assertTrue(QueenScoreState().swarmMarks(listOf(run(owed = false))).marks.isEmpty())
    }

    @Test
    fun aPoorSwarmIsHarshAndLessSoForThoseWhoDidWell() {
        val marks = reviewed(poor = true).swarmMarks(listOf(run()))
        assertEquals(mapOf("builder" to -5, "checker" to -10, "planner" to -15), points(marks))
        assertEquals(setOf("r1"), marks.queenPoor)
    }

    @Test
    fun aGoodSwarmRanksEveryoneApart() {
        val marks = reviewed(poor = false).swarmMarks(listOf(run()))
        assertEquals(mapOf("builder" to 3, "checker" to 2, "planner" to 1), points(marks))
        assertTrue(marks.queenPoor.isEmpty())
    }

    @Test
    fun theKeepersVerdictSitsBesideHersAndChangesNoMark() {
        val hers = reviewed(poor = true)
        val state = hers.copy(scores = verdictScoreBatch(hers, "r1", approved = true, atEpochMillis = 3).scores)
        val marks = state.swarmMarks(listOf(run()))
        assertEquals(mapOf("builder" to -5, "checker" to -10, "planner" to -15), points(marks))
        assertEquals(setOf("r1"), marks.queenPoor)
        assertTrue(marks.keeperPoor.isEmpty())
        val line = reviewsForPlanning(state, listOf(run())).single()
        assertTrue("you judged it poor" in line && "The keeper judged it good." in line, "Shown: $line")
    }

    @Test
    fun aSwarmTakenUpAgainOwesANewReview() {
        val marks = reviewed(poor = false).swarmMarks(listOf(run(attempt = 2)))
        assertEquals(setOf(-10), points(marks).values.toSet())
    }

    @Test
    fun anAnswerWithoutOnePlaceEachIsNoReview() {
        assertNull(parseSwarmReview("RESULT: good\nbuilder | a\nchecker | b", creatures))
        assertNull(parseSwarmReview("RESULT: good\nbuilder | a\nbuilder | b\nchecker | c\nplanner | d", creatures))
        assertNull(parseSwarmReview("builder | a\nchecker | b\nplanner | c", creatures))
        assertNull(parseSwarmReview("RESULT: unsure\nbuilder | a\nchecker | b\nplanner | c", creatures))
    }

    @Test
    fun sheReadsHerEarlierReviewsAsTheyStand() {
        val line = reviewsForPlanning(reviewed(poor = true), listOf(run())).single()
        assertTrue("poor" in line && "builder" in line && "-5: held" in line, "Shown: $line")
        val owed = reviewsForPlanning(QueenScoreState(), listOf(run())).single()
        assertTrue("not reviewed" in owed && "-10" in owed, "Shown: $owed")
    }
}
