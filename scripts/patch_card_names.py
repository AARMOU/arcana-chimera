#!/usr/bin/env python3
"""Owner, Dec 20 ("Why is this card unavailable?": 4 Lorien Revealed flagged "Not in this build's library"): Forge names
93 cards with accents (Lórien Revealed, Barad-dûr, Andúril...); deck sites and most lists write them plainly. Forge
accepts both, but Arcana's card library matched names exactly. Now the library also finds a card by its accent-free
spelling (cardKey, ChimeraNames.kt), and search does too ("lorien" finds Lórien Revealed). Exact names still win.

Fail-closed: every anchor must match exactly once. Usage: patch_card_names.py APP_DIR
"""
import sys
from pathlib import Path

NAME = "patch_card_names"
p = Path(sys.argv[1]) / "src/main/java/com/arcanatable/DeckSupport.kt"
s = p.read_text(encoding="utf-8")
pairs = [
    ('''    private val playable: List<SupportedCard>
''',
     '''    private val playable: List<SupportedCard>
    /** Chimera (owner, Dec 20): the same cards by their accent-free name (Lórien Revealed = lorien revealed). */
    private val byFolded: Map<String, SupportedCard>
'''),
    ('''        byLower = map
        playable = map.values.filter { it.kind != "token" }.sortedBy { it.name.lowercase(Locale.ROOT) }
    }''',
     '''        byLower = map
        playable = map.values.filter { it.kind != "token" }.sortedBy { it.name.lowercase(Locale.ROOT) }
        val folded = HashMap<String, SupportedCard>()
        map.values.forEach { card -> folded.putIfAbsent(cardKey(card.name), card) }
        byFolded = folded
    }'''),
    ('''        val front = key.substringBefore(" // ").trim()
        return if (front != key) byLower[front]?.takeIf { it.kind != "token" } else null
    }''',
     '''        val front = key.substringBefore(" // ").trim()
        if (front != key) byLower[front]?.takeIf { it.kind != "token" }?.let { return it }
        // Chimera (owner, Dec 20): accent-free spellings from deck lists ("Lorien Revealed")
        return byFolded[cardKey(key)]?.takeIf { it.kind != "token" } ?: byFolded[cardKey(front)]?.takeIf { it.kind != "token" }
    }'''),
    ('''        val q = query.trim().lowercase(Locale.ROOT)
        if (q.length < 2) return emptyList()
        fun rank(card: SupportedCard): Int {
            val name = card.name.lowercase(Locale.ROOT)''',
     '''        val q = cardKey(query) // Chimera (owner, Dec 20): "lorien" finds Lórien Revealed
        if (q.length < 2) return emptyList()
        fun rank(card: SupportedCard): Int {
            val name = cardKey(card.name)'''),
    ("        return playable.asSequence().filter { it.name.lowercase(Locale.ROOT).contains(q) }",
     "        return playable.asSequence().filter { cardKey(it.name).contains(q) }"),
]
for old, new in pairs:
    if new in s:
        continue
    if s.count(old) != 1:
        sys.exit(f"{NAME}: DeckSupport.kt: expected 1 match, found {s.count(old)}:\n{old[:150]}")
    s = s.replace(old, new)
p.write_text(s, encoding="utf-8")

# The deck builder's library search (CardLibrary): names, faces and words indexed accent-free, queries folded the same way
lib = Path(sys.argv[1]) / "src/main/java/com/arcanatable/CardLibrary.kt"
ls = lib.read_text(encoding="utf-8")
for old, new in [
    ("        val name = card.name.lowercase(Locale.ROOT)\n        val allNames = (listOf(card.name) + card.faceNames).map { it.lowercase(Locale.ROOT) }",
     "        val name = cardKey(card.name) // Chimera (owner, Dec 20): accent-free, so \"lorien\" finds Lórien Revealed\n"
     "        val allNames = (listOf(card.name) + card.faceNames).map { cardKey(it) }"),
    ("    fun indexed(name: String): Indexed? = catalog.find(name)?.let { byName[it.name.lowercase(Locale.ROOT)] }",
     "    fun indexed(name: String): Indexed? = catalog.find(name)?.let { byName[cardKey(it.name)] }"),
    ("    fun search(query: String, limit: Int = 300): Result {\n        val parsed = CardQuery.parse(query)",
     "    fun search(query: String, limit: Int = 300): Result {\n        val parsed = CardQuery.parse(foldNames(query))"),
    ("    fun search(query: String, filters: CardFilters, limit: Int = 300): Result {\n        val parsed = CardQuery.parse(query)",
     "    fun search(query: String, filters: CardFilters, limit: Int = 300): Result {\n        val parsed = CardQuery.parse(foldNames(query))"),
    ("        val q = prefix.trim().lowercase(Locale.ROOT)\n        if (q.length < 2) return emptyList()\n        val starts = cards.filter",
     "        val q = cardKey(prefix)\n        if (q.length < 2) return emptyList()\n        val starts = cards.filter"),
    ("    /** Set codes present in this library, for the Set picker. */",
     "    /** Chimera (owner, Dec 20): accents off the query's words, as the index has them (oracle text keeps its own). */\n"
     "    private fun foldNames(query: String): String = if (query.all { it.code < 128 }) query else cardKey(query)\n\n"
     "    /** Set codes present in this library, for the Set picker. */"),
]:
    if new in ls:
        continue
    if ls.count(old) != 1:
        sys.exit(f"{NAME}: CardLibrary.kt: expected 1 match, found {ls.count(old)}:\n{old[:150]}")
    ls = ls.replace(old, new)
lib.write_text(ls, encoding="utf-8")
print(f"{NAME}: ok")
