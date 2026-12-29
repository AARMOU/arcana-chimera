#!/usr/bin/env python3
"""Owner, Dec 28: cards over the table sit on a panel with readable words, and a tapped card lists what it has gained. See ChimeraCardPanel.kt.

Fail-closed: every anchor must match exactly the expected number of times.
"""
import re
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


sub("TableModel.kt", "    val facts: List<String> = emptyList(),\n    val tags: List<String> = emptyList(),\n",
    "    val facts: List<String> = emptyList(),\n    val tags: List<String> = emptyList(),\n    /** Chimera (owner, Dec 28): abilities it has gained, and from what. */\n    val added: List<CardAddition> = emptyList(),\n")
sub("ArgentumBackend.kt", "                        tags = card.optJSONArray(\"chimeraTags\").names(),\n",
    "                        tags = card.optJSONArray(\"chimeraTags\").names(),\n                        added = CardAddition.parse(card.optJSONArray(\"chimeraAdded\")),\n")
L = "BattlefieldLayout.kt"
sub(L, "val copy: String?, val facts: List<String>)", "val copy: String?, val facts: List<String>, val added: List<CardAddition>)")
sub(L, "card.copyNote, card.facts)", "card.copyNote, card.facts, card.added)")


def cut(name, start, end, new):
    """Replaces from start up to end (kept); both must be there once."""
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(start) != 1 or end not in s[s.index(start):]:
        sys.exit(f"{NAME}: {name}: no single {start[:80]!r}")
    i = s.index(start)
    p.write_text(s[:i] + new + s[s.index(end, i):], encoding="utf-8")


# Holding a card
cut("CardZoom.kt", "        Box(\n            Modifier.fillMaxSize().background(Color(0xCC000000)).clickable { zoom.dismiss() }", "    }\n}\n",
    "        ChimeraCardView(card, { zoom.dismiss() }, \"card-zoom\")\n")
# Tapping a card you can't act on
cut("TableBoardViews.kt", "        Box(Modifier.fillMaxSize().studioCombinedClickable(\"TableBoardViews.combinedClickable.10\"", "    }\n}\n\n/** Owner note 9",
    "        ChimeraCardView(item.card, onDismiss)\n")
# Holding a card in a picker or in combat: the same view when it is a card on the table
K = "ArgentumCardPick.kt"
sub(K, "    val copyOwnName: String? = null,\n)", "    val copyOwnName: String? = null,\n    /** Chimera (owner, Dec 28): the card itself, for the enlarged view. */\n    val card: GameCard? = null,\n)")
sub(K, "contentAlignment = Alignment.Center) {\n            Column(horizontalAlignment = Alignment.CenterHorizontally) {\n                PickFace(item,",
    "contentAlignment = Alignment.Center) {\n            if (item.card != null) ChimeraCardView(item.card, onDismiss)\n"
    "            else Column(Modifier.width(width + 28.dp).chimeraCardPanel(), horizontalAlignment = Alignment.CenterHorizontally) {\n                PickFace(item,")
sub(K, "                StudioText(\"ArgentumCardPick.Text.10\", \"Stack and actions\", false, \"Tap anywhere to close\", color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))\n",
    "                ChimeraPanelHint(\"Tap to close\")\n")
sub("ArgentumCombatBoard.kt", "copyKind = copyKind, copyOwnName = ownName)", "copyKind = copyKind, copyOwnName = ownName, card = this)")
sub("ArgentumCombatBoard.kt", "copyKind = card.copyKind, copyOwnName = card.ownName)", "copyKind = card.copyKind, copyOwnName = card.ownName, card = card)")
sub("CombatStackBoard.kt", "copyKind = copyKind, copyOwnName = ownName)", "copyKind = copyKind, copyOwnName = ownName, card = this)")
sub("TableArgentum.kt", "copyKind = card.copyKind, copyOwnName = card.ownName)", "copyKind = card.copyKind, copyOwnName = card.ownName, card = card)")
# Tapping your own card: what you can do stays on top, everything on the card follows, and the sheet opens to its full height
S = "ArgentumScreens.kt"
sub(S, "            // Two tiny invisible spots on this row:", "            if (card != null) ChimeraCardDetails(card)\n            // Two tiny invisible spots on this row:")
sub(S, "    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Panel) {\n      Box {\n        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)",
    "    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Panel, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {\n"
    "      Box {\n        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)")
