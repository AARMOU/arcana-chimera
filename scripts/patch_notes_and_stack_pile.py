#!/usr/bin/env python3
"""Owner, Dec 29: notes close by themselves, and the stack pile can be hidden. After patch_card_popups.py.

- "popup notifications when a player chooses something that requires to tap ok to close it. I want those to auto close"
- "Make the stack little popup thing toggleable and have a hide button like the recently played cards"
See ChimeraNotes.kt. Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

NAME = Path(__file__).stem
src = Path(sys.argv[1]) / "src/main/java/com/arcanatable"


def sub(name, old, new):
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(old) != 1:
        sys.exit(f"{NAME}: {name}: expected 1 match, found {s.count(old)}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


sub("TableArgentum.kt", """            // Online connection news (dropped, reconnecting, back): shown, not treated as an error.
            message = incoming.optString("message")
""", """            // Online connection news (dropped, reconnecting, back): shown, not treated as an error.
            // During a game it is a note that closes by itself (owner, Dec 29); before one there is no table to show it on.
            if (argentumSnapshot != null && !homeOpen) ChimeraNotes.add(incoming.optString("message")) else message = incoming.optString("message")
""")

C = "ArgentumCardPick.kt"
sub(C, """    if (stack.isEmpty()) return
    var zoomed by remember { mutableStateOf<PickCard?>(null) }
    val cardWidth = 72.dp
""", """    if (stack.isEmpty()) return
    // Folded into a small tab at the screen edge, like the recent-plays strip; it stays that way until opened again.
    if (!ChimeraAssist.stackPileOpen.value) {
        androidx.compose.material3.Text("‹ STACK ${stack.size}", color = CounterGold, fontSize = 11.sp, fontWeight = FontWeight.Black,
            modifier = Modifier.align(Alignment.CenterEnd).clip(RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp)).background(Color(0xE6101615))
                .border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp))
                .clickable { ChimeraAssist.stackPileOpen.set(true) }.padding(horizontal = 10.dp, vertical = 16.dp).testTag("stack-pile-tab"))
        return
    }
    var zoomed by remember { mutableStateOf<PickCard?>(null) }
    val cardWidth = 72.dp
""")
sub(C, """horizontalAlignment = Alignment.CenterHorizontally) {
        StudioText("ArgentumCardPick.Text.11",""", """horizontalAlignment = Alignment.CenterHorizontally) {
        androidx.compose.material3.Text("hide ›", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            modifier = Modifier.padding(bottom = 6.dp).width(cardWidth).clip(RoundedCornerShape(6.dp)).background(Color(0xE6101615))
                .clickable { ChimeraAssist.stackPileOpen.set(false) }.padding(vertical = 10.dp).testTag("stack-pile-hide"))
        StudioText("ArgentumCardPick.Text.11",""")

sub("TableOverlaysB.kt", """optionPrefs.edit().putFloat("chimera_reveal_seconds", revealedPopupSeconds).apply() }) } }
""", """optionPrefs.edit().putFloat("chimera_reveal_seconds", revealedPopupSeconds).apply() },
        showStackPile, { v -> showStackPile = v; optionPrefs.edit().putBoolean("adjust_stack_pile", v).apply(); if (v) ChimeraAssist.stackPileOpen.set(true) }) } }
""")
print(f"{NAME}: ok")
