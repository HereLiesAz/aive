package com.hereliesaz.geministrator.domain

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BuiltInRoleScriptsTest {
    /** Words that cast an agent as a character or tell it how good to be. */
    private val coaching = Regex(
        "(?i)\\byou are (?!given)|\\bact as\\b|cynical|principal engineer|\\bprecise|\\bconcise|\\bminimal|coherent|evidence-backed|" +
            "\\bfalsify|smallest|\\bshort\\b|implementable|\\bprefer\\b",
    )

    @Test
    fun noBuiltInRoleIsGivenAPartToPlay() {
        for (role in (BuiltInRoles.all + HallMonitorRole.definition).filter { it.id != BuiltInRoles.Antagonist.id }.distinctBy { it.id }) {
            assertFalse(coaching.containsMatchIn(role.instructions), "${role.name}: ${role.instructions}")
        }
    }

    @Test
    fun theLimitsAndFormsAreStillSaid() {
        assertTrue("LESSON:" in BuiltInRoles.Trainer.instructions && "LIMIT ROUNDS: n" in BuiltInRoles.Trainer.instructions)
        assertTrue("do not read implementation code" in BuiltInRoles.CrashTestDummy.instructions)
        assertTrue("Change nothing." in BuiltInRoles.Reviewer.instructions)
        assertTrue("unverified" in BuiltInRoles.ReleaseEngineer.instructions)
    }
}