sub(S, "card.oracleText?.let { ManaSymbolText(it, SoftWhite, 12.sp, Modifier.padding(top = 6.dp)) }", "card.oracleText?.let { ManaSymbolText(it, SoftWhite, 14.sp, Modifier.padding(top = 6.dp)) }")
sub(S, "\"Hold a card to see it large.\", color = Muted, fontSize = 11.sp", "\"Hold a card to see it large.\", color = SoftWhite, fontSize = 13.sp")
# The played card
F = "PlayFeed.kt"
sub(F, "        Column(Modifier.width(230.dp).pointerInput(shown.key) {\n            detectTapGestures(onTap = { onDismissPopup() }, onPress = { holding = true; tryAwaitRelease(); holding = false })\n        }, horizontalAlignment",
    "        Column(Modifier.width(258.dp).pointerInput(shown.key) {\n            detectTapGestures(onTap = { onDismissPopup() }, onPress = { holding = true; tryAwaitRelease(); holding = false })\n        }.chimeraCardPanel(TurnColors.forSeat(shown.byYou)), horizontalAlignment")
sub(F, "color = TurnColors.forSeat(shown.byYou), fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)\n",
    "color = TurnColors.forSeat(shown.byYou), fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)\n"
    "            androidx.compose.material3.Text(shown.name, color = SoftWhite, fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))\n")
sub(F, "true, shown.detail, color = SoftWhite, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)\n                .heightIn(max = 132.dp).verticalScroll(rememberScrollState())\n"
       "                .clip(RoundedCornerShape(6.dp)).background(Color(0xCC101615)).padding(horizontal = 8.dp, vertical = 3.dp))",
    "true, shown.detail, color = SoftWhite, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)\n                .heightIn(max = 132.dp).verticalScroll(rememberScrollState()))")
# "Choose 0–1 card(s).": plain words, above the cards, with how many are chosen
O = "TableOverlays.kt"
MIN, MAX = 'decision.optInt("minSelections", 0)', 'decision.optInt("maxSelections", 1)'
sub(O, f'                            StudioText("TableOverlays.Text.41", "Dialogs and overlays", true, "Choose ${{{MIN}}}–${{{MAX}}} card(s).", color = Muted, fontSize = 11.sp)\n', "")
sub(O, "                            CardPickGrid(pickItems, argentumDecisionSelection.toSet(),", f'                            ChimeraChooseLine({MIN}, {MAX}, "card", argentumDecisionSelection.size)\n                            CardPickGrid(pickItems, argentumDecisionSelection.toSet(),')
sub(O, '                                StudioText("TableOverlays.Text.43", "Dialogs and overlays", true, "Choose ${requirement.optInt("minTargets", 0)}–$maxTargets target(s).", color = Muted, fontSize = 11.sp)\n', "")
sub(O, "                                CardPickGrid(idList.map { argentumPickCard(it) }, currentSet,", '                                ChimeraChooseLine(requirement.optInt("minTargets", 0), maxTargets, "target", chosen.size)\n                                CardPickGrid(idList.map { argentumPickCard(it) }, currentSet,')
sub(O, '                            StudioText("TableOverlays.Text.45", "Dialogs and overlays", true, "Choose ${decision.optInt("minModes", 1)}–$maxModes mode(s).", color = Muted, fontSize = 11.sp)\n', "")
sub(O, "                            for (position in 0 until modes.length()) {", '                            ChimeraChooseLine(decision.optInt("minModes", 1), maxModes, "option", argentumModeSelection.size)\n                            for (position in 0 until modes.length()) {')
sub(O, f'                            StudioText("TableOverlays.Text.51", "Dialogs and overlays", true, "Choose ${{{MIN}}}–$maxSel card(s).", color = Muted, fontSize = 11.sp)\n', "")
p = src / O
s = p.read_text(encoding="utf-8")
i = s.find('                                if (maxSel > 1) StudioText("TableOverlays.Text.50"')
if i >= 0:
    s = s[:i] + f'                                ChimeraChooseLine({MIN}, maxSel, "card", argentumDecisionSelection.size)\n' + s[s.index("                                CardPickGrid(libraryItems", i):]
    p.write_text(s, encoding="utf-8")
print(f"{NAME}: ok")
