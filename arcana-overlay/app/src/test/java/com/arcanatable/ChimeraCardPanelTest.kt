package com.arcanatable

import androidx.compose.ui.graphics.Color
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner, Dec 28: plain words for choices and reveals; a card says what it has gained. */
class ChimeraCardPanelTest {
    @Test fun choicesReadAsWords() {
        assertEquals("Choose 1 card", chimeraChooseText(1, 1, "card", 0))
        assertEquals("Choose up to 1 card, or none · 0 chosen", chimeraChooseText(0, 1, "card", 0))
        assertEquals("Choose 2 targets · 1 chosen", chimeraChooseText(2, 2, "target", 1))
        assertEquals("Choose 1 to 3 cards · 2 chosen", chimeraChooseText(1, 3, "card", 2))
    }
    @Test fun revealsSayWhereAndWhy() {
        assertEquals("From your library" to "by Cultivate", revealWords("Your library · Cultivate"))
        assertEquals("From AI · Bello's library" to "by Gamble", revealWords("AI · Bello's library · Gamble"))
        assertEquals("Peek" to null, revealWords("Peek"))
    }
    @Test fun tapIsAWord() = assertEquals("Tap: Add {G}. It can attack and tap.", tapWords("{T}: Add {G}. It can attack and {T}."))
    @Test fun additionsAreReadAndCount() {
        val added = CardAddition.parse(JSONArray("[{\"text\":\"Haste\",\"source\":\"Concordant Crossroads\"},{\"text\":\"\"}]"))
        assertEquals(listOf(CardAddition("Haste", "Concordant Crossroads")), added)
        val bear = GameCard(1, "Bear", "Creature", Color.Gray)
        assertFalse(chimeraHasDetails(bear)); assertTrue(chimeraHasDetails(bear.copy(added = added))); assertTrue(chimeraHasDetails(bear.copy(counters = mapOf("+1/+1" to 2))))
    }
}
