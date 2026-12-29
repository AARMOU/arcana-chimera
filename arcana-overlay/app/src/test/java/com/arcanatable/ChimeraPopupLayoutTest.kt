package com.arcanatable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner, Dec 28: buttons pack into lines without overlapping, and a pinched hand keeps its size and scrolls. */
class ChimeraPopupLayoutTest {
    @Test fun twoShortButtonsShareALineWithTheAnswerLast() = assertEquals(listOf(listOf(1, 0)), ChimeraPopup.rows(listOf(60), listOf(80), 300, 10))
    @Test fun answersComeFirstWhenTheyDontFit() = assertEquals(listOf(listOf(0, 1), listOf(2, 3)), ChimeraPopup.rows(listOf(60, 200), listOf(60, 120), 310, 10))
    @Test fun wideButtonsGetTheirOwnLines() = assertEquals(listOf(listOf(0), listOf(1), listOf(2)), ChimeraPopup.rows(listOf(200, 200), listOf(300), 310, 10))
    @Test fun noButtonsNoLines() = assertTrue(ChimeraPopup.rows(emptyList(), emptyList(), 300, 10).isEmpty())
    @Test fun aPinchedHandKeepsItsSizeAndScrolls() {
        val g = chimeraPinchedGrid(8, 340f, 300f, 160f, false)
        assertEquals(2, g.columns); assertEquals(4, g.rows); assertEquals(160f, g.cardWidth, 0.01f); assertTrue(g.scrolls)
        assertEquals(340f, chimeraPinchedGrid(8, 340f, 300f, 900f, false).cardWidth, 0.01f)
    }
    @Test fun pinchingBackToAboutTheFittedSizeFitsAgain() {
        assertTrue(ChimeraPinch.nearFit(102f, 100f)); assertFalse(ChimeraPinch.nearFit(120f, 100f)); assertFalse(ChimeraPinch.nearFit(100f, null))
    }
}
