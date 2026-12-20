package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.MemoryEpisodeId
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ProcedureArchivesTest {
    private suspend fun sample(
        workflow: String = "workflow",
        episode: MemoryEpisodeId = MemoryEpisodeId("episode"),
    ): Pair<ProcedureArtifact, ProcedureDefinition> {
        val artifact = ProcedureArtifact.fromSource(workflow, "echo procedural source")
        val definition = ProcedureDefinition(
            ref = ProcedureReference(workflow, "verify-build", 1),
            kind = ProcedureKind.Reflex,
            summary = "Verify build with known test runner",
            contentDigest = artifact.digest,
            sourceEpisodeIds = setOf(episode),
            parameters = emptyList(),
            steps = listOf(ProcedureStep("test", "TestRunner", "verified-task", ProcedureSideEffect.ReadOnly)),
            createdAtEpochMillis = 42L,
        )
        return artifact to definition
    }

    @Test
    fun sha256DigestMatchesKnownVectorAndTamperingFails() = runBlocking<Unit> {
        assertEquals(
            "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ProcedureArtifact.fingerprint("abc"),
        )
        val artifact = ProcedureArtifact.fromSource("workflow", "safe")
        artifact.verify()
        assertFailsWith<IllegalArgumentException> {
            artifact.copy(source = "tampered").verify()
        }
    }

    @Test
    fun exportImportRequiresRealSourceEvidenceAndExactWorkflow() = runBlocking<Unit> {
        val (artifact, definition) = sample()
        val source = definition.sourceEpisodeIds.single()
        val snapshot = ProcedureSnapshot(
            revision = 8,
            definitions = listOf(definition),
            artifacts = listOf(artifact),
        )
        val exported = ProcedureArchives.export("workflow", snapshot)
        val decoded = ProcedureArchives.decode(exported, "workflow", setOf(source))
        assertEquals(snapshot, decoded)
        assertFailsWith<IllegalArgumentException> {
            ProcedureArchives.decode(exported, "other", setOf(source))
        }
        assertFailsWith<IllegalArgumentException> {
            ProcedureArchives.decode(exported, "workflow", emptySet())
        }
        assertFailsWith<IllegalArgumentException> {
            ProcedureArchives.decode(
                ProcedureArchives.export("workflow", snapshot.copy(artifacts = emptyList())),
                "workflow",
                setOf(source),
            )
        }
        val tampered = snapshot.copy(artifacts = listOf(artifact.copy(source = "altered")))
        assertFailsWith<IllegalArgumentException> {
            ProcedureArchives.decode(ProcedureArchives.export("workflow", tampered), "workflow", setOf(source))
        }
    }

    @Test
    fun anImportAddsOnlyWhatTheBankDoesNotHoldAndNeverRemovesAnything() = runBlocking<Unit> {
        val (firstSource, first) = sample()
        val independent = first.copy(ref = ProcedureReference("workflow", "other-build", 1))
        val held = ProcedureSnapshot(definitions = listOf(first), artifacts = listOf(firstSource))
        val incoming = ProcedureSnapshot(definitions = listOf(first, independent), artifacts = listOf(firstSource))
        val additions = incoming.newTo(held)
        assertEquals(listOf(independent), additions.definitionsToAdd)
        assertTrue(additions.artifactsToAdd.isEmpty())
        // What is held is the same record: importing it again adds nothing, and there is nothing in a mutation that could remove.
        assertEquals(ProcedureMutation(), held.newTo(held))
        // An empty file adds nothing and takes nothing away.
        assertEquals(ProcedureMutation(), ProcedureSnapshot().newTo(held))
    }
}
