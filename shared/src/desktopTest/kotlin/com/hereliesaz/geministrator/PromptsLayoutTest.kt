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

    // The box's gap above whatever is under it is the same with the keyboard closed or open, whatever the chat or the dialogs measure.
    @Test fun insetIsTheKeyboardWhenOpenElseTheRailOverTheBars() {
        assertEquals(800, promptsInsetPx(imePx = 800, barsPx = 130, railPx = 126))
        assertEquals(256, promptsInsetPx(imePx = 0, barsPx = 130, railPx = 126))
        assertEquals(126, promptsInsetPx(imePx = 0, barsPx = 0, railPx = 126))
    }

    @Test fun boxGapAboveItsNeighbourIsConstantAndIndependentOfChatDetentAndDialogs() {
        val boxContent = 150
        for (ime in listOf(0, 800)) for (chat in listOf(0, 300, 900)) for (dialogs in 0..3) {
            val neighbourTop = if (ime > 0) ime else bars + rail
            val inset = promptsInsetPx(ime, bars, rail)
            // The box's bottom is the inset up from the screen's bottom; the chat and dialogs stand above its top and never move it.
            assertEquals(gap, inset - neighbourTop + gap)
            val room = roomAboveBoxPx(screen, top, inset, boxContent, gap)
            val above = minOf(chat + dialogs * 100, room)
            assertTrue(screen - inset - boxContent - gap - above >= top, "chat and dialogs stay under the top reserve and above the box")
        }
    }

    @Test fun keyboardOpenRoomIsWhatIsLeftAboveTheBox() = assertEquals(2400 - 300 - 800 - 150 - 48, roomAboveBoxPx(screen, top, promptsInsetPx(800, bars, rail), 150, gap))

    // The one bottom edge: bars and rail when the keyboard is closed, the keyboard when it is open, plus the box; the rail is never counted above a keyboard that covers it.
    @Test fun theTopEdgeIsTheInsetPlusTheContentAndTheRailIsNotCountedAboveTheKeyboard() {
        for (want in listOf(0, 300, 1500)) {
            val closed = loop(0, want).last(); val open = loop(800, want).last()
            assertEquals(closed.boxBottomPx + closed.contentPx, closed.topEdgePx)
            assertEquals(open.boxBottomPx + open.contentPx, open.topEdgePx)
            if (open.chatPx == closed.chatPx) {
                // Same content: opening the keyboard lifts the edge by the keyboard's height less the bars and rail it covers, not by that and the rail again.
                assertEquals(800 - (bars + rail), open.topEdgePx - closed.topEdgePx)
            } else {
                // A chat too tall for the room the keyboard leaves is cut to it: the edge stops exactly at the top reserve.
                assertEquals(screen - top, open.topEdgePx)
            }
        }
    }
}
