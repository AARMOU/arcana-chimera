#!/usr/bin/env python3
"""Owner, Dec 28: "I also want the cards in the hand drawer when using grid view to fill the entire drawer all the time."

The built-in grid already used the largest cards that show the whole hand, but stopped at a maximum size, guessed how
much room the buttons take, and left what was over empty on the right and at the bottom. Now the room is measured, there
is no maximum, and the rows and cards spread over all of it. (Studio designs: ChimeraHandFit does the same.)

Fail-closed: every anchor must match exactly the expected number of times.
Usage: patch_hand_grid_fill.py APP_DIR
"""
import sys
from pathlib import Path

NAME = "patch_hand_grid_fill"
src = Path(sys.argv[1]) / "src/main/java/com/arcanatable"


def sub(name, old, new, count=1):
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(old) != count:
        sys.exit(f"{NAME}: {name}: expected {count} match(es), found {s.count(old)}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


sub("HandLayout.kt", "                val w = min(fitWidth, BASE_MAX_CARD_WIDTH * sizeScale.coerceIn(.6f, 1.6f))\n",
    "                val w = fitWidth // Chimera (owner, Dec 28): no maximum, the grid fills the drawer\n")
T = "TableBoardViews.kt"
sub(T, "        else BoxWithConstraints(Modifier.fillMaxWidth()) {\n            // Tray height minus",
    "        else BoxWithConstraints(Modifier.fillMaxWidth().onGloballyPositioned { if (argentumMode && BuildConfig.STUDIO_ENABLED) chimeraChrome = with(density) { it.positionInParent().y.toDp() } }) {\n            // Tray height minus")
sub(T, "    val handScrollState = rememberScrollState()\n    var selectedId by remember { mutableStateOf<Int?>(null) }\n    val selectedCard = cards.firstOrNull",
    "    val handScrollState = rememberScrollState()\n"
    "    var chimeraChrome by remember { mutableStateOf(androidx.compose.ui.unit.Dp.Unspecified) } // what sits above the cards, measured\n"
    "    val chimeraNavBar = with(LocalDensity.current) { androidx.compose.foundation.layout.WindowInsets.navigationBars.getBottom(this).toDp() }\n"
    "    var selectedId by remember { mutableStateOf<Int?>(null) }\n    val selectedCard = cards.firstOrNull")
sub(T, "            val areaHeight = (availableHeight - (if (argentumMode)",
    "            val areaHeight = (availableHeight - (if (argentumMode && BuildConfig.STUDIO_ENABLED && chimeraChrome != androidx.compose.ui.unit.Dp.Unspecified) chimeraChrome + chimeraNavBar + 8.dp else if (argentumMode)")
sub(T, "            val container = if (grid.rows == 1) Modifier",
    "            val chimeraFill = arrangement == HandArrangement.AUTO_FIT && !grid.scrolls\n"
    "            val container = if (chimeraFill) Modifier.fillMaxWidth().height(areaHeight) else if (grid.rows == 1) Modifier")
sub(T, "            Column(container.testTag(\"hand-grid\").tutorialTarget(\"hand-grid\"), verticalArrangement = Arrangement.spacedBy(gap)) {\n"
       "            rows.forEach { rowCards -> Row(horizontalArrangement = Arrangement.spacedBy(gap)) {",
    "            Column(container.testTag(\"hand-grid\").tutorialTarget(\"hand-grid\"), verticalArrangement = if (chimeraFill) Arrangement.SpaceEvenly else Arrangement.spacedBy(gap)) {\n"
    "            rows.forEach { rowCards -> Row(if (chimeraFill) Modifier.fillMaxWidth() else Modifier, horizontalArrangement = if (chimeraFill) Arrangement.SpaceEvenly else Arrangement.spacedBy(gap)) {")
p = src / T
s = p.read_text(encoding="utf-8")
if "layout.positionInParent\n" not in s:
    anchor = "import androidx.compose.ui.layout.onGloballyPositioned\n"
    if s.count(anchor) != 1:
        sys.exit(f"{NAME}: {T}: import anchor")
    p.write_text(s.replace(anchor, anchor + "import androidx.compose.ui.layout.positionInParent\n"), encoding="utf-8")
print(f"{NAME}: ok")
