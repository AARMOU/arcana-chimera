#!/usr/bin/env python3
"""Owner, Dec 28: pinch sets the exact card size on the board, the table and in the hand drawer. See ChimeraPinch.kt.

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


B = "TableBoardViews.kt"
# The player board
sub(B, "                val chimeraCardWidth = run {\n", "                val chimeraPinchKey = rememberPinchKey(ChimeraPinch.BOARD)\n                val chimeraFitWidth = run {\n")
sub(B, "                LazyColumn(\n                    state = battlefieldListState,",
    "                val chimeraWidest = with(chimeraDensity) { chimeraBoardPx.width.toDp() } - 16.dp\n"
    "                val chimeraCardWidth = ChimeraPinch.width(chimeraPinchKey)?.dp?.let { w ->\n"
    "                    if (chimeraWidest <= 0.dp) w else minOf(w, if (player.battlefield.any { it.tapped }) chimeraWidest * 0.72f else chimeraWidest) } ?: chimeraFitWidth\n"
    "                LazyColumn(\n                    state = battlefieldListState,")
sub(B, ".pinchToZoom(boardZoom) { saveBoardZoom(zoomContext, zoomConfig.screenWidthDp, zoomConfig.screenHeightDp, it) }",
    ".chimeraPinch(chimeraPinchKey, { chimeraCardWidth.value }, { chimeraFitWidth.value })")
sub(B, "                                    drawCard(card, width, stack.cards.any { it.id in playableIds })\n                                }\n                            }\n                        }\n                    }\n",
    "                                    drawCard(card, width, stack.cards.any { it.id in playableIds })\n                                }\n                            }\n                        }\n                    }\n"
    "                    item(key = \"chimera-fit\") { ChimeraFitButton(chimeraPinchKey) }\n")
# The table's player cards: your size exactly once pinched, instead of stretching each row
sub(B, "                Column(Modifier.fillMaxWidth().onSizeChanged { chimeraPanelPx = it.width }.pinchToZoom(tableZoom, onTableZoomEnd)",
    "                val chimeraPinchKey = rememberPinchKey(ChimeraPinch.TABLE)\n"
    "                val chimeraPinched = ChimeraPinch.width(chimeraPinchKey)\n"
    "                val chimeraShown = remember { floatArrayOf(0f, 0f) } // the widest card now, and when fitted\n"
    "                chimeraShown[0] = 0f\n"
    "                Column(Modifier.fillMaxWidth().onSizeChanged { chimeraPanelPx = it.width }\n"
    "                    .chimeraPinch(chimeraPinchKey, { chimeraShown[0].takeIf { it > 0f } ?: 62f }, { chimeraShown[1].takeIf { it > 0f } }) { onTableZoomEnd(tableZoom.floatValue) }")
sub(B, "val minCardWidth = chimeraTableMin ?:", "val minCardWidth = chimeraPinched?.dp ?: chimeraTableMin ?:")
sub(B, "val maxCardWidth = (if (compact) 120.dp else 190.dp) * tableZoom.floatValue", "val maxCardWidth = chimeraPinched?.dp ?: ((if (compact) 120.dp else 190.dp) * tableZoom.floatValue)")
sub(B, ".coerceAtMost(maxCardWidth)\n", ".coerceAtMost(maxCardWidth)\n"
    "                                    chimeraShown[0] = maxOf(chimeraShown[0], cardWidth.value)\n"
    "                                    if (chimeraPinched == null) chimeraShown[1] = chimeraShown[0]\n")
sub(B, "                    if (player.handRevealedToAll && player.hand.isNotEmpty()) {\n                        StudioText(\"TableBoardViews.Text.22\"",
    "                    ChimeraFitButton(chimeraPinchKey)\n                    if (player.handRevealedToAll && player.hand.isNotEmpty()) {\n                        StudioText(\"TableBoardViews.Text.22\"")
# The hand drawer
sub(B, "            val grid = HandLayout.drawer(cards.size, maxWidth.value, areaHeight.value, arrangement, cardScale)\n",
    "            val chimeraPinchKey = rememberPinchKey(ChimeraPinch.HAND)\n"
    "            val chimeraFitGrid = HandLayout.drawer(cards.size, maxWidth.value, areaHeight.value, arrangement, cardScale)\n"
    "            val grid = ChimeraPinch.width(chimeraPinchKey)?.let { chimeraPinchedGrid(cards.size, maxWidth.value, areaHeight.value, it, arrangement == HandArrangement.SINGLE_ROW) } ?: chimeraFitGrid\n")
sub(B, "            val container = if (grid.rows == 1) Modifier.fillMaxWidth().hintedHorizontalScroll(handScrollState)",
    "            val chimeraHandPinch = Modifier.chimeraPinch(chimeraPinchKey, { grid.cardWidth }, { chimeraFitGrid.cardWidth })\n"
    "            val container = chimeraHandPinch.then(if (arrangement == HandArrangement.SINGLE_ROW || chimeraFitGrid === grid && grid.rows == 1) Modifier.fillMaxWidth().heightIn(max = areaHeight).studioScrollTarget(chimeraTall, horizontal = false).verticalScroll(chimeraTall).hintedHorizontalScroll(handScrollState)")
sub(B, ".studioScrollTarget(handScrollState, horizontal = false).verticalScroll(handScrollState)\n            Column(container",
    ".studioScrollTarget(handScrollState, horizontal = false).verticalScroll(handScrollState))\n            Column(container")
sub(B, "    val handScrollState = rememberScrollState()\n    var selectedId", "    val handScrollState = rememberScrollState()\n    val chimeraTall = rememberScrollState() // one row of cards taller than the drawer\n    var selectedId")
sub(B, "onLongClick = { selectedId = card.id; onPreview(card) }, showCounters = false, glow = card.id in playableIds, tutorialZone = \"hand\"\n                )\n            }\n            } }\n            }\n",
    "onLongClick = { selectedId = card.id; onPreview(card) }, showCounters = false, glow = card.id in playableIds, tutorialZone = \"hand\"\n                )\n            }\n            } }\n            ChimeraFitButton(chimeraPinchKey)\n            }\n")
# A drawer designed in Studio (grid and single row; the fan and catalogue fill the drawer by design)
C = "StudioHandCanvas.kt"
sub(C, "ChimeraHandFit.fit(chimeraEditing, state.cards.size, fitHeight.value / scale, origin, layout.cards)",
    "ChimeraHandFit.fit(chimeraEditing, state.cards.size, fitHeight.value / scale, origin, layout.cards, chimeraPinched?.div(scale))")
sub(C, "        val fitted = (if (!editing", "        val chimeraPinchKey = rememberPinchKey(ChimeraPinch.HAND)\n"
    "        val chimeraPinched = if (editing) null else ChimeraPinch.width(chimeraPinchKey)\n        val fitted = (if (!editing")
sub(C, "        Box(Modifier.fillMaxWidth().height((extent*scale).dp).testTag(\"studio-hand-canvas\")) {",
    "        val chimeraCardW = fitted.firstOrNull { it.kind == \"card\" }?.let { it.w * scale }\n"
    "        Box(Modifier.fillMaxWidth().height((extent*scale).dp).testTag(\"studio-hand-canvas\")\n"
    "            .then(if (editing || chimeraCardW == null) Modifier else Modifier.chimeraPinch(chimeraPinchKey, { chimeraCardW }, {\n"
    "                ChimeraHandFit.fit(chimeraEditing, state.cards.size, fitHeight.value / scale, origin, layout.cards).firstOrNull { it.kind == \"card\" }?.let { it.w * scale } }))) {")
# The old pinch factors only capped the fitted size; a leftover one would keep doing that with no way to change it.
sub("BattlefieldLayout.kt", "mutableFloatStateOf(prefs.getFloat(key, 1f).coerceIn(MIN_BOARD_ZOOM, MAX_BOARD_ZOOM))", "mutableFloatStateOf(1f)", 2)
print(f"{NAME}: ok")
