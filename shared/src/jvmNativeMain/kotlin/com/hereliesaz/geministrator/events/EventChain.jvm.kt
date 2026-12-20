package com.hereliesaz.geministrator.events

import com.hereliesaz.geministrator.NativeCore
import uniffi.aive_ffi.foldEventChain as foldEventChainNative

internal actual fun foldEventChain(payloads: List<String>): ChainTip {
    NativeCore.require()
    val folded = foldEventChainNative(payloads)
    return ChainTip(folded.count.toInt(), folded.tip)
}
