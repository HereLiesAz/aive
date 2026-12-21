package com.hereliesaz.geministrator

import uniffi.aive_ffi.generationAcceptsRecall as nativeAcceptsRecall
import uniffi.aive_ffi.generationContinuationText as nativeContinuationText
import uniffi.aive_ffi.generationEstimateTokens
import uniffi.aive_ffi.generationSpend as nativeSpend
import uniffi.aive_ffi.generationSpendIsOwed as nativeSpendIsOwed
import uniffi.aive_ffi.generationWithAbandoned as nativeWithAbandoned

/** A token count as Rust holds it (unsigned); a count below zero is none Kotlin ever reports and reads as zero. */
private fun Long?.toNative(): ULong? = this?.coerceAtLeast(0L)?.toULong()

private fun ULong?.toKotlin(): Long? = this?.let { minOf(it, Long.MAX_VALUE.toULong()).toLong() }

private fun BilledTokens.toNative(): uniffi.aive_ffi.BilledTokens = uniffi.aive_ffi.BilledTokens(inputTokens.toNative(), outputTokens.toNative())

private fun uniffi.aive_ffi.BilledTokens.toKotlin(): BilledTokens = BilledTokens(input.toKotlin(), output.toKotlin())

internal actual fun generationSpend(total: BilledTokens, inputTokens: Long?, outputTokens: Long?): BilledTokens {
    NativeCore.require()
    return nativeSpend(total.toNative(), inputTokens.toNative(), outputTokens.toNative()).toKotlin()
}

internal actual fun generationSpendIsOwed(total: BilledTokens): Boolean {
    NativeCore.require()
    return nativeSpendIsOwed(total.toNative())
}

internal actual fun generationWithAbandoned(reported: BilledTokens, abandonedInputTokens: Long, abandonedOutputTokens: Long): BilledTokens {
    NativeCore.require()
    return nativeWithAbandoned(reported.toNative(), abandonedInputTokens.coerceAtLeast(0L).toULong(), abandonedOutputTokens.coerceAtLeast(0L).toULong()).toKotlin()
}

actual fun estimateAbandonedTokens(chars: Int): Long {
    NativeCore.require()
    return generationEstimateTokens(chars.coerceAtLeast(0).toULong()).toLong()
}

actual fun generationAcceptsRecall(active: Boolean, message: String, interrupts: Int, maxInterrupts: Int): Boolean {
    NativeCore.require()
    return nativeAcceptsRecall(active, message, interrupts.coerceAtLeast(0).toUInt(), maxInterrupts.coerceAtLeast(0).toUInt())
}

actual fun generationContinuationText(prompt: String, reasoning: String, answer: String, recalls: List<String>): String {
    NativeCore.require()
    return nativeContinuationText(prompt, reasoning, answer, recalls)
}
