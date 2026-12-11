package com.hereliesaz.aive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RuntimeExecResultTest {
    @Test
    fun `a run with no result says how it ended and what it printed`() {
        val text = RuntimeExecResult(127, "proot error:\n  can't exec bash\u0000", false, null).diagnosis()
        assertEquals("(exit 127; it printed: proot error: can't exec bash)", text)
    }

    @Test
    fun `a timeout and silence are named`() {
        assertEquals("(stopped at its time limit; it printed: nothing)", RuntimeExecResult(-1, "", true, null).diagnosis())
    }

    @Test
    fun `only the end of long output is kept`() {
        val text = RuntimeExecResult(1, "a".repeat(1000) + "END", false, null).diagnosis()
        assertTrue(text.endsWith("END)") && text.length < 350)
    }
}
