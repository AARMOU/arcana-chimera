#!/usr/bin/env python3
"""Owner, Dec 29, five requests in one list. After patch_dec29_requests.py.

1. Grid view: the cards glide to their new places when another number per row fits (ChimeraGlide in ChimeraHandView.kt)
2. a button in the hand drawer swaps Grid and Catalogue (ChimeraHandView), in the standard drawer and in hand designs
3. swiping between the table and the players' boards is on by default (ChimeraAssist.swipePlayers)
4. Catalogue's big card is always in the middle (ChimeraHandCards.kt)
5. lessons: the hand's cards and the new buttons can be pointed at in every hand view (texts: patch_arcana_tutorial.py)

Fail-closed: every anchor must match exactly once.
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


V = "TableBoardViews.kt"
# 1: one box of cards placed by slot, so a card keeps its identity (and glides) when the rows change
sub(V, "            val rows = cards.chunked(grid.columns.coerceAtLeast(1))\n",
    "            val chimeraSlots = chimeraGridSlots(cards.map { it.id }, grid.columns, grid.cardWidth, grid.cardHeight, gap.value)\n"
    "            val chimeraGlide = rememberChimeraGlide(grid.columns, chimeraSlots)\n")
sub(V, "            rows.forEach { rowCards -> Row(horizontalArrangement = Arrangement.spacedBy(gap)) {\n            rowCards.forEach { card ->\n",
    "            Box(Modifier.size((chimeraSlots.values.maxOf { it.x } + grid.cardWidth).dp, (chimeraSlots.values.maxOf { it.y } + grid.cardHeight).dp)) {\n"
    "            cards.forEach { card -> key(card.id) {\n"
    "                val chimeraSlot = chimeraSlots.getValue(card.id)\n")
sub(V, "                    Modifier.width(cardWidth).height(cardHeight)\n                        .semantics { selected = card.id == selectedId }\n",
    "                    Modifier.offset(chimeraSlot.x.dp, chimeraSlot.y.dp).then(chimeraGlide.modifier(card.id)).width(cardWidth).height(cardHeight)\n"
    "                        .semantics { selected = card.id == selectedId }\n")
sub(V, "            }\n            } }\n            ChimeraFitButton(chimeraPinchKey)\n", "            } }\n            }\n            ChimeraFitButton(chimeraPinchKey)\n")

# 2: the button
sub(V, "chimeraCastCommander: (GameCard) -> Unit = { onCastCommander() }) {",
    "chimeraCastCommander: (GameCard) -> Unit = { onCastCommander() }, chimeraOnView: ((String) -> Unit)? = null) {")
sub(V, "            compactHandLine(cards.size, turnContext, cards.count { it.id in playableIds }, stackCount)), onClose) { close ->\n",
    "            compactHandLine(cards.size, turnContext, cards.count { it.id in playableIds }, stackCount)), onClose,\n"
    "            view = if (chimeraOnView != null) ChimeraHandLive.style(arrangement) else \"\",\n"
    "            onView = { chimeraOnView?.invoke(ChimeraHandView.other(ChimeraHandLive.style(arrangement))) }) { close ->\n")
sub(V, "autoPassing, autoPassAvailable && !actionsBusy, onAutoPass, close)\n", "autoPassing, autoPassAvailable && !actionsBusy, onAutoPass, close = close)\n")
sub(V, "            StudioHandCanvas(ChimeraHandDesign.upgrade(studioLayout), StudioHandState(\n",
    "            val chimeraDesign = remember(studioLayout) { ChimeraHandDesign.upgrade(studioLayout) }\n"
    "            val chimeraSwapView = { chimeraOnView?.invoke(ChimeraHandView.other(chimeraDesign.cards)) ?: Unit }\n"
    "            StudioHandCanvas(chimeraDesign, StudioHandState(\n")
sub(V, '"commander","close","menu","log"))\n', '"commander","close","menu","log",ChimeraHandView.BINDING))\n')
sub(V, '                    "menu" -> moreOpen = true\n', '                    "menu" -> moreOpen = true\n                    ChimeraHandView.BINDING -> chimeraSwapView()\n')
sub(V, "                        autoPassAvailable && !actionsBusy, onAutoPass) { moreOpen = false }\n",
    "                        autoPassAvailable && !actionsBusy, onAutoPass,\n"
    "                        view = if (chimeraOnView == null || chimeraDesign.elements.any { it.binding == ChimeraHandView.BINDING && it.visible }) \"\" else chimeraDesign.cards,\n"
    "                        onView = chimeraSwapView) { moreOpen = false }\n")

O = "TableOverlays.kt"
sub(O, "                        chimeraCastCommander = { c -> if (argentumEnabled) openArgentumActions(c) },\n",
    "                        chimeraCastCommander = { c -> if (argentumEnabled) openArgentumActions(c) },\n"
    "                        chimeraOnView = { style ->\n"
    "                            if (studioFrame) { ChimeraHandView.choose(studioStore, style); nativeStudioRevision++ }\n"
    "                            else {\n"
    "                                handArrangement = ChimeraHandView.arrangement(style)\n"
    "                                optionPrefs.edit().putString(\"layout_hand_arrangement_$layoutOrientationSuffix\", handArrangement.name).apply()\n"
    "                            }\n"
    "                        },\n")
sub(O, '"metric3", "menu", "close", "cast", "status"))\n', '"metric3", "menu", "close", "cast", "status", ChimeraHandView.BINDING))\n')
sub("StudioHandEditor.kt", '"menu" to "Hand menu (⋮)",', '"menu" to "Hand menu (⋮)",ChimeraHandView.BINDING to "Swap Grid and Catalogue",')

C = "StudioHandCanvas.kt"
sub(C, "        val chimeraCardW = fitted.firstOrNull { it.kind == \"card\" }?.let { it.w * scale }\n",
    "        val chimeraCardW = fitted.firstOrNull { it.kind == \"card\" }?.let { it.w * scale }\n"
    "        fun chimeraCard(e: StudioElement) = if (e.kind != \"card\") null else e.binding.removePrefix(\"card\").toIntOrNull()?.let { state.cards.getOrNull(it) }\n"
    "        val chimeraDrawn = if (editing || layout.cards != \"grid\") emptyList() else fitted.filter { chimeraCard(it) != null }\n"
    "        val chimeraGlide = rememberChimeraGlide(chimeraDrawn.count { it.y == chimeraDrawn[0].y },\n"
    "            chimeraDrawn.associate { chimeraCard(it)!!.id to ChimeraSlot(it.x * scale, (it.y - origin) * scale, it.w * scale) })\n")
sub(C, "            fitted.forEach { e ->\n                val shape = ChimeraHandDesign.shape(e, scale)\n",
    "            // the lessons' \"your cards\": the area all the cards cover\n"
    "            if (chimeraDrawn.isNotEmpty()) { val l = chimeraDrawn.minOf { it.x }; val t = chimeraDrawn.minOf { it.y }\n"
    "                Box(Modifier.offset((l * scale).dp, ((t - origin) * scale).dp).size(((chimeraDrawn.maxOf { it.x + it.w } - l) * scale).dp, ((chimeraDrawn.maxOf { it.y + it.h } - t) * scale).dp).tutorialTarget(\"hand-grid\")) }\n"
    "            fitted.forEach { e ->\n                val shape = ChimeraHandDesign.shape(e, scale)\n")
sub(C, "                    .offset { androidx.compose.ui.unit.IntOffset(delta.x.roundToInt(),delta.y.roundToInt()) }\n",
    "                    .offset { androidx.compose.ui.unit.IntOffset(delta.x.roundToInt(),delta.y.roundToInt()) }\n"
    "                    .then(chimeraCard(e)?.takeIf { !editing }?.let { chimeraGlide.modifier(it.id) } ?: Modifier)\n")
sub(C, "CardFace(card,Modifier.fillMaxSize()\n", "CardFace(card,Modifier.fillMaxSize().then(if (editing) Modifier else Modifier.tutorialTarget(\"hand-card:${card.name}\"))\n")
sub(C, 'val chimeraIcon = if (!layout.stock || e.kind != "icon") null else when (e.label)',
    'val chimeraIcon = if (e.binding == ChimeraHandView.BINDING) ChimeraHandView.icon(layout.cards) else if (!layout.stock || e.kind != "icon") null else when (e.label)')
sub(C, 'androidx.compose.material3.Icon(chimeraIcon, if (e.binding == "menu") "More hand options" else "Close hand",\n                                Modifier.requiredSize((e.fs*scale*1.5f).dp), tint = e.textColor?.let(::parseTableColorHex) ?: if (e.binding == "menu") Muted else SoftWhite)',
    'androidx.compose.material3.Icon(chimeraIcon, if (e.binding == ChimeraHandView.BINDING) ChimeraHandView.label(layout.cards) else if (e.binding == "menu") "More hand options" else "Close hand",\n                                Modifier.requiredSize((e.fs*scale*(if (e.binding == ChimeraHandView.BINDING) 1.25f else 1.5f)).dp), tint = e.textColor?.let(::parseTableColorHex) ?: if (e.binding == "close") SoftWhite else Muted)')
sub(C, '.testTag("studio-element-${e.id}").clip(shape).background(color,shape)',
    '.testTag("studio-element-${e.id}").then(if (!editing && e.binding == ChimeraHandView.BINDING) Modifier.tutorialTarget("hand-view") else Modifier).clip(shape).background(color,shape)')

# 5: the lessons' steps about the hand open it, and Home's newer buttons can be pointed at
sub("TableController.kt", 'target == "hand-grid" || target == "hand-drawer-grip"\n', 'target == "hand-grid" || target == "hand-drawer-grip" || target == "hand-view"\n')
sub("HomeScreen.kt", '.testTag("home-format")', '.testTag("home-format").tutorialTarget("home-format")')
# Forge takes a card out of your hand while you choose its targets, and puts it on the stack only then. The lessons compared
# two states at a time and never saw such a spell being cast, so "Cast Giant Growth" could not be finished.
T = "TutorialProgress.kt"
sub(T, "    fun reset() { startTurn = 0; passPending = false; keepPending = false }\n",
    "    /** Cards that left your hand and are not on the stack yet: you are choosing their targets. */\n"
    "    private val beingCast = mutableSetOf<String>()\n\n"
    "    fun reset() { startTurn = 0; passPending = false; keepPending = false; beingCast.clear() }\n")
sub(T, "            if (handNames.any { name ->\n",
    "            fun arrivedNow(name: String) = current.stack.any { it.name == name } || (now.battlefield + now.graveyard + now.exile).any { it.name == name && it.id !in oldIds }\n"
    "            val finished = beingCast.filter(::arrivedNow)\n"
    "            beingCast.removeAll { name -> name in finished || now.hand.count { it.name == name } > old.hand.count { it.name == name } } // cast, or taken back\n"
    "            beingCast += handNames.filter { name -> old.hand.count { it.name == name } > now.hand.count { it.name == name } && !arrivedNow(name) }\n"
    "            if (finished.isNotEmpty()) emit(\"SpellCast\")\n"
    "            else if (handNames.any { name ->\n")
print(f"{NAME}: ok")
