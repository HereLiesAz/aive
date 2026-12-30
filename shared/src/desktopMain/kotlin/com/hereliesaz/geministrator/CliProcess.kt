package com.hereliesaz.geministrator

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import uniffi.aive_ffi.LineProcessException
import uniffi.aive_ffi.LineProcessStep
import uniffi.aive_ffi.NativeLineProcess
import uniffi.aive_ffi.NativeRuntime

/** What a CLI process did: its exit code, whether it was stopped at the timeout, and the tail of its stderr. */
data class CliProcessResult(
    val exitCode: Int,
    val timedOut: Boolean = false,
    val startFailure: String? = null,
    val stderrTail: String = "",
)

/** Runs a CLI and hands its output over a line at a time. A seam so tests need no real CLI. */
fun interface CliProcessRunner {
    suspend fun run(
        command: List<String>,
        directory: File,
        environment: Map<String, String>,
        stdin: String?,
        timeoutMillis: Long,
        onLine: suspend (String) -> Unit,
    ): CliProcessResult
}

/**
 * The real runner: an argument list (never a shell string) in [directory] with exactly [environment],
 * the prompt written to stdin and then closed, stdout read line by line (a line longer than 64,000
 * characters is cut), stderr kept to its last 8,000 bytes, and the whole process tree ended when the
 * program ends, at the timeout, or when the caller is cancelled. A consumer that falls behind holds the CLI.
 *
 * The process, its pipes and its children are Rust's (`aive-runtime::lines::LineProcess`,
 * docs/RUST-RUNTIME-DESIGN.md section 3b).
 */
object ProcessCliRunner : CliProcessRunner {
    override suspend fun run(
        command: List<String>,
        directory: File,
        environment: Map<String, String>,
        stdin: String?,
        timeoutMillis: Long,
        onLine: suspend (String) -> Unit,
    ): CliProcessResult = runOn({ NativeAsyncRuntime.get() }, command, directory, environment, stdin, timeoutMillis, onLine)

    internal suspend fun runOn(
        runtime: () -> NativeRuntime,
        command: List<String>,
        directory: File,
        environment: Map<String, String>,
        stdin: String?,
        timeoutMillis: Long,
        onLine: suspend (String) -> Unit,
    ): CliProcessResult {
        // Held outside the start's suspension: a cancellation as it resumes would otherwise drop a
        // program that is already running, and leave it unsupervised.
        var started: NativeLineProcess? = null
        try {
            val process = try {
                withContext(Dispatchers.IO) {
                    runtime().startLineProcess(
                        command, directory.absolutePath, environment, stdin?.encodeToByteArray(), timeoutMillis.coerceAtLeast(0).toULong(),
                    ).also { started = it }
                }
            } catch (failure: LineProcessException) {
                return CliProcessResult(-1, startFailure = reasonOf(failure))
            }
            while (true) {
                // Only the wait is mapped: what the caller's own code throws passes through as it is.
                val step = try {
                    process.next()
                } catch (failure: LineProcessException) {
                    return CliProcessResult(-1, startFailure = reasonOf(failure))
                }
                when (step) {
                    is LineProcessStep.Lines -> for (line in step.lines) onLine(line)
                    is LineProcessStep.Ended -> return CliProcessResult(step.exitCode, step.timedOut, stderrTail = step.stderrTail)
                }
            }
        } finally {
            // The caller cleans up the folder next, so the program must be gone, not only told to go.
            started?.let { process ->
                withContext(NonCancellable) { process.stop() }
                process.close()
            }
        }
    }

    private fun reasonOf(failure: LineProcessException): String = when (failure) {
        is LineProcessException.NotStarted -> failure.reason
        is LineProcessException.Stopped -> "the app is closing"
    }
}
