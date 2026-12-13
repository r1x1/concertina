package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class TerminalTransitionTest {
    private val code = TerminalLocation("studio", "code", "editor", listOf("logs", "code", "tests"))

    @Test fun paneChangesReorderingAndReturningFromDrawerDoNotAnimateThePage() {
        assertNull(terminalChange(null, code))
        assertNull(terminalChange(code, code))
        assertNull(terminalChange(code, code.copy(block = "shell")))
        assertNull(terminalChange(code, code.copy(order = code.order.reversed())))
    }

    @Test fun switchingUsesTabOrderAndClosingFollowsTheSurvivingNeighbor() {
        assertEquals(TerminalChange(TerminalMove.TAB, -1), terminalChange(code, code.copy(tab = "logs")))
        assertEquals(TerminalChange(TerminalMove.TAB, 1), terminalChange(code, code.copy(tab = "tests")))
        val remaining = code.order - "code"
        assertEquals(TerminalChange(TerminalMove.CLOSE, 1), terminalChange(code, code.copy(tab = "tests", order = remaining)))
        assertEquals(TerminalChange(TerminalMove.CLOSE, -1), terminalChange(code, code.copy(tab = "logs", order = remaining)))
        assertEquals(TerminalChange(TerminalMove.OPEN, 1), terminalChange(code, code.copy(tab = "new", order = code.order + "new")))
    }

    @Test fun sessionMotionStartsOnceEvenWhenTabIdsAreReusedOrLate() {
        val other = code.copy(session = "other")
        val pending = other.copy(tab = null, order = emptyList())
        assertEquals(TerminalChange(TerminalMove.SESSION, 0), terminalChange(code, other))
        assertEquals(TerminalChange(TerminalMove.SESSION, 0), terminalChange(code, pending))
        assertNull(terminalChange(pending, other))
    }
}
