#!/usr/bin/env python3
"""Chimera-only (owner, Dec 5): every screen shows what is on a permanent now (overlay: ChimeraCardMarks.kt).

"Counters and such on creatures are too difficult to differentiate on some screens, e.g. the combat screen. Also it
doesn't show attachments or anything on that screen." The Forge bridge now sends each permanent's keywords (granted
ones too), the Auras/Equipment attached and its base power/toughness. This patch:

* GameCard: basePower, baseToughness, keywordLabels ("Protection from red"), attachments ("Sword of X (Equipment)").
* ArgentumBackend: reads them (attachment names looked up from the same table update).
* CardFace (used by the board, table view, combat, damage, choices, skins): counters in their own colours, the
  number of attachments, and power/toughness coloured against the base.
* Combat tiles: counters, attachments by name and the power/toughness change under each creature; the stack
  picker shows counters too.

Fail-closed: each anchor must match exactly once. Apply to an ephemeral staged Arcana donor, NEVER to arcana_table.
"""
from pathlib import Path
import sys

MARK = "ChimeraCardMarkings("

COUNTERS_OLD = '''        val visibleCounters = card.counters.entries.filter { it.value > 0 }
        // Counters: small corner badges ("+1/+1 ×8"), not a strip across the art.
        if (showCounters && visibleCounters.isNotEmpty()) Column(Modifier.align(Alignment.BottomStart).padding(start = 3.dp, bottom = 3.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            visibleCounters.take(2).forEach { (name, amount) ->
                StudioText("TableBoardViews.Text.65", "Table and player", true, if (amount == 1) name else "$name ×$amount", color = Ink, fontSize = 8.sp, fontWeight = FontWeight.Black, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(CounterGold).padding(horizontal = 4.dp, vertical = 1.dp))
            }
            if (visibleCounters.size > 2) StudioText("TableBoardViews.Text.66", "Table and player", true, "+${visibleCounters.size - 2} more", color = Ink, fontSize = 7.sp, fontWeight = FontWeight.Black, maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(CounterGold).padding(horizontal = 4.dp, vertical = 1.dp))
        }
'''
COUNTERS_NEW = '''        // Chimera (owner, Dec 5): counters in their own colours, attachments, sized for the card (ChimeraCardMarks.kt).
        ChimeraCardMarkings(card, showCounters)
'''

EDITS = {
    "TableModel.kt": [
        ('''    val attachedTo: Int? = null,
)
''', '''    val attachedTo: Int? = null,
    /** Chimera (owner, Dec 5): the printed/base power and toughness, to show a buff or a shrink. */
    val basePower: Int? = null,
    val baseToughness: Int? = null,
    /** Chimera: keywords as the engine has them now, full titles ("Protection from red", "Ward {2}"). */
    val keywordLabels: List<String> = emptyList(),
    /** Chimera: the Auras, Equipment and Fortifications attached, "Name (Equipment)". */
    val attachments: List<String> = emptyList(),
)
'''),
    ],
    "ArgentumBackend.kt": [
        ('''                        attachedTo = card.optString("attachedTo").takeUnless { it.isBlank() || it == "null" }?.let(::cardId),
''', '''                        attachedTo = card.optString("attachedTo").takeUnless { it.isBlank() || it == "null" }?.let(::cardId),
                        // Chimera (owner, Dec 5): base stats, granted keywords and what is attached, for every screen.
                        basePower = card.opt("basePower")?.toString()?.toIntOrNull(),
                        baseToughness = card.opt("baseToughness")?.toString()?.toIntOrNull(),
                        keywordLabels = card.optJSONArray("keywordTitles").names().filter(String::isNotBlank),
                        attachments = card.optJSONArray("attachments").names().mapNotNull { aid ->
                            cards.optJSONObject(aid)?.let { a ->
                                val t = a.optString("typeLine")
                                val kind = when { t.contains("Equipment", true) -> "Equipment"; t.contains("Aura", true) -> "Aura"; t.contains("Fortification", true) -> "Fortification"; else -> null }
                                if (a.optBoolean("isFaceDown")) "Face-down card" else a.optString("name", "Card") + (kind?.let { " ($it)" } ?: "")
                            }
                        },
'''),
    ],
    "TableBoardViews.kt": [
        (COUNTERS_OLD, COUNTERS_NEW),
        ('''color = if (card.damage > 0) Color(0xFFFFB4A8) else Color.White, fontSize = 9.sp''',
         '''color = if (card.damage > 0) Color(0xFFFFB4A8) else ChimeraCardMarks.ptColor(card) ?: Color.White, fontSize = 9.sp'''),
    ],
    "CombatStackBoard.kt": [
        ('''        KeywordBadges(piece.card)
''', '''        KeywordBadges(piece.card)
        ChimeraCardDetails(piece.card) // Chimera (owner, Dec 5): counters, attachments, power/toughness change
'''),
        ('''                        if (card != null) CardFace(card.copy(combatRole = null), Modifier.fillMaxWidth(), onClick = {}, onLongClick = {}, showCounters = false)''',
         '''                        if (card != null) CardFace(card.copy(combatRole = null), Modifier.fillMaxWidth(), onClick = {}, onLongClick = {}, showCounters = true)'''),
    ],
}


def patch(app: Path) -> None:
    src = app / "src/main/java/com/arcanatable"
    out = {}
    for name, edits in EDITS.items():
        text = (src / name).read_text(encoding="utf-8")
        if MARK in text:
            raise RuntimeError("card marks patch already applied")
        for old, new in edits:
            n = text.count(old)
            if n != 1:
                raise RuntimeError(f"card marks anchor in {name} matched {n} times: {old[:70]!r}")
            text = text.replace(old, new)
        out[name] = text
    for name, text in out.items():
        (src / name).write_text(text, encoding="utf-8")
    print("Card marks: coloured counters, attachments, buffs and keywords on every screen")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: patch_card_marks.py STAGED_ANDROID_APP")
    patch(Path(sys.argv[1]))
