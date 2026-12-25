package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.ScriptLanguage
import com.hereliesaz.geministrator.domain.ScriptRunner
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.mcp.QuickJsScriptSandbox
import com.hereliesaz.geministrator.mcp.ScriptBridge
import com.hereliesaz.geministrator.mcp.ScriptBridgeReply
import com.hereliesaz.geministrator.mcp.ScriptLimits
import com.hereliesaz.geministrator.mcp.ScriptRunResult
import com.hereliesaz.geministrator.mcp.ScriptSandboxRuntime
import com.hereliesaz.geministrator.workflow.AiveScriptResult
import com.hereliesaz.geministrator.workflow.AiveTaskEnvelope
import com.hereliesaz.geministrator.workflow.RoleSurfaceRuntimeRegistry
import com.hereliesaz.geministrator.workflow.TaskExecutorContext
import com.hereliesaz.geministrator.workflow.TaskExecutorExecution
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegration
import com.hereliesaz.geministrator.workflow.toAiveTaskEnvelope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Runs a role's `Script` / `LocalSandbox` JavaScript step on the desktop, the counterpart of
 * `AndroidJavaScriptExecutorIntegration`: the same script contract (a frozen `aive` task envelope in, a result
 * object with `status`, `message`, `output`, `artifacts` and `surfaceMutations` out, role surfaces resolved into the
 * envelope and mutations applied after a successful run, replay-keyed by task run and attempt), run in the QuickJS
 * WebAssembly sandbox that MCP code execution already uses ([QuickJsScriptSandbox]) in place of AndroidX's JavaScript
 * engine. The guest has no file, network, environment or process access.
 *
 * As on Android, a script that throws, or runs out of time, fails the dispatch (the workflow's retry policy decides
 * what happens next); a script that returns `{ status: "failed" }` fails the step without an exception.
 */
