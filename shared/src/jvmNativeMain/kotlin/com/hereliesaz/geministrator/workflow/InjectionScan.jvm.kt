package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
import uniffi.aive_ffi.scanForInjection as nativeScan

actual fun scanForInjection(text: String): InjectionScan {
    NativeCore.require()
    val result = nativeScan(text)
    return InjectionScan(
        verdict = when (result.verdict) {
            uniffi.aive_ffi.InjectionVerdict.CLEAN -> InjectionVerdict.Clean
            uniffi.aive_ffi.InjectionVerdict.SUSPICIOUS -> InjectionVerdict.Suspicious
            uniffi.aive_ffi.InjectionVerdict.HOSTILE -> InjectionVerdict.Hostile
        },
        rules = result.rules,
        truncated = result.truncated,
    )
}
