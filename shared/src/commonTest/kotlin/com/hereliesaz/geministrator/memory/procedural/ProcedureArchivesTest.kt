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
    fun everyImportedRecordIsAddedUnderItsOwnPrefixAndNothingHeldIsTouched() = runBlocking<Unit> {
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
        assertTrue(store.commit(0, incoming.addedWith("ia.", store.read())))
        // The very same document again, under another import's prefix: held twice, the first copy untouched.
        assertTrue(store.commit(1, incoming.addedWith("ib.", store.read())))
        val held = store.read()
        assertEquals(2, held.definitions.size)
        assertEquals(setOf("ia.verify-build", "ib.verify-build"), held.definitions.map { it.ref.name }.toSet())
        assertEquals(2, held.evidence.size)
        assertEquals(2, held.traces.size)
        // Each copy's evidence points at its own copy's definition and receipt.
        held.evidence.forEach { e ->
            assertTrue(held.definitions.any { it.ref == e.procedure })
            assertTrue(held.traces.any { it.receiptKey == e.receiptId })
        }
        // A source is addressed by the digest of its bytes: identical bytes are one source.
        assertEquals(listOf(source), held.artifacts)
        // The runs an evidence record names are the ones this import brought in, never another record's of the same name.
        assertEquals(held.traces.map { it.taskRunId }.toSet(), held.evidence.map { it.taskRunId }.toSet())
        assertEquals(2, held.evidence.map { it.taskRunId }.distinct().size)
        // An empty file adds nothing.
        assertEquals(ProcedureMutation(), ProcedureSnapshot().addedWith("ic.", held))
    }
}
