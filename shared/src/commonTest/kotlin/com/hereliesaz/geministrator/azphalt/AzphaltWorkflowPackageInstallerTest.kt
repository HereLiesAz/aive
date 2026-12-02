package com.hereliesaz.geministrator.azphalt

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.persistence.SettingsWorkflowPersistence
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AzphaltWorkflowPackageInstallerTest {
    private val json = SettingsWorkflowPersistence.defaultJson

    @Test
    fun installRegistersWorkflowAndKeepsEmbeddedRolePackageLocal() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val store = SettingsAzphaltInstallStore(MapSettings())
        val installer = installer(persistence, store)
        val packageVerification = verification(packageFor(targetApps = listOf(AIVE_AZPHALT_HOST_ID)))

        val plan = installer.inspect(packageVerification)

        assertEquals(setOf("WorkflowRegister", "WorkflowLaunch"), plan.requestedHostPermissions)
        assertNull(persistence.definitions.get(WorkflowDefinitionId("release")))
        assertNull(persistence.roles.get(RoleDefinitionId("builder")))

        val installed = installer.install(
            plan = plan,
            repositoryUrl = AZPHALT_STORE_URL,
            approvedHostPermissions = setOf("WorkflowRegister"),
            nowEpochMillis = 50L,
        )

        assertNotNull(persistence.definitions.get(WorkflowDefinitionId("release")))
        assertNull(persistence.roles.get(RoleDefinitionId("builder")))
        assertEquals("com.example.release", installed.packageId)
        assertEquals(listOf("release"), installed.workflowDefinitionIds)
        assertEquals(listOf("builder"), installed.roles.map { it.id.value })
        assertEquals(listOf("WorkflowRegister"), installed.approvedHostPermissions)
        assertEquals(installed, store.get("com.example.release"))
    }

    @Test
    fun unknownWorkflowFormatIsStillRejected() = runBlocking {
        val installer = installer(InMemoryWorkflowPersistence(), SettingsAzphaltInstallStore(MapSettings()))

        assertFailsWith<IllegalArgumentException> {
            installer.inspect(verification(packageFor(workflowFormat = "other.workflow.v9")))
        }
        Unit
    }

    @Test
    fun packageScopedToAnotherHostIsRejectedBeforeAnyPersistence() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val installer = installer(persistence, SettingsAzphaltInstallStore(MapSettings()))

        assertFailsWith<IllegalArgumentException> {
            installer.inspect(verification(packageFor(targetApps = listOf("com.example.other"))))
        }

        assertEquals(emptyList(), persistence.definitions.all())
        assertEquals(emptyList(), persistence.roles.all())
    }

    @Test
    fun signedUntrustedPublisherNeedsExplicitApproval() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val installer = installer(persistence, SettingsAzphaltInstallStore(MapSettings()))
        val untrusted = verification(packageFor(), trusted = false, reason = "unknown signer")
        val plan = installer.inspect(untrusted)

        assertFailsWith<IllegalArgumentException> {
            installer.install(plan, AZPHALT_STORE_URL, emptySet(), 10L)
        }

        installer.install(
            plan,
            AZPHALT_STORE_URL,
            emptySet(),
            10L,
            allowUntrustedSigner = true,
        )
        assertNotNull(persistence.definitions.get(WorkflowDefinitionId("release")))
        assertNull(persistence.roles.get(RoleDefinitionId("builder")))
        Unit
    }

    @Test
    fun unsignedPackageNeedsTheSameExplicitApprovalAsAnUntrustedSigner() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val installer = installer(persistence, SettingsAzphaltInstallStore(MapSettings()))
        val unsigned = packageFor().copy(signed = false, signerPublicKey = null)
        val plan = installer.inspect(verification(unsigned, trusted = false, reason = "unsigned: no signer to trust"))

        assertFailsWith<IllegalArgumentException> {
            installer.install(plan, AZPHALT_STORE_URL, emptySet(), 10L)
        }
        assertNull(persistence.definitions.get(WorkflowDefinitionId("release")))

        installer.install(plan, AZPHALT_STORE_URL, emptySet(), 10L, allowUntrustedSigner = true)
        assertNotNull(persistence.definitions.get(WorkflowDefinitionId("release")))
        Unit
    }

    @Test
    fun upgradeRemovesDefinitionsDroppedFromTheNewVersion() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val store = SettingsAzphaltInstallStore(MapSettings())
        val installer = installer(persistence, store)
        installer.install(
            installer.inspect(verification(packageFor(definitionId = "old-flow"))),
            AZPHALT_STORE_URL,
            emptySet(),
            10L,
        )
        assertNotNull(persistence.definitions.get(WorkflowDefinitionId("old-flow")))

        installer.install(
            installer.inspect(verification(packageFor(version = "2.0.0", definitionId = "new-flow"))),
            AZPHALT_STORE_URL,
            emptySet(),
            20L,
        )

        assertNull(persistence.definitions.get(WorkflowDefinitionId("old-flow")))
        assertNotNull(persistence.definitions.get(WorkflowDefinitionId("new-flow")))
        assertEquals(listOf("new-flow"), store.get("com.example.release")?.workflowDefinitionIds)
    }

    @Test
    fun packageCannotOverwriteUnownedWorkflowId() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val store = SettingsAzphaltInstallStore(MapSettings())
        val installer = installer(persistence, store)
        persistence.definitions.put(workflow().copy(name = "Local workflow"))
        val plan = installer.inspect(verification(packageFor()))

        assertFailsWith<IllegalArgumentException> {
            installer.install(plan, AZPHALT_STORE_URL, emptySet(), 50L)
        }
        assertEquals("Local workflow", persistence.definitions.get(WorkflowDefinitionId("release"))?.name)
    }

    @Test
    fun identicalRoleCanBeSharedByMultiplePackages() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val store = SettingsAzphaltInstallStore(MapSettings())
        val installer = installer(persistence, store)

        installer.install(
            installer.inspect(verification(packageFor(packageId = "com.example.one", definitionId = "one"))),
            AZPHALT_STORE_URL,
            emptySet(),
            10L,
        )
        installer.install(
            installer.inspect(verification(packageFor(packageId = "com.example.two", definitionId = "two"))),
            AZPHALT_STORE_URL,
            emptySet(),
            20L,
        )

        assertNull(persistence.roles.get(RoleDefinitionId("builder")))
        assertNotNull(persistence.definitions.get(WorkflowDefinitionId("one")))
        assertNotNull(persistence.definitions.get(WorkflowDefinitionId("two")))
        Unit
    }

    @Test
    fun conflictingReusableRoleIdIsRejected() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val store = SettingsAzphaltInstallStore(MapSettings())
        val installer = installer(persistence, store)
        installer.install(
            installer.inspect(verification(packageFor(packageId = "com.example.one", definitionId = "one"))),
            AZPHALT_STORE_URL,
            emptySet(),
            10L,
        )
        persistence.roles.put(role().copy(instructions = "User-owned different role definition."))

        val failure = assertFailsWith<IllegalArgumentException> {
            installer.install(
                installer.inspect(verification(packageFor(packageId = "com.example.two", definitionId = "two"))),
                AZPHALT_STORE_URL,
                emptySet(),
                20L,
            )
        }
        assertEquals(true, failure.message?.contains("different company role"))
    }

    @Test
    fun samePackageMayUpgradeDefinitionsAndRolesItAlreadyOwns() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val store = SettingsAzphaltInstallStore(MapSettings())
        val installer = installer(persistence, store)
        val firstPlan = installer.inspect(verification(packageFor(version = "1.0.0")))
        installer.install(firstPlan, AZPHALT_STORE_URL, emptySet(), 10L)

        val updatedDefinition = workflow().copy(name = "Release v2")
        val updatedRole = role().copy(instructions = "Implement the assigned task and report evidence.")
        val update = packageFor(
            version = "2.0.0",
            workflowDefinition = updatedDefinition,
            roleDefinition = updatedRole,
        )
        val secondPlan = installer.inspect(verification(update))
        installer.install(secondPlan, AZPHALT_STORE_URL, emptySet(), 20L)

        assertEquals("Release v2", persistence.definitions.get(WorkflowDefinitionId("release"))?.name)
        assertNull(persistence.roles.get(RoleDefinitionId("builder")))
        assertEquals(updatedRole, store.get("com.example.release")?.roles?.single())
        assertEquals("2.0.0", store.get("com.example.release")?.version)
        assertEquals(listOf("builder"), store.get("com.example.release")?.roles?.map { it.id.value })
    }

    private fun installer(
        persistence: InMemoryWorkflowPersistence,
        store: AzphaltInstallStore,
    ) = AzphaltWorkflowPackageInstaller(
        persistence = persistence,
        installStore = store,
        publisherPins = SettingsAzphaltPublisherPinStore(MapSettings()),
    )

    private fun verification(
        pkg: VerifiedAzphaltPackage,
        trusted: Boolean = true,
        reason: String = "test trusted publisher",
    ) = AzphaltPackageVerification(
        packageContents = pkg,
        trusted = trusted,
        trustReason = reason,
        publisherChanged = false,
    )

    private fun packageFor(
        targetApps: List<String> = emptyList(),
        version: String = "1.0.0",
        workflowDefinition: WorkflowDefinition = workflow(),
        roleDefinition: RoleDefinition = role(),
        packageId: String = "com.example.release",
        definitionId: String = workflowDefinition.id.value,
        workflowFormat: String = AIVE_WORKFLOW_FORMAT,
    ): VerifiedAzphaltPackage {
        val definition = if (workflowDefinition.id.value == definitionId) {
            workflowDefinition
        } else {
            workflowDefinition.copy(id = WorkflowDefinitionId(definitionId))
        }
        val definitionPath = "workflows/$definitionId.json"
        val rolePath = "agents/builder.json"
        return VerifiedAzphaltPackage(
            manifest = AzphaltManifest(
                azphalt = "0.1",
                id = packageId,
                name = "Release Workflow",
                version = version,
                kind = "workflow",
                license = "MIT",
                compat = ">=0.1",
                targetApps = targetApps,
                files = mapOf(
                    definitionPath to "sha256-definition",
                    rolePath to "sha256-role",
                ),
                workflow = AzphaltWorkflowManifest(
                    format = workflowFormat,
                    definitions = listOf(AzphaltWorkflowPayloadEntry(definitionId, "Release", path = definitionPath)),
                    agents = listOf(AzphaltWorkflowAgentEntry("builder", "Builder", path = rolePath)),
                    hostPermissions = listOf("WorkflowRegister", "WorkflowLaunch"),
                ),
            ),
            payload = mapOf(
                definitionPath to json.encodeToString(definition).encodeToByteArray(),
                rolePath to json.encodeToString(roleDefinition).encodeToByteArray(),
            ),
            signed = true,
            signerPublicKey = "publisher-key",
        )
    }

    @Test
    fun uninstallDeletesItsHivesKeepsItsRolesAndRefusesWhileAnotherPackageNeedsIt() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val store = SettingsAzphaltInstallStore(MapSettings())
        val installer = AzphaltWorkflowPackageInstaller(persistence, store, SettingsAzphaltPublisherPinStore(MapSettings()))
        persistence.definitions.put(workflow())
        persistence.roles.put(role())
        store.put(InstalledAzphaltWorkflowPackage("base", version = "1.0.0", repositoryUrl = "https://example.test", workflowDefinitionIds = listOf("release"), roles = listOf(role()), installedAtEpochMillis = 1))
        store.put(InstalledAzphaltWorkflowPackage("addon", version = "1.0.0", repositoryUrl = "https://example.test", dependencies = listOf(AzphaltWorkflowDependency("base")), installedAtEpochMillis = 1))

        assertFailsWith<IllegalArgumentException> { installer.uninstall("base") }
        assertNotNull(persistence.definitions.get(WorkflowDefinitionId("release")))

        assertEquals(0, installer.uninstall("addon"))
        assertEquals(1, installer.uninstall("base"))
        assertNull(persistence.definitions.get(WorkflowDefinitionId("release")))
        assertNotNull(persistence.roles.get(RoleDefinitionId("builder")))
        assertNull(store.get("base"))
    }

    private fun role() = RoleDefinition(
        id = RoleDefinitionId("builder"),
        name = "Builder",
        description = "Builds the thing",
        instructions = "Implement the assigned task.",
    )

    private fun workflow() = WorkflowDefinition(
        id = WorkflowDefinitionId("release"),
        name = "Release",
        tasks = listOf(
            TaskDefinition(
                id = TaskDefinitionId("build"),
                name = "Build",
                objective = "Build the release",
                roleId = RoleDefinitionId("builder"),
                executor = TaskExecutor.RoleAgent(RoleDefinitionId("builder")),
            ),
        ),
    )
}
