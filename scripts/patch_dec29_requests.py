#!/usr/bin/env python3
"""Owner, Dec 29, ten requests in one list. After patch_card_panel.py.

1. Home's Deck stats button opens the loaded deck in the deck editor; the stats are in the editor (ChimeraDeckEdit.kt)
2. every button label on Home in capitals
3., 4. "Also expand the player being attacked" and "Show AI decks after a game" off by default (the overlay files)
5. the hand drawer opens in the Catalogue view
6. Catalogue cards grow and shrink with the drawer and fill its width (ChimeraHandCards.kt)
7. Studio's hand page starts from the standard drawer exactly as the game shows it (ChimeraHandStock.kt)
8. the table's own jump to a player ends at the top of their board (ChimeraFollow.settleAt)
9. the player chips scroll to whoever's turn it is (chimeraTurnChip)
10. swiping between players' boards, an option that starts off (ChimeraAssist.swipePlayers)

Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

NAME = Path(__file__).stem
src = Path(sys.argv[1]) / "src/main/java/com/arcanatable"


def sub(name, old, new, count=1):
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new and new in s or not new and old not in s:
        return
    if s.count(old) != count:
        sys.exit(f"{NAME}: {name}: expected {count} match(es), found {s.count(old)}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


# 1, 2: Home
H = "HomeScreen.kt"
sub(H, "    onImport: () -> Unit,\n    onSettings: () -> Unit,\n", "    onImport: () -> Unit,\n    onEditDeck: () -> Unit = {},\n    onSettings: () -> Unit,\n")
sub(H, "ChimeraHomeButtons(enabled = true)", "ChimeraHomeButtons(enabled = !argentumActive, onEdit = onEditDeck)")
sub(H, 'false, "Import new", color', 'false, "IMPORT NEW", color')
sub(H, 'false, "Change deck", color', 'false, "CHANGE DECK", color')
O = "TableOverlays.kt"
sub(O, "            StudioScreen(\"Home\") { ArcanaHomeScreen(\n", "            StudioScreen(\"Home\") { ArcanaHomeScreen(\n                onEditDeck = { chimeraEditLoadedDeck() },\n")
sub(O, "                savedDecks = merged; saveSavedDecks(context, merged)\n            },\n",
    "                savedDecks = merged; saveSavedDecks(context, merged)\n            },\n            chimeraOnSaved = { original, name -> chimeraDeckEdited(original, name) },\n")
sub(O, "            onDismiss = {\n                deckBuilderOpen = false\n", "            onDismiss = {\n                deckBuilderOpen = false\n                chimeraDeckEditorClosed()\n")

D = "DeckBuilderScreen.kt"
sub(D, "    onPlay: (SavedDeck) -> Unit,\n    onDismiss: () -> Unit,\n) {\n    val context = LocalContext.current\n    val introPrefs",
    "    onPlay: (SavedDeck) -> Unit,\n    onDismiss: () -> Unit,\n    chimeraOnSaved: (original: String?, name: String) -> Unit = { _, _ -> },\n) {\n    val context = LocalContext.current\n"
    "    // Owner, Dec 29: opened from Home with the loaded deck; leaving the editor then goes back Home\n"
    "    val chimeraDirect = remember { ChimeraDeckEdit.take() }\n    var chimeraFromHome by rememberSaveable { mutableStateOf(chimeraDirect != null) }\n    val introPrefs")
sub(D, "    var editing by rememberSaveable { mutableStateOf<String?>(null) }   // saved name", "    var editing by rememberSaveable { mutableStateOf<String?>(chimeraDirect?.let { it.savedName ?: \"\" }) }   // saved name")
sub(D, "    var pendingImport by rememberSaveable { mutableStateOf<String?>(null) }\n", "    var pendingImport by rememberSaveable { mutableStateOf<String?>(chimeraDirect?.text) }\n")
sub(D, "            initialName = source?.name ?: SavedDeckOps.uniqueName(\"New deck\", decks),\n",
    "            initialName = source?.name ?: SavedDeckOps.uniqueName(chimeraDirect?.takeIf { chimeraFromHome }?.title ?: \"New deck\", decks),\n")
sub(D, "                editing = deck.name\n                pendingImport = null\n            },\n            onClose = { editing = null; pendingImport = null },\n",
    "                chimeraOnSaved(original, deck.name)\n                editing = deck.name\n                pendingImport = null\n            },\n"
    "            onClose = { if (chimeraFromHome) onDismiss() else { editing = null; pendingImport = null } },\n            chimeraFromHome = chimeraFromHome,\n")
sub(D, "    onSave: (originalName: String?, SavedDeck) -> Unit,\n    onClose: () -> Unit,\n) {", "    onSave: (originalName: String?, SavedDeck) -> Unit,\n    onClose: () -> Unit,\n    chimeraFromHome: Boolean = false,\n) {")
sub(D, "    var tab by rememberSaveable { mutableStateOf(EditorTab.LIBRARY) }\n", "    var tab by rememberSaveable { mutableStateOf(if (chimeraFromHome) EditorTab.DECK else EditorTab.LIBRARY) }\n    var chimeraStats by remember { mutableStateOf(false) }\n")
sub(D, "    var historyTick by remember { mutableIntStateOf(0) }\n", "    var historyTick by remember { mutableIntStateOf(0) }\n    val chimeraOpened = remember(session) { session.draft.toText() }\n")
sub(D, "        if (persistedName == null && draft.deckSize == 0 && draft.sideboard.isEmpty()) return@LaunchedEffect\n",
    "        if (persistedName == null && draft.deckSize == 0 && draft.sideboard.isEmpty()) return@LaunchedEffect\n"
    "        // a built-in deck opened from Home is only saved as yours once you change it\n"
    "        if (persistedName == null && chimeraFromHome && text == chimeraOpened && deckName == initialName) return@LaunchedEffect\n")
sub(D, "                        key(historyTick) {\n", "                        // the unfolded two-column editor has no Stats tab\n"
    "                        if (twoPane && !threePane) StudioTextButton(\"DeckBuilderScreen.TextButton.Stats\", \"Decks\", onClick = { chimeraStats = true }, modifier = Modifier.heightIn(min = 48.dp).testTag(\"deck-stats\")) {\n"
    "                            StudioText(\"DeckBuilderScreen.Text.Stats\", \"Decks\", false, \"STATS\", color = Mint, fontWeight = FontWeight.Black) }\n                        key(historyTick) {\n")
sub(D, "{ StatsPanel(stats, issues) }\n                        }\n                        twoPane", "{ StatsPanel(stats, issues); ChimeraDeckGoldfish(draft, cat) }\n                        }\n                        twoPane")
sub(D, ".verticalScroll(rememberScrollState())) { StatsPanel(stats, issues) }\n                        }\n                    }\n", ".verticalScroll(rememberScrollState())) { StatsPanel(stats, issues); ChimeraDeckGoldfish(draft, cat) }\n                        }\n                    }\n")
sub(D, "    previewName?.let { name ->\n        CardPreviewDialog(name, cat, draft,", "    if (chimeraStats) StudioDialog(\"Deck Builder Stats\", onDismissRequest = { chimeraStats = false }) {\n"
    "        Surface(color = Panel, shape = RoundedCornerShape(18.dp)) { Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {\n"
    "            StatsPanel(stats, issues); ChimeraDeckGoldfish(draft, cat) } }\n    }\n"
    "    previewName?.let { name ->\n        CardPreviewDialog(name, cat, draft,")

sub(D, 'if (draft.toText() == savedText) " · saved"', 'if (draft.toText() == savedText && persistedName != null) " · saved"')

# 5: Catalogue unless you chose otherwise
sub("HandLayout.kt", "?: AUTO_FIT\n    }", "?: CATALOGUE // owner, Dec 29\n    }")
B = "TableOverlaysB.kt"
sub(B, "handArrangement = HandArrangement.AUTO_FIT\n", "handArrangement = HandArrangement.CATALOGUE\n")
sub(B, "HandArrangement.AUTO_FIT.name)", "HandArrangement.CATALOGUE.name)")

# 6: the cards get exactly the room the drawer has left
V = "TableBoardViews.kt"
sub(V, """            if (arrangement == HandArrangement.FAN || arrangement == HandArrangement.CATALOGUE) {
                ChimeraHandCards(""", """            if (arrangement == HandArrangement.FAN || arrangement == HandArrangement.CATALOGUE) {
                @Suppress("NAME_SHADOWING") val areaHeight = if (!argentumMode || !BuildConfig.STUDIO_ENABLED) areaHeight else (availableHeight - 8.dp -
                    ChimeraHandStock.chrome(maxWidth.value, density.fontScale).dp - with(density) { androidx.compose.foundation.layout.WindowInsets.navigationBars.getBottom(this).toDp() })
                    .coerceAtLeast(if (isLandscape) 96.dp else 132.dp)
                ChimeraHandCards(""")

# 8, 9: the table
M = "TableMainLayout.kt"
sub(M, "                        else overviewGridState.animateScrollToItem(target)\n",
    "                        else overviewGridState.animateScrollToItem(target)\n                        ChimeraFollow.settleAt(overviewGridState, target, overviewColumns)\n")
sub(M, 'Box(Modifier.testTag(if (onlineMode && index == localSeat) "player-tab-you" else "player-tab-$index")',
    'Box(Modifier.chimeraTurnChip(index == (argentumSnapshot?.activePlayer ?: activePlayer), argentumSnapshot?.turnNumber ?: turnNumber).testTag(if (onlineMode && index == localSeat) "player-tab-you" else "player-tab-$index")')

# 10: swiping between boards
sub(M, "            userScrollEnabled = showOverview,\n", "            userScrollEnabled = showOverview || ChimeraAssist.swipePlayers.value && studioControlsRuntime?.editing != true,\n")
sub(M, "        // board use weight to fill the page beneath the player tabs.\n        Column(Modifier.fillMaxSize()) {\n",
    "        // board use weight to fill the page beneath the player tabs.\n        Column(Modifier.fillMaxSize().then(if (page > 0 && ChimeraAssist.swipePlayers.value) Modifier.nestedScroll(ChimeraKeepSwipe) else Modifier)) {\n")
if "import androidx.compose.ui.input.nestedscroll.nestedScroll\n" not in (src / M).read_text(encoding="utf-8"):
    sub(M, "import org.json.JSONObject\n", "import org.json.JSONObject\nimport androidx.compose.ui.input.nestedscroll.nestedScroll\n")

# 7: Studio's hand page
sub(O, """    AnimatedVisibility(
        visible = handTrayVisible,
        modifier = Modifier.fillMaxSize(),
""", """    val chimeraFontScale = LocalDensity.current.fontScale
    if (BuildConfig.STUDIO_ENABLED) androidx.compose.runtime.SideEffect {
        val live = ChimeraHandLive
        live.fontScale = chimeraFontScale
        live.cards = ChimeraHandLive.style(handArrangement)
        live.fraction = if (studioFrame) studioHandFraction else handSheetHeightFraction.coerceAtLeast((282f / configuration.screenHeightDp.coerceAtLeast(1)).coerceIn(0.38f, 0.95f))
        val seat = players.getOrNull(handSeat)
        if (argentumEnabled && gameInProgress && seat != null) {
            val commanders = ChimeraCommanders.forSeat(seat.id)
            val passing = passToMyTurnFrom != null
            val canCast = !handActionsBusy && commanders.any { it.card.id in argentumPlayableIds }
            val playable = handCards.map { it.id }.filter { it in argentumPlayableIds }.toSet()
            live.playable = playable
            live.glow = if (canCast) setOf("commander") else emptySet()
            live.labels = mapOf("pass" to (if (passing) "AUTO-PASSING · STOP" else argentumPrimaryLabel?.takeIf { !handActionsBusy } ?: "WAITING"),
                "undo" to ChimeraUndoState.label, "actions" to "ACTIONS · ${if (handActionsBusy) 0 else handActions.size}",
                "metric0" to "STACK\\n$visibleStackCount", "metric1" to "LIBRARY\\n${seat.library.size}", "metric2" to "GRAVEYARD\\n${seat.graveyard.size}",
                "metric3" to "EXILE\\n${seat.exile.size}", "commander" to chimeraCommanderLabel(commanders, canCast),
                "status" to compactHandLine(handCards.size, argentumSnapshot?.let { "Turn · ${it.stepName.lowercase().replaceFirstChar(Char::uppercase)}" }, playable.size, visibleStackCount))
            live.enabled = buildSet {
                addAll(listOf("log", "commander", "metric0", "metric1", "metric2", "metric3", "menu", "close", "cast", "status"))
                if (passing || !handActionsBusy && argentumPrimaryLabel != null) add("pass")
                if (!argentumAwaitingUpdate && !handActionsBusy) add("undo")
                if (!handActionsBusy && handActions.isNotEmpty()) add("actions")
            }
        } else { live.labels = emptyMap(); live.enabled = emptySet(); live.playable = emptySet(); live.glow = emptySet() }
    }
    AnimatedVisibility(
        visible = handTrayVisible,
        modifier = Modifier.fillMaxSize(),
""")

L = "StudioLayout.kt"
sub(L, 'val chimera: Int = 0, val cards: String = "grid") {', 'val chimera: Int = 0, val cards: String = "grid",\n    /** Chimera (owner, Dec 29): started from the standard drawer, and drawn with its button style ([ChimeraHandStock]). */\n    val stock: Boolean = false) {')
sub(L, '.put("chimera", chimera).put("cards", cards).toString()', '.put("chimera", chimera).put("cards", cards).apply { if (stock) put("stock", true) }.toString()')
sub(L, 'ChimeraHandDesign.CARD_STYLES.any { it.first == c } } ?: "grid"\n', 'ChimeraHandDesign.CARD_STYLES.any { it.first == c } } ?: "grid",\n                obj.optBoolean("stock")\n')

E = "StudioHandEditor.kt"
sub(E, '''        runtime.handDraft() ?: StudioLayout.responsive(widthDp,heightDp,runtime.profile.takeIf{it in listOf("Minimal","Balanced","Detailed")} ?: "Balanced")
''', '''        runtime.handDraft() ?: runtime.profile.takeIf{it in listOf("Minimal","Balanced","Detailed")}?.let{StudioLayout.responsive(widthDp,heightDp,it)}
            ?: ChimeraHandStock.layout(widthDp,heightDp) // owner, Dec 29: the drawer as the game shows it
''')
sub(E, '''        listOf("Minimal","Balanced","Detailed").forEach {d->StudioChip(d,true,"studio-hand-$d")''',
    '''        StudioChip("Standard drawer",true,"studio-hand-standard"){runtime.changeHand(ChimeraHandStock.layout(widthDp,heightDp))}
        listOf("Minimal","Balanced","Detailed").forEach {d->StudioChip(d,true,"studio-hand-$d")''')
# the editor's drawer is as high as the game's, below the toolbar, with the grab bar where the game has it
sub(E, "    val currentLayout by rememberUpdatedState(layout)\n", """    // Owner, Dec 29: what the game draws: the cards in the room they have, everything else where the design puts it.
    val screen=androidx.compose.ui.platform.LocalConfiguration.current
    val chimeraNav=with(LocalDensity.current){androidx.compose.foundation.layout.WindowInsets.navigationBars.getBottom(this).toDp()}
    val chimeraFraction=if(!layout.stock)drawerFraction else ChimeraHandLive.fraction.coerceAtMost(
        ((screen.screenHeightDp-StudioEditorRequests.screenTopInset.value-8f)/screen.screenHeightDp.coerceAtLeast(1)).coerceIn(.38f,.95f))
    val chimeraRoom=screen.screenHeightDp*chimeraFraction-chimeraNav.value-8f
    val chimeraScale=ChimeraAdapt.scale(screen.screenWidthDp/layout.canvasWidth.coerceIn(240f,2000f))
    val shown=if(!layout.stock)layout else {
        val fitted=ChimeraHandFit.fit(layout.elements.filter{it.visible},cards.size.coerceAtLeast(1),chimeraRoom/chimeraScale,layout.originY,layout.cards,null,layout.canvasWidth)
        val area=fitted.filter{it.kind=="card" || it.kind==ChimeraHandFit.REGION}
        val slot=layout.elements.firstOrNull{it.binding=="card0"}
        layout.copy(elements=fitted.filter{it !in area}+listOfNotNull(slot?.takeIf{area.isNotEmpty()}?.let{s->
            val x=area.minOf{it.x};val y=area.minOf{it.y}
            s.copy(x=x,y=y,w=area.maxOf{it.x+it.w}-x,h=area.maxOf{it.y+it.h}-y,locked=true)}))
    }
    val realLayout by rememberUpdatedState(layout)
    val currentLayout by rememberUpdatedState(shown)
""")
sub(E, ".fillMaxWidth().fillMaxHeight(drawerFraction)\n            .clip(RoundedCornerShape(topStart=24.dp,topEnd=24.dp)).background(drawerColor)",
    ".fillMaxWidth().fillMaxHeight(chimeraFraction)\n            .clip(RoundedCornerShape(topStart=24.dp,topEnd=24.dp)).background(drawerColor.copy(alpha=ChimeraDrawer.opacity)).then(chimeraDrawerPicture())")
sub(E, """            Box(Modifier.fillMaxWidth().height(20.dp),contentAlignment=Alignment.Center) {
                Box(Modifier.size(40.dp,4.dp).clip(RoundedCornerShape(2.dp)).background(darkTableColors.muted.copy(alpha=0.5f)))
            }
""", "")
sub(E, """                CompositionLocalProvider(LocalStudioControls provides null) {
                    StudioHandCanvas(layout,StudioHandState(emptyMap(),emptySet(),cards),{},{},{},editing=true,selectedElement=null,
                        onSelectElement={onSelect(it)})
                }
""", """                CompositionLocalProvider(LocalStudioControls provides null,LocalTableColors provides runtime.project().colors(LocalStudioBaseColors.current ?: darkTableColors)) {
                    StudioHandCanvas(layout,StudioHandState(ChimeraHandLive.labels,ChimeraHandLive.enabled,cards,ChimeraHandLive.playable,glow=ChimeraHandLive.glow),{},{},{},editing=true,selectedElement=null,
                        onSelectElement={onSelect(it)},fitHeight=chimeraRoom.dp)
                }
                Box(Modifier.align(Alignment.TopCenter).padding(top=6.dp).size(40.dp,5.dp).background(darkTableColors.muted,RoundedCornerShape(3.dp)))
""")
sub(E, "                            if(currentGroup.isEmpty() && sel.kind==\"card\")", "                            // a piece below the cards is drawn lower than the design has it: put it back by the same amount\n"
    "                            realLayout.elements.firstOrNull{it.id==sel.id}?.let{r[1]-=sel.y-it.y}\n                            if(currentGroup.isEmpty() && sel.kind==\"card\")")
sub(E, "val dx=r[0]-sel.x;val dy=r[1]-sel.y;", "val dx=r[0]-sel.x;val dy=r[1]-(realLayout.elements.firstOrNull{it.id==sel.id} ?: sel).y;")
sub(E, "                    if(outlines)layout.elements.filter{it.visible && it.id!=selected}.forEach {e->\n                        val f=StudioHandEditing.frame(e,layout,unit)",
    "                    @Suppress(\"NAME_SHADOWING\") val layout=shown\n                    if(outlines)layout.elements.filter{it.visible && it.id!=selected}.forEach {e->\n                        val f=StudioHandEditing.frame(e,layout,unit)")

C = "StudioHandCanvas.kt"
sub(C, "internal fun studioLiveLabel(element: StudioElement, labels: Map<String,String>): String {\n", "internal fun studioLiveLabel(element: StudioElement, labels: Map<String,String>, stock: Boolean = false): String {\n"
    "    if (stock && element.binding == \"undo\" && element.label == \"UNDO\") return labels[\"undo\"] ?: element.label // \"UNDO (3)\", as in the standard drawer\n")
sub(C, "        val chimeraEditCards = editing && layout.cards != \"grid\"", "        val chimeraLive = !editing || state.labels.isNotEmpty() // the editor shows the game's own numbers when there is a game\n"
    "        val chimeraEditCards = editing && !layout.stock && layout.cards != \"grid\"")
sub(C, "(if (!editing && fitHeight != androidx.compose.ui.unit.Dp.Unspecified && fitHeight.value > 0f)\n            ChimeraHandFit.fit(chimeraEditing, state.cards.size, fitHeight.value / scale, origin, layout.cards, chimeraPinched?.div(scale))",
    "(if ((!editing || layout.stock) && fitHeight != androidx.compose.ui.unit.Dp.Unspecified && fitHeight.value > 0f)\n            ChimeraHandFit.fit(chimeraEditing, if (editing) state.cards.size.coerceAtLeast(1) else state.cards.size, fitHeight.value / scale, origin, layout.cards, chimeraPinched?.div(scale), maxWidth.value / scale)")
sub(C, "ChimeraHandDesign.roundSize(it, if (editing) it.label else studioLiveLabel(it, state.labels))", "ChimeraHandDesign.roundSize(it, if (!chimeraLive) it.label else studioLiveLabel(it, state.labels, layout.stock))")
sub(C, "                        if (editing) Text(\"Cards · \"", "                        if (editing && (!layout.stock || state.cards.isEmpty())) Text(\"Cards · \"")
sub(C, "Text(if (editing) e.label else studioLiveLabel(e, state.labels), fontSize", "Text(if (!chimeraLive) e.label else studioLiveLabel(e, state.labels), fontSize")
sub(C, "                        val color = e.color?.let(::parseTableColorHex) ?: if (e.kind == \"icon\")", "                        val chimeraOn = if (editing) !layout.stock || state.enabled.isEmpty() || e.binding in state.enabled else enabled\n"
    "                        val color = e.color?.let(::parseTableColorHex) ?: if (layout.stock && !chimeraOn && e.kind != \"icon\") PanelLight else if (e.kind == \"icon\")")
sub(C, ".chimeraGlow(!editing && e.binding in state.glow, shape)", ".chimeraGlow((!editing || layout.stock) && e.binding in state.glow, shape)")
sub(C, ".clip(shape).background(color,shape)\n", ".clip(shape).background(color,shape)\n"
    "                            .then(if (layout.stock && e.kind != \"icon\" && e.kind != \"card\") Modifier.border(1.dp, if (chimeraOn) Mint.copy(alpha = .35f) else Muted.copy(alpha = .2f), shape) else Modifier)\n")
sub(C, "                            Text(listOfNotNull(StudioLayout.icons[e.icon]", "                            // the standard drawer draws its menu and close as icons, and its labels bold and centred\n"
    "                            val chimeraIcon = if (!layout.stock || e.kind != \"icon\") null else when (e.label) { \"⋮\" -> androidx.compose.material.icons.Icons.Filled.MoreVert; \"✕\" -> androidx.compose.material.icons.Icons.Filled.Close; else -> null }\n"
    "                            if (chimeraIcon != null) androidx.compose.material3.Icon(chimeraIcon, if (e.binding == \"menu\") \"More hand options\" else \"Close hand\",\n"
    "                                Modifier.requiredSize((e.fs*scale*1.5f).dp), tint = e.textColor?.let(::parseTableColorHex) ?: if (e.binding == \"menu\") Muted else SoftWhite)\n"
    "                            else Text(listOfNotNull(StudioLayout.icons[e.icon]")
sub(C, "if (editing) e.label else studioLiveLabel(e,state.labels)).joinToString(\" \"),\n                                fontSize=(e.fs*scale).sp, lineHeight=(e.fs*scale*1.2f).sp,\n                                color=if (!enabled) Muted",
    "if (!chimeraLive) e.label else studioLiveLabel(e,state.labels,layout.stock)).joinToString(\" \"),\n                                fontSize=(e.fs*scale).sp, lineHeight=(e.fs*scale*(if (layout.stock) 14f/11f else 1.2f)).sp,\n"
    "                                fontWeight = if (layout.stock) androidx.compose.ui.text.font.FontWeight.Bold else null, textAlign = if (layout.stock) androidx.compose.ui.text.style.TextAlign.Center else null,\n"
    "                                color=if (!enabled || !chimeraOn) Muted")
sub(C, "import androidx.compose.material3.Text\n", "import androidx.compose.material.icons.filled.Close\nimport androidx.compose.material.icons.filled.MoreVert\nimport androidx.compose.material3.Text\n")
print(f"{NAME}: ok")
