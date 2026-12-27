#!/usr/bin/env python3
"""Chimera-only: boards shrink their cards to fit before they scroll (owner, Nov 29; overlay: ChimeraBoardFit.kt).

"I want the tables to automatically resize to fit cards until they can't go any smaller and require scrolling."

* Board view (one player's battlefield): the card width is the largest, up to the size you pinched to, at which every
  type group's rows fit the battlefield panel; at the smallest readable size the panel scrolls as before.
* Table view (the board that opens on a player card): the smallest card per row drops, from Arcana's 116 dp (62 dp
  compact) times your pinch, until the whole open board fits the table's height under the card's header; rows
  still stretch to the panel's width.
* Studio › Looks › Board card size: Fit to screen (default) or Fixed (sizes and pinch exactly as before).

Run after patch_follow_expand.py. Fail-closed: every anchor must match exactly once; nothing is written unless all
match. Apply to an ephemeral staged Arcana donor, NEVER to arcana_table.
"""
from pathlib import Path
import sys

MARK = "ChimeraBoardFit"
IMPORT = "import androidx.compose.ui.platform.LocalDensity\n"
IMPORT_NEW = IMPORT + "import androidx.compose.ui.layout.onSizeChanged\n"

EDITS = {
    "TableBoardViews.kt": [
        (IMPORT, IMPORT_NEW),
        # ---- board view
        ("        // without your edit. One panel now holds both, so its ID (and your Background) never changes.\n"
         "        Box(Modifier.fillMaxWidth().weight(1f).studioPanel(\"TableBoardViews.Panel.1\"",
         "        // without your edit. One panel now holds both, so its ID (and your Background) never changes.\n"
         "        var chimeraBoardPx by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) } // owner, Nov 29: fit\n"
         "        Box(Modifier.fillMaxWidth().weight(1f).onSizeChanged { chimeraBoardPx = it }.studioPanel(\"TableBoardViews.Panel.1\""),
        ("                LazyColumn(\n"
         "                    state = battlefieldListState,\n",
         "                // Chimera (owner, Nov 29): cards shrink so the whole battlefield fits, down to a floor; then it scrolls.\n"
         "                val chimeraDensity = LocalDensity.current\n"
         "                val chimeraCardWidth = run {\n"
         "                    val pinched = battlefieldCardWidth * boardZoom.floatValue\n"
         "                    if (!ChimeraAssist.boardFit.value || chimeraBoardPx.width == 0 || chimeraBoardPx.height == 0) pinched\n"
         "                    else {\n"
         "                        val groups = battlefieldGroups(standalone).map { (_, cards) ->\n"
         "                            val stacks = if (engineGame && stackIdenticalCards) stackIdentical(cards, attachedByHost.keys) else cards.map { CardStack(listOf(it)) }\n"
         "                            stacks.map { st -> ChimeraBoardFit.slot(st.top, st.count, if (st.count == 1) attachedByHost[st.top.id].orEmpty().size else 0, spreadHosts[st.top.id] == true) }\n"
         "                        }\n"
         "                        val wDp = with(chimeraDensity) { chimeraBoardPx.width.toDp().value } - 16f // padding 5 + content 3, each side\n"
         "                        val hDp = with(chimeraDensity) { chimeraBoardPx.height.toDp().value } - 16f\n"
         "                        ChimeraBoardFit.boardWidth(groups, wDp, hDp, pinched.value).dp\n"
         "                    }\n"
         "                }\n"
         "                LazyColumn(\n"
         "                    state = battlefieldListState,\n"),
        ("WrappingCardStacks(stacks, battlefieldCardWidth * boardZoom.floatValue) { stack, width ->",
         "WrappingCardStacks(stacks, chimeraCardWidth) { stack, width ->"),
        # ---- table view (player cards)
        ("    chimeraAutoExpand: Boolean? = null) {\n",
         "    chimeraAutoExpand: Boolean? = null, chimeraFitHeightDp: Float? = null) {\n"),
        ("    androidx.compose.runtime.LaunchedEffect(chimeraAutoExpand, turnNumber) { if (chimeraAutoExpand != null) expanded = chimeraAutoExpand }\n",
         "    androidx.compose.runtime.LaunchedEffect(chimeraAutoExpand, turnNumber) { if (chimeraAutoExpand != null) expanded = chimeraAutoExpand }\n"
         "    var chimeraPanelPx by remember { mutableStateOf(0) } // owner, Nov 29: the open board's width, for fitting\n"
         "    val chimeraDensity = LocalDensity.current\n"),
        ('Column(Modifier.fillMaxWidth().pinchToZoom(tableZoom, onTableZoomEnd).testTag("table-card-zoom")',
         'Column(Modifier.fillMaxWidth().onSizeChanged { chimeraPanelPx = it.width }.pinchToZoom(tableZoom, onTableZoomEnd).testTag("table-card-zoom")'),
        ("                    cardGroups.forEach { (title, cards) ->\n",
         "                    // Chimera (owner, Nov 29): fewer, smaller cards per row until the whole open board fits the table.\n"
         "                    val chimeraTableMin = chimeraFitHeightDp?.takeIf { chimeraPanelPx > 0 }?.let { fitH ->\n"
         "                        val wDp = with(chimeraDensity) { chimeraPanelPx.toDp().value }\n"
         "                        ChimeraBoardFit.tableMinWidth(cardGroups.map { g -> g.second.map { it.tapped } }, wDp, fitH,\n"
         "                            (if (compact) 62f else 116f) * tableZoom.floatValue, (if (compact) 120f else 190f) * tableZoom.floatValue).dp\n"
         "                    }\n"
         "                    cardGroups.forEach { (title, cards) ->\n"),
        ("                            val minCardWidth = (if (compact) 62.dp else 116.dp) * tableZoom.floatValue\n",
         "                            val minCardWidth = chimeraTableMin ?: ((if (compact) 62.dp else 116.dp) * tableZoom.floatValue)\n"),
    ],
    "TableMainLayout.kt": [
        (IMPORT, IMPORT_NEW),
        ("             val overviewGridState = rememberLazyGridState()\n",
         "             val overviewGridState = rememberLazyGridState()\n"
         "            var chimeraGridPx by remember { mutableStateOf(0) } // owner, Nov 29: the table's height, for fitting\n"),
        ("                modifier = Modifier.fillMaxWidth().weight(1f).studioScrollTarget(overviewGridState, horizontal = false),\n",
         "                modifier = Modifier.fillMaxWidth().weight(1f).onSizeChanged { chimeraGridPx = it.height }.studioScrollTarget(overviewGridState, horizontal = false),\n"),
        ("                        chimeraAutoExpand = if (chimeraExpanded.isEmpty()) null else index in chimeraExpanded,\n",
         "                        chimeraAutoExpand = if (chimeraExpanded.isEmpty()) null else index in chimeraExpanded,\n"
         "                        // the open board fits under the card's own header (name, life, commander, turn, summary, arrow)\n"
         "                        chimeraFitHeightDp = if (ChimeraAssist.boardFit.value && chimeraGridPx > 0)\n"
         "                            (with(LocalDensity.current) { chimeraGridPx.toDp().value } - 190f).coerceAtLeast(160f) else null,\n"),
    ],
}


def patch(app: Path) -> None:
    src = app / "src/main/java/com/arcanatable"
    if MARK in (src / "TableBoardViews.kt").read_text(encoding="utf-8"):
        raise ValueError("board-fit patch already applied")
    if not (src / "ChimeraBoardFit.kt").exists():
        raise ValueError("ChimeraBoardFit.kt overlay missing")
    staged = {}
    for name, edits in EDITS.items():
        text = (src / name).read_text(encoding="utf-8")
        for old, new in edits:
            count = text.count(old)
            if count != 1:
                raise ValueError(f"{name}: board-fit anchor found {count} times, expected 1: {old[:70]!r}")
            text = text.replace(old, new)
        staged[name] = text
    for name, text in staged.items():
        (src / name).write_text(text, encoding="utf-8")
    print("Boards shrink their cards to fit before they scroll")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: patch_board_fit.py STAGED_ANDROID_APP")
    patch(Path(sys.argv[1]))
