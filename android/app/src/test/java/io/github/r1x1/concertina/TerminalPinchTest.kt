package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class TerminalPinchTest {
    @Test fun aPinchIsToldApartFromTheWorkspaceSwipe() {
        assertTrue("Both fingers spread", isPinch(200f, 240f, 0f, 16f))
        assertTrue("One finger stays put", isPinch(200f, 236f, 18f, 16f))
        assertFalse("Both fingers move right", isPinch(200f, 205f, 60f, 16f))
        assertFalse("One finger leads the swipe", isPinch(200f, 235f, 45f, 16f))
        assertFalse("Resting fingers", isPinch(200f, 212f, 4f, 16f))
    }

    @Test fun textSizeFollowsTheFingersInStepsAndStaysInRange() {
        assertEquals(12f, pinchedFontSize(12f, 200f, 200f), 0f)
        assertEquals(15f, pinchedFontSize(12f, 200f, 250f), 0f)
        assertEquals(0f, pinchedFontSize(12f, 200f, 213f) % TerminalFontSizeStep, 0f)
        assertEquals(TerminalFontSizes.start, pinchedFontSize(12f, 400f, 10f), 0f)
        assertEquals(TerminalFontSizes.endInclusive, pinchedFontSize(12f, 0f, 900f), 0f)
    }
}
