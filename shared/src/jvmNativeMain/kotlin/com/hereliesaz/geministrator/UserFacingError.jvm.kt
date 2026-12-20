package com.hereliesaz.geministrator

import uniffi.aive_ffi.FailureKind
import uniffi.aive_ffi.classifyFailure

internal actual fun classifyRawError(raw: String?): ErrorKind {
    NativeCore.require()
    return when (classifyFailure(raw)) {
        FailureKind.KEY_REJECTED -> ErrorKind.KeyRejected
        FailureKind.OUT_OF_CREDIT -> ErrorKind.OutOfCredit
        FailureKind.RATE_LIMITED -> ErrorKind.RateLimited
        FailureKind.OFFLINE -> ErrorKind.Offline
        FailureKind.TIMED_OUT -> ErrorKind.TimedOut
        FailureKind.SERVER_ERROR -> ErrorKind.ServerError
        FailureKind.NO_AGENT -> ErrorKind.NoAgent
        FailureKind.OUTPUT_TOO_LONG -> ErrorKind.OutputTooLong
        FailureKind.INPUT_TOO_LONG -> ErrorKind.InputTooLong
        FailureKind.BAD_REQUEST -> ErrorKind.BadRequest
        FailureKind.BLOCKED -> ErrorKind.Blocked
        FailureKind.OTHER -> ErrorKind.Other
    }
}
