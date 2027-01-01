package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.control.KeeperCompute
import com.hereliesaz.geministrator.distributed.DistributedComputeConfiguration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The window's compute setting, as `aive-cli` may see and switch it. No token or pairing code is read from it. */
internal class DesktopKeeperCompute(
    private val setting: MutableStateFlow<DistributedComputeConfiguration>,
    private val write: (DistributedComputeConfiguration) -> Unit,
) : KeeperCompute {
    override fun view(): JsonObject {
        val now = setting.value
        return buildJsonObject {
            put("joined", now.poolId.isNotBlank())
            put("poolId", now.poolId)
            put("name", now.displayName)
            put("sharing", now.sharingEnabled)
            put("pairedDevices", now.pairedNodes.size)
        }
    }

    override fun share(on: Boolean) {
        write(setting.updateAndGet { it.copy(sharingEnabled = on) })
    }
}
