package com.hereliesaz.geministrator

import com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationshipKind
import com.hereliesaz.conveyance.h2g2.H2g2WorkflowState
import com.hereliesaz.geministrator.chat.CHAT_POST_SERVICE
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.AntagonistStage
import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.BlockingReason
import com.hereliesaz.geministrator.domain.EscalationPolicy
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RetryPolicy
import com.hereliesaz.geministrator.domain.RetryReason
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.StepEffect
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskContract
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TemplateRef
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.EventChain
import com.hereliesaz.geministrator.memory.ModelTextEmbedder
import com.hereliesaz.geministrator.memory.WebGroup
import com.hereliesaz.geministrator.vector.BuiltInTextEmbedder
import com.hereliesaz.geministrator.workflow.FailureDecision
import com.hereliesaz.geministrator.workflow.FailureEntry
import com.hereliesaz.geministrator.workflow.WorkflowGraphValidator
import com.hereliesaz.geministrator.workflow.WorkflowRunFactory
import com.hereliesaz.geministrator.workflow.WorkflowValidationError
import com.hereliesaz.geministrator.workflow.cancelledRunViewInKotlin
import com.hereliesaz.geministrator.workflow.deriveWorkflowStatusInKotlin
import com.hereliesaz.geministrator.workflow.downstreamOfInKotlin
import com.hereliesaz.geministrator.workflow.failureStepInKotlin
import com.hereliesaz.geministrator.workflow.retryBackoffMillisInKotlin
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.runBlocking

/**
 * Where the Rust parity fixtures come from. Each `jvm_<name>_fixture.txt` in `rust/crates/aive-core/tests/data` (and, for the
 * embedders, `rust/crates/aive-memory/tests/data`) holds cases: inputs, and what Kotlin answers them. The Rust tests `jvm_<name>_parity.rs` read the file; this class reads the same inputs, asks the Kotlin rule that is
 * still in the app, and holds the file to the answer. Floats may differ by the tolerance of docs/RUST-FLOAT-PARITY.md, everything else not at all.
 *
 * With `AIVE_WRITE_RUST_FIXTURES=1` in the environment it writes the answers into the files instead of checking them. A line that already
 * agrees is left as it is, so only what Kotlin answers differently changes. To add a case, add its input lines and run it that way. The answers
 * are never taken from Rust (docs/RUST-DE-JAVA.md). A fixture whose Kotlin is gone is not here: it is frozen.
 */
class RustFixtureTest {
    private val core = File("../rust/crates/aive-core/tests/data")
    private val memory = File("../rust/crates/aive-memory/tests/data")
    private val writing = System.getenv("AIVE_WRITE_RUST_FIXTURES") == "1"

    // A made line is its words. A Float is written as its raw bits and compared as a number; every other word is compared as text. A word that
    // is a list is its pieces, one after the other.

    private fun text(row: List<Any>): String = row.joinToString(" ", transform = ::word)

    private fun word(made: Any): String = when (made) {
        is Float -> made.toRawBits().toString()
        is List<*> -> made.joinToString("") { word(checkNotNull(it)) }
        else -> made.toString()
    }

    private fun near(kept: Float, made: Float): Boolean =
        (kept.isNaN() && made.isNaN()) || kept == made || abs(kept - made) <= 2e-5f * maxOf(abs(kept), 1f)

    private fun agrees(kept: String, row: List<Any>): Boolean {
        val words = kept.split(' ')
        return words.size == row.size && words.indices.all { i ->
            when (val made = row[i]) {
                is Float -> words[i].toIntOrNull()?.let { near(Float.fromBits(it), made) } == true
                is List<*> -> agreesInPieces(words[i], made)
                else -> words[i] == made.toString()
            }
        }
    }

    private fun agreesInPieces(kept: String, pieces: List<*>): Boolean {
        var at = 0
        for (piece in pieces) {
            val from = at
            if (piece is Float) {
                while (at < kept.length && (kept[at] == '-' || kept[at].isDigit())) at++
                if (kept.substring(from, at).toIntOrNull()?.let { near(Float.fromBits(it), piece) } != true) return false
            } else {
                at += piece.toString().length
                if (!kept.startsWith(piece.toString(), from)) return false
            }
        }
        return at == kept.length
    }

