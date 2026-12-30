package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.NativeCore
import uniffi.aive_ffi.AntagonistBrought
import uniffi.aive_ffi.AntagonistHost
import uniffi.aive_ffi.AntagonistLook
import uniffi.aive_ffi.AntagonistSeat
import uniffi.aive_ffi.antagonistCaseRefusal
import uniffi.aive_ffi.antagonistCeiling
import uniffi.aive_ffi.antagonistCount
import uniffi.aive_ffi.antagonistGrantRefusal
import uniffi.aive_ffi.antagonistRecordsKept
import uniffi.aive_ffi.antagonistReviewDue as nativeReviewDue
import uniffi.aive_ffi.antagonistSpent
import uniffi.aive_ffi.antagonistTokenBudget

private inline fun <T> core(call: () -> T): T {
    NativeCore.require()
    return call()
}

private fun SeatFacts.record() = AntagonistSeat(ended, taken, caseOpen, cases.toUInt())
private fun HostFacts.record() = AntagonistHost(antagonist, nanny, agent, enabled, spokenFor, unstartedWork)
private fun Long?.tokens() = this?.coerceAtLeast(0L)?.toULong()

internal actual fun antagonistCountNatively(roles: List<String>): Int = core { antagonistCount(roles).toInt() }

internal actual fun antagonistRecordsKeptNatively(antagonists: Int): Int =
    core { antagonistRecordsKept(antagonists.toUInt()).toInt() }

internal actual fun antagonistReviewDueNatively(ended: Boolean, settled: Int, reviews: List<Pair<Int, Boolean>>): Boolean =
    core { nativeReviewDue(ended, settled.toUInt(), reviews.map { AntagonistLook(it.first.toUInt(), it.second) }) }

internal actual fun antagonistSpentNatively(seat: SeatFacts): String? = core { antagonistSpent(seat.record()) }

internal actual fun antagonistCaseRefusalNatively(seat: SeatFacts, host: HostFacts?): String? =
    core { antagonistCaseRefusal(seat.record(), host?.record()) }

internal actual fun antagonistGrantRefusalNatively(seat: SeatFacts, host: HostFacts?): String? =
    core { antagonistGrantRefusal(seat.record(), host?.record()) }

internal actual fun antagonistCeilingNatively(hostBudget: Long?, hostSpent: Long, ownBudget: Long?): Long? =
    core { antagonistCeiling(hostBudget.tokens(), hostSpent.coerceAtLeast(0L).toULong(), ownBudget.tokens())?.toLong() }

internal actual fun antagonistTokenBudgetNatively(own: Long?, takeovers: List<BroughtTokens>): Long? = core {
    antagonistTokenBudget(
        own.tokens(),
        takeovers.map {
            AntagonistBrought(it.ceiling.tokens(), it.hostSpent.coerceAtLeast(0L).toULong(), it.hostSpentAtGrant.coerceAtLeast(0L).toULong())
        },
    )?.toLong()
}
