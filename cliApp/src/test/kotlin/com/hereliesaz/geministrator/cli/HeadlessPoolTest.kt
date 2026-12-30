package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.DesktopComputeNodeSigner
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeadlessPoolTest {
    private val on = mapOf("AIVE_COMPUTE" to "1", "AIVE_COMPUTE_RELAY_URL" to "wss://relay.example", "AIVE_COMPUTE_POOL" to "home")

    @Test
    fun nothingIsJoinedUnlessTheKeeperSwitchesItOn() {
        assertNull(HeadlessPoolSettings.fromEnvironment(emptyMap()))
        assertNull(HeadlessPoolSettings.fromEnvironment(on - "AIVE_COMPUTE" + ("AIVE_RELAY_TOKEN" to "t") + ("AIVE_COMPUTE_SHARE" to "1")))
        val settings = assertNotNull(HeadlessPoolSettings.fromEnvironment(on))
        assertFalse(settings.shareWork)
        assertEquals("", settings.invite)
        assertEquals("AB12", assertNotNull(HeadlessPoolSettings.fromEnvironment(on + ("AIVE_COMPUTE_INVITE" to " AB12 "))).invite)
        assertTrue(settings.pairedNodes.isEmpty())
    }

    @Test
    fun pairedDevicesAreNamedWithTheirCodes() {
        val settings = assertNotNull(HeadlessPoolSettings.fromEnvironment(on + ("AIVE_COMPUTE_PAIRED_NODES" to "desk=ab12-cd34, phone=EF56")))
        assertEquals(mapOf("desk" to "AB12-CD34", "phone" to "EF56"), settings.pairedNodes)
        assertFailsWith<IllegalArgumentException> { HeadlessPoolSettings.fromEnvironment(on + ("AIVE_COMPUTE_PAIRED_NODES" to "desk")) }
    }

    @Test
    fun aHalfGivenOrCleartextConfigurationIsRefused() {
        assertFailsWith<IllegalArgumentException> { HeadlessPoolSettings.fromEnvironment(on - "AIVE_COMPUTE_POOL") }
        assertFailsWith<IllegalArgumentException> { HeadlessPoolSettings.fromEnvironment(on - "AIVE_COMPUTE_RELAY_URL") }
        assertFailsWith<IllegalArgumentException> { HeadlessPoolSettings.fromEnvironment(on + ("AIVE_COMPUTE_RELAY_URL" to "ws://relay.example")) }
    }

    @Test
    fun theNodeIdLastsAndWorkIsTakenOnlyWithAskingACredentialAndALinkedRepository() {
        val directory = Files.createTempDirectory("aive-headless-pool-").toFile()
        try {
            val sharing = assertNotNull(HeadlessPoolSettings.fromEnvironment(on + ("AIVE_COMPUTE_SHARE" to "1")))
            val repository = RepositoryRef(owner = "keeper", name = "project")
            val first = member(sharing, directory, mapOf("github" to "gh"), listOf(repository))
            val nodeId = first.configuration.nodeId
            assertTrue(first.configuration.sharingEnabled)
            assertEquals(setOf("repository-operation"), first.session.node.supportedExecutorKinds)
            assertTrue(first.session.node.acceptsWork)
            first.close()

            val unlinked = member(sharing, directory, mapOf("github" to "gh"), emptyList())
            assertEquals(nodeId, unlinked.configuration.nodeId)
            assertFalse(unlinked.session.node.acceptsWork)
            assertNotNull(unlinked.notice)
            unlinked.close()

            val quiet = member(assertNotNull(HeadlessPoolSettings.fromEnvironment(on)), directory, mapOf("github" to "gh"), listOf(repository))
            assertFalse(quiet.session.node.acceptsWork)
            assertNull(quiet.notice)
            quiet.close()
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun noPoolTokenIsRefused() {
        val directory = Files.createTempDirectory("aive-headless-pool-token-").toFile()
        try {
            assertFailsWith<IllegalStateException> {
                HeadlessPoolMember.create(
                    settings = assertNotNull(HeadlessPoolSettings.fromEnvironment(on)),
                    directory = directory,
                    env = emptyMap(),
                    integrations = TaskExecutorIntegrationRegistry.Empty,
                    repositoryCredentials = emptyMap(),
                    trustedRepositories = emptyList(),
                    signer = { DesktopComputeNodeSigner.generate() },
                    storedPoolToken = { null },
                )
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun member(
        settings: HeadlessPoolSettings,
        directory: File,
        credentials: Map<String, String>,
        repositories: List<RepositoryRef>,
    ): HeadlessPoolMember = HeadlessPoolMember.create(
        settings = settings,
        directory = directory,
        env = mapOf("AIVE_RELAY_TOKEN" to "pool-token"),
        integrations = TaskExecutorIntegrationRegistry.Empty,
        repositoryCredentials = credentials,
        trustedRepositories = repositories,
        signer = { DesktopComputeNodeSigner.generate() },
        storedPoolToken = { null },
    )
}