    private fun hold(name: String, directory: File = core, answer: (List<String>) -> List<List<Any>>) {
        val file = File(directory, "jvm_${name}_fixture.txt")
        assertTrue(file.isFile, "no fixture at ${file.absolutePath}")
        val kept = file.readLines()
        val made = answer(kept)
        assertTrue(made.isNotEmpty(), "$name has no cases")
        if (writing) {
            file.writeText(made.withIndex().joinToString("\n", postfix = "\n") { (i, row) -> kept.getOrNull(i)?.takeIf { agrees(it, row) } ?: text(row) })
            return
        }
        for (i in 0 until minOf(kept.size, made.size)) {
            if (!agrees(kept[i], made[i])) fail("$name line ${i + 1}: the file has \"${kept[i].take(600)}\", Kotlin answers \"${text(made[i]).take(600)}\"")
        }
        assertEquals(kept.size, made.size, "$name: lines")
    }

    /** A fixture of one case a line, `<input> = <answer>`. */
    private fun holdLines(name: String, answer: (String) -> String) = hold(name) { lines ->
        lines.map { line -> line.substringBefore(" = ").let { input -> "$input = ${answer(input)}".split(' ') } }
    }

    private fun echo(line: String): List<Any> = line.split(' ')
    private fun float(word: String) = Float.fromBits(word.toInt())
    private fun point(words: List<String>, at: Int) = SpatialPoint(float(words[at]), float(words[at + 1]), float(words[at + 2]))
    private fun SpatialPoint.floats(): List<Any> = listOf(x, y, z)
    private fun words(csv: String, by: Char = ','): List<String> = if (csv == "-") emptyList() else csv.split(by)
    private fun csv(items: Collection<String>): String = if (items.isEmpty()) "-" else items.joinToString(",")
    /** Text as `h` and the hex of its UTF-8 bytes. */
    private fun unhex(word: String): String = word.removePrefix("h").chunked(2).map { it.toInt(16).toByte() }.toByteArray().decodeToString()
    private fun codePoints(hex: List<String>): String = hex.joinToString("") { String(Character.toChars(it.toInt(16))) }

        private fun task(id: String, dependsOn: List<String> = emptyList(), condition: TaskCondition = TaskCondition.Always, executor: TaskExecutor? = null) =
        TaskDefinition(
            id = TaskDefinitionId(id), name = id, objective = id, roleId = RoleDefinitionId("role"), dependsOn = dependsOn.map { TaskDefinitionId(it) }.toSet(),
            condition = condition, executor = executor,
        )

    private fun taskRun(id: String, status: String, code: String = "-") = TaskRun(
        id = TaskRunId(id), taskDefinitionId = TaskDefinitionId(id), status = TaskRunStatus.valueOf(status), assignedRoleId = null,
        blockingReason = if (code == "-") null else BlockingReason(code, "m"),
    )

    private fun definition(tasks: List<TaskDefinition>) = WorkflowDefinition(WorkflowDefinitionId("wf"), "wf", tasks = tasks)

    private fun run(status: String, taskRuns: List<TaskRun>) = WorkflowRun(
        id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
        status = WorkflowRunStatus.valueOf(status), taskRuns = taskRuns.associateBy { it.taskDefinitionId }, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
    )

    private fun condition(kind: String, target: String): TaskCondition = when (kind) {
        "always" -> TaskCondition.Always
        "any" -> TaskCondition.OnAnyOutcome(TaskDefinitionId(target))
        "fail" -> TaskCondition.OnFailure(TaskDefinitionId(target))
        else -> error("no condition $kind")
    }

    // ---- the workflow's rules ----

    /** `<attempt> <seed as hex code points, comma separated | -> = <millis>` */
    @Test
    fun backoff() = holdLines("backoff") { input ->
        val (attempt, seed) = input.split(' ')
        retryBackoffMillisInKotlin(attempt.toInt(), codePoints(words(seed))).toString()
    }

    /** `<runStatus> <taskStatus,taskStatus|-> = <same | the tasks' statuses afterwards>` */
    @Test
    fun cancel() = holdLines("cancel") { input ->
        val (status, tasks) = input.split(' ')
        val before = run(status, words(tasks).mapIndexed { i, it -> taskRun("t$i", it) })
        val after = cancelledRunViewInKotlin(before, 99L)
        if (after === before) "same" else csv(after.taskRuns.values.map { it.status.name })
    }

    /** `<payloads, each as hex code points joined by '.' ("_" when empty), separated by ',' | -> = <count> <tip>` */
    @Test
    fun chain() = holdLines("chain") { input ->
        val tip = EventChain.foldInKotlin(words(input).map { if (it == "_") "" else codePoints(it.split('.')) })
        "${tip.count} ${tip.tip}"
    }

