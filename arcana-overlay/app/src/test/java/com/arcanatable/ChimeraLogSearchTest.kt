package com.arcanatable

import org.junit.Assert.assertEquals
import org.junit.Test

/** Owner, Dec 28: search and filter the game log, over the whole game. */
class ChimeraLogSearchTest {
    private val text = listOf("Turn 1", "You cast Sol Ring", "Turn 2", "Animar casts Bear", "Bear deals 2 damage to You", "Turn 3", "You played Island")
    private val yours = listOf(null, true, null, false, false, null, true)
    private val marks = text.map { it.startsWith("Turn") }
    private val types = listOf("turnChanged", "stack_add", "turnChanged", "stack_add", "damage", "turnChanged", "land")
    private val details = listOf(emptyList(), listOf("tapped Plains for mana"), emptyList(), emptyList(), emptyList(), emptyList(), emptyList<String>())
    private fun shown(f: ChimeraLogFilter) = f.indices(text, yours, marks, types, details)

    @Test fun noFilterShowsEverything() = assertEquals(text.indices.toList(), shown(ChimeraLogFilter()))
    @Test fun wordsInAnyOrderUnderTheirTurn() = assertEquals(listOf(2, 4), shown(ChimeraLogFilter("damage bear")))
    @Test fun findsTheDetailBehindALine() = assertEquals(listOf(0, 1), shown(ChimeraLogFilter("plains")))
    @Test fun whoAndKindCombine() {
        assertEquals(listOf(0, 1, 5, 6), shown(ChimeraLogFilter(yours = true)))
        assertEquals(listOf(2, 3), shown(ChimeraLogFilter(yours = false, kinds = setOf(ChimeraLogFilter.Kind.SPELLS))))
        assertEquals(listOf(2, 4, 5, 6), shown(ChimeraLogFilter(kinds = setOf(ChimeraLogFilter.Kind.COMBAT, ChimeraLogFilter.Kind.LANDS))))
        assertEquals(emptyList<Int>(), shown(ChimeraLogFilter("nothing like this")))
    }

    private fun line(i: Int, s: String = "line $i") = ArgentumLogLine(s, "land", null, index = i)

    @Test fun theWholeGameIsKept() {
        val kept = ChimeraLogHistory.merge((0..199).map(::line), (50..249).map(::line))
        assertEquals((0..249).toList(), kept.map { it.index })
    }
    @Test fun anUndoRewritesTheEnd() {
        val kept = ChimeraLogHistory.merge((0..249).map(::line), (20..219).map { line(it, "new $it") })
        assertEquals(220, kept.size); assertEquals("line 19", kept[19].description); assertEquals("new 219", kept.last().description)
    }
    @Test fun aNewGameReplacesTheOldLog() = assertEquals(listOf("new 0"), ChimeraLogHistory.merge((0..9).map(::line), listOf(line(0, "new 0"))).map { it.description })
}
