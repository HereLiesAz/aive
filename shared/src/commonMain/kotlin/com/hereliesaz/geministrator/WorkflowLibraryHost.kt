package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.workflow.CodingWorkflowSuite
import com.hereliesaz.geministrator.workflow.CreativeWorkflowSuite
import com.hereliesaz.geministrator.workflow.schedule.WorkflowSchedule
import com.hereliesaz.geministrator.workflow.schedule.HiveVetting
import com.hereliesaz.geministrator.workflow.schedule.ScheduleVetting
import com.hereliesaz.geministrator.workflow.schedule.WorkflowScheduleStore
import androidx.compose.runtime.staticCompositionLocalOf
import com.hereliesaz.geministrator.azphalt.AuthoredWorkflowStore
import com.hereliesaz.geministrator.azphalt.AzphaltStoreService
import com.hereliesaz.geministrator.azphalt.SettingsAuthoredWorkflowStore
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.resolveRoleCollection
import com.hereliesaz.geministrator.persistence.WorkflowPersistence
import com.hereliesaz.geministrator.workflow.WorkflowComposer
import com.hereliesaz.geministrator.workflow.WorkflowCompositionService

enum class WorkflowLibraryOrigin {
    Installed,
    Authored,
    Role,
}

/** The swarm library's entry key for the role [roleId] (the entry that carries the "Train a specialist" control). */
internal fun roleLibraryKey(roleId: String): String = "role:$roleId"

data class WorkflowLibraryEntry(
    val key: String,
    val definition: WorkflowDefinition,
    val origin: WorkflowLibraryOrigin,
    val packageId: String? = null,
    val role: RoleDefinition? = null,
)

/**
 * [builtIn] with each hive replaced by the keeper's own copy of it where there is one: a stored definition
 * of the same id that the keeper authored (the coding suite, once added, is theirs to edit). A stored
 * definition that is only the record of a launch is not authored and never replaces the app's own.
 */
internal fun preferAuthored(
    builtIn: List<WorkflowDefinition>,
    stored: List<WorkflowDefinition>,
    authored: Set<WorkflowDefinitionId>,
): List<WorkflowDefinition> {
    val own = stored.filter { it.id in authored }.associateBy { it.id }
    return builtIn.map { own[it.id] ?: it }
}

