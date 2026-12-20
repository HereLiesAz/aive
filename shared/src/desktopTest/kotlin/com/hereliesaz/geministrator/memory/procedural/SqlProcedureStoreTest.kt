package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.MemoryEpisodeId
import com.hereliesaz.geministrator.memory.MemoryLineage
import com.hereliesaz.geministrator.memory.memoryBankFileStem
import kotlinx.coroutines.runBlocking
import java.io.File
import java.sql.DriverManager
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SqlProcedureStoreTest {
    private fun directory(): File = createTempDirectory("aive-procedures").toFile()

    private fun definition(workflow: String = "root", version: Int = 1): ProcedureDefinition =
        ProcedureDefinition(
            ref = ProcedureReference(workflow, "android.verify-build", version),
            kind = ProcedureKind.Reflex,
            summary = "Verify an Android build",
            contentDigest = "sha256:" + "d".repeat(64),
            sourceEpisodeIds = setOf(MemoryEpisodeId("source")),
            parameters = emptyList(),
            steps = listOf(ProcedureStep("check", "TestRunner", "gradle-test", ProcedureSideEffect.ReadOnly)),
            createdAtEpochMillis = 10,
        )

    private fun trace(workflow: String = "root", phase: ProcedureTracePhase = ProcedureTracePhase.Dispatch) =
        ProcedureTrace(
            workflowId = workflow,
            projectId = "project",
            taskRunId = "task-1",
            taskDefinitionId = "task",
            attempt = 1,
            phase = phase,
            executorKind = "TestRunner",
            outcome = ProcedureTraceOutcome.Completed,
            recordedAtEpochMillis = 12,
        )

    @Test
    fun candidateEvidenceAndStructuredTraceSurviveARealDatabaseReopen() = runBlocking {
        val directory = directory()
        val first = desktopSqlProcedureStore("root", directory)
        val proposal = definition()
        val reported = ProcedureEvidence(
            id = "evidence-1",
            procedure = proposal.ref,
            sourceEpisodeId = MemoryEpisodeId("source"),
            taskRunId = "task-1",
            receiptId = "receipt-1",
            outcome = ProcedureEvidenceOutcome.Verified,
            recordedAtEpochMillis = 11,
        )
        assertTrue(first.commit(0, ProcedureMutation(definitionsToAdd = listOf(proposal))))
        assertTrue(first.commit(1, ProcedureMutation(evidenceToAdd = listOf(reported), tracesToAdd = listOf(trace()))))
        val reopened = desktopSqlProcedureStore("root", directory)
        assertEquals(first.read(), reopened.read())
        assertEquals(2L, reopened.read().revision)
        assertEquals(1, reopened.read().traces.size)
        assertFalse(ProcedureCandidate(reopened.read().definitions.single(), false).executable)
    }

    @Test
    fun staleWriterAndDuplicateReceiptsAreRejectedWithoutPartialWrites() = runBlocking {
        val dir = directory()
        val first = desktopSqlProcedureStore("root", dir)
        val second = desktopSqlProcedureStore("root", dir)
        assertTrue(first.commit(0, ProcedureMutation(definitionsToAdd = listOf(definition()))))
        assertFalse(second.commit(0, ProcedureMutation(tracesToAdd = listOf(trace()))))
        assertTrue(second.commit(1, ProcedureMutation(tracesToAdd = listOf(trace()))))
        assertFailsWith<IllegalArgumentException> {
            first.commit(2, ProcedureMutation(
                definitionsToAdd = listOf(definition(version = 2)),
                tracesToAdd = listOf(trace()),
            ))
        }
        assertEquals(2L, desktopSqlProcedureStore("root", dir).read().revision)
        assertEquals(1, first.read().definitions.size)
        assertEquals(1, first.read().traces.size)
    }

    @Test
    fun workflowOwnershipPreventsCrossBankWritesAndVisibility() = runBlocking {
        val dir = directory()
        val lineage = MemoryLineage()
        lineage.registerWorkflow("root", "a", atEpochMillis = 1L)
        lineage.registerWorkflow("child", "a", listOf("root"), atEpochMillis = 2L)
        lineage.registerWorkflow("other", "b", atEpochMillis = 3L)
        val catalog = desktopSqlProcedureCatalog(lineage, dir)
        assertTrue(catalog.own("root").commit(0, ProcedureMutation(definitionsToAdd = listOf(definition()))))
        assertFailsWith<IllegalArgumentException> {
            catalog.own("child").commit(0, ProcedureMutation(definitionsToAdd = listOf(definition())))
        }
        val restarted = desktopSqlProcedureCatalog(lineage, dir)
        assertEquals(1, restarted.visible("child").size)
        assertTrue(restarted.visible("child").single().inherited)
        assertTrue(restarted.visible("other").isEmpty())
        assertTrue(restarted.own("other").read().definitions.isEmpty())
    }

    @Test
    fun malformedPersistedCandidateFailsClosedOnReopen() = runBlocking<Unit> {
        val dir = directory()
        val store = desktopSqlProcedureStore("root", dir)
        assertTrue(store.commit(0, ProcedureMutation(definitionsToAdd = listOf(definition()))))
        val file = File(dir, "${memoryBankFileStem("root")}.db")
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { connection ->
            connection.createStatement().use { statement ->
                statement.executeUpdate("UPDATE procedure_definition SET body = '{'")
            }
        }
        assertFailsWith<ProcedureStoreCorruptionException> {
            desktopSqlProcedureStore("root", dir).read()
        }
    }

    @Test
    fun keyedTraceReadsRefuseAForeignWorkflowReceiptAndAMismatchedOperation() = runBlocking<Unit> {
        listOf(
            "UPDATE procedure_trace SET body = replace(body, '\"workflowId\":\"root\"', '\"workflowId\":\"other\"')",
            "UPDATE procedure_trace SET operation = 'shell:other'",
        ).forEach { corruption ->
            val dir = directory()
            val store = desktopSqlProcedureStore("root", dir)
            assertTrue(store.commit(0, ProcedureMutation(tracesToAdd = listOf(trace().copy(operation = "shell:x")))))
            assertEquals(mapOf("shell:x" to 1), store.traceOperations())
            assertEquals(1, store.tracesFor("shell:x").size)
            val file = File(dir, "${memoryBankFileStem("root")}.db")
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { connection ->
                connection.createStatement().use { it.executeUpdate(corruption) }
            }
            val reopened = desktopSqlProcedureStore("root", dir)
            val operation = if ("operation =" in corruption) "shell:other" else "shell:x"
            assertFailsWith<ProcedureStoreCorruptionException>(corruption) { reopened.tracesFor(operation) }
        }
    }

    @Test
    fun sourceArtifactPersistsAcrossReopenAndIsNeverRemoved() = runBlocking {
        val dir = directory()
        val store = desktopSqlProcedureStore("root", dir)
        val source = ProcedureArtifact.fromSource("root", "console.log('tested')")
        val def = definition().copy(contentDigest = source.digest)
        assertTrue(store.commit(0, ProcedureMutation(
            definitionsToAdd = listOf(def),
            artifactsToAdd = listOf(source),
            tracesToAdd = listOf(trace()),
        )))
        val reopened = desktopSqlProcedureStore("root", dir)
        assertEquals(listOf(source), reopened.read().artifacts)
        assertEquals(listOf(def), reopened.read().definitions)
        assertEquals(1, reopened.read().traces.size)
        assertEquals(1L, reopened.read().revision)
    }

    @Test
    fun anImportedArchiveIsAddedBesideStoredVersionsWithoutRewindingRevision() = runBlocking<Unit> {
        val dir = directory()
        val store = desktopSqlProcedureStore("root", dir)
        val artifact = ProcedureArtifact.fromSource("root", "verified baseline")
        val def = definition().copy(contentDigest = artifact.digest)
        val archive = ProcedureArchives.export("root", ProcedureSnapshot(
            revision = 400,
            definitions = listOf(def),
            artifacts = listOf(artifact),
        ))
        val decoded = ProcedureArchives.decode(archive, "root", setOf(MemoryEpisodeId("source")))
        // It is a plain commit of what is new: the imported revision is never copied, and nothing held is removed.
        assertTrue(store.commit(0, decoded.addedWith("ia.", store.read())))
        assertEquals(1L, desktopSqlProcedureStore("root", dir).read().revision)
        assertEquals(artifact, desktopSqlProcedureStore("root", dir).read().artifacts.single())
        // The same archive again is held again, under another prefix; the first copy stays.
        assertTrue(store.commit(1, decoded.addedWith("ib.", store.read())))
        assertEquals(2, desktopSqlProcedureStore("root", dir).read().definitions.size)
        assertEquals(1, desktopSqlProcedureStore("root", dir).read().artifacts.size)
        // A tampered archive is refused by the same checks that guard every write.
        assertFailsWith<IllegalArgumentException> {
            store.commit(2, ProcedureMutation(artifactsToAdd = listOf(artifact.copy(source = "tampered"))))
        }
        assertEquals(2L, store.read().revision)
    }

    @Test
    fun invalidTraceIsNotRecordedAndDoesNotBumpRevision() = runBlocking {
        val dir = directory()
        val store = desktopSqlProcedureStore("root", dir)
        assertFailsWith<IllegalArgumentException> {
            store.commit(0, ProcedureMutation(tracesToAdd = listOf(trace(workflow = "foreign"))))
        }
        assertEquals(0L, desktopSqlProcedureStore("root", dir).read().revision)
        assertTrue(store.read().traces.isEmpty())
    }

    @Test
    fun everyReceiptIsKeptForeverPastAnyFormerCap() = runBlocking<Unit> {
        val dir = directory()
        val store = desktopSqlProcedureStore("root", dir)
        fun receipt(n: Int) = trace().copy(taskRunId = "run-$n", recordedAtEpochMillis = n.toLong())
        assertTrue(store.commit(0, ProcedureMutation(tracesToAdd = (1..5_000).map(::receipt))))
        assertTrue(store.commit(1, ProcedureMutation(tracesToAdd = (5_001..5_003).map(::receipt))))
        val reopened = desktopSqlProcedureStore("root", dir).read().traces
        assertEquals(5_003, reopened.size)
        assertEquals("run-1", reopened.first().taskRunId)
        assertEquals("run-5003", reopened.last().taskRunId)
    }
}