    /** `<failed> <id>:<dep,dep|-> <id>:<deps> ... = <id,id,...|->` */
    @Test
    fun downstream() = holdLines("downstream") { input ->
        val parts = input.split(' ')
        val tasks = parts.drop(1).map { task(it.substringBefore(':'), words(it.substringAfter(':'))) }
        csv(downstreamOfInKotlin(definition(tasks), TaskDefinitionId(parts[0])).map { it.value })
    }

    /** `<runStatus> <taskStatus>:<code|->,... | - = <derived runStatus>` */
    @Test
    fun status() = holdLines("status") { input ->
        val (status, tasks) = input.split(' ')
        deriveWorkflowStatusInKotlin(run(status, words(tasks).mapIndexed { i, it -> taskRun("t$i", it.substringBefore(':'), it.substringAfter(':')) })).name
    }

    /**
     * `<reason> <retryOn,..|-> <max>[+ctx] <F|H|R:role> <optional> <allowRetry> <allowReassign> <attempt> <failedProviders> <held> <now> <runId> <tasks> = <result>`,
     * where `<tasks>` is `id:status:always:dep+dep|-` joined by commas, the first being the failing task, and the result is `ERR from>to` or
     * `decision;entries;taskStatus;attempt;retryNotBefore|-;keepContext;runStatus|-;cancelled,..|-`.
     */
    @Test
    fun failure() = holdLines("failure") { input ->
        val t = input.split(' ')
        val specs = t[12].split(',').map { it.split(':') }
        val failing = specs.first()[0]
        val tasks = specs.map { (name, _, always, deps) ->
            val made = task(name, words(deps, '+'), if (always == "1") TaskCondition.Always else TaskCondition.OnAnyOutcome(TaskDefinitionId(failing)))
            if (name != failing) made else made.copy(
                retryPolicy = RetryPolicy(
                    maxAttempts = t[2].removeSuffix("+ctx").toInt(), retryOn = words(t[1]).map { RetryReason.valueOf(it) }.toSet(),
                    includeFailureContext = t[2].endsWith("+ctx"),
                ),
                escalationPolicy = when (t[3]) {
                    "F" -> EscalationPolicy.FailWorkflow
                    "H" -> EscalationPolicy.RequireHumanDecision
                    else -> EscalationPolicy.Reassign(RoleDefinitionId(t[3].removePrefix("R:")))
                },
                optional = t[4] == "1",
            )
        }
        val runs = specs.map { (name, status) ->
            val made = taskRun(name, status)
            if (name != failing) made else made.copy(
                id = TaskRunId(t[11]), attempt = t[7].toInt(), failedProviders = List(t[8].toInt()) { AgentProviderId("p$it") }, heldAttempts = t[9].toInt(),
            )
        }
        try {
            val step = failureStepInKotlin(
                definition(tasks), run("Running", runs), TaskDefinitionId(failing), RetryReason.valueOf(t[0]), t[10].toLong(), allowRetry = t[5] == "1", allowReassign = t[6] == "1",
            )
            val decision = when (val it = step.decision) {
                is FailureDecision.Retry -> "Retry"
                FailureDecision.FailWorkflow -> "Fail"
                FailureDecision.RequireHumanDecision -> "Human"
                is FailureDecision.Reassign -> "Reassign:${it.roleId.value}"
            }
            val entries = step.entries.joinToString(",") {
                when (it) {
                    is FailureEntry.RetryScheduled -> "R${it.nextAttempt}@${it.delayMillis}"
                    FailureEntry.HumanDecisionRequired -> "H"
                    is FailureEntry.TaskEscalated -> it.reassignedRoleId?.let { role -> "E:${role.value}" } ?: "E"
                    FailureEntry.TaskFailed -> "F"
                    FailureEntry.WorkflowFailed -> "W"
                    is FailureEntry.TaskCancelled -> "C:${it.taskId.value}"
                }
            }
            listOf(
                decision, entries, step.taskStatus.name, step.attempt.toString(), step.retryNotBefore?.toString() ?: "-", if (step.keepFailureContext) "1" else "0",
                step.runStatus?.name ?: "-", csv(step.cancelled.map { it.value }),
            ).joinToString(";")
        } catch (refused: IllegalArgumentException) {
            "ERR " + refused.message.orEmpty().removePrefix("Illegal task transition: ").replace(" -> ", ">")
        }
    }

