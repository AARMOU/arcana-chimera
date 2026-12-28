package com.arcanatable

import com.arcanatable.engine.LocalSeat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner, Dec 27: decks with two commanders. */
class ChimeraPartnersTest {
    private fun card(name: String, type: String, text: String, colors: String = "") = SupportedCard(name, type, "{1}", null, false, colors.toSet(), oracleText = text)

    private val tymna = card("Tymna the Weaver", "Legendary Creature — Human Cleric", "Lifelink\nPartner (You can have two commanders if both have partner.)", "WB")
    private val thrasios = card("Thrasios, Triton Hero", "Legendary Creature — Merfolk Wizard", "{4}: Scry 1.\nPartner (You can have two commanders if both have partner.)", "GU")
    private val pir = card("Pir, Imaginative Rascal", "Legendary Creature — Human", "Partner with Toothy, Imaginary Friend (When this creature enters, ...)")
    private val toothy = card("Toothy, Imaginary Friend", "Legendary Creature — Illusion", "Partner with Pir, Imaginative Rascal (When this creature enters, ...)")
    private val wilson = card("Wilson, Refined Grizzly", "Legendary Creature — Bear Warrior", "This spell can't be countered.\nChoose a Background (You can have a Background as a second commander.)", "G")
    private val giants = card("Raised by Giants", "Legendary Enchantment — Background", "Commander creatures you own have base power and toughness 10/10 and are Giants in addition to their other creature types.", "G")
    private val doctor = card("The Tenth Doctor", "Legendary Creature — Time Lord Doctor", "Allons-y! — Whenever you attack, ...", "UR")
    private val rose = card("Rose Tyler", "Legendary Creature — Human", "Doctor's companion (You can have two commanders if the other is the Doctor.)", "W")
    private val master = card("The Master, Formed Anew", "Legendary Creature — Time Lord Rogue", "", "UB")
    private val will = card("Will the Wise", "Legendary Creature — Human", "Partner—Friends forever (You can have two commanders if both have this ability.)")
    private val mike = card("Mike, the Dungeon Master", "Legendary Creature — Human", "Partner—Friends forever (You can have two commanders if both have this ability.)")
    private val joel = card("Joel, Resolute Survivor", "Legendary Creature — Human Survivor", "Partner—Survivors (You can have two commanders if both have this ability.)")
    private val krenko = card("Krenko, Mob Boss", "Legendary Creature — Goblin Warrior", "{T}: Create X 1/1 red Goblin creature tokens.", "R")
    private val all = listOf(tymna, thrasios, pir, toothy, wilson, giants, doctor, rose, master, will, mike, joel, krenko)
    private val catalog = SupportedCardCatalog(all)

    @Test fun onlyRealPairsShareCommand() {
        val legal = listOf(tymna to thrasios, pir to toothy, wilson to giants, doctor to rose, will to mike)
        for (a in all) for (b in all) {
            val expected = legal.any { (x, y) -> x === a && y === b || x === b && y === a }
            assertEquals("${a.name} + ${b.name}", expected, ChimeraPartners.canPair(a, b))
        }
        assertFalse("unknown cards are not approved", ChimeraPartners.canPair(tymna, null))
    }

    private fun list(vararg commanders: String) = "Commander\n" + commanders.joinToString("\n") { "1 $it" } + "\n\nDeck\n98 Forest\n"

    @Test fun legalPairsAreNoLongerBlocked() {
        assertEquals(emptyList<String>(), parseDeckListDetailed(list("Tymna the Weaver", "Thrasios, Triton Hero"), catalog).gameBlockers)
        assertEquals(emptyList<String>(), parseDeckListDetailed(list("Raised by Giants", "Wilson, Refined Grizzly"), catalog).gameBlockers)
        assertEquals(listOf(ChimeraPartners.CANNOT_PAIR), parseDeckListDetailed(list("Tymna the Weaver", "Krenko, Mob Boss"), catalog).gameBlockers)
        assertEquals(listOf("A deck can have at most two commanders."),
            parseDeckListDetailed(list("Tymna the Weaver", "Thrasios, Triton Hero", "Krenko, Mob Boss"), catalog).gameBlockers)
        assertEquals("two copies of one card", listOf(ChimeraPartners.CANNOT_PAIR), parseDeckListDetailed("Commander\n2 Tymna the Weaver\n\nDeck\n98 Forest").gameBlockers)
    }

    @Test fun theSecondIsTheOneThatIsNotFirst() {
        val parsed = parseDeckListDetailed(list("Tymna the Weaver", "Thrasios, Triton Hero"), catalog)
        assertEquals("Thrasios, Triton Hero", ChimeraPartners.secondOf(parsed, "Tymna the Weaver"))
        assertEquals("Tymna the Weaver", ChimeraPartners.secondOf(parsed, "Thrasios, Triton Hero"))
        assertNull(ChimeraPartners.secondOf(parsed, null))
        assertNull(ChimeraPartners.secondOf(parseDeckListDetailed(list("Tymna the Weaver"), catalog), "Tymna the Weaver"))
    }

    @Test fun deckBuilderAcceptsPairsAndExplainsBadOnes() {
        fun issues(a: String, b: String) = validateCommanderDeck(DeckDraft("t", commanders = listOf(a, b)), catalog).map { it.message }
        assertTrue(issues("Wilson, Refined Grizzly", "Raised by Giants").none { "command" in it && "100 cards" !in it })
        assertTrue(issues("Tymna the Weaver", "Thrasios, Triton Hero").none { "one commander slot" in it || "share command" in it })
        assertTrue(ChimeraPartners.CANNOT_PAIR in issues("Tymna the Weaver", "Krenko, Mob Boss"))
        assertTrue("a Background can't lead beside a card that doesn't choose one", issues("Krenko, Mob Boss", "Raised by Giants").any { "can't be a commander" in it })
    }

    @Test fun savedGamesKeepBothCommanders() {
        val seat = LocalSeat("You", listOf("Forest"), "Tymna the Weaver", secondCommander = "Thrasios, Triton Hero")
        assertEquals(seat, OfflineCheckpointStore.seatFromJson(OfflineCheckpointStore.seatToJson(seat)))
        val old = OfflineCheckpointStore.seatToJson(seat).apply { remove("secondCommander") }
        assertNull("a game saved before Dec 27", OfflineCheckpointStore.seatFromJson(old).secondCommander)
    }

    @Test fun namesAndLibrary() {
        assertEquals("Tymna the Weaver & Thrasios", ChimeraPartners.short("Tymna the Weaver", "Thrasios, Triton Hero"))
        assertEquals("Tymna the Weaver + Thrasios, Triton Hero", ChimeraPartners.full("Tymna the Weaver", "Thrasios, Triton Hero"))
        assertEquals("Krenko", ChimeraPartners.short("Krenko, Mob Boss", null))
        assertEquals(listOf("Forest", "Forest"), ChimeraPartners.without(listOf("Forest", "Rose Tyler", "Forest"), "rose tyler"))
        assertNotNull(ChimeraPartners.problem("Tymna the Weaver", "Krenko, Mob Boss", catalog))
        assertNull(ChimeraPartners.problem("Tymna the Weaver", "A card not in the catalog", catalog))
    }
}
