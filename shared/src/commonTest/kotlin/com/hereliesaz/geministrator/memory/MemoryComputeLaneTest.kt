package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.scheduling.ComputeLane
import kotlin.test.Test
import kotlin.test.assertEquals

class MemoryComputeLaneTest {
    @Test
    fun eachKindOfDeviceHasItsOwnLane() {
        assertEquals(ComputeLane.Cpu, MemoryComputeDeviceType.CPU.lane())
        assertEquals(ComputeLane.Gpu, MemoryComputeDeviceType.GPU.lane())
        assertEquals(ComputeLane.Npu, MemoryComputeDeviceType.NPU.lane())
    }
}