    /**
     * `C <tasks>`, a line for each task, then a line for each blocked task its dependencies can still move:
     * `T <id> <status|-> <code|-> <undecided> <def> <deps,|-> <always|any|fail> <target|-> <humanApproval>` and
     * `S <id> <waiting|met|metgranted|unreachable>`. The status is "-" for a task the run has no TaskRun for; def is 0 for one the definition does not have.
     */
    @Test
    fun readiness() = hold("readiness") { lines ->
        cases(lines) { t ->
            val tasks = t.filter { it[5] == "1" }.map {
                task(it[1], words(it[6]), condition(it[7], it[8]), if (it[9] == "1") TaskExecutor.HumanApproval() else null)
            }
            val runs = t.filter { it[2] != "-" }.map { taskRun(it[1], it[2], it[3]) }
            val undecided = t.filter { it[4] == "1" }.map { TaskDefinitionId(it[1]) }.toSet()
            WorkflowRunFactory.settleInKotlin(definition(tasks), run("Running", runs), undecided).map { (task, settled) ->
                val answer = when {
                    settled.met -> if (settled.grantedApprovalAncestor) "metgranted" else "met"
                    settled.unreachable -> "unreachable"
                    else -> "waiting"
                }
                listOf("S", task.value, answer)
            }
        }
    }

    /**
     * `C <tasks>`, a line for each task, then a line for each problem, in order:
     * `T <id> <deps,|-> <always|any|fail> <target|-> <hasExecutorOrRole> <humanApproval> <effectful> <planGate> <other|repo|chat> <port=from,|->` and
     * `E <kind> <task> <other|->` (`E Cycle <id,id,...> -`). A literal input's source is "_". A task has one executor, so a human approval is
     * never also "repo" or "chat", and each of the three is an executor.
     */
    @Test
    fun graph() = hold("graph") { lines ->
        cases(lines) { t ->
            val tasks = t.map {
                val human = it[6] == "1"
                require(it[9] == "other" || !human) { "a task has one executor: $it" }
                require(it[5] == "1" || (it[9] == "other" && !human)) { "an approval, a repository operation and a chat post are executors: $it" }
                task(it[1], words(it[2]), condition(it[3], it[4])).copy(
                    roleId = if (it[5] == "1") RoleDefinitionId("role") else null,
                    executor = when {
                        human -> TaskExecutor.HumanApproval()
                        it[9] == "repo" -> TaskExecutor.RepositoryOperation("push")
                        it[9] == "chat" -> TaskExecutor.ExternalService(CHAT_POST_SERVICE, "post")
                        else -> null
                    },
                    approvalPolicy = if (it[8] == "1") ApprovalPolicy.HumanApproval else ApprovalPolicy.None,
                    contract = TaskContract(
                        template = TemplateRef("t", 1),
                        inputs = words(it[10]).associate { bound ->
                            val from = bound.substringAfter('=')
                            bound.substringBefore('=') to (if (from == "_") "literal" else "@$from.out")
                        },
                        effects = setOf(if (it[7] == "1") StepEffect.WritesRepositoryBranch else StepEffect.ReadsConnectedSource),
                    ),
                )
            }
            WorkflowGraphValidator.validateInKotlin(definition(tasks)).map { problem ->
                when (problem) {
                    is WorkflowValidationError.DuplicateTaskId -> listOf("E", "DuplicateTaskId", problem.taskId.value, "-")
                    is WorkflowValidationError.MissingDependency -> listOf("E", "MissingDependency", problem.taskId.value, problem.missingDependencyId.value)
                    is WorkflowValidationError.MissingConditionTarget -> listOf("E", "MissingConditionTarget", problem.taskId.value, problem.missingTargetId.value)
                    is WorkflowValidationError.MissingExecutor -> listOf("E", "MissingExecutor", problem.taskId.value, "-")
                    is WorkflowValidationError.MissingRepositoryMutationApproval -> listOf("E", "MissingRepositoryMutationApproval", problem.taskId.value, "-")
                    is WorkflowValidationError.MissingStepApproval -> listOf("E", "MissingStepApproval", problem.taskId.value, "-")
                    is WorkflowValidationError.UnboundContractInput -> listOf("E", "UnboundContractInput", problem.taskId.value, problem.port)
                    is WorkflowValidationError.MismatchedContractInput -> error("no case names a template with typed ports: $problem")
                    is WorkflowValidationError.SelfDependency -> listOf("E", "SelfDependency", problem.taskId.value, "-")
                    is WorkflowValidationError.Cycle -> listOf("E", "Cycle", problem.taskIds.joinToString(",") { it.value }, "-")
                }
            }
        }
    }