internal class DesktopJavaScriptExecutorIntegration(
    private val surfaceRuntime: RoleSurfaceRuntimeRegistry = RoleSurfaceRuntimeRegistry.Empty,
    private val sandbox: ScriptSandboxRuntime = QuickJsScriptSandbox(),
    private val limits: ScriptLimits = LOCAL_SCRIPT_LIMITS,
) : TaskExecutorIntegration {
    override val orchestrationToolId: String = "local-javascript"

    private val mutex = Mutex()
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    override fun supports(executor: TaskExecutor): Boolean =
        executor is TaskExecutor.Script &&
            executor.language == ScriptLanguage.JavaScript &&
            executor.runner is ScriptRunner.LocalSandbox

    override suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution = mutex.withLock {
        val executor = context.executor as? TaskExecutor.Script
            ?: error("Local JavaScript integration requires a script executor")
        require(executor.language == ScriptLanguage.JavaScript) {
            "Local sandbox currently supports JavaScript only"
        }
        require(executor.runner is ScriptRunner.LocalSandbox) {
            "Script is not configured for the local sandbox"
        }

        val resolvedSurfaces = surfaceRuntime.resolve(context.role?.surfaces.orEmpty())
        val envelope = json.encodeToString(
            AiveTaskEnvelope.serializer(),
            context.toAiveTaskEnvelope(resolvedSurfaces),
        )
        val envelopeLiteral = json.encodeToString(String.serializer(), envelope)
        // The sandbox runs the text as the body of a function and serializes what it returns; so the script's own
        // return value (or `{status:'completed'}` when it returns nothing) is the result.
        val body = buildString {
            append("const __aiveEnvelope=Object.freeze(JSON.parse(")
            append(envelopeLiteral)
            append("));")
            append("const __aiveResult=(function(aive){\n")
            append(executor.source)
            append("\n})(__aiveEnvelope);")
            // The sandbox would wait for a promise (MCP code execution needs that); a local step stays synchronous.
            append("if(__aiveResult&&typeof __aiveResult.then==='function'){throw new Error('Return a value, not a promise: a local script is synchronous.');}")
            append("return __aiveResult===undefined?{status:'completed'}:__aiveResult;")
        }

        when (val outcome = sandbox.run(body, limits, NoToolsBridge)) {
            is ScriptRunResult.Completed -> parseResult(outcome.valueJson, context)
            is ScriptRunResult.Failed -> error(
                buildString {
                    append("Local JavaScript failed: ").append(outcome.reason)
                    if (outcome.log.isNotBlank()) append(" (").append(outcome.log.trim()).append(')')
                },
            )
        }
    }

    override suspend fun reconcile(context: TaskExecutorContext): TaskExecutorExecution =
        TaskExecutorExecution(
            status = TaskRunStatus.Completed,
            externalRunId = context.taskRun.externalRunId,
            artifacts = context.taskRun.artifacts,
            progress = 1f,
            progressMessage = context.taskRun.progressMessage ?: "Local JavaScript completed",
        )

    private suspend fun parseResult(
        raw: String,
        context: TaskExecutorContext,
    ): TaskExecutorExecution {
        val result = runCatching {
            json.decodeFromString(AiveScriptResult.serializer(), raw)
        }.getOrElse {
            AiveScriptResult(
                status = "completed",
                output = raw.takeIf(String::isNotBlank),
            )
        }

        val artifacts = buildList {
            result.artifacts.forEachIndexed { index, artifact ->
                require(artifact.uri != null || artifact.textContent != null) {
                    "Script artifact ${artifact.label} must return uri or textContent"
                }
                add(
                    ArtifactRef(
                        id = ArtifactId(
                            "${context.taskRun.id.value}:script:${context.taskRun.attempt}:$index",
                        ),
                        kind = artifactKind(artifact.kind),
                        taskRunId = context.taskRun.id,
                        label = artifact.label,
                        uri = artifact.uri,
                        textContent = artifact.textContent,
                        mediaType = artifact.mediaType,
                        metadata = artifact.metadata,
                        createdAtEpochMillis = context.nowEpochMillis,
                    ),
                )
            }
            result.output
                ?.takeIf(String::isNotBlank)
                ?.let { output ->
                    add(
                        ArtifactRef(
                            id = ArtifactId(
                                "${context.taskRun.id.value}:script:${context.taskRun.attempt}:output",
                            ),
                            kind = ArtifactKind.CommandOutput,
                            taskRunId = context.taskRun.id,
                            label = "Script output",
                            textContent = output,
                            mediaType = "text/plain",
                            createdAtEpochMillis = context.nowEpochMillis,
                        ),
                    )
                }
        }
        val failed = result.status.equals("failed", ignoreCase = true) ||
            result.status.equals("error", ignoreCase = true)
        if (!failed && result.surfaceMutations.isNotEmpty()) {
            surfaceRuntime.apply(
                surfaces = context.role?.surfaces.orEmpty(),
                mutations = result.surfaceMutations,
                // Slices of one task may run on one device; each must apply its own mutations.
                executionKey = "local-js:${context.taskRun.id.value}:${context.taskRun.attempt}" +
                    context.slice?.let { ":slice${it.index}" }.orEmpty(),
            )
        }
        return TaskExecutorExecution(
            status = if (failed) TaskRunStatus.Failed else TaskRunStatus.Completed,
            externalRunId = "local-js:${context.taskRun.id.value}:${context.taskRun.attempt}",
            artifacts = artifacts,
            progress = if (failed) null else 1f,
            progressMessage = result.message ?: if (failed) "Local JavaScript failed" else "Local JavaScript completed",
        )
    }

    private fun artifactKind(raw: String): ArtifactKind =
        ArtifactKind.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
            ?: ArtifactKind.CommandOutput

    /** A local script reaches no tools: the sandbox's bridge exists, but offers nothing. */
    private object NoToolsBridge : ScriptBridge {
        override val toolNames: List<String> = emptyList()

        override suspend fun call(toolName: String, argumentsJson: String): ScriptBridgeReply =
            ScriptBridgeReply("No tool named $toolName is available to local scripts.", isError = true)
    }

    companion object {
        private const val LOCAL_SCRIPT_TIMEOUT_MILLIS = 30_000L

        /** The Android sandbox's 30 s wall-clock timeout, as both the computing and the total limit. */
        val LOCAL_SCRIPT_LIMITS = ScriptLimits(
            guestTimeMillis = LOCAL_SCRIPT_TIMEOUT_MILLIS,
            totalTimeMillis = LOCAL_SCRIPT_TIMEOUT_MILLIS,
        )
    }
}
