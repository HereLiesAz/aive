package com.hereliesaz.aive

import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Says what the app is doing when its main thread stops answering. A stall is a heartbeat posted to the main thread that has not run for
 * [STALL_MILLIS]; the watchdog (its own thread) then writes the main thread's stack, what else of the app's is running, and the heap, to logcat
 * (tag [TAG]), again every [REPEAT_MILLIS] while it lasts. It changes nothing and does nothing to the main thread: a phone's ANR report names the
 * thread but rarely the call, and this does. A person who sees the app freeze can copy those lines from logcat.
 */
internal class MainThreadWatchdog(
    private val mainLooper: Looper = Looper.getMainLooper(),
    private val say: (String) -> Unit = { Log.e(TAG, it) },
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Volatile private var beat = now()
    @Volatile private var stopped = false
    private var reportedAt = 0L
    private var reports = 0
    private val main = Handler(mainLooper)

    fun start() {
        val thread = Thread({
            while (!stopped) {
                main.post { beat = now() }
                try { Thread.sleep(POLL_MILLIS) } catch (_: InterruptedException) { return@Thread }
                val stalled = now() - beat
                if (stalled >= STALL_MILLIS && (reports == 0 || now() - reportedAt >= REPEAT_MILLIS) && reports < MAX_REPORTS) {
                    reports++; reportedAt = now()
                    say(describe(stalled, mainLooper.thread.stackTrace, Thread.getAllStackTraces(), Runtime.getRuntime()))
                } else if (stalled < STALL_MILLIS) {
                    reports = 0
                }
            }
        }, "aive-watchdog")
        thread.isDaemon = true
        thread.start()
    }

    fun stop() { stopped = true }

    companion object {
        const val TAG = "AiveWatchdog"
        const val STALL_MILLIS = 2_500L
        const val REPEAT_MILLIS = 4_000L
        const val POLL_MILLIS = 500L
        const val MAX_REPORTS = 6
        private const val FRAMES = 40
        private const val OTHER_FRAMES = 12
        private const val OTHER_THREADS = 10

        /** The report: how long the main thread has been stuck, where, the app's other busy threads, and the heap. */
        fun describe(stalledMillis: Long, mainStack: Array<StackTraceElement>, all: Map<Thread, Array<StackTraceElement>>, runtime: Runtime): String = buildString {
            append("Main thread stalled for ").append(stalledMillis).append(" ms. Heap ")
                .append((runtime.totalMemory() - runtime.freeMemory()) shr 20).append(" of ").append(runtime.maxMemory() shr 20).append(" MB used.\n")
            append("main:\n")
            mainStack.take(FRAMES).forEach { append("    at ").append(it).append('\n') }
            val others = all.entries
                .filter { (thread, stack) -> thread.name != "main" && thread.name != "aive-watchdog" && stack.any { it.className.startsWith("com.hereliesaz") } }
                .take(OTHER_THREADS)
            for ((thread, stack) in others) {
                append(thread.name).append(" (").append(thread.state).append("):\n")
                stack.take(OTHER_FRAMES).forEach { append("    at ").append(it).append('\n') }
            }
        }
    }
}