    /** The cases of a fixture written `C <tasks>` and that many `T` lines, with whatever lines [answer] makes after them. */
    private fun cases(lines: List<String>, answer: (List<List<String>>) -> List<List<Any>>): List<List<Any>> = buildList {
        lines.forEachIndexed { at, line ->
            if (!line.startsWith("C ")) return@forEachIndexed
            val tasks = lines.subList(at + 1, at + 1 + line.removePrefix("C ").toInt())
            require(tasks.all { it.startsWith("T ") }) { "line ${at + 1} counts other tasks than follow it" }
            add(echo(line))
            tasks.forEach { add(echo(it)) }
            addAll(answer(tasks.map { it.split(' ') }))
        }
    }

    // ---- the world's geometry ----

    /** `N <seed> <noise f32 bits>` and `T <arg f32 bits> <sin f64 bits> <cos f64 bits>`, from StrictMath, which is the same on every JVM. */
    @Test
    fun trig() = hold("trig") { lines ->
        lines.map { line ->
            val t = line.split(' ')
            if (t[0] == "N") {
                val x = StrictMath.sin(t[1].toInt() * 999.0) * 43758.5453
                listOf("N", t[1], (x - StrictMath.floor(x)).toFloat().toRawBits())
            } else {
                val at = float(t[1]).toDouble()
                listOf("T", t[1], StrictMath.sin(at).toRawBits(), StrictMath.cos(at).toRawBits())
            }
        }
    }

    /** `H <seed> <from x y z f32 bits> <to x y z bits> <count> <count * 3 point bits>` */
    @Test
    fun hypha() = hold("hypha") { lines ->
        lines.map { line ->
            val t = line.split(' ')
            val points = spatialHyphaPoints(t[1].toInt(), point(t, 2), point(t, 5))
            t.take(8) + listOf(points.size) + points.flatMap { it.floats() }
        }
    }

    private fun exclusions(t: List<String>, count: Int, from: Int) = List(count) { point(t, from + it * 3) }

    /** `L <launchSeed> <exclusion count> <count * 3 f32 bits> <cell count>`, then `C <id> <x y z bits> <size bits>` for each cell. */
    @Test
    fun substrate() = hold("substrate") { lines ->
        lines.filter { it.startsWith("L ") }.flatMap { line ->
            val t = line.split(' ')
            val excluded = t[2].toInt()
            val cells = substrateLayoutInKotlin(exclusions(t, excluded, 3), t[1].toInt())
            listOf(t.take(3 + excluded * 3) + listOf(cells.size)) + cells.map { listOf("C", it.id) + it.position.floats() + it.size }
        }
    }

    /**
     * `D <launchSeed> <quality 0..2> <exclusion count> <count * 3 f32 bits> <cell count>`, then `C <id> <x y z size bits> <hue>` for each cell;
     * `B <launchSeed> <quality> <disc count>`, then `O <x y z radius bits> <hue> <glow bits>` for each disc.
     */
    @Test
    fun substrateDeep() = hold("substrate_deep") { lines ->
        lines.filter { it.startsWith("D ") || it.startsWith("B ") }.flatMap { line ->
            val t = line.split(' ')
            val seed = t[1].toInt()
            val quality = SpatialQuality.entries[t[2].toInt()]
            if (t[0] == "D") {
                val excluded = t[3].toInt()
                val cells = substrateDeepLayoutInKotlin(exclusions(t, excluded, 4), seed, quality)
                listOf(t.take(4 + excluded * 3) + listOf(cells.size)) + cells.map { listOf("C", it.id) + it.position.floats() + listOf(it.size, it.hue) }
            } else {
                val discs = substrateBokehInKotlin(quality, seed)
                listOf(t.take(3) + listOf(discs.size)) + discs.map { listOf("O") + it.position.floats() + listOf(it.radius, it.hue, it.glow) }
            }
        }
    }

    private fun builder(keepEvery: Int) = SpatialMeshBuilder(SpatialQuality.Balanced).apply {
        detail = SpatialDetail.entries[keepEvery - 1]
        check(this.keepEvery == keepEvery)
    }

    private fun sampled(vertices: Int, stride: Int): Int = (vertices + stride - 1) / stride

