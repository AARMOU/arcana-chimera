#!/usr/bin/env python3
"""Owner, Dec 28 ("There is also a scrolling bug in table view"): once you scroll the table it stays put until the next turn.

Fail-closed: every anchor must match exactly the expected number of times.
"""
import sys
from pathlib import Path

NAME = Path(__file__).stem
src = Path(sys.argv[1]) / "src/main/java/com/arcanatable"


def sub(name, old, new, count=1):
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(old) != count:
        sys.exit(f"{NAME}: {name}: expected {count} match(es), found {s.count(old)}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


M = "TableMainLayout.kt"
# While paused nothing scrolls the table (a change of defenders took it back to the active player).
sub(M, "                val target = if (ChimeraFollow.following(chimeraTurn)) chimeraTarget else activePlayer\n                if (target in players.indices) {",
    "                val target = if (ChimeraFollow.following(chimeraTurn)) chimeraTarget else activePlayer\n"
    "                if (target in players.indices && !(ChimeraAssist.expandActive.value && !ChimeraFollow.following(chimeraTurn))) {")
# A finger on the table is always yours, also while the table is moving by itself.
sub(M, "            LazyVerticalGrid(\n                columns = GridCells.Fixed(overviewColumns.coerceAtLeast(1)),",
    "            LaunchedEffect(overviewGridState, chimeraTurn) { overviewGridState.interactionSource.interactions.collect {\n"
    "                if (it is androidx.compose.foundation.interaction.DragInteraction.Start) ChimeraFollow.pause(chimeraTurn) } }\n"
    "            LazyVerticalGrid(\n                columns = GridCells.Fixed(overviewColumns.coerceAtLeast(1)),")
print(f"{NAME}: ok")
