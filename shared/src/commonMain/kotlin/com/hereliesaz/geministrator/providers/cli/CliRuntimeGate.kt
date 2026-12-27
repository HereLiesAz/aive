package com.hereliesaz.geministrator.providers.cli

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * Who may be in the Linux runtime at once (docs/Local-CLI-Agents.md, "On a phone"). Agent runs go side by side, up to [maxRuns]: each has
 * its own folder. Installs take turns among themselves (apt and dpkg hold one lock) but do not stop runs, so updating a CLI that is running
 * may break that run. Removing the runtime waits until nothing is in it.
 */
class CliRuntimeGate(private val maxRuns: Int = MAX_RUNS) {
    private val runs = Semaphore(maxRuns)
    private val installs = Mutex()

    suspend fun <T> run(block: suspend () -> T): T = runs.withPermit { block() }

    suspend fun <T> install(block: suspend () -> T): T = installs.withLock { runs.withPermit { block() } }

    suspend fun <T> alone(block: suspend () -> T): T = installs.withLock {
        var held = 0
        try {
            while (held < maxRuns) {
                runs.acquire()
                held++
            }
            block()
        } finally {
            repeat(held) { runs.release() }
        }
    }

    companion object {
        /** Each CLI is a Node program of its own; a phone's memory and Android's limit on child processes are the bound. */
        const val MAX_RUNS = 4
    }
}
