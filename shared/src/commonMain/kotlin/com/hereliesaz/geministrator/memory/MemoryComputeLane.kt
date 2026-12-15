package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.scheduling.ComputeLane

/** The processor lane a model on this kind of device runs on: a CPU session on the CPU lane, a GPU session on the GPU lane, an NPU session on the NPU lane. */
fun MemoryComputeDeviceType.lane(): ComputeLane = when (this) {
internal fun MemoryComputeDeviceType.lane(): ComputeLane = when (this) {
    MemoryComputeDeviceType.CPU -> ComputeLane.Cpu
    MemoryComputeDeviceType.GPU -> ComputeLane.Gpu
    MemoryComputeDeviceType.NPU -> ComputeLane.Npu
}
