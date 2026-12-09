package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.TaskRunId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The last output that passed is never overwritten by a later attempt that did not. */
class ArtifactRetentionTest {
    private fun art(id: String, text: String) =
        ArtifactRef(ArtifactId(id), ArtifactKind.CodeChange, TaskRunId("r"), "out", textContent = text, createdAtEpochMillis = 1)

    @Test
    fun aFailingAttemptLeavesThePassedOutputAndSitsBesideIt() {
        val merged = mergeArtifactsKeepingPassed(listOf(art("a", "right")), listOf(art("a", "rewritten")), hadPassed = true, attemptPassed = false)
        assertEquals("right", merged.first { it.id.value == "a" }.textContent)
        val beside = merged.first { it.id.value == "a#not-passed" }
        assertEquals("rewritten", beside.textContent)
        assertEquals("true", beside.metadata[ARTIFACT_NOT_PASSED_METADATA])
        assertNull(merged.first { it.id.value == "a" }.metadata[ARTIFACT_NOT_PASSED_METADATA])
    }

    @Test
    fun aPassingAttemptReplacesAsBefore() {
        val merged = mergeArtifactsKeepingPassed(listOf(art("a", "old")), listOf(art("a", "new")), hadPassed = true, attemptPassed = true)
        assertEquals(listOf("new"), merged.map { it.textContent })
    }

    @Test
    fun aTaskThatNeverPassedHasNothingToKeep() {
        val merged = mergeArtifactsKeepingPassed(listOf(art("a", "old")), listOf(art("a", "new")), hadPassed = false, attemptPassed = false)
        assertEquals(listOf("new"), merged.map { it.textContent })
    }

    @Test
    fun anIdenticalOutputIsNotDuplicatedAndNewIdsJustJoin() {
        val same = mergeArtifactsKeepingPassed(listOf(art("a", "x")), listOf(art("a", "x"), art("b", "y")), hadPassed = true, attemptPassed = false)
        assertEquals(listOf("a", "b"), same.map { it.id.value })
        assertEquals(listOf(art("a", "x")), mergeArtifactsKeepingPassed(listOf(art("a", "x")), emptyList(), hadPassed = true, attemptPassed = false))
    }
}
