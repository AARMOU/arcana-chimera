#!/usr/bin/env python3
"""Owner, Dec 28: "It also highlights cards that aren't playable. If I select a card to look at, move to a different
phase, it still shows the card as playable."

Green now means one thing: you can play or use this now.
- The card you picked in hand gets a white ring (it had the playable green and kept it through every phase).
- A tapped permanent has a plain border (it was green as well).
- After you pass, and while auto-passing, nothing glows until it is your move again.
- The graveyard and exile windows mark only cards you can use now, not ones you can't pay for.
- A card with no legal target says so instead of "Not enough spendable mana".

Fail-closed: every anchor must match exactly the expected number of times.
Usage: patch_play_highlight.py APP_DIR
"""
import sys
from pathlib import Path

NAME = "patch_play_highlight"
src = Path(sys.argv[1]) / "src/main/java/com/arcanatable"


def sub(name, old, new, count=1):
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(old) != count:
        sys.exit(f"{NAME}: {name}: expected {count} match(es), found {s.count(old)}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


sub("TableBoardViews.kt", "if (glow) Mint else if (card.tapped) Mint else Color.White.copy(alpha = 0.28f)",
    "if (glow) Mint else if (card.tapped) Color.White.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.28f)")
sub("TableBoardViews.kt", "highlightedCardId) Modifier.border(3.dp, Mint, RoundedCornerShape(8.dp)) else Modifier)",
    "highlightedCardId) Modifier.chimeraPicked() else Modifier)")
sub("StudioHandCanvas.kt", "if (state.selected==card.id) Modifier.border(2.dp,Mint,shape) else Modifier",
    "if (state.selected==card.id) Modifier.border(2.dp,androidx.compose.ui.graphics.Color.White,shape).padding(2.dp) else Modifier")
sub("TableController.kt", "    var argentumAwaitingUpdate by run { mutableStateOf(false) }\n",
    "    var argentumAwaitingUpdate by run { mutableStateOf(false) }\n"
    "    /** Chimera (owner, Dec 28): the move just sent was a pass, so what the last table offered is over. */\n"
    "    var chimeraPassSent by run { mutableStateOf(false) }\n")
sub("TableController.kt", "    val argentumPlayableIds: Set<Int> get() = argentumSnapshot?.let { snap ->\n",
    "    val argentumPlayableIds: Set<Int> get() = argentumSnapshot?.takeUnless { passToMyTurnFrom != null || argentumAwaitingUpdate && chimeraPassSent }?.let { snap ->\n")
sub("TableArgentum.kt", "    if (sent) {\n        argentumAwaitingUpdate = true\n",
    "    if (sent) {\n        chimeraPassSent = type == \"PassPriority\"\n        argentumAwaitingUpdate = true\n")
sub("TableOverlaysB.kt", "ArgentumActions.forCardServerId(snapshot.legalActions, snapshot.serverCardIds[card.id]).isNotEmpty()\n            }.map",
    "ArgentumActions.forCardServerId(snapshot.legalActions, snapshot.serverCardIds[card.id]).any { it.optBoolean(\"isAffordable\", true) }\n            }.map")
sub("ArgentumScreens.kt", '"Stack and actions", false, "Not enough spendable mana. Activate conditional mana sources first."',
    '"Stack and actions", true, info.optString("chimeraWhyNot").ifBlank { "Not enough spendable mana. Activate conditional mana sources first." }')
sub("TableArgentum.kt", "        message = \"Not enough spendable mana yet. Activate Treasure, Goose/Food, or other conditional mana sources first.\"\n",
    "        message = info.optString(\"chimeraWhyNot\").ifBlank { \"Not enough spendable mana yet. Activate Treasure, Goose/Food, or other conditional mana sources first.\" }\n")
sub("ArgentumScreens.kt", "right now (wrong timing, not enough mana, or not your priority).", "right now (wrong timing, no legal target, not enough mana, or not your priority).")
# Mana divided between colors (it used to end the game): the rows are named "Blue mana", not "Object"
sub("TableArgentum.kt", '?: snap?.targets?.get(id)?.name ?: "Object ${id.takeLast(6)}"',
    '?: snap?.targets?.get(id)?.name ?: if (id.startsWith("mana:")) "${id.removePrefix("mana:").replaceFirstChar { it.uppercase() }} mana" else "Object ${id.takeLast(6)}"')
print(f"{NAME}: ok")
