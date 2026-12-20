package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
import uniffi.aive_ffi.retryBackoffMillis as retryBackoffMillisNative

internal actual fun retryBackoffMillis(attempt: Int, seed: String): Long {
    NativeCore.require()
    return retryBackoffMillisNative(attempt, seed)
}
