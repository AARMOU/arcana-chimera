package com.arcanatable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner, Dec 26: one revealed card was a thumbnail in the corner of a full-screen window. Fold outside, inside, sideways. */
class ChimeraRevealLayoutTest {
    private val rooms = listOf(300f to 500f, 700f to 480f, 780f to 220f)

    @Test fun oneCardIsLarge() {
        for ((w, h) in rooms) {
            val fit = ChimeraRevealLayout.fit(1, w, h)
            assertEquals(1, fit.columns)
            assertFalse(fit.scrolls)
            assertTrue("$w x $h: ${fit.cardWidth}", fit.cardWidth >= 150f)
        }
    }

    @Test fun cardsAlwaysFitAndStayReadable() {
        for ((w, h) in rooms) for (n in 1..100) {
            val fit = ChimeraRevealLayout.fit(n, w, h)
            val rows = (n + fit.columns - 1) / fit.columns
            assertTrue("$n wide", fit.cardWidth * fit.columns + ChimeraRevealLayout.GAP * (fit.columns - 1) <= w + 0.5f)
            assertTrue("$n readable ${fit.cardWidth}", fit.cardWidth >= ChimeraRevealLayout.SMALLEST - 0.5f)
            if (!fit.scrolls) assertTrue("$n tall", fit.cardWidth / 0.72f * rows + ChimeraRevealLayout.GAP * (rows - 1) <= h + 0.5f)
        }
    }
}
