package com.hereliesaz.geministrator.relay

import com.hereliesaz.geministrator.distributed.DistributedLeaseRouting
import com.hereliesaz.geministrator.domain.DistributedComputeRequirements
import com.hereliesaz.geministrator.domain.TaskRunStatus
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import javax.crypto.AEADBadTagException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RelayStateStoreTest {
    @Test
    fun encryptedStoreRoundTripsWithoutPlaintextEnvelope() {
        val directory = Files.createTempDirectory("aive-relay-state")
        val store = EncryptedFileRelayStateStore(directory, "shared-relay-token")
        val saved = lease("lease-sensitive")

        store.save("private-pool", listOf(saved))

        val bytes = Files.readAllBytes(store.stateFile("private-pool"))
        val raw = String(bytes, StandardCharsets.ISO_8859_1)
        assertFalse(raw.contains("Sealed task contents"))
        assertFalse(raw.contains("private-pool"))
        assertFalse(raw.contains("lease-sensitive"))

        val loaded = store.load("private-pool")
        assertEquals(1, loaded.size)
        assertEquals("lease-sensitive", loaded.single().routing.leaseId)
        assertEquals(saved.sealed, loaded.single().sealed)
    }

    @Test
    fun keyIsSaltedPerDirectory() {
        val first = Files.createTempDirectory("aive-relay-state")
        val second = Files.createTempDirectory("aive-relay-state")
        val lease = lease("lease")
        val a = EncryptedFileRelayStateStore(first, "same-token")
        a.save("pool", listOf(lease))
        EncryptedFileRelayStateStore(second, "same-token").save("pool", listOf(lease))

        // A state file moved to another deployment (same token, different salt) does not decrypt.
        Files.copy(a.stateFile("pool"), EncryptedFileRelayStateStore(second, "same-token").stateFile("pool"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        assertFailsWith<AEADBadTagException> { EncryptedFileRelayStateStore(second, "same-token").load("pool") }
        // The salt persists, so the same directory reopens.
        assertEquals(1, EncryptedFileRelayStateStore(first, "same-token").load("pool").size)
    }

    @Test
    fun wrongRelayTokenCannotDecryptPersistedState() {
        val directory = Files.createTempDirectory("aive-relay-state")
        EncryptedFileRelayStateStore(directory, "correct-token").save(
            "pool",
            listOf(lease("lease")),
        )

        val wrong = EncryptedFileRelayStateStore(directory, "wrong-token")
        assertFailsWith<AEADBadTagException> {
            wrong.load("pool")
        }
    }

    @Test
    fun ciphertextTamperingFailsAuthentication() {
        val directory = Files.createTempDirectory("aive-relay-state")
        val store = EncryptedFileRelayStateStore(directory, "token")
        store.save("pool", listOf(lease("lease")))
        val path = store.stateFile("pool")
        val bytes = Files.readAllBytes(path)
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0x01).toByte()
        Files.write(path, bytes)

        assertFailsWith<AEADBadTagException> {
            store.load("pool")
        }
    }

    @Test
    fun deletingLastLeaseRemovesStateFile() {
        val directory = Files.createTempDirectory("aive-relay-state")
        val store = EncryptedFileRelayStateStore(directory, "token")
        store.save("pool", listOf(lease("lease")))
        assertTrue(Files.exists(store.stateFile("pool")))

        store.save("pool", emptyList())

        assertFalse(Files.exists(store.stateFile("pool")))
    }

    @Test
    fun terminalResultRoundTripsWithArtifactsAndStatus() {
        val directory = Files.createTempDirectory("aive-relay-state")
        val store = EncryptedFileRelayStateStore(directory, "token")
        val result = sealedFor("complete#result", "worker", "origin")
        store.save(
            "pool",
            listOf(
                lease("complete").copy(
                    workerNodeId = "worker",
                    resultStatus = TaskRunStatus.Completed,
                    sealedResult = result,
                    completedAtEpochMillis = 1234L,
                ),
            ),
        )

        val loaded = store.load("pool").single()
        assertEquals("worker", loaded.workerNodeId)
        assertEquals(TaskRunStatus.Completed, loaded.resultStatus)
        assertEquals(result, loaded.sealedResult)
        assertEquals(1234L, loaded.completedAtEpochMillis)
    }

    private fun lease(leaseId: String) = PersistedRelayLease(
        routing = DistributedLeaseRouting(
            leaseId = leaseId,
            originNodeId = "origin",
            requirements = DistributedComputeRequirements(requiredCapabilities = setOf("tests")),
            executorKind = "test-runner",
            submittedAtEpochMillis = 1,
        ),
        sealed = sealedFor(leaseId, "origin", "worker", body = "Sealed task contents"),
        originNodeId = "origin",
        acceptedAtEpochMillis = 1,
    )
}
