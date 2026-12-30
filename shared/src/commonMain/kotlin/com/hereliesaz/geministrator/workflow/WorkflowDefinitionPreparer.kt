package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.EnvironmentPlanningPolicy
import com.hereliesaz.geministrator.domain.ProviderConstraints
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RoleAuthority
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.effectiveExecutor

class WorkflowDefinitionPreparer(
    private val providerRegistry: AgentProviderRegistry,
    roles: Collection<RoleDefinition>,
) {
    private val activeRoles: List<RoleDefinition> = roles.filter(RoleDefinition::enabled)
    private val rolesById: Map<RoleDefinitionId, RoleDefinition> = activeRoles.associateBy { it.id }

    suspend fun prepare(
        definition: WorkflowDefinition,
        repository: RepositoryRef? = null,
    ): WorkflowDefinition {
        // Who takes a step the app adds itself is the role that has done best at it, by the app's own record; the usual one until there is one.
        val chosen = providerRegistry.chosenRoles(
            activeRoles, setOf(RoleAuthority.AuthorTests, RoleAuthority.SelectEnvironment, RoleAuthority.Verify),
        )
        // Test steps are added only when an agent can write tests here (a poem with no repository,
        // on a text-only agent, gets none): an added step no one can take would sink the run.
        val testsStaffable = activeRoles.any { role ->
            RoleAuthority.AuthorTests in role.authorities &&
                providerRegistry.canStaff(role.capabilitiesRequired, repository)
        }
        val withTestDesign = WorkflowDefinitionExpander.expand(
            if (testsStaffable) definition else definition.copy(testDesignPolicy = TestDesignPolicy.None),
            activeRoles,
            chosen,
        )
        val withSelectedInferenceTopology = ResourceAwareCompoundInferencePolicyResolver.resolve(
            definition = withTestDesign,
            roles = activeRoles,
            providerRegistry = providerRegistry,
            repository = repository,
            chosen = chosen,
        )
        val withCentralizedInference = CentralizedMixtureOfAgentsExpander.expand(
            withSelectedInferenceTopology,
            activeRoles,
            chosen,
        )
        val withSkeletonOfThought = SkeletonOfThoughtExpander.expand(
            withCentralizedInference,
            activeRoles,
            chosen,
        )
        val withCompoundInference = RefinementLadderExpander.expand(
            withSkeletonOfThought,
            activeRoles,
            chosen,
        )
        val withHostFiles = expandHostFileSteps(withCompoundInference, repository, rolesById)
        val originalIds = withHostFiles.tasks.mapTo(mutableSetOf()) { it.id }
        val prepared = buildList {
            for (task in withHostFiles.tasks) {
                val roleForTask = task.roleId?.let(rolesById::get)
                val executor = task.effectiveExecutor(roleForTask)
                if (executor !is TaskExecutor.RoleAgent || task.environmentPlanningPolicy == EnvironmentPlanningPolicy.NotRequired) {
                    add(task)
                    continue
                }

                val role = requireNotNull(rolesById[executor.roleId]) {
                    "Role ${executor.roleId.value} is not registered in the active swarm"
                }
                if (RoleAuthority.SelectEnvironment in role.authorities) {
                    add(task)
                    continue
                }

                val selectedProvider = providerRegistry.select(
                    ProviderSelectionRequest(
                        preferredProviderId = role.preferredProviderId,
                        requiredCapabilities = task.providerCapabilitiesFor(role),
                        constraints = task.providerConstraints,
                        repository = task.providerRepositoryFor(repository),
                        requiresToolFilter = task.usesHostFileContext,
                    ),
                )
                val providerRequiresPlanning = selectedProvider.capabilities().requiresEnvironmentPlanning
                val needsEpa = task.environmentPlanningPolicy == EnvironmentPlanningPolicy.Always ||
                    (task.environmentPlanningPolicy == EnvironmentPlanningPolicy.WhenProviderRequires && providerRequiresPlanning)

                if (!needsEpa) {
                    add(task)
                    continue
                }

                val environmentPlanner = activeRoles.preferredRole(
                    RoleAuthority.SelectEnvironment, BuiltInRoles.EpaRepresentative.id, "selecting execution environments", chosen,
                )
                val epaTaskId = TaskDefinitionId("${task.id.value}--environment-plan")
                require(epaTaskId !in originalIds) {
                    "Cannot inject environment-planning task because ${epaTaskId.value} already exists"
                }
                originalIds += epaTaskId

                add(
                    TaskDefinition(
                        id = epaTaskId,
                        name = "Environment plan: ${task.name}",
                        objective = "Determine the smallest safe reproducible execution environment for '${task.name}' using provider '${selectedProvider.id.value}', repository constraints, required tools, services, secrets, network access, isolation, and resource needs.",
                        roleId = environmentPlanner.id,
                        executor = TaskExecutor.RoleAgent(environmentPlanner.id),
                        dependsOn = task.dependsOn,
                        acceptanceCriteria = emptyList(),
                        requiredArtifacts = setOf(ArtifactKind.EnvironmentSpecification),
                        approvalPolicy = ApprovalPolicy.None,
                        retryPolicy = task.retryPolicy,
                        escalationPolicy = task.escalationPolicy,
                        providerConstraints = ProviderConstraints.RequireCapabilities(
                            setOf(AgentCapability.EnvironmentPlanning),
                        ),
                        environmentPlanningPolicy = EnvironmentPlanningPolicy.NotRequired,
                    ),
                )
                add(
                    task.copy(
                        dependsOn = task.dependsOn + epaTaskId,
                        environmentPlanningPolicy = EnvironmentPlanningPolicy.NotRequired,
                    ),
                )
            }
        }

        return withHostFiles.copy(tasks = prepared).also(WorkflowGraphValidator::requireValid)
    }
}
