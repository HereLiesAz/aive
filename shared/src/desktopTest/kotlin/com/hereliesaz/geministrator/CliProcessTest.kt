package com.hereliesaz.geministrator

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import uniffi.aive_ffi.NativeRuntime

/** The real runner, against small shell scripts standing in for a CLI. Skipped where there is no `sh`. */
class CliProcessTest {
    private fun withScript(body: String, block: (File, File) -> Unit) {
        if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) return
        val dir = createTempDirectory("aive-cli-proc-").toFile()
        try {
            val script = File(dir, "fake-cli").apply {
                writeText("#!/bin/sh\n$body\n")
                setExecutable(true)
            }
            block(dir, script)
        } finally {
            dir.deleteRecursively()
        }
    }

    private suspend fun run(script: File, dir: File, env: Map<String, String> = mapOf("PATH" to "/usr/bin:/bin"), stdin: String? = null, timeout: Long = 20_000, lines: MutableList<String> = mutableListOf()) =
        ProcessCliRunner.run(listOf(script.absolutePath), dir, env, stdin, timeout) { lines += it }

    @Test
    fun itPipesThePromptInReadsStdoutByLineAndKeepsTheTailOfStderrAndTheExitCode() = withScript(
        "cat\necho \"after\"\necho \"to-stderr\" >&2\nexit 3",
    ) { dir, script ->
        val lines = mutableListOf<String>()
        val result = runBlocking { run(script, dir, stdin = "first\nsecond\n", lines = lines) }
        assertEquals(listOf("first", "second", "after"), lines)
        assertEquals(3, result.exitCode)
        assertTrue("to-stderr" in result.stderrTail)
        assertEquals(false, result.timedOut)
    }

    @Test
    fun theEnvironmentIsExactlyWhatWasGivenNothingInherited() = withScript(
        "echo \"FOO=\${FOO-unset}\"\necho \"HOME=\${HOME-unset}\"\necho \"SECRET=\${AIVE_TEST_SECRET-unset}\"",
    ) { dir, script ->
        val lines = mutableListOf<String>()
        runBlocking { run(script, dir, env = mapOf("PATH" to "/usr/bin:/bin", "FOO" to "bar"), lines = lines) }
        assertEquals(listOf("FOO=bar", "HOME=unset", "SECRET=unset"), lines)
    }

    @Test
    fun aRunPastItsTimeoutIsEndedWithItsWholeProcessTreeAndSaidSo() = withScript("sleep 60 &\nwait") { dir, script ->
        val started = System.currentTimeMillis()
        val result = runBlocking { run(script, dir, timeout = 600) }
        assertTrue(result.timedOut)
        assertTrue(System.currentTimeMillis() - started < 15_000, "it did not wait out the sleep")
    }

    @Test
    fun cancellingTheCallerEndsTheProcessPromptly() = withScript("echo started\nsleep 120") { dir, script ->
        runBlocking {
            val up = CompletableDeferred<Unit>()
            val job = launch(Dispatchers.IO) { ProcessCliRunner.run(listOf(script.absolutePath), dir, mapOf("PATH" to "/usr/bin:/bin"), null, 120_000) { up.complete(Unit) } }
            withTimeout(20_000) { up.await() }
            val started = System.currentTimeMillis()
            withTimeout(15_000) { job.cancelAndJoin() }
            assertTrue(System.currentTimeMillis() - started < 10_000)
        }
    }

    @Test
    fun aConsumerThatFallsBehindHoldsTheCliInsteadOfTheOutputPilingUpInMemory() = withScript(
        "i=0\nwhile [ \$i -lt 30000 ]; do echo 0123456789012345678901234567890123456789012345678901234567890123456789; i=\$((i+1)); done\ntouch finished",
    ) { dir, script ->
        val finished = File(dir, "finished")
        var finishedWhileBlocked = false
        runBlocking {
            val result = async(Dispatchers.IO) {
                var first = true
                ProcessCliRunner.run(listOf(script.absolutePath), dir, mapOf("PATH" to "/usr/bin:/bin"), null, 60_000) {
                    if (first) {
                        first = false
                        // The consumer stalls on the first line while the CLI writes 2 MB.
                        delay(1_500)
                        finishedWhileBlocked = finished.exists()
                    }
                }
            }
            result.await()
        }
        // Before: the reader drained the pipe into an unbounded queue, so the CLI finished while nobody had read a line.
        assertEquals(false, finishedWhileBlocked)
        assertTrue(finished.exists(), "and it does finish once the consumer catches up")
    }

    @Test
    fun aSlowConsumerGetsEveryLineInOrderEvenWhenTheOutputIsLong() = withScript(
        "i=0\nwhile [ \$i -lt 3000 ]; do echo line-\$i; i=\$((i+1)); done",
    ) { dir, script ->
        val lines = mutableListOf<String>()
        val result = runBlocking {
            ProcessCliRunner.run(listOf(script.absolutePath), dir, mapOf("PATH" to "/usr/bin:/bin"), null, 60_000) {
                kotlinx.coroutines.yield()
                lines += it
            }
        }
        assertEquals(0, result.exitCode)
        assertEquals(3000, lines.size)
        assertEquals("line-0", lines.first())
        assertEquals("line-2999", lines.last())
    }

    @Test
    fun aProgramThatCannotStartIsAFailureNotAnException() = withScript("exit 0") { dir, _ ->
        val result = runBlocking { ProcessCliRunner.run(listOf(File(dir, "missing").absolutePath), dir, emptyMap(), null, 5_000) {} }
        assertTrue(result.startFailure != null && result.exitCode == -1)
    }

    @Test
    fun aVeryLongLineIsCutAndTheRestOfTheOutputIsStillRead() = withScript(
        "head -c 200000 /dev/zero | tr '\\\\0' 'x'\necho\necho tail",
    ) { dir, script ->
        val lines = mutableListOf<String>()
        runBlocking { run(script, dir, lines = lines) }
        assertEquals(64_000, lines.first().length)
        assertEquals("tail", lines.last())
    }

    @Test
    fun aChildTheProgramLeavesBehindIsEndedWithIt() = withScript("sleep 60 >/dev/null 2>&1 &\necho \$!") { dir, script ->
        val lines = mutableListOf<String>()
        val result = runBlocking { run(script, dir, lines = lines) }
        assertEquals(0, result.exitCode)
        val child = ProcessHandle.of(lines.single().toLong())
        val deadline = System.currentTimeMillis() + 10_000
        while (child.isPresent && child.get().isAlive && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue(!child.isPresent || !child.get().isAlive, "the child outlived the program")
    }

    @Test
    fun whatTheConsumerThrowsPassesThroughAndEndsTheProgram() = withScript("echo \$\$\nsleep 60") { dir, script ->
        var pid = 0L
        val thrown = assertFailsWith<IllegalArgumentException> {
            runBlocking {
                ProcessCliRunner.run(listOf(script.absolutePath), dir, mapOf("PATH" to "/usr/bin:/bin"), null, 60_000) {
                    pid = it.toLong()
                    throw IllegalArgumentException("mine")
                }
            }
        }
        assertEquals("mine", thrown.message)
        val deadline = System.currentTimeMillis() + 10_000
        while (ProcessHandle.of(pid).map { it.isAlive }.orElse(false) && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue(!ProcessHandle.of(pid).map { it.isAlive }.orElse(false), "the program outlived its consumer")
    }

    @Test
    fun aRuntimeThatWasShutDownIsAFailureNotAnException() = withScript("sleep 60") { dir, script ->
        val runtime = NativeRuntime()
        try {
            runtime.shutdown()
            val result = runBlocking { ProcessCliRunner.runOn({ runtime }, listOf(script.absolutePath), dir, emptyMap(), null, 5_000) {} }
            assertEquals("the app is closing", result.startFailure)
            assertEquals(-1, result.exitCode)
        } finally {
            runtime.close()
        }
    }
}