    /** `V <index> <16 float bits>` for every [stride]th of the [count] vertices that start at vertex [from]. */
    private fun samples(floats: FloatArray, from: Int, count: Int, stride: Int): List<List<Any>> = (0 until count step stride).map { index ->
        listOf<Any>("V", index) + List(SPATIAL_VERTEX_FLOATS) { floats[(from + index) * SPATIAL_VERTEX_FLOATS + it] }
    }

    /**
     * `K <case> <keepEvery> <cord count> <vertex count> <sampled count>`, then `C <kind> <startsAtTail> <blur bits> <width bits> <point count> <3 * count point bits>`
     * for each cord, then every 37th vertex.
     */
    @Test
    fun cords() = hold("cords") { lines ->
        buildList {
            lines.forEachIndexed { at, line ->
                if (!line.startsWith("K ")) return@forEachIndexed
                val t = line.split(' ')
                val given = lines.subList(at + 1, at + 1 + t[3].toInt())
                val builder = builder(t[2].toInt())
                given.forEach { cord ->
                    val c = cord.split(' ')
                    require(c[0] == "C") { "line ${at + 1} counts other cords than follow it" }
                    builder.cord(SpatialRenderCord(exclusions(c, c[5].toInt(), 6), float(c[4]), c[1], float(c[3]), startsAtTail = c[2] == "1"))
                }
                val vertices = builder.vertexCount()
                add(t.take(4) + listOf(vertices, sampled(vertices, 37)))
                given.forEach { add(echo(it)) }
                addAll(samples(builder.finish(), 0, vertices, 37))
            }
        }
    }

    private fun body(t: List<String>, form: String, state: String = "", radius: Float = float(t[5])) =
        SpatialRenderBody("body", point(t, 2), t[1].toInt(), form, state, 0f, radius, float(t[6]))

    /** `<tag> <seed> <x y z bits> <radius bits> <blur bits> <flag> <keepEvery> <vertex count> <sampled count>`, then the sampled vertices. */
    private fun holdSolid(name: String, tag: String, stride: Int, body: (List<String>) -> SpatialRenderBody) = hold(name) { lines ->
        lines.filter { it.startsWith("$tag ") }.flatMap { line ->
            val t = line.split(' ')
            val builder = builder(t[8].toInt())
            builder.organismInKotlin(body(t))
            val vertices = builder.vertexCount()
            listOf(t.take(9) + listOf(vertices, sampled(vertices, stride))) + samples(builder.finish(), 0, vertices, stride)
        }
    }

    /**
     * `<tag> <seed> <x y z bits> <radius bits> <blur bits> <keepEvery> <opaque count> <translucent count> <opaque sampled> <translucent sampled>`, then
     * the sampled opaque vertices and the sampled translucent ones.
     */
    private fun holdLayered(name: String, tag: String, stride: Int, body: (Int, List<String>) -> SpatialRenderBody) = hold(name) { lines ->
        lines.filter { it.startsWith("$tag ") }.withIndex().flatMap { (case, line) ->
            val t = line.split(' ')
            val builder = builder(t[7].toInt())
            builder.organismInKotlin(body(case, t))
            val opaque = builder.vertexCount()
            val glass = builder.glassVertexCount()
            val floats = builder.finish()
            listOf(t.take(8) + listOf(opaque, glass, sampled(opaque, stride), sampled(glass, stride))) +
                samples(floats, 0, opaque, stride) + samples(floats, opaque, glass, stride)
        }
    }

    /** The flag is whether the clerk is collecting. */
    @Test
    fun tardigrade() = holdSolid("tardigrade", "T", 211) { t ->
        body(t, TARDIGRADE_FORM, (if (t[7] == "1") ClerkState.Collecting else ClerkState.Patrolling).name)
    }

    @Test
    fun marker() = holdSolid("marker", "M", 17) { t -> body(t, SELECTION_MARKER_FORM) }

    @Test
    fun queen() = holdLayered("queen", "Q", 53) { _, t -> body(t, SpatialForm.Nucleus.name) }

    /** A released bead and a blue one by turns, a tenth of the radius the line gives. */
    @Test
    fun spore() = holdLayered("spore", "S", 7) { case, t -> body(t, if (case % 2 == 0) RELEASED_SPORE_FORM else BLUE_BEAD_FORM, radius = float(t[5]) * .1f) }

    // ---- the render frame ----

    private val linkKinds = listOf("Burrowed", "Attacked", "ConditionalFailure", "ConditionalAny", "Transfer", "Dependency")

