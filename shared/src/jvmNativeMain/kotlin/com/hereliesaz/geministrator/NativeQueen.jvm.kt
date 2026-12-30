package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.NativeCore
import uniffi.aive_ffi.queenCall

internal actual fun queenCallNatively(op: String, json: String): String {
    NativeCore.require()
    return queenCall(op, json)
}
