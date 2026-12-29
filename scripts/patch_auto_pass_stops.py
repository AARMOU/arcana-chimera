#!/usr/bin/env python3
"""Owner, Dec 28: "avatars wrath was cast and I had no way to respond to it. It also wouldn't let me hide the commander
placement option to view the table."

- "Pass to my turn" also stops for another player's spell or ability that would hit your permanents without targeting
  them (the engine says so: ArcanaForgeHost.hitsYours). It only looked at targets.
- Yes/no questions have VIEW TABLE like every other question; the strip at the top brings the question back.

Fail-closed: every anchor must match exactly the expected number of times.
Usage: patch_auto_pass_stops.py APP_DIR
"""
import sys
from pathlib import Path

NAME = "patch_auto_pass_stops"
src = Path(sys.argv[1]) / "src/main/java/com/arcanatable"


def sub(name, old, new, count=1):
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(old) != count:
        sys.exit(f"{NAME}: {name}: expected {count} match(es), found {s.count(old)}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


sub("ArgentumBackend.kt", "    val targetYours: List<Boolean> = emptyList(), val targetIsPlayer: List<Boolean> = emptyList(),\n)",
    "    val targetYours: List<Boolean> = emptyList(), val targetIsPlayer: List<Boolean> = emptyList(),\n"
    "    /** Chimera (owner, Dec 28): it would hit your permanents without targeting them (a board wipe). */\n"
    "    val hitsYou: Boolean = false,\n)")
sub("ArgentumBackend.kt", "                    targetCount = chosen?.length() ?: 0,\n",
    "                    targetCount = chosen?.length() ?: 0,\n                    hitsYou = card.optBoolean(\"chimeraHitsYou\"),\n")
sub("ArgentumPassing.kt", "            item.targetCount > item.targetIds.size ||\n",
    "            item.hitsYou || item.targetCount > item.targetIds.size ||\n")
sub("ArgentumPassing.kt", "$opponentStackItem targets you or your cards. You can respond.", "$opponentStackItem affects you or your cards. You can respond.")
sub("TableOverlays.kt", "                if (kind !in setOf(\"YesNoDecision\", \"BatchYesNoDecision\")) StudioTextButton(\"TableOverlays.TextButton.37\"",
    "                StudioTextButton(\"TableOverlays.TextButton.37\"")
print(f"{NAME}: ok")
