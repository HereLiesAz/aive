package com.hereliesaz.geministrator

import uniffi.aive_ffi.NativeRuntime

/**
 * This process's one native async runtime (`NativeRuntime` in rust/crates/aive-ffi/src/async_runtime.rs). The library is loaded and
 * the runtime made on first use, so code that only holds something able to use it needs neither.
 */
object NativeAsyncRuntime {
    private var runtime: NativeRuntime? = null
    private var stopped = false

    /** Throws [NativeCoreUnavailable] when the library cannot be loaded. After [shutdown] the runtime refuses everything it is asked. */
    @Synchronized
    internal fun get(): NativeRuntime = runtime ?: run {
        NativeCore.require()
        NativeRuntime().also {
            runtime = it
            if (stopped) it.shutdown()
            // What it runs is in process groups of its own, which Ctrl-C in a terminal does not reach. Refused when the JVM is already ending.
            runCatching { Runtime.getRuntime().addShutdownHook(Thread({ shutdown() }, "aive-native-shutdown")) }
        }
    }

    /**
     * Ends the local MCP servers, programs and streams still going and stops the threads, for good: the app is closing. Waits a few
     * seconds at most, so not for a UI thread. Loads nothing when nothing was used. Also runs when the JVM ends without calling it.
     */
    fun shutdown() {
        val running = synchronized(this) {
            stopped = true
            runtime
        }
        running?.shutdown()
    }
}
