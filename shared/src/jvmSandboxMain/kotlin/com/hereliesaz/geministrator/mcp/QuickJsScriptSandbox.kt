package com.hereliesaz.geministrator.mcp

import io.roastedroot.quickjs4j.core.Builtins
import io.roastedroot.quickjs4j.core.Engine
import io.roastedroot.quickjs4j.core.JsonCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import run.endive.log.Logger
import run.endive.runtime.ByteArrayMemory
import run.endive.runtime.ByteBufferMemory
import run.endive.wasm.types.MemoryLimits
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * The script sandbox of the desktop and Android (docs/architecture/MCP_HOST.md, "Code execution"):
 * QuickJS compiled to WebAssembly (quickjs4j), run by Endive, the pure-JVM WebAssembly runtime
 * formerly called Chicory. No native code and no JNI. Both the guest's JavaScript and Endive's
 * translation of the WebAssembly to JVM bytecode happen without generating classes at run time
 * (quickjs4j ships the translated classes), which is why it also runs where only dex can be loaded.
 *
 * The guest gets WASI with stdout and stderr only (into a bounded buffer): no preopened
 * directories, no environment, no arguments, and WASI preview 1 has no sockets. Its one host
 * module with an effect is `aive`: `tool_names()`, `call(request)` and `call_all(requests)` (both
 * the [ScriptBridge]), `finish(value)` and `fail(reason)`.
 *
 * The script is the body of an async function. `tools.<name>(args)` is synchronous;
 * `tools.<name>.async(args)` returns a promise, and the calls queued before the guest next yields
 * are run side by side, at most [MAX_PARALLEL_CALLS] at once.
 *
 * Limits: linear memory is capped through the memory factory; guest time (excluding time waiting
 * in the bridge) and total time are watched, and the guest thread is interrupted when either
 * runs out — Endive's compiled code checks for interruption. Cancelling the caller interrupts it
 * too. Instruction metering (fuel) is not offered by Endive's compiled mode, so guest time stands
 * in for it.
 *
 * @param byteBufferMemory keep the guest's memory in a `ByteBuffer` rather than a `ByteArray` read
 * through `VarHandle`s. Android sets it (`androidScriptSandbox`): `VarHandle` is new there (API 33)
 * and little exercised. The limits are the same either way.
 */
class QuickJsScriptSandbox(private val byteBufferMemory: Boolean = false) : ScriptSandboxRuntime {
    override val description: String = "QuickJS (WebAssembly) on Endive"

    override suspend fun run(script: String, limits: ScriptLimits, bridge: ScriptBridge): ScriptRunResult {
        val clock = GuestClock()
        val stopped = AtomicReference<String?>(null)
        val done = CompletableDeferred<ScriptRunResult>()
        val guest = Thread(null, {
            val result = try {
                execute(script, limits, bridge, clock)
            } catch (failure: Throwable) {
                ScriptRunResult.Failed(failure.message ?: failure::class.java.simpleName)
            }
            done.complete(result)
        }, "aive-script-sandbox", GUEST_STACK_BYTES).apply { isDaemon = true }
        clock.start()
        guest.start()
        try {
            while (!done.isCompleted) {
                val reason = when {
                    clock.guestMillis() > limits.guestTimeMillis -> "it used more than ${limits.guestTimeMillis} ms of computing time"
                    clock.totalMillis() > limits.totalTimeMillis -> "it ran longer than ${limits.totalTimeMillis / 1000} s in all"
                    else -> null
                }
                if (reason != null) {
                    stopped.compareAndSet(null, reason)
                    guest.interrupt()
                    // The guest checks for interruption; if it does not end soon, give up on it.
                    val ended = withTimeoutOrNull(STOP_GRACE_MILLIS) { done.await() }
                    if (ended == null) return ScriptRunResult.Failed(reason, limitExceeded = true)
                    break
                }
                withTimeoutOrNull(WATCH_INTERVAL_MILLIS) { done.await() }
            }
        } catch (cancelled: CancellationException) {
            guest.interrupt()
            throw cancelled
        }
        val result = done.await()
        val stopReason = stopped.get()
        return if (stopReason != null) {
            ScriptRunResult.Failed(stopReason, limitExceeded = true, log = (result as? ScriptRunResult.Failed)?.log.orEmpty())
        } else {
            result
        }
    }

