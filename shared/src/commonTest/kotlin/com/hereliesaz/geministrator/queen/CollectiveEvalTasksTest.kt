package com.hereliesaz.geministrator.queen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class CollectiveEvalTasksTest {
    @Test
    fun aSeedAlwaysGivesTheSameTasksAndAnotherGivesOthers() {
        val tasks = CollectiveEvalTasks.of(12, seed = 1)
        assertEquals(tasks, CollectiveEvalTasks.of(12, seed = 1))
        assertNotEquals(tasks.map { it.task.prompt }, CollectiveEvalTasks.of(12, seed = 2).map { it.task.prompt })
        assertEquals(12, tasks.map { it.task.id }.distinct().size)
        assertEquals(12, tasks.map { it.task.prompt }.distinct().size)
    }

    @Test
    fun onlyTheTasksOwnNumberIsRight() {
        val tasks = CollectiveEvalTasks.of(6, seed = 3)
        val verifier = CollectiveEvalTasks.verifier(tasks)
        for ((task, answer) in tasks) {
            assertEquals(Verified.Pass, verifier.verify(task, "$answer"))
            assertEquals(Verified.Fail, verifier.verify(task, "${answer + 1}"))
            assertEquals(Verified.Fail, verifier.verify(task, ""))
        }
        assertEquals(Verified.Unverified, verifier.verify(EvalTask("another", ""), "1"))
    }

    @Test
    fun theAnswerIsReadFromTheLastAnswerLine() {
        assertEquals("1234", CollectiveEvalTasks.finalAnswer("ANSWER: 7 was my first try\nI checked it.\n**Answer: 1,234**"))
        assertEquals("-5", CollectiveEvalTasks.finalAnswer("ANSWER: -5"))
        assertEquals("", CollectiveEvalTasks.finalAnswer("It is 12."))
        assertEquals("", CollectiveEvalTasks.finalAnswer("ANSWER: 12 or 13"))
    }
}
