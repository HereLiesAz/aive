package com.hereliesaz.geministrator.domain

import kotlinx.serialization.Serializable

/** An accelerator a compute node has, or a distributed task requires. */
@Serializable
enum class ComputeAccelerator {
    Cpu,
    Gpu,
    Npu,
}
