package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals

/** A name from outside (a project's title, an agent's `startRun`) must never name a folder, on Windows (`\`) as on the others (`/`). */
class FileNamesTest {
    @Test
    fun aBackslashIsASeparatorToo() {
        assertEquals("a-b-c.ive", "a\\b/c".asIveFileName())
        assertEquals("C-Windows-evil.ive", "C:\\Windows\\evil".asIveFileName())
    }

    @Test
    fun parentFolderTricksLoseTheirDotsAndSeparators() {
        // "..\evil" -> "..-evil" -> the leading dots go -> "-evil"; "../../x" -> "..-..-x" -> "-..-x".
        assertEquals("-evil.ive", "..\\evil".asIveFileName())
        assertEquals("-..-x.ive", "../../x".asIveFileName())
    }

    @Test
    fun controlCharactersBecomeADash() = assertEquals("a-b-c.ive", "a\u0000b\nc".asIveFileName())

    @Test
    fun emptyOrDotOnlyNamesFallBack() {
        assertEquals("project.ive", "".asIveFileName())
        assertEquals("project.ive", " . . ".asIveFileName())
    }

    @Test
    fun theSetupFileNameFollowsTheSameRules() {
        assertEquals("a-b.aivesetup", "a\\b".asSetupFileName())
        assertEquals("aive-setup.aivesetup", "..".asSetupFileName())
    }

    @Test
    fun anExistingExtensionIsKeptOnceCaseInsensitively() = assertEquals("plan.IVE", "plan.IVE".asIveFileName())
}
