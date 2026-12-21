package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The prompt box's place is a fixed point of the measurement loop: the keyboard, the chat and the dialogs never walk it upward. */
class PromptsLayoutTest {
    private val screen = 2400; private val top = 300; private val bars = 130; private val rail = 126; private val gap = 48; private val chrome = 250

    private fun loop(ime: Int, chatWant: Int, passes: Int = 50): List<PromptsPass> {
        var content = 0
        return List(passes) { promptsPass(screen, top, ime, bars, rail, gap, chrome, chatWant, content).also { content = it.contentPx } }
    }

    @Test fun theLoopReachesAFixedPointInTwoPassesAndStaysForFifty() {
        for (ime in listOf(0, 800, 1100)) for (want in listOf(0, 400, 1500, 9000)) {
            val run = loop(ime, want)
            val settled = run[2]
            for (i in 2 until run.size) assertEquals(settled, run[i], "pass $i drifted (ime $ime, chat $want)")
            assertEquals(settled.contentPx, run.last().contentPx)
        }
    }

    @Test fun theBoxBottomIsTheKeyboardOrTheRailAndNothingElseMovesIt() {
        for (want in listOf(0, 300, 1500, 9000)) {
            assertEquals(130 + 126, loop(0, want).last().boxBottomPx)
            assertEquals(800, loop(800, want).last().boxBottomPx)
            // A keyboard shorter than the bars and rail does not lift it past them: the larger of the two.
            assertEquals(130 + 126, loop(100, want).last().boxBottomPx)
        }
    }

    @Test fun theChatGrowingNeverGrowsTheInsetAndNeverPassesTheTopReserve() {
        for (ime in listOf(0, 800)) {
            val bottoms = listOf(0, 200, 800, 5000).map { loop(ime, it).last() }
            assertEquals(1, bottoms.map { it.boxBottomPx }.toSet().size)
            assertTrue(bottoms.last().contentPx <= screen - bottoms.last().boxBottomPx - top)
        }
    }

    @Test fun theKeyboardIsCountedOnceNotPerPass() {
        val closed = loop(0, 600).last(); val open = loop(800, 600).last()
        assertEquals(800 - (130 + 126), open.boxBottomPx - closed.boxBottomPx)
        assertEquals(closed.boxBottomPx, loop(0, 600).first().boxBottomPx)
        assertEquals(open.boxBottomPx, loop(800, 600).first().boxBottomPx)
    }
}
