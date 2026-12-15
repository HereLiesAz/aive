package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.queen.CollectiveEvidenceLedger
import com.hereliesaz.geministrator.queen.DeclaredBasis
import com.hereliesaz.geministrator.queen.EvidenceRelation
import com.hereliesaz.geministrator.queen.ProvisionedIdentity
import com.hereliesaz.geministrator.queen.SpecialistProfile
import com.hereliesaz.geministrator.queen.SpecialistRelationship
import com.hereliesaz.geministrator.queen.SpecialistSkill
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentPanelsModelTest {
    @Test
    fun claimRowsListOnlyPeerClaimsNewestFirstWithBothLinkDirections() = runTest {
        var t = 0L
        val ledger = CollectiveEvidenceLedger(MapSettings()) { ++t }
        val issue = ledger.issueId()
        val a = ledger.recordPeerClaim(issue, "q", "It works.", "alpha", DeclaredBasis.Observation, listOf("m1"))
        val b = ledger.recordPeerClaim(issue, "q", "It crashes.", "beta", DeclaredBasis.Opinion)
        ledger.recordKeeper(issue, "q", com.hereliesaz.geministrator.queen.EvidenceKind.Observation, "kept", "me")
        ledger.review(b.id, a.id, EvidenceRelation.Contradicts, "crash")
        val rows = peerClaimRows(ledger.snapshot())
        assertEquals(listOf(b.id, a.id), rows.map { it.id })
        assertEquals("beta", rows[0].sender)
        assertEquals(DeclaredBasis.Opinion, rows[0].basis)
        assertEquals(listOf(a.id), rows[0].contradictedBy)
        assertEquals(listOf(b.id), rows[1].contradictedBy)
        assertEquals(listOf("m1"), rows[1].refs)
        assertTrue(rows.all { it.supportedBy.isEmpty() })
    }

    @Test
    fun specialistRowsMergeNamesProfilesRelationshipsAndSkills() {
        val profiles = listOf(SpecialistProfile("a", "r1", 1, 50, answered = 3, failed = 1, timedOut = 1),
            SpecialistProfile("b", "r2", 1, 90, answered = 1))
        val named = listOf(ProvisionedIdentity("a", "Ada", "r1", 1, 60), ProvisionedIdentity("c", "Cy", "r3", 1, 70))
        val rels = listOf(SpecialistRelationship("a", "b", 1, 1, accepted = 2), SpecialistRelationship("b", "a", 1, 1, accepted = 5))
        val skills = listOf(SpecialistSkill("a", "z", 1, 1, 4, 1), SpecialistSkill("a", "k", 1, 1, 2, 0))
        val rows = specialistRows(profiles, named, rels, skills)
        assertEquals(listOf("b", "c", "a"), rows.map { it.id })
        val ada = rows.single { it.id == "a" }
        assertEquals("Ada", ada.name); assertEquals(2, ada.failed); assertEquals(2, ada.notesSent); assertEquals(5, ada.notesReceived)
        assertEquals(listOf("k", "z"), ada.skills.map { it.kind })
        assertNull(rows.single { it.id == "b" }.name)
        assertEquals("Cy", specialistLabel(rows.single { it.id == "c" }))
        assertEquals("b", specialistLabel(rows.single { it.id == "b" }))
    }
}