    /**
     * `F <bodies> <connections> <branches> <spores> <associations> <maxSpores> <maxAssociations> <focus 0|1> <fx fy fz bits> <workflowId>`, the input
     * lines, `=`, the answer's lines, `end`. Ids have no spaces ("-" is none).
     *
     * - `B <id> <form> <x y z bits> <seed> <growth bits> <genome 0|1> <bodySeed> <arborSeed> <tailSeed>`, the nucleus first
     * - `C <from> <to> <knot 0|1|2> <active 0|1>`; `T <from> <to> <burrowed 0|1>` (the attacked tissue); `P <from> <to>` (the previewed tether)
     * - `R <id> <fromOrganism> <fromBranch> <toOrganism> <toBranch>`; `S <id> <weight bits> <x y z bits>`; `L <id> <from> <to> <weight bits> <lazy 0|1> <6 bits>`
     * - `ob <source> <radius bits>`; `os <source> <seed> <radius bits>`; `cb <source>`; `sub <seed>`
     * - `cl <source> <kind> <width bits> <startsAtTail 0|1> <count> <count * 3 bits>`; `cm <source> <width bits> <hypha 0|1> <6 bits> <seed>`
     */
    @Test
    fun frame() = hold("frame") { lines ->
        buildList {
            lines.forEachIndexed { at, line ->
                if (!line.startsWith("F ")) return@forEachIndexed
                val given = lines.subList(at + 1, lines.size).takeWhile { it != "=" }
                add(echo(line))
                given.forEach { add(echo(it)) }
                add(listOf("="))
                addAll(frameOf(line.split(' '), given.map { it.split(' ') }))
                add(listOf("end"))
            }
        }
    }

    /** The numbers of a vector, with commas between them, as the pieces of one word. */
    private fun pieces(vector: FloatArray): List<Any> = vector.flatMapIndexed { i, it -> if (i == 0) listOf<Any>(it) else listOf<Any>(",", it) }

    /** `I EMB <dimension> <concepts 0|1> <text>`, then `O <id> <version> <vector>`. */
    @Test
    fun embedder() = hold("memory_embedder", memory) { lines ->
        // Any concepts do, so long as the Rust test makes the same ones: these come from the word's hash.
        val concepts = { word: String -> word.hashCode().let { hash -> IntArray(hash and 3) { (hash ushr (3 + 5 * it)) % 50 } } }
        buildList {
            for (line in lines) {
                if (line.startsWith("O ")) continue
                add(echo(line))
                if (!line.startsWith("I EMB ")) continue
                val (dimension, withConcepts, text) = line.removePrefix("I EMB ").split(' ')
                val embedder = BuiltInTextEmbedder(dimension.toInt(), if (withConcepts == "1") concepts else null)
                add(listOf("O", embedder.id, embedder.version, pieces(embedder.embedOne(if (text == "-") "" else unhex(text)))))
            }
        }
    }

    /**
     * `S <R|N> <step>;<step>;...`, a step being what the model does and the texts it is asked for (`ok<width>`, `count`: one vector too few,
     * `width`: one number more at each call, `throw`); `R` tries a failed model again at the next call, `N` not for an hour. Then
     * `O <id>/<version>/<dimension>/<whether the model answers>/<times it was asked>/<vector>|<vector>...` for each step.
     */
    @Test
    fun modelEmbedder() = hold("memory_model_embedder", memory) { lines ->
        buildList {
            for (line in lines) {
                if (line.startsWith("O ")) continue
                add(echo(line))
                if (line.startsWith("S ")) add(listOf("O", modelEmbedderAnswers(line)))
            }
        }
    }

    private fun modelEmbedderAnswers(line: String): List<Any> = runBlocking {
        val (_, retry, steps) = line.split(' ')
        var mode = ""
        var calls = 0
        var widthUses = 0
        val embedder = ModelTextEmbedder(
            modelId = "m1",
            embedModel = { asked ->
                calls++
                check(mode != "throw") { "model down" }
                val width = if (mode == "width") 8 + widthUses++ else mode.removePrefix("ok").toIntOrNull() ?: 8
                asked.dropLast(if (mode == "count") 1 else 0).map { text -> List(width) { ((text.hashCode() * 31 + it) % 17 - 8) / 4f } }
            },
            fallback = BuiltInTextEmbedder(64),
            retryAfter = if (retry == "R") Duration.ZERO else 1.hours,
        )
        steps.split(';').flatMapIndexed { i, step ->
            mode = step.substringBefore(':')
            val before = calls
            val vectors = embedder.embed(words(step.substringAfter(':')).map(::unhex))
            val head = "${embedder.id}/${embedder.version}/${embedder.dimension}/${embedder.usingModel}/${calls - before}/"
            val answers = vectors.flatMapIndexed { k, it -> (if (k == 0) emptyList() else listOf<Any>("|")) + if (it.isEmpty()) listOf<Any>("e") else pieces(it) }
            listOf<Any>(if (i == 0) head else ";$head") + answers.ifEmpty { listOf<Any>("-") }
        }
    }

