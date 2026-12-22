#!/usr/bin/env python3
"""Apply Chimera-only catalog visibility and legality UI to the pinned donor."""
from pathlib import Path
import sys

EDITS = {
    "CardFilters.kt": [
        ("val commanderLegalOnly: Boolean = true,", "val commanderLegalOnly: Boolean = false,"),
        ("stats.isNotEmpty(), !commanderLegalOnly,", "stats.isNotEmpty(), commanderLegalOnly,"),
        ('if (!commanderLegalOnly) add("Including not Commander-legal" to copy(commanderLegalOnly = true))',
         'if (commanderLegalOnly) add("Commander-legal only" to copy(commanderLegalOnly = false))'),
        ('if (!commanderLegalOnly) put("legal", "0")', 'put("legal", if (commanderLegalOnly) "1" else "0")'),
        ('/** Same filters, default sort, legality on:', '/** Same filters, default sort, all legality statuses:'),
    ],
    "DeckSupport.kt": [
        ("val faceNames: List<String> = emptyList(),", "val faceNames: List<String> = emptyList(),\n    val commanderStatus: String? = null,"),
        ("faceNames = faceNamesOf(line, kind),", 'faceNames = faceNamesOf(line, kind),\n                commanderStatus = jsonString(line, "commanderStatus"),'),
    ],
    "DeckBuilderScreen.kt": [
        ('            StudioText("DeckBuilderScreen.Text.89",', '''            if (card.commanderLegal == false) {
                StudioText("DeckBuilderScreen.CatalogLegality.Row", "Decks", false, if (card.commanderStatus == "banned") "Banned in Commander" else "Not Commander-legal", color = CounterGold, fontSize = 10.sp)
            }
            StudioText("DeckBuilderScreen.Text.89",'''),
        ('                    StudioText("DeckBuilderScreen.Text.148",', '''                    if (card.commanderLegal == false) {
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
    # Update the pinned donor tests for the intentionally changed default.
    test_path = app / "src/test/java/com/arcanatable/CardFiltersTest.kt"
    if test_path.exists():
        test = test_path.read_text(encoding="utf-8")
        old = 'val legal = lib.search("", CardFilters(), Int.MAX_VALUE).cards'
        if test.count(old) != 1:
            raise ValueError("CardFiltersTest legality anchor mismatch")
        test = test.replace(old, 'val legal = lib.search("", CardFilters(commanderLegalOnly = true), Int.MAX_VALUE).cards')
        old = 'commanderLegalOnly = false, sort = CardSort.RARITY, descending = true)'
        if test.count(old) != 1:
            raise ValueError("CardFiltersTest preset anchor mismatch")
        test = test.replace(old, 'commanderLegalOnly = true, sort = CardSort.RARITY, descending = true)')
        marker = '    @Test fun sortsByChosenKey() {'
        if test.count(marker) != 1:
            raise ValueError("CardFiltersTest regression anchor mismatch")
        test = test.replace(marker, '''    @Test fun forgeCatalogShowsGriselbrandAndBannedCardsByDefault() {
        val all = lib.search("Griselbrand", CardFilters(), 20).cards
        assertTrue("Griselbrand must be searchable", all.any { it.name == "Griselbrand" })
        assertTrue(CardLibrary.isCommanderEligible(all.first { it.name == "Griselbrand" }))
        val banned = lib.cards.first { it.card.commanderLegal == false }.card
        assertTrue(lib.search(banned.name, CardFilters(), 50).cards.any { it.name == banned.name })
        assertFalse(lib.search(banned.name, CardFilters(commanderLegalOnly = true), 50).cards.any { it.name == banned.name })
    }

''' + marker)
        test_path.write_text(test, encoding="utf-8")
    for name, text in outputs.items():
        (root / name).write_text(text, encoding="utf-8")


if __name__ == "__main__":
    patch(Path(sys.argv[1]))
