package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.NativeCore
import uniffi.aive_ffi.AntagonistBrought
import uniffi.aive_ffi.AntagonistChoice
import uniffi.aive_ffi.AntagonistHost
import uniffi.aive_ffi.AntagonistLook
import uniffi.aive_ffi.AntagonistSeat
import uniffi.aive_ffi.antagonistCaseRefusal
import uniffi.aive_ffi.antagonistCeiling
import uniffi.aive_ffi.antagonistCount
import uniffi.aive_ffi.antagonistGrantRefusal
import uniffi.aive_ffi.antagonistHoldsAll
import uniffi.aive_ffi.antagonistNumbers
import uniffi.aive_ffi.antagonistRecordsKept
import uniffi.aive_ffi.antagonistReviewDue as nativeReviewDue
import uniffi.aive_ffi.antagonistSpent
import uniffi.aive_ffi.antagonistTokenBudget

private inline fun <T> core(call: () -> T): T {
    NativeCore.require()
    return call()
}

private fun SeatFacts.record() = AntagonistSeat(ended, taken.toUInt(), caseOpen, cases.toUInt())
private fun HostFacts.record() = AntagonistHost(antagonist, nanny, agent, enabled, mine, spokenFor, unstartedWork)
private fun Int?.number() = this?.coerceAtLeast(0)?.toUInt()
private fun AntagonistChoices.record() = AntagonistChoice(creaturesPer.number(), takeovers.number(), attempts.number())
private fun uniffi.aive_ffi.AntagonistNumber.read() = AntagonistNumber(value.toInt(), usual.toInt(), least.toInt(), most.toInt())
private fun Long?.tokens() = this?.coerceAtLeast(0L)?.toULong()

internal actual fun antagonistNumbersNatively(chosen: AntagonistChoices): AntagonistNumbers = core {
    val numbers = antagonistNumbers(chosen.record())
    AntagonistNumbers(numbers.creaturesPer.read(), numbers.takeovers.read(), numbers.cases.read())
}

internal actual fun antagonistCountNatively(roles: List<String>, chosen: AntagonistChoices): Int =
    core { antagonistCount(roles, chosen.record()).toInt() }

internal actual fun antagonistHoldsAllNatively(taken: Int, chosen: AntagonistChoices): Boolean =
    core { antagonistHoldsAll(taken.toUInt(), chosen.record()) }

internal actual fun antagonistRecordsKeptNatively(antagonists: Int): Int =
    core { antagonistRecordsKept(antagonists.toUInt()).toInt() }

internal actual fun antagonistReviewDueNatively(ended: Boolean, settled: Int, reviews: List<Pair<Int, Boolean>>): Boolean =
    core { nativeReviewDue(ended, settled.toUInt(), reviews.map { AntagonistLook(it.first.toUInt(), it.second) }) }

internal actual fun antagonistSpentNatively(seat: SeatFacts, chosen: AntagonistChoices): String? =
    core { antagonistSpent(seat.record(), chosen.record()) }

internal actual fun antagonistCaseRefusalNatively(seat: SeatFacts, host: HostFacts?, chosen: AntagonistChoices): String? =
    core { antagonistCaseRefusal(seat.record(), host?.record(), chosen.record()) }

internal actual fun antagonistGrantRefusalNatively(seat: SeatFacts, host: HostFacts?, chosen: AntagonistChoices): String? =
    core { antagonistGrantRefusal(seat.record(), host?.record(), chosen.record()) }

internal actual fun antagonistCeilingNatively(hostBudget: Long?, hostSpent: Long, ownBudget: Long?, again: Boolean): Long? =
    core { antagonistCeiling(hostBudget.tokens(), hostSpent.coerceAtLeast(0L).toULong(), ownBudget.tokens(), again)?.toLong() }

internal actual fun antagonistTokenBudgetNatively(own: Long?, takeovers: List<BroughtTokens>): Long? = core {
    antagonistTokenBudget(
        own.tokens(),
        takeovers.map {
            AntagonistBrought(
                it.seat.coerceAtLeast(0).toUInt(), it.ceiling.tokens(), it.hostSpent.coerceAtLeast(0L).toULong(),
                it.hostSpentAtGrant.coerceAtLeast(0L).toULong(),
            )
        },
    )?.toLong()
}