    private fun execute(script: String, limits: ScriptLimits, bridge: ScriptBridge, clock: GuestClock): ScriptRunResult {
        val log = BoundedOutput(limits.maxLogChars)
        val finished = AtomicReference<String?>(null)
        val thrown = AtomicReference<String?>(null)
        val builtins = Builtins.builder(MODULE)
            .addVoidToString("tool_names") { Json.encodeToString(ListSerializer(String.serializer()), bridge.toolNames) }
            .addStringToString("call") { request -> clock.inBridge { runBlocking { bridgeCall(bridge, request) } } }
            .addStringToString("call_all") { requests -> clock.inBridge { runBlocking { bridgeCallAll(bridge, requests) } } }
            .addStringToVoid("finish") { value -> finished.compareAndSet(null, value) }
            .addStringToVoid("fail") { reason -> thrown.compareAndSet(null, reason) }
            .build()
        val capPages = (limits.memoryBytes / WASM_PAGE_BYTES).toInt().coerceAtLeast(1)
        val failure = try {
            Engine.builder()
                .addBuiltins(builtins)
                // Both defaults are unfit for Android: the codec is found by ServiceLoader and needs
                // Jackson, and the logger uses java.lang.System.Logger, which Android does not have.
                .withJsonCodec(StringCodec)
                .withLogger(SilentLogger)
                .withMemoryFactory { requested ->
                    val maximum = minOf(requested.maximumPages(), capPages).coerceAtLeast(requested.initialPages())
                    val capped = MemoryLimits(requested.initialPages(), maximum)
                    if (byteBufferMemory) ByteBufferMemory(capped) else ByteArrayMemory(capped)
                }
                .withStdout(log)
                .withStderr(log)
                .build()
                .use { engine ->
                    val compiledAt = engine.compile(wrap(script))
                    val compiled = try {
                        engine.readCompiled(compiledAt)
                    } finally {
                        engine.free(compiledAt)
                    }
                    val loadedAt = engine.writeCompiled(compiled)
                    try {
                        engine.exec(loadedAt)
                    } finally {
                        engine.free(loadedAt)
                    }
                }
            null
        } catch (error: Throwable) {
            error
        }
        val value = finished.get()
        val rejected = thrown.get()
        return when {
            value != null && value.length > MAX_FINISH_CHARS ->
                ScriptRunResult.Failed("its result was larger than $MAX_FINISH_CHARS characters", limitExceeded = true)
            failure == null && rejected != null -> ScriptRunResult.Failed(
                reason = rejected,
                limitExceeded = rejected.contains("out of memory", ignoreCase = true),
                log = log.text(),
            )
            failure == null && value != null -> ScriptRunResult.Completed(value)
            failure == null -> ScriptRunResult.Failed(
                "the script ended without returning a value (does it await a promise that never settles?)",
                log = log.text(),
            )
            else -> {
                // The class name leads, so a failure of the engine itself can be told from a script's.
                val name = failure::class.java.simpleName
                val message = failure.message?.let { "$name: $it" } ?: name
                ScriptRunResult.Failed(
                    reason = message,
                    limitExceeded = message.contains("out of memory", ignoreCase = true),
                    log = log.text(),
                )
            }
        }
    }

    /**
     * The only values that cross the host functions are strings (and "no argument"), so kotlinx
     * serialization is enough and quickjs4j's Jackson codec is not shipped.
     */
    private object StringCodec : JsonCodec {
        override fun toJson(value: Any?, type: Class<*>): String =
            if (value == null) "null" else JsonPrimitive(value.toString()).toString()

        override fun fromJsonArray(json: String, types: List<Class<*>>): List<Any?> =
            (Json.parseToJsonElement(json) as JsonArray).map { (it as? JsonPrimitive)?.contentOrNull }
    }

    /** Endive's WASI messages have nowhere useful to go, and may quote guest data. */
    private object SilentLogger : Logger {
        override fun log(level: Logger.Level, msg: String, throwable: Throwable?) = Unit

        override fun isLoggable(level: Logger.Level): Boolean = false
    }

    /** Guest time is wall time minus time spent waiting in the bridge. */
    private class GuestClock {
        private var startedAt = 0L
        private val bridgeNanos = AtomicLong(0)
        private val bridgeSince = AtomicLong(0)

        fun start() {
            startedAt = System.nanoTime()
        }

        fun <T> inBridge(block: () -> T): T {
            val since = System.nanoTime()
            bridgeSince.set(since)
            try {
                return block()
            } finally {
                bridgeNanos.addAndGet(System.nanoTime() - since)
                bridgeSince.set(0)
            }
        }

        fun totalMillis(): Long = (System.nanoTime() - startedAt) / 1_000_000

        fun guestMillis(): Long {
            val now = System.nanoTime()
            val waiting = bridgeSince.get().let { if (it == 0L) 0L else now - it }
            return (now - startedAt - bridgeNanos.get() - waiting) / 1_000_000
        }
    }

    /** Keeps the first [maxChars] characters' worth of console output and drops the rest. */
    private class BoundedOutput(maxChars: Int) : ByteArrayOutputStream() {
        private val maxBytes = maxChars.coerceAtLeast(0) * 4

