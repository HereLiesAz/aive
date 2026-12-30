package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.queen.Dissent
import com.hereliesaz.geministrator.queen.DissentStatus

/*
 * Pure presentation logic for the objections panel in Settings (SettingsDissent.kt). Grouping and ordering only.
 * Entries carry no timestamp, so "when" is the order they were filed in; nothing here is invented.
 */

/** One open objection, with its position in filing order within its dispute. */
internal data class OpenDissentRow(
    val disputeKey: String, val id: Int, val partyId: String, val objection: String, val material: Boolean, val filedOrder: Int,
    /** A material objection that is still open: consensus must not close and the Keeper must decide. */
    val keeperMustDecide: Boolean,
)

internal data class DissentGroup(val disputeKey: String, val rows: List<OpenDissentRow>)

/** Disputes with at least one open objection, in the given (newest saved first) order; material objections first within a dispute. */
internal fun openDissentGroups(disputes: List<Pair<String, List<Dissent>>>): List<DissentGroup> =
    disputes.mapNotNull { (key, entries) ->
        val rows = entries.withIndex().filter { it.value.status == DissentStatus.Open }.map { (i, d) ->
            OpenDissentRow(key, d.id, d.partyId, d.objection, d.material, i + 1, d.material)
        }.sortedWith(compareByDescending<OpenDissentRow> { it.keeperMustDecide }.thenBy { it.filedOrder })
        if (rows.isEmpty()) null else DissentGroup(key, rows)
    }

/** One objection that was settled: taken back by the one who raised it, or closed by its acceptance or by you. */
internal data class SettledDissentRow(val id: Int, val partyId: String, val objection: String, val filedOrder: Int, val withdrawn: Boolean)

internal data class SettledDissentGroup(val disputeKey: String, val rows: List<SettledDissentRow>)

/** The history of settled objections, in the given (newest saved first) order of disputes and in filing order within one. Nothing settled is left out. */
internal fun settledDissentGroups(disputes: List<Pair<String, List<Dissent>>>): List<SettledDissentGroup> =
    disputes.mapNotNull { (key, entries) ->
        val rows = entries.withIndex().filter { it.value.status != DissentStatus.Open }.map { (i, d) ->
            SettledDissentRow(d.id, d.partyId, d.objection, i + 1, withdrawn = d.status == DissentStatus.Withdrawn)
        }
        if (rows.isEmpty()) null else SettledDissentGroup(key, rows)
    }