    private fun frameOf(head: List<String>, given: List<List<String>>): List<List<Any>> {
        fun of(tag: String) = given.filter { it[0] == tag }
        fun orNull(word: String) = word.takeIf { it != "-" }
        val bodies = of("B").map {
            SpatialCreature(
                it[1], it[1], null, point(it, 3), it[6].toInt(), H2g2WorkflowState.Pending, SpatialForm.entries[it[2].toInt()], float(it[7]),
                if (it[8] == "1") SpatialAgentGenome(0, it[9].toInt(), it[10].toInt(), it[11].toInt(), SpatialCellSignal.Excitatory, null) else null,
            )
        }
        val connections = of("C").map {
            SpatialConnection(
                it[1], it[2], H2g2TerrariumRelationshipKind.entries.first(), it[4] == "1",
                listOf(null, TerrariumKnot.OnFailure.name, TerrariumKnot.OnAnyOutcome.name)[it[3].toInt()],
            )
        }
        val attacked = of("T").firstOrNull()?.let { SpatialAttackedTissue(it[1], it[2], if (it[3] == "1") AntagonistStage.Assessing else AntagonistStage.Auditing) }
        val preview = of("P").firstOrNull()?.let { it[1] to it[2] }
        // Each branch, spore and association has a point or a list of points of its own, by which its place in the input is told from what the frame draws.
        val branches = of("R").mapIndexed { i, it ->
            val here = SpatialPoint(i.toFloat(), 0f, 0f)
            SpatialTissueBranch(
                it[1].toLong(), SpatialTissueAnchor(here, orNull(it[2]), orNull(it[3])?.toLong()), SpatialTissueAnchor(here, orNull(it[4]), orNull(it[5])?.toLong()),
                SpatialGrowthStyle.Neural, listOf(here, here),
            )
        }
        val spores = of("S").map { SpatialSpore(it[1], WebGroup.Phrase, "note", float(it[2]), point(it, 3)) }
        val associations = of("L").map {
            val a = point(it, 6)
            val b = point(it, 9)
            SpatialAssociation(it[1], it[2], it[3], "near", float(it[4]), if (it[5] == "1") lazyHyphaPoints(it[1], a, b) else listOf(a, b))
        }
        val scene = SpatialHiveScene("run", head[12], bodies.first(), bodies.drop(1), connections, SpatialMemoryProjection(spores, associations), attacked)
        val made = spatialFramePartsInKotlin(scene, branches, preview, if (head[8] == "1") point(head, 9) else null) { all, links, focus ->
            drawnMemoryInKotlin(all, links, focus, maxSpores = head[6].toInt(), maxAssociations = head[7].toInt())
        }
        // The frame's cords are the branches', then the connections' whose two ends are there, in order, then the memory's.
        val known = bodies.map { it.id }.toSet()
        val drawnConnections = connections.withIndex().filter { (_, it) -> it.from in known && it.to in known }.map { it.index }.iterator()
        return buildList {
            made.radii.forEachIndexed { i, radius -> add(listOf("ob", i, radius)) }
            made.spores.forEach { drawn -> add(listOf("os", spores.indexOfFirst { it.position === drawn.position }, drawn.seed, drawn.radius)) }
            for (cord in made.cords) when (cord.kind) {
                SpatialGrowthStyle.Neural.name -> add(listOf("cb", branches.indexOfFirst { it.points === cord.points }))
                "Memory" -> {
                    val strand = cord.hypha
                    val ends: List<Any> = if (strand == null) List(8) { 0 } else listOf<Any>(1) + strand.from.floats() + strand.to.floats() + strand.seed
                    add(listOf<Any>("cm", associations.indexOfFirst { it.points === cord.points }, cord.width) + ends)
                }
                else -> add(
                    listOf<Any>("cl", drawnConnections.next(), linkKinds.indexOf(cord.kind), cord.width, if (cord.startsAtTail) 1 else 0, cord.points.size) +
                        cord.points.flatMap { it.floats() },
                )
            }
            add(listOf("sub", made.substrateSeed))
        }
    }
}
