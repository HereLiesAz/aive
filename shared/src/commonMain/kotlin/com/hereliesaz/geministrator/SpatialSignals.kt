package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.memory.MemoryEpisode
import com.hereliesaz.geministrator.memory.MemorySnapshot
import com.hereliesaz.geministrator.memory.WebNode

/*
 * What the spatial hive's light says, and what it is read from (docs/archive/hive-redesign.md, "Keeper ruling"). Every signal
 * here is a pure function of the run's own records, so light means something happened: a memory used, a delivery made,
 * a task finished. Presentation time (the clock the renderer passes in) only shapes how a real event looks; it never
 * creates one. Procedural morphology is still not evidence. The clocks and the lights these feed are Rust's (SpatialLiveSwarm.kt,
 * `aive_core::live`); what stays here are the readers of the run's own records, which take the domain types and run once per change.
 */

// ---- memory in use flips from its warm glow to blue ------------------------------------------------------------

/** A stored memory whose text a task's successful request carried (MemoryProvenance.kt), at the report's time. */
internal data class SporeUse(val task: TaskDefinitionId, val sporeId: String, val atEpochMillis: Long)

/** The web node for a recall address: "memory-node:<id>" is the node the Memory Web draws as "node:<id>". */
internal fun sporeIdOfAddress(address: String): String? =
    address.removePrefix("memory-node:").takeIf { it != address && it.isNotBlank() }?.let { "node:$it" }

/**
 * Tags, keywords, key phrases, summaries and every other kind alike: any carried node is activated. One use per node per
 * report, in time order. Replayed work, stale sessions and uninstrumented reports contribute nothing.
 */
internal fun memorySporeUses(run: WorkflowRun, reports: List<ProviderUsageRecorded>): List<SporeUse> =
    reports.filter { event ->
        val task = run.taskRuns[event.taskDefinitionId]
        event.workflowRunId == run.id && task != null && event.providerId == task.assignedProviderId &&
            event.providerRunId == task.providerRunId && task.status != TaskRunStatus.Ready &&
            event.tokensAvoided == 0L && event.deliveredMemoryAddresses != null
    }.flatMap { event ->
        event.deliveredMemoryAddresses.orEmpty().mapNotNull(::sporeIdOfAddress)
            .distinct().map { SporeUse(event.taskDefinitionId, it, event.occurredAtEpochMillis) }
    }.sortedWith(compareBy({ it.atEpochMillis }, { it.sporeId }, { it.task.value }))

// ---- communication pulses --------------------------------------------------------------------------------------

/** [from]'s output reached [to]'s successful request: a real delivery, directed toward whom it is said to. */
internal data class TransferPulse(val from: TaskDefinitionId, val to: TaskDefinitionId, val atEpochMillis: Long)

/**
 * Each producer-to-consumer path with a recorded delivery (the evidence Echo and trophic support read), at the first
 * report that carried the producer's artifact. Unknown delivery is no pulse.
 */
internal fun transferPulses(run: WorkflowRun, reports: List<ProviderUsageRecorded>): List<TransferPulse> {
    val definition = run.definitionSnapshot ?: return emptyList()
    val deliveries = reportedArtifactDeliveries(run, reports)
    return definition.tasks.flatMap { consumer ->
        val target = run.taskRuns[consumer.id] ?: return@flatMap emptyList()
        consumer.dependsOn.mapNotNull { sourceId ->
            if (artifactDelivered(run, sourceId, consumer.id, deliveries) != true) return@mapNotNull null
            val artifacts = run.taskRuns.getValue(sourceId).artifacts.map { it.id.value }.toSet()
            val at = reports.asSequence().filter { event ->
                event.workflowRunId == run.id && event.taskDefinitionId == consumer.id &&
                    event.providerId == target.assignedProviderId && event.providerRunId == target.providerRunId &&
                    event.tokensAvoided == 0L && event.deliveredArtifactIds.orEmpty().any { it in artifacts }
            }.minOfOrNull { it.occurredAtEpochMillis } ?: return@mapNotNull null
            TransferPulse(sourceId, consumer.id, at)
        }
    }.sortedWith(compareBy({ it.atEpochMillis }, { it.from.value }, { it.to.value }))
}