class WorkflowLibraryHost(
    private val persistence: WorkflowPersistence,
    private val storeService: AzphaltStoreService?,
    private val authoredStore: AuthoredWorkflowStore = SettingsAuthoredWorkflowStore(),
    private val launchWorkflow: suspend (WorkflowDefinition, List<RoleDefinition>, String?, com.hereliesaz.geministrator.domain.RepositoryRef?) -> Unit,
    private val onPackagesChanged: () -> Unit,
    private val onWorkflowCreated: suspend (WorkflowDefinition) -> Unit = {},
    /** Told of every authored save, so a hive that is running can take edits to creatures it has not started. */
    private val onDefinitionSaved: suspend (WorkflowDefinition) -> Unit = {},
) {
    private val composition = WorkflowCompositionService(persistence)

    /** Local Keeper conversation controls; no remote surface has these callbacks. */
    internal var collectiveChat: (suspend (String, String, Long) -> com.hereliesaz.geministrator.queen.CollectiveConversation)? = null
    internal var collectiveHistory: (suspend () -> List<com.hereliesaz.geministrator.queen.CollectiveConversation>)? = null
    internal var collectiveNew: (suspend () -> com.hereliesaz.geministrator.queen.CollectiveConversation)? = null
    internal var collectiveDelete: (suspend (String) -> Unit)? = null
    internal var collectiveAutomaticEvidence: (suspend (String, Boolean) -> com.hereliesaz.geministrator.queen.CollectiveConversation?)? = null
    internal var collectiveBackgroundEvidence: (suspend (String, Boolean) -> com.hereliesaz.geministrator.queen.CollectiveConversation?)? = null
    internal var collectiveBackgroundRevision: kotlinx.coroutines.flow.StateFlow<Long>? = null
    internal var collectiveImportHistory: (suspend (String) -> Int?)? = null
    internal var evidenceLedger: (() -> com.hereliesaz.geministrator.queen.CollectiveEvidenceLedger?)? = null
    internal var collectiveProfiles: (suspend () -> List<com.hereliesaz.geministrator.queen.SpecialistProfile>)? = null

    internal var peerMailbox: (() -> com.hereliesaz.geministrator.workflow.PeerMailbox?)? = null

    internal suspend fun peerRoutes() = peerMailbox?.invoke()?.routes().orEmpty()

    /** Local inspection only; never expose receipt bodies or cross-project evidence. */
    internal suspend fun peerCollaborationEvidence(project: String, run: String, provider: String):
        List<com.hereliesaz.geministrator.workflow.PeerCollaborationEvidence> {
        val existing = persistence.runs.get(com.hereliesaz.geministrator.domain.WorkflowRunId(run)) ?: return emptyList()
        if (existing.projectId.value != project || persistence.projects.get(existing.projectId) == null) return emptyList()
        return peerMailbox?.invoke()?.collaborationEvidence(project, run, provider).orEmpty()
    }

    /** Check both persisted runs belong to the named project, and roles still exist. */
    internal suspend fun grantPeerRoute(route: com.hereliesaz.geministrator.workflow.PeerRoute): Boolean {
        val source = persistence.runs.get(com.hereliesaz.geministrator.domain.WorkflowRunId(route.sourceRun)) ?: return false
        val target = persistence.runs.get(com.hereliesaz.geministrator.domain.WorkflowRunId(route.targetRun)) ?: return false
        if (source.projectId.value != route.project || target.projectId != source.projectId ||
            persistence.projects.get(source.projectId) == null) return false
        val roles = installedRoles()
        val provider = com.hereliesaz.geministrator.domain.AgentProviderId(route.provider)
        if (listOf(route.sourceRole, route.targetRole).any { id ->
                roles.singleOrNull { it.id.value == id }?.let {
                    com.hereliesaz.geministrator.workflow.peerRoleIsEligible(it, provider)
                } != true
            }) return false
        return peerMailbox?.invoke()?.grant(route) == true
    }

    internal suspend fun revokePeerRoute(route: com.hereliesaz.geministrator.workflow.PeerRoute) {
        checkNotNull(peerMailbox?.invoke()) { "Peer mailbox unavailable" }.revoke(route)
    }

    /**
     * Asks the linked keeper to draft a swarm from a prompt (SwarmDraft.kt); null where no planner
     * is linked. It only proposes: it launches nothing and touches no repository.
     */
    internal var swarmDrafter: (suspend (String) -> SwarmDraftResult)? = null

    /**
     * Starts a training swarm for a role and a few domain words (ApplicationRuntimeTraining.kt); null where there is no live runtime.
     * The specialist is only ever offered to the keeper in Messages and adopted on the keeper's approval.
     */
    internal var specialistTrainer: (suspend (roleId: String, domain: String) -> Boolean)? = null

    suspend fun entries(): List<WorkflowLibraryEntry> {
        val installedPackages = storeService?.installed().orEmpty()
        val packageByDefinition = buildMap<String, String> {
            installedPackages
                .filter { it.kind == "workflow" }
                .forEach { pkg -> pkg.workflowDefinitionIds.forEach { put(it, pkg.packageId) } }
        }
        val authoredIds = authoredStore.all()
        val definitionsById = persistence.definitions.all().associateBy { it.id }

        val installedEntries = packageByDefinition.mapNotNull { (id, packageId) ->
            definitionsById[WorkflowDefinitionId(id)]?.let { definition ->
                WorkflowLibraryEntry(
                    key = "installed:$packageId:$id",
                    definition = definition,
                    origin = WorkflowLibraryOrigin.Installed,
                    packageId = packageId,
                )
            }
        }
        val authoredEntries = authoredIds.mapNotNull { id ->
            definitionsById[id]?.let { definition ->
                WorkflowLibraryEntry(
                    key = "authored:${id.value}",
                    definition = definition,
                    origin = WorkflowLibraryOrigin.Authored,
                )
            }
        }
        val roleEntries = resolveRoleCollection(persistence.roles.all())
            .filter(RoleDefinition::enabled)
            .map { role ->
                WorkflowLibraryEntry(
                    key = roleLibraryKey(role.id.value),
                    definition = WorkflowComposer.roleAsWorkflow(role),
                    origin = WorkflowLibraryOrigin.Role,
                    packageId = installedPackages.firstOrNull { pkg -> pkg.roles.any { it.id == role.id } }?.packageId,
                    role = role,
                )
            }

        return (installedEntries + authoredEntries + roleEntries)
            .distinctBy(WorkflowLibraryEntry::key)
            .sortedWith(
                compareBy<WorkflowLibraryEntry>(
                    { it.origin.ordinal },
                    { it.definition.name.lowercase() },
                    { it.definition.id.value },
                ),
            )
    }

    suspend fun installedRoles(): List<RoleDefinition> =
        resolveRoleCollection(persistence.roles.all())
            .filter(RoleDefinition::enabled)
            .sortedBy { it.name.lowercase() }

    suspend fun saveAuthored(definition: WorkflowDefinition): WorkflowDefinition {
        val wasAuthored = definition.id in authoredStore.all()
        val saved = composition.save(ensureQueen(definition))
        authoredStore.add(saved.id)
        if (!wasAuthored) onWorkflowCreated(saved)
        onDefinitionSaved(saved)
        return saved
    }

    /**
     * Adds a habit's proposed tasks to a workflow the keeper authored, after the tasks nothing else
     * waits on, behind an approval task where [com.hereliesaz.geministrator.workflow.HabitApproval] says the habit asks.
     * An installed workflow is not changed. Saved only if the result is a valid graph; throws otherwise.
     */
    suspend fun addProposedTasks(id: WorkflowDefinitionId, tasks: List<com.hereliesaz.geministrator.domain.TaskDefinition>): WorkflowDefinition {
        require(id in authoredStore.all()) { "Only a workflow you authored can take added tasks" }
        val definition = requireNotNull(persistence.definitions.get(id)) { "Workflow ${id.value} was not found" }
        val waitedOn = definition.tasks.flatMap { it.dependsOn }.toSet()
        val tails = definition.tasks.map { it.id }.filter { it !in waitedOn }.toSet()
        val fresh = composition.withFreshIds(definition, tasks)
        return saveAuthored(composition.addProposedTasks(definition, fresh, connectFrom = tails, unasked = com.hereliesaz.geministrator.workflow.HabitApproval().unasked(fresh)))
    }

    /**
     * What a schedule needs to know about the hive it names as it is now: its fingerprint, and why it may never be scheduled (it
     * spends money), or null when the hive is not on this device. One answer for the ticker and for the Schedules screen.
     */
    suspend fun scheduleVetting(workflowId: String): HiveVetting? {
        val definitions = persistence.definitions
        val definition = definitions.get(WorkflowDefinitionId(workflowId)) ?: return null
        return ScheduleVetting.vet(definition, definitions.all().associateBy { it.id })
    }

    /**
     * Adds the coding suite ([CodingWorkflowSuite]) to this device's hives, each as one you authored and
     * can edit. A hive already on the device is left as it is, so your edits survive; each of the
     * suite's scheduled hives also gets a schedule, off until you turn it on. Returns how many hives
     * were added.
     */
    suspend fun installCodingSuite(schedules: WorkflowScheduleStore, nowEpochMillis: Long): Int {
        val present = persistence.definitions.all().map { it.id }.toSet()
        var added = 0
        for (entry in CodingWorkflowSuite.all()) {
            if (entry.definition.id !in present) {
                saveAuthored(entry.definition)
                added += 1
            }
            val suggestion = entry.schedule ?: continue
            val id = "schedule-${entry.definition.id.value}"
            val vetting = scheduleVetting(entry.definition.id.value)
            // A hive that spends money is never scheduled, whatever suggested it.
            if (vetting?.refusal == null && schedules.all().none { it.id == id }) {
                schedules.put(
                    WorkflowSchedule(
                        id = id,
                        workflowId = entry.definition.id.value,
                        name = entry.definition.name,
                        objective = suggestion.objective,
                        cadence = suggestion.cadence,
                        enabled = false,
                        withEvidence = suggestion.withEvidence,
                        createdAtEpochMillis = nowEpochMillis,
                        definitionFingerprint = vetting?.fingerprint,
                    ),
                )
            }
        }
        return added
    }

    /**
     * Adds the creative hives ([CreativeWorkflowSuite]: the short film) the same way [installCodingSuite]
     * adds the coding ones: each as a hive you authored and can edit, one already on the device left as it
     * is. None is scheduled, because they spend money. Returns how many hives were added.
     */
    suspend fun installCreativeSuite(): Int {
        val present = persistence.definitions.all().map { it.id }.toSet()
        var added = 0
        for (entry in CreativeWorkflowSuite.all()) {
            if (entry.definition.id !in present) {
                saveAuthored(entry.definition)
                added += 1
            }
        }
        return added
    }

    suspend fun saveAuthoredAs(
        definition: WorkflowDefinition,
        id: WorkflowDefinitionId,
        name: String,
    ): WorkflowDefinition {
        require(id.value.isNotBlank()) { "Workflow id is required" }
        require(name.isNotBlank()) { "Workflow name is required" }
        val installedIds = storeService?.installed().orEmpty()
            .filter { it.kind == "workflow" }
            .flatMap { it.workflowDefinitionIds }
            .toSet()
        require(id.value !in installedIds) { "Cannot overwrite an installed workflow definition" }
        val wasAuthored = id in authoredStore.all()
        val saved = composition.saveAs(ensureQueen(definition), id, name.trim())
        authoredStore.add(saved.id)
        if (!wasAuthored) onWorkflowCreated(saved)
        return saved
    }

    /**
     * Copy-only authoring. Keep the exact validated step graph and do not notify the live-definition
     * edit hook or the launch callback. New IDs cannot overwrite the source or a pre-existing copy.
     */
    internal suspend fun forkAuthored(
        definition: WorkflowDefinition,
        name: String,
        /** Hives the copy runs inside itself that are only in the editor so far: each is saved under an ID of its own, and the copy names that one. */
        inside: List<WorkflowDefinition> = emptyList(),
    ): WorkflowDefinition {
        require(name.isNotBlank()) { "Workflow name is required" }
        // Refused before anything is written, so a copy that does not hold leaves none of its inner hives behind.
        composition.validated(definition)
        inside.forEach { composition.validated(it) }
        val pending = inside.associateBy { it.id }
        val kept = mutableMapOf<WorkflowDefinitionId, WorkflowDefinitionId>()
        suspend fun withInside(hive: WorkflowDefinition, above: Set<WorkflowDefinitionId>): WorkflowDefinition {
            for (id in hive.nestedHives()) {
                val child = pending[id] ?: continue
                if (id in kept || persistence.definitions.get(id) != null) continue
                require(id !in above) { "Hive ${id.value} runs inside itself" }
                val saved = composition.saveAs(withInside(child, above + id), freshCopyId(id), child.name)
                authoredStore.add(saved.id)
                onWorkflowCreated(saved)
                kept[id] = saved.id
            }
            return hive.renamingNested(kept)
        }
        val saved = composition.saveAs(withInside(definition, emptySet()), freshCopyId(definition.id), name.trim())
        authoredStore.add(saved.id)
        onWorkflowCreated(saved)
        return saved
    }

    private suspend fun freshCopyId(source: WorkflowDefinitionId): WorkflowDefinitionId {
        var id: WorkflowDefinitionId
        do {
            val suffix = kotlin.random.Random.nextBytes(16).joinToString("") {
                (it.toInt() and 0xff).toString(16).padStart(2, '0')
            }
            id = WorkflowDefinitionId("hive-copy-$suffix")
        } while (id == source || persistence.definitions.get(id) != null)
        return id
    }

    /** What a hive copy can be composed from: [own] (the hives that can be started by name), the installed ones and the fragments packages export. */
    internal suspend fun components(own: List<WorkflowDefinition>): List<com.hereliesaz.geministrator.azphalt.WorkflowCompositionComponent> =
        com.hereliesaz.geministrator.azphalt.AzphaltCompositionLibrary(persistence, ownHives = { own }) { storeService?.installed().orEmpty() }.components()

    suspend fun removeAuthored(id: WorkflowDefinitionId) {
        authoredStore.remove(id)
    }

    /** Whether the hive [id] may be deleted now; see [hiveDeleteVerdict]. Reads only. */
    internal suspend fun hiveDeleteVerdict(id: WorkflowDefinitionId): HiveDeleteVerdict {
        val runs = persistence.projects.all().flatMap { persistence.runs.byProject(it.id) }
        val packageIds = storeService?.installed().orEmpty()
            .filter { it.kind == "workflow" }
            .flatMap { it.workflowDefinitionIds }
            .toSet()
        return hiveDeleteVerdict(id, persistence.definitions.all(), runs, packageIds)
    }

    /**
     * Deletes the one hive [id], re-checking the guard first. Removes its definition and its place in
     * the authored list, and its remembered creature positions; no run, event, memory, role,
     * repository or other hive is touched. Returns the verdict; the hive is gone only when Allowed.
     */
    internal suspend fun deleteHive(id: WorkflowDefinitionId): HiveDeleteVerdict {
        val verdict = hiveDeleteVerdict(id)
        if (verdict is HiveDeleteVerdict.Allowed) {
            persistence.definitions.delete(id)
            authoredStore.remove(id)
            runCatching { SettingsTerrariumLayoutStore.createDefault().clear(id) }
        }
        return verdict
    }

    /** Starts the training swarm for [roleId] and [domain]; false when it cannot start. */
    suspend fun trainSpecialist(roleId: String, domain: String): Boolean = specialistTrainer?.invoke(roleId, domain) ?: false

    /** [repository] null keeps the current project's repository. */
    suspend fun run(
        definition: WorkflowDefinition,
        objective: String? = null,
        repository: com.hereliesaz.geministrator.domain.RepositoryRef? = null,
        /** True for a swarm; false only for a single role launched on its own from the library. */
        requireQueen: Boolean = true,
    ) {
        // Every swarm has a queen (D16): one without her is given her before it starts, never refused.
        @Suppress("NAME_SHADOWING")
        val definition = if (requireQueen) ensureQueen(definition) else definition
        composition.validated(definition)
        val neededRoleIds = buildSet {
            definition.tasks.forEach { task ->
                task.roleId?.let(::add)
                (task.executor as? com.hereliesaz.geministrator.domain.TaskExecutor.RoleAgent)
                    ?.roleId
                    ?.let(::add)
            }
        }
        val packageRoles = storeService?.installed().orEmpty()
            .asSequence()
            .filter { it.kind == "workflow" && definition.id.value in it.workflowDefinitionIds }
            .flatMap { it.roles.asSequence() }
            .filter { it.id in neededRoleIds }
            .distinctBy(RoleDefinition::id)
            .toList()
        launchWorkflow(definition, packageRoles, objective?.trim()?.takeIf(String::isNotEmpty), repository)
    }

    fun packagesChanged() = onPackagesChanged()
}

val LocalWorkflowLibraryHost = staticCompositionLocalOf<WorkflowLibraryHost?> { null }