        @Synchronized
        override fun write(b: Int) {
            if (count < maxBytes) super.write(b)
        }

        @Synchronized
        override fun write(b: ByteArray, off: Int, len: Int) {
            val room = maxBytes - count
            if (room > 0) super.write(b, off, minOf(len, room))
        }

        /** Not `toString(charset)`: Android has that overload only from API 33. */
        @Synchronized
        fun text(): String = String(toByteArray(), Charsets.UTF_8)
    }

    companion object {
        private const val MODULE = "aive"
        private const val WASM_PAGE_BYTES = 65_536L
        private const val WATCH_INTERVAL_MILLIS = 25L
        private const val STOP_GRACE_MILLIS = 2_000L
        /**
         * The guest thread's stack. QuickJS recursion is Java recursion once translated, and a
         * thread's default stack on Android is about 1 MB.
         */
        private const val GUEST_STACK_BYTES = 8L * 1024 * 1024
        /** Far above any result the model is shown; bounds what is parsed afterwards. */
        private const val MAX_FINISH_CHARS = 1_000_000
        /** Calls of one batch that are in flight at once. */
        private const val MAX_PARALLEL_CALLS = 4
        /** Calls read from one batch; the rest are refused without reaching the bridge (which has its own limit). */
        private const val MAX_BATCH_CALLS = 64

        private suspend fun bridgeCall(bridge: ScriptBridge, request: String): String {
            val parsed = runCatching { Json.parseToJsonElement(request) as? JsonObject }.getOrNull()
            val name = (parsed?.get("name") as? JsonPrimitive)?.takeIf { it.isString }?.content
            val reply = if (parsed == null || name == null) {
                ScriptBridgeReply("Not run: malformed tool call.", isError = true)
            } else {
                bridge.call(name, parsed["arguments"]?.toString() ?: "{}")
            }
            return buildJsonObject { put(if (reply.isError) "error" else "text", reply.text) }.toString()
        }

        /** The replies to one batch of queued calls, one per request and in its order. */
        private suspend fun bridgeCallAll(bridge: ScriptBridge, requests: String): String {
            val batch = runCatching { Json.parseToJsonElement(requests) as? JsonArray }.getOrNull().orEmpty()
            val permits = Semaphore(MAX_PARALLEL_CALLS)
            val replies = coroutineScope {
                batch.take(MAX_BATCH_CALLS).map { element ->
                    async {
                        val request = (element as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
                        permits.withPermit { bridgeCall(bridge, request) }
                    }
                }.awaitAll()
            }
            val refused = buildJsonObject { put("error", "Not run: too many tool calls at once.") }.toString()
            val rest = List((batch.size - MAX_BATCH_CALLS).coerceAtLeast(0)) { refused }
            return (replies + rest).joinToString(",", prefix = "[", postfix = "]")
        }

        /**
         * The model's script is the body of a function given `tools`; its return value goes to
         * `aive.finish`. Escaping the wrapper changes nothing: the whole program is inside the guest.
         */
        internal fun wrap(script: String): String = buildString {
            append(
                """
                const tools = Object.create(null);
                const __aiveQueue = [];
                function __aiveFlush() {
                  const batch = __aiveQueue.splice(0, __aiveQueue.length);
                  const replies = JSON.parse($MODULE.call_all(JSON.stringify(batch.map(function (queued) { return queued.request; }))));
                  batch.forEach(function (queued, index) {
                    const reply = replies[index];
                    if (reply.error !== undefined) queued.reject(new Error(reply.error));
                    else queued.resolve(reply.text);
                  });
                }
                for (const name of JSON.parse($MODULE.tool_names())) {
                  const request = function (args) {
                    return JSON.stringify({ name: name, arguments: args === undefined ? {} : args });
                  };
                  const call = function (args) {
                    const reply = JSON.parse($MODULE.call(request(args)));
                    if (reply.error !== undefined) throw new Error(reply.error);
                    return reply.text;
                  };
                  call.async = function (args) {
                    return new Promise(function (resolve, reject) {
                      const made = request(args);
                      if (__aiveQueue.length === 0) Promise.resolve().then(__aiveFlush);
                      __aiveQueue.push({ request: made, resolve: resolve, reject: reject });
                    });
                  };
                  tools[name] = Object.freeze(call);
                }
                Object.freeze(tools);
                const __aiveMain = async function (tools) {
                """.trimIndent(),
            )
            append('\n').append(script).append('\n')
            append(
                """
                };
                __aiveMain(tools).then(function (value) {
                  const json = JSON.stringify(value === undefined ? null : value);
                  $MODULE.finish(json === undefined ? "null" : json);
                }).catch(function (error) {
                  $MODULE.fail(String(error));
                });
                """.trimIndent(),
            )
        }
    }
}