/** Where a finished task's context stands in the memory layer. */
internal enum class ContextParse {
    /** No episode of its own is banked: nothing of it is being parsed into memory (or none has been banked yet). */
    Unbanked,

    /** At least one of its episodes is still queued for consolidation: its context is not all parsed. */
    Parsing,

    /** Its episodes are banked and none is queued: all its context has been parsed into memory. */
    Parsed,
}

/** The episodes a memory snapshot still has queued for consolidation: `MemorySnapshot.queue`'s episode ids. */
internal fun queuedEpisodeIds(snapshot: MemorySnapshot): Set<String> = snapshot.queue.mapTo(mutableSetOf()) { it.episodeId.value }

/**
 * Whether all of [taskRun]'s context has been parsed into memory: its own episodes (linked by the episode's task run)
 * exist and none is still in [queuedEpisodes]. A task with no banked episode is [ContextParse.Unbanked], so a creature
 * whose memory is not yet banked does not pulse waiting for nothing.
 */
internal fun contextParse(taskRun: TaskRun, episodes: List<MemoryEpisode>, queuedEpisodes: Set<String>): ContextParse {
    val own = episodes.filter { it.taskRunId == taskRun.id.value }
    if (own.isEmpty()) return ContextParse.Unbanked
    return if (own.any { it.id.value in queuedEpisodes }) ContextParse.Parsing else ContextParse.Parsed
}

// ---- completion: the light bursts and the spores are released ----------------------------------------------------

/** A task finished; [spores] are the web nodes made from its own work, for the tardigrades to collect. */
internal data class CompletionBurst(val task: TaskDefinitionId, val atEpochMillis: Long, val spores: Set<String>)

/**
 * The spores a task releases: memories whose recorded sources include one of its own episodes, and those episodes'
 * nodes. Linked through the episode's task run, never by time or proximity. No episodes means none released.
 */
internal fun releasedSpores(taskRun: TaskRun, episodes: List<MemoryEpisode>, nodes: List<WebNode>): Set<String> {
    val own = episodes.filter { it.taskRunId == taskRun.id.value }.mapTo(mutableSetOf()) { it.id.value }
    if (own.isEmpty()) return emptySet()
    return nodes.filter { node -> node.id.removePrefix("episode:").let { it != node.id && it in own } ||
        // A node lists each source as "<episode id> (<session id>)" when the episode is known, else the bare id.
        node.sources.any { source -> own.any { source == it || source.startsWith("$it (") } } }.mapTo(linkedSetOf()) { it.id }
}

/**
 * One burst per completed task, once all its context has been parsed, so the spores released are all of them and the
 * count is right. A task whose episodes are still queued ([queuedEpisodes]) has no burst yet and keeps pulsing
 * (`aive_core::live::pulse_rate_hz`). The burst is at the later of the journal's completion time and the moment the last of its spores
 * was recorded (the memory layer's ingest time), so it never precedes its spores. A task with no banked episode bursts
 * at completion with none. A task with no completion event has no burst.
 */
internal fun completionBursts(
    run: WorkflowRun, events: List<WorkflowEvent>, episodes: List<MemoryEpisode>, nodes: List<WebNode>,
    queuedEpisodes: Set<String> = emptySet(),
): List<CompletionBurst> = events.filterIsInstance<TaskCompleted>().filter { it.workflowRunId == run.id }.mapNotNull { event ->
    val task = run.taskRuns[event.taskDefinitionId]?.takeIf { it.status == TaskRunStatus.Completed } ?: return@mapNotNull null
    if (contextParse(task, episodes, queuedEpisodes) == ContextParse.Parsing) return@mapNotNull null
    val released = releasedSpores(task, episodes, nodes)
    val parsedAt = nodes.filter { it.id in released }.maxOfOrNull { it.createdAtEpochMillis } ?: 0L
    CompletionBurst(event.taskDefinitionId, maxOf(event.occurredAtEpochMillis, parsedAt), released)
}.distinctBy { it.task }.sortedWith(compareBy({ it.atEpochMillis }, { it.task.value }))
