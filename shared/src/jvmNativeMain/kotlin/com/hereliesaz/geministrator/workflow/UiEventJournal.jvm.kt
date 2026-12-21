package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.UiRecordView
import uniffi.aive_ffi.encodeUiRecord as encodeUiRecordNative

internal actual fun encodeUiRecord(seq: Long, tick: Long, kind: String, payloadJson: String, x: Double, y: Double): String {
    NativeCore.require()
    return try {
        encodeUiRecordNative(UiRecordView(seq.toULong(), tick.toULong(), kind, payloadJson, x, y))
    } catch (refused: FfiException.Run) {
        throw IllegalArgumentException(refused.reason, refused)
    }
}
