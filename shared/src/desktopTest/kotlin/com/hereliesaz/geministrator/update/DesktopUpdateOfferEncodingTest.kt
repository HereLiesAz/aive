package com.hereliesaz.geministrator.update

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The packager writes the installed version and the app reads it back: both must use the same factor, or no update is ever offered. */
class DesktopUpdateOfferEncodingTest {
    @Test
    fun theAppDecodesWithTheFactorThePackagerEncodesWith() {
        val build = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "desktopApp/build.gradle.kts") }.first { it.isFile }.readText()
        val factor = Regex("""val nativeMiddle = publicMajor \* (\d+) \+ publicMinor""").find(build)?.groupValues?.get(1)
        assertEquals(DesktopUpdateOffer.LINE_FACTOR.toString(), factor)
    }
}
