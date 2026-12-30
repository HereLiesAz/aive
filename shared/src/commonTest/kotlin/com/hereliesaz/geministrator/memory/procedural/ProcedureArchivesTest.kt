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
    fun whatMatchesIsDiscardedAndWhatDiffersIsAddedBesideTheHeldRecord() = runBlocking<Unit> {
        val (source, first) = sample()
        val trace = ProcedureTrace(
            workflowId = "workflow", projectId = "p", taskRunId = "run-1", taskDefinitionId = "t", attempt = 1,
            phase = ProcedureTracePhase.Reconcile, executorKind = "X", outcome = ProcedureTraceOutcome.Completed,
            recordedAtEpochMillis = 1L,
        )
        val evidence = ProcedureEvidence("ev-1", first.ref, MemoryEpisodeId("episode"), "run-1", trace.receiptKey,
            ProcedureEvidenceOutcome.Completed, 2L)
        val incoming = ProcedureSnapshot(definitions = listOf(first), evidence = listOf(evidence), traces = listOf(trace), artifacts = listOf(source))
        val store = InMemoryProcedureStore("workflow")
        assertTrue(store.commit(0, incoming.addedWith(store.read())))
        // The very same document again adds nothing.
        assertEquals(ProcedureMutation(), incoming.addedWith(store.read()))

        val altered = incoming.copy(definitions = listOf(first.copy(summary = "Altered")))
        assertTrue(store.commit(1, altered.addedWith(store.read())))
        val held = store.read()
        assertEquals(2, held.definitions.size)
        assertEquals(first, held.definitions.first())
        // The altered procedure's copy of the evidence points at the altered procedure.
        assertEquals(held.definitions.map { it.ref }.toSet(), held.evidence.map { it.procedure }.toSet())
        assertEquals(1, held.traces.size)
        assertEquals(listOf(source), held.artifacts)
        // And the altered document again adds nothing more.
        assertEquals(ProcedureMutation(), altered.addedWith(held))
        assertEquals(ProcedureMutation(), ProcedureSnapshot().addedWith(held))

        // A receipt counts once: an altered record of one is added on a copy of its receipt, and only once.
        val disputed = incoming.copy(evidence = listOf(evidence.copy(outcome = ProcedureEvidenceOutcome.Failed)))
        assertTrue(store.commit(held.revision, disputed.addedWith(held)))
        val after = store.read()
        assertEquals(held.traces.size + 1, after.traces.size)
        assertEquals(held.evidence.size + 1, after.evidence.size)
        assertEquals(ProcedureMutation(), disputed.addedWith(after))
    }
}
