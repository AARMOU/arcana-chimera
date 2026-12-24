#!/usr/bin/env python3
"""Apply Chimera-only catalog visibility and legality UI to the pinned donor."""
from pathlib import Path
import sys

EDITS = {
    # "Commander-legal only" stays on by default (saved filters keep their meaning), but it is a Commander filter: on a
    # 60-card format ChimeraFormats.allows decides, so Black Lotus shows in Vintage and Primeval Titan in Modern.
    "CardFilters.kt": [
        ("    fun matches(c: CardLibrary.Indexed): Boolean {\n        if (commanderLegalOnly && c.card.commanderLegal == false) return false",
         "    fun matches(c: CardLibrary.Indexed, commander: Boolean = !ChimeraFormats.on): Boolean {\n        if (commander && commanderLegalOnly && c.card.commanderLegal == false) return false"),
        ("stats.isNotEmpty(), !commanderLegalOnly,", "stats.isNotEmpty(), !commanderLegalOnly && !ChimeraFormats.on,"),
        ('if (!commanderLegalOnly) add("Including not Commander-legal"', 'if (!commanderLegalOnly && !ChimeraFormats.on) add("Including not Commander-legal"'),
    ],
    "DeckBuilderFilters.kt": [
        ('                    Column {\n                        SectionLabel("Legality")', '                    if (!ChimeraFormats.on) Column {\n                        SectionLabel("Legality")'),
    ],
    "DeckSupport.kt": [
        ("val faceNames: List<String> = emptyList(),", "val faceNames: List<String> = emptyList(),\n    val commanderStatus: String? = null,"),
        ("faceNames = faceNamesOf(line, kind),", 'faceNames = faceNamesOf(line, kind),\n                commanderStatus = jsonString(line, "commanderStatus"),'),
    ],
    "DeckBuilderScreen.kt": [
        ('            StudioText("DeckBuilderScreen.Text.89",', '''            if (!ChimeraFormats.on && card.commanderLegal == false) {
                StudioText("DeckBuilderScreen.CatalogLegality.Row", "Decks", false, if (card.commanderStatus == "banned") "Banned in Commander" else "Not Commander-legal", color = CounterGold, fontSize = 10.sp)
            }
            StudioText("DeckBuilderScreen.Text.89",'''),
        ('                    StudioText("DeckBuilderScreen.Text.148",', '''                    if (!ChimeraFormats.on && card.commanderLegal == false) {
                        StudioText("DeckBuilderScreen.CatalogLegality.Preview", "Decks", false, if (card.commanderStatus == "banned") "Banned in Commander" else "Not Commander-legal", color = CounterGold, fontSize = 12.sp)
                    }
                    StudioText("DeckBuilderScreen.Text.148",'''),
    ],
}


def patch(app):
    root = app / "src/main/java/com/arcanatable"
    outputs = {}
    for name, edits in EDITS.items():
        text = (root / name).read_text(encoding="utf-8")
        for old, new in edits:
            if text.count(old) != 1:
                raise ValueError(f"Catalog patch anchor mismatch: {name}: {old[:80]}")
            text = text.replace(old, new)
        outputs[name] = text
    # Checked on the real generated catalog in the APK build.
    test_path = app / "src/test/java/com/arcanatable/CardFiltersTest.kt"
    if test_path.exists():
        test = test_path.read_text(encoding="utf-8")
        marker = '    @Test fun sortsByChosenKey() {'
        if test.count(marker) != 1:
            raise ValueError("CardFiltersTest regression anchor mismatch")
        test = test.replace(marker, '''    @Test fun legalityFollowsTheFormat() {
        fun card(name: String) = lib.cards.first { it.card.name == name }
        val griselbrand = card("Griselbrand") // unbanned Dec 14, 2026
        assertTrue(lib.search("Griselbrand", CardFilters(), 20).cards.any { it.name == "Griselbrand" })
        assertTrue(CardLibrary.isCommanderEligible(griselbrand.card))
        for (name in listOf("Black Lotus", "Primeval Titan")) {
            assertFalse(name, CardFilters().matches(card(name), commander = true))
            assertTrue(name, CardFilters(commanderLegalOnly = false).matches(card(name), commander = true))
            assertTrue(name, CardFilters().matches(card(name), commander = false)) // 60-card formats have their own check
        }
        // A token of the same name must not make the real card illegal (Scryfall lists both).
        for (name in listOf("Ajani's Pridemate", "Sol Ring", "Llanowar Elves")) assertTrue(name, card(name).card.commanderLegal == true)
    }

''' + marker)
        test_path.write_text(test, encoding="utf-8")
    for name, text in outputs.items():
        (root / name).write_text(text, encoding="utf-8")


if __name__ == "__main__":
    patch(Path(sys.argv[1]))
