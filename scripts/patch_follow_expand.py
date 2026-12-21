#!/usr/bin/env python3
"""Chimera-only: the table view opens the active player's board on their player card (owner, Nov 29).

The Nov 23 "follow the active player" only shrank the other player cards (compact) and scrolled to the active one;
each player card's own board (the expand arrow) stayed as the player left it, so the active player's table never
opened by itself. Now, while following is on (Options, on by default) and not paused by your own scrolling or
zooming, each turn change opens the active player's board and closes the others'; during an attack the defender's
board opens too. Within a turn you can still open or close any card yourself.

Also: following was paused by its own jump to the active player when the jump was instant (reduced motion); a
jump now counts as yours only once the table's own scrolling has stopped for a moment.

Run after patch_table_assist.py. Fail-closed: every anchor must match exactly once; nothing is written unless all
match. Apply to an ephemeral staged Arcana donor, NEVER to arcana_table.
"""
from pathlib import Path
import sys

MARK = "chimeraAutoExpand"

EDITS = {
    "TableBoardViews.kt": [
        ("tableZoom: MutableFloatState, onTableZoomEnd: (Float) -> Unit, canReorder: Boolean = true, isLastSeat: Boolean = false) {\n"
         "    // A turn change must not expand or collapse a player's overview panel.\n"
         "    var expanded by rememberSaveable(player.id) { mutableStateOf(false) }\n",
         "tableZoom: MutableFloatState, onTableZoomEnd: (Float) -> Unit, canReorder: Boolean = true, isLastSeat: Boolean = false,\n"
         "    chimeraAutoExpand: Boolean? = null) {\n"
         "    // A turn change must not expand or collapse a player's overview panel.\n"
         "    var expanded by rememberSaveable(player.id) { mutableStateOf(false) }\n"
         "    // Chimera (owner, Nov 29): while the table follows the active player, a turn change (or an attack on this\n"
         "    // player) opens this board when it's theirs and closes it otherwise. null: not following, leave it alone.\n"
         "    androidx.compose.runtime.LaunchedEffect(chimeraAutoExpand, turnNumber) { if (chimeraAutoExpand != null) expanded = chimeraAutoExpand }\n"),
    ],
    "TableMainLayout.kt": [
        ("                        compact = compactOverview || (chimeraExpanded.isNotEmpty() && index !in chimeraExpanded),\n",
         "                        compact = compactOverview || (chimeraExpanded.isNotEmpty() && index !in chimeraExpanded),\n"
         "                        chimeraAutoExpand = if (chimeraExpanded.isEmpty()) null else index in chimeraExpanded,\n"),
        ("                    } finally { ChimeraFollow.programmatic = false }\n",
         "                    } finally { ChimeraFollow.programmatic = false; ChimeraFollow.programmaticAt = android.os.SystemClock.uptimeMillis() }\n"),
        ("                if (overviewGridState.isScrollInProgress && !ChimeraFollow.programmatic) ChimeraFollow.pause(chimeraTurn)\n",
         "                if (overviewGridState.isScrollInProgress && !ChimeraFollow.programmatic && !ChimeraFollow.justJumped()) ChimeraFollow.pause(chimeraTurn)\n"),
    ],
}


def patch(app: Path) -> None:
    src = app / "src/main/java/com/arcanatable"
    if MARK in (src / "TableBoardViews.kt").read_text(encoding="utf-8"):
        raise ValueError("follow-expand patch already applied")
    if "fun justJumped(" not in (src / "ChimeraTableAssist.kt").read_text(encoding="utf-8"):
        raise ValueError("ChimeraTableAssist.kt overlay without ChimeraFollow.justJumped")
    staged = {}
    for name, edits in EDITS.items():
        text = (src / name).read_text(encoding="utf-8")
        for old, new in edits:
            count = text.count(old)
            if count != 1:
                raise ValueError(f"{name}: follow-expand anchor found {count} times, expected 1: {old[:70]!r}")
            text = text.replace(old, new)
        staged[name] = text
    for name, text in staged.items():
        (src / name).write_text(text, encoding="utf-8")
    print("The table view opens the active player's board")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: patch_follow_expand.py STAGED_ANDROID_APP")
    patch(Path(sys.argv[1]))
