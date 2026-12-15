package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopOsReduceMotionTest {
    @Test
    fun macOsReadsAOneAsReduceMotion() {
        assertTrue(DesktopOsReduceMotion.reducesMotion("Mac OS X", "1\n"))
        assertFalse(DesktopOsReduceMotion.reducesMotion("Mac OS X", "0\n"))
    }

    @Test
    fun gnomeAndWindowsReadFalseAnimationsAsReduceMotion() {
        assertTrue(DesktopOsReduceMotion.reducesMotion("Linux", "false\n"))
        assertFalse(DesktopOsReduceMotion.reducesMotion("Linux", "true\n"))
        assertTrue(DesktopOsReduceMotion.reducesMotion("Windows 11", "False\r\n"))
        assertFalse(DesktopOsReduceMotion.reducesMotion("Windows 11", "True\r\n"))
    }

    @Test
    fun noAnswerOrAnUnknownSystemMeansNoPreference() {
        assertFalse(DesktopOsReduceMotion.reducesMotion("Linux", ""))
        assertFalse(DesktopOsReduceMotion.reducesMotion("Linux", "No such schema 'org.gnome.desktop.interface'"))
        assertFalse(DesktopOsReduceMotion.reducesMotion("FreeBSD", "false"))
        assertNull(DesktopOsReduceMotion.command("FreeBSD"))
    }

    @Test
    fun everyKnownSystemHasACommand() {
        listOf("Mac OS X", "Linux", "Windows 11").forEach { assertNotNull(DesktopOsReduceMotion.command(it), it) }
        assertEquals("defaults", DesktopOsReduceMotion.command("Mac OS X")!!.first())
    }
}
