#!/usr/bin/env python3
"""Chimera-only (owner, Dec 5): Rulebreaker in every deck rule and check (overlay: ChimeraRulebreaker.kt).

"There's a new keyword called rulebreaker in the Mystery Booster Commander set. All rules and checks need to be
updated to accommodate any rulebreaker keyword. Whtz allows any size deck and others allow cards outside the
commander identity. Arcana currently doesn't allow decks over 100 cards."

* Deck builder checks (validateCommanderDeck): at least 100 cards and no maximum when a commander lifts it; cards a
  commander's Rulebreaker allows are not off-color (Tolabow's extra color picked from the deck and named); a
  Rulebreaker Arcana can't read is a warning and turns off-color errors into warnings.
* Deck builder: the size line says "no max"; "fits commander" search includes what the Rulebreaker allows.
* Deck import: no "over the 99-card limit" when the commander has no maximum.
* Game setup: decks over 99 are no longer cut to 99 (yours, Wi-Fi guests'); AI and deck-link seats need at least 99.

Fail-closed: every anchor must match exactly once. Apply to an ephemeral staged Arcana donor, NEVER to arcana_table.
"""
from pathlib import Path
import sys

MARK = "ChimeraRulebreaker."

EDITS = {
    "DeckBuilder.kt": [
        ('''    // Size
    if (deck.deckSize != 100) issues += DeckIssue(IssueLevel.ERROR,
        "Commander decks have exactly 100 cards including the commander; this one has ${deck.deckSize}.")
''', '''    // Size. Chimera (owner, Dec 5): a commander's Rulebreaker can lift the maximum (Whtz, the Bibliophile).
    val rulebreak = ChimeraRulebreaker.rules(commanders.mapNotNull { it.second })
    rulebreak.unknown.forEach { issues += DeckIssue(IssueLevel.WARNING, "Rulebreaker Arcana can't check yet, so check it yourself: $it") }
    if (rulebreak.noMaximum) {
        if (deck.deckSize < 100) issues += DeckIssue(IssueLevel.ERROR,
            "Commander decks need at least 100 cards including the commander (${rulebreak.sources.joinToString()}: no maximum); this one has ${deck.deckSize}.")
    } else if (deck.deckSize != 100) issues += DeckIssue(IssueLevel.ERROR,
        "Commander decks have exactly 100 cards including the commander; this one has ${deck.deckSize}.")
'''),
        ('''        if (knownCommanders && name !in deck.commanders && !card.colors.all { it in identity }) offColor += card.name
    }
''', '''        if (knownCommanders && name !in deck.commanders && !card.colors.all { it in identity }) offColor += card.name
    }
    // Chimera (owner, Dec 5): cards the commanders' Rulebreaker allows outside their colors.
    if (rulebreak.any && offColor.isNotEmpty()) {
        val rb = ChimeraRulebreaker.identity(rulebreak, offColor.mapNotNull { catalog.find(it) }, identity)
        offColor.retainAll(rb.stillOff.toSet())
        if (rb.chosenColors.isNotEmpty()) issues += DeckIssue(IssueLevel.WARNING,
            "Rulebreaker (${rulebreak.sources.joinToString()}): your instants and sorceries use ${identityLabel(rb.chosenColors)} as the extra color.",
            rb.allowed.filterValues { it.startsWith("one extra color") }.keys.toList())
    }
'''),
        ('''    if (offColor.isNotEmpty()) issues += DeckIssue(IssueLevel.ERROR,
''', '''    if (offColor.isNotEmpty()) issues += DeckIssue(if (rulebreak.unknown.isNotEmpty()) IssueLevel.WARNING else IssueLevel.ERROR,
'''),
    ],
    "DeckBuilderScreen.kt": [
        ('''"${draft.deckSize}/100 · ''',
         '''"${draft.deckSize}${if (ChimeraRulebreaker.rules(draft.commanders.mapNotNull(cat::find)).noMaximum) " cards · no max" else "/100"} · '''),
        ('''    val baseQuery = "$query ${contextQuery(commandersOnly, fitsCommander, identity, hasCommander)}".trim()
    LaunchedEffect(baseQuery, filters) {
        delay(if (query.isBlank()) 0 else 220) // debounce typing
        result = withContext(Dispatchers.Default) { lib.search(baseQuery, filters, limit = Int.MAX_VALUE).let { r -> r.copy(cards = r.cards.distinctBy { it.name }) } }
    }
''', '''    // Chimera (owner, Dec 5): a Rulebreaker commander also "fits" the cards outside its colors that its rule allows.
    val rulebreak = remember(draft.commanders) { ChimeraRulebreaker.rules(draft.commanders.mapNotNull(lib.catalog::find)) }
    val rulebreakFit = rulebreak.any && fitsCommander && hasCommander && !commandersOnly
    val baseQuery = "$query ${if (rulebreakFit) "" else contextQuery(commandersOnly, fitsCommander, identity, hasCommander)}".trim()
    LaunchedEffect(baseQuery, filters, rulebreakFit) {
        delay(if (query.isBlank()) 0 else 220) // debounce typing
        result = withContext(Dispatchers.Default) { lib.search(baseQuery, filters, limit = Int.MAX_VALUE).let { r ->
            val cards = r.cards.distinctBy { it.name }.let { cs -> if (rulebreakFit) cs.filter { ChimeraRulebreaker.fits(rulebreak, it, identity) } else cs }
            r.copy(cards = cards, total = if (rulebreakFit) cards.size else r.total) } }
    }
'''),
    ],
    "TableController.kt": [
        ('''                val allowedMainDeckSize = if (importedCommander != null) 99 else 100
                val overflowIds = deck.drop(allowedMainDeckSize).map { it.id }.toSet()
''', '''                val allowedMainDeckSize = if (importedCommander != null) 99 else 100
                // Chimera (owner, Dec 5): a commander whose Rulebreaker removes the maximum (Whtz) has no overflow.
                val noMaximumDeck = importedCommander?.let { c -> ChimeraRulebreaker.noMaximum(c.oracleText ?: supportCatalog?.find(c.name)?.oracleText) } == true
                val overflowIds = if (noMaximumDeck) emptySet() else deck.drop(allowedMainDeckSize).map { it.id }.toSet()
'''),
        ('''        if (cards.size != 99) error("AI ${seat + 1}: expected 99 main-deck cards; found ${cards.size}.")
''', '''        if (cards.size < 99) error("AI ${seat + 1}: expected at least 99 main-deck cards; found ${cards.size}.") // Chimera: Rulebreaker decks can be bigger
'''),
    ],
    "TableWifi.kt": [
        ('''            if (cards.size != 99) error("expected 99 main-deck cards; found ${cards.size}.")
''', '''            if (cards.size < 99) error("expected at least 99 main-deck cards; found ${cards.size}.") // Chimera: Rulebreaker decks can be bigger
'''),
    ],
    "engine/OfflineGame.kt": [
        ('''            if (list.size >= 99) return list.take(99)
''', '''            if (list.size >= 99) return list // Chimera (owner, Dec 5): a Rulebreaker deck (Whtz) keeps every card; deck checks flag oversize decks
'''),
        ('''        val filled = if (supported.size >= 99) supported.take(99) else''', '''        val filled = if (supported.size >= 99) supported /* Chimera: Rulebreaker decks keep every card */ else'''),
    ],
}


def patch(app: Path) -> None:
    src = app / "src/main/java/com/arcanatable"
    out = {}
    for name, edits in EDITS.items():
        text = (src / name).read_text(encoding="utf-8")
        if name == "DeckBuilder.kt" and MARK in text:
            raise RuntimeError("Rulebreaker patch already applied")
        for old, new in edits:
            n = text.count(old)
            if n != 1:
                raise RuntimeError(f"Rulebreaker anchor in {name} matched {n} times: {old[:70]!r}")
            text = text.replace(old, new)
        out[name] = text
    for name, text in out.items():
        (src / name).write_text(text, encoding="utf-8")
    print("Rulebreaker: deck checks, builder, import and game setup")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: patch_rulebreaker.py STAGED_ANDROID_APP")
    patch(Path(sys.argv[1]))
