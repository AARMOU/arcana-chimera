#!/usr/bin/env python3
"""Chimera-only: other players' spells in a bar you can open, like MTG Arena (owner, Nov 30; overlay: ChimeraStackSpotlight.kt).

* Stack items keep their rules text, type line and mana cost (Forge sends them; Arcana dropped them).
* A one-line spell bar sits above your hand (tap it for the big card); the small stack pile, the 2-second played
  popup and the "targets you" note step aside while it is showing. The permanent pop-ups at the top are untouched.
* Smart stops: "Pass to my turn" always stops for another player's spell or ability when you can respond to it; when
  you can't, the big card still stays up for a moment before passing on. "Skip when I can't respond" waits longer too.

Run after patch_table_assist.py. Fail-closed: every anchor must match exactly once; nothing is written unless all
match. Apply to an ephemeral staged Arcana donor, NEVER to arcana_table.
"""
from pathlib import Path
import sys

MARK = "ChimeraStackSpotlight"

EDITS = {
    "ArgentumBackend.kt": [
        ("    val targetCount: Int = targetIds.size,\n)\n",
         "    val targetCount: Int = targetIds.size,\n"
         "    /** Chimera (owner, Nov 30): what the card says, for the big stack card. */\n"
         "    val typeLine: String = \"\", val oracleText: String = \"\", val manaCost: String = \"\",\n)\n"),
        ("                    targetCount = chosen?.length() ?: 0,\n",
         "                    targetCount = chosen?.length() ?: 0,\n"
         "                    typeLine = card.optString(\"typeLine\").takeUnless { it == \"null\" }.orEmpty(),\n"
         "                    oracleText = card.optString(\"oracleText\").takeUnless { it == \"null\" }.orEmpty(),\n"
         "                    manaCost = card.optString(\"manaCost\").takeUnless { it == \"null\" }.orEmpty(),\n"),
    ],
    "TableOverlays.kt": [
        ("        if (argentumEnabled && !homeOpen && gameInProgress && showStackPile) StackPile(argentumSnapshot?.stack.orEmpty(), onOpenStack = { stackOpen = true })\n",
         "        if (argentumEnabled && !homeOpen && gameInProgress && showStackPile && !chimeraSpotlightShowing) StackPile(argentumSnapshot?.stack.orEmpty(), onOpenStack = { stackOpen = true })\n"
         "        ChimeraStackSpotlight(this@TableOverlays) // owner, Nov 30: other players' spells big, like MTG Arena\n"),
        ("            argentumSnapshot?.incomingAlerts()?.firstOrNull()?.let { alert ->\n"
         "                TargetingAlertPanel(",
         "            argentumSnapshot?.incomingAlerts()?.firstOrNull()?.takeIf { !chimeraSpotlightShowing }?.let { alert ->\n"
         "                TargetingAlertPanel("),
        ("        if (argentumEnabled && !homeOpen) PlayFeedOverlay(if (showPlayedPopup) playPopup else null,",
         "        if (argentumEnabled && !homeOpen) PlayFeedOverlay(if (showPlayedPopup && !chimeraSpotlightShowing) playPopup else null,"),
    ],
    "TableEffects.kt": [
        ("        if (ChimeraAssist.stopSpellCast.value && ChimeraPlayState.stackStopSeen != stackStopKey && argentumPendingDecision == null) {\n",
         "        // Owner, Nov 30 (like MTG Arena): also stop whenever you can respond to it, whatever this setting says.\n"
         "        val chimeraCanAnswer = snapshot.priorityPlayer == localSeat && !ChimeraAssist.nothingToDo(snapshot.legalActions)\n"
         "        if ((ChimeraAssist.stopSpellCast.value || chimeraCanAnswer) && ChimeraPlayState.stackStopSeen != stackStopKey && argentumPendingDecision == null) {\n"),
        ("        val outcome = ArgentumPassing.next(\n",
         "        // Owner, Nov 30: nothing to respond with, but the big card stays up a moment so you see what was cast.\n"
         "        if (ChimeraAssist.spotlight.value && snapshot.priorityPlayer == localSeat && snapshot.stack.any { !it.isYours }) {\n"
         "            delay(1300)\n"
         "            if (argentumSnapshot !== snapshot || argentumAwaitingUpdate || passToMyTurnFrom == null) return@LaunchedEffect\n"
         "        }\n"
         "        val outcome = ArgentumPassing.next(\n"),
        ("        delay(700) // long enough to see what just happened\n",
         "        delay(if (ChimeraAssist.spotlight.value && snapshot.stack.any { !it.isYours }) 1500 else 700) // long enough to see what just happened\n"),
    ],
}


def patch(app: Path) -> None:
    src = app / "src/main/java/com/arcanatable"
    if MARK in (src / "TableOverlays.kt").read_text(encoding="utf-8"):
        raise ValueError("stack-spotlight patch already applied")
    if not (src / "ChimeraStackSpotlight.kt").exists():
        raise ValueError("ChimeraStackSpotlight.kt overlay missing")
    staged = {}
    for name, edits in EDITS.items():
        text = (src / name).read_text(encoding="utf-8")
        for old, new in edits:
            count = text.count(old)
            if count != 1:
                raise ValueError(f"{name}: stack-spotlight anchor found {count} times, expected 1: {old[:70]!r}")
            text = text.replace(old, new)
        staged[name] = text
    for name, text in staged.items():
        (src / name).write_text(text, encoding="utf-8")
    print("Other players' spells shown big, with smart stops")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: patch_stack_spotlight.py STAGED_ANDROID_APP")
    patch(Path(sys.argv[1]))
