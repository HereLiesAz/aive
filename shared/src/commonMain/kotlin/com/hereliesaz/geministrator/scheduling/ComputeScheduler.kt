package com.hereliesaz.geministrator.scheduling

/** The kinds of processor a job can be given to. */
enum class ComputeLane { Cpu, Gpu, Npu }

/**
 * Who goes first on each processor (docs/architecture/SCHEDULING.md). Every lane is a [PriorityGate]: the CPU lane lets as many jobs run at
 * once as the device has cores to spare, the GPU and NPU lanes one at a time. A job says what class of work it is ([withWorkClass]) and the
 * lane picks the most urgent waiting job when a slot frees, so a person's request is not made to wait for a long background job that was
 * ahead of it in line. A job already running is never interrupted.
 */
class ComputeScheduler(cpuSlots: Int = defaultCpuSlots(), clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() }) {
    private val lanes = mapOf(
        ComputeLane.Cpu to PriorityGate(permits = cpuSlots, clock = clock),
        ComputeLane.Gpu to PriorityGate(permits = 1, clock = clock),
        ComputeLane.Npu to PriorityGate(permits = 1, clock = clock),
    )

    /** Runs [block] on [lane] when it is this job's turn, as the class of work the calling coroutine carries. */
    suspend fun <T> run(lane: ComputeLane, block: suspend () -> T): T = lanes.getValue(lane).withPermit(block)

    companion object {
        /** CPU slots to give model work when the platform has not said: two, so the screen and the rest of the app keep their cores. A platform that knows its core count passes half of it. */
        fun defaultCpuSlots(): Int = 2

        /** The process-wide scheduler everything that does model work goes through. */
        val shared: ComputeScheduler by lazy { ComputeScheduler() }
    }
}
