#!/usr/bin/env python3
"""Owner, Dec 19: 60-card formats, best-of-1, against the AI (random legal decks, or one of your own): Standard first,
then "may as well incorporate the rest of the formats": Pioneer, Modern, Legacy, Vintage, Pauper.

Wires ChimeraFormats.kt (overlay) into Arcana:
- Home: one oval above YOUR DECK showing the format; tapping it opens the list (Commander and the 60-card formats).
  Each format remembers its own last deck. A 60-card deck shows its face card's art where a commander's would be.
- Deck lists (Home's deck picker and the AI deck chips) show only the current format's decks; a 60-card deck is a
  saved deck labelled with its format. Precons are Commander decks and stay on Commander.
- Import and the deck builder label a deck without a commander with Home's 60-card format.
- Play on a 60-card format: you against one to three AIs, offline. The AI plays your chosen deck of that format or a random legal
  one that Forge builds when the game starts ("@random:<format>", ArcanaForgeHost). Up to three AIs (Dec 20); rooms with
  friends: patch_multiplayer_formats.py.
- Before the game starts, the deck is checked: at least 60 cards, copy limits (4; 1 for Vintage's restricted cards;
  basics and "any number" cards aside), every card legal in the format (assets/argentum/formats-legal.tsv, written by
  ForgeCatalogExport from Forge's own format rules).

Fail-closed: every anchor must match exactly once. Usage: patch_standard_format.py APP_DIR
"""
import sys
from pathlib import Path

NAME = "patch_sixty_card_formats"
app = Path(sys.argv[1])
src = app / "src/main/java/com/arcanatable"


def sub(name, old, new, count=1):
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    n = s.count(old)
    if n != count:
        sys.exit(f"{NAME}: {name}: expected {count} match(es), found {n}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


# ---- Home: the switch, and what the deck panel says for a 60-card deck ----
sub("HomeScreen.kt",
    '''                Column(mod) {
                    StudioText("HomeScreen.Text.11", "Home and setup", false, "YOUR DECK",''',
    '''                Column(mod) {
                    // Chimera (owner, Dec 19): Commander or a 60-card format. The deck here, the deck lists and Play follow it.
                    val chimeraFormatContext = androidx.compose.ui.platform.LocalContext.current
                    ChimeraFormats.load(chimeraFormatContext)
                    // one oval showing the format; tapping it opens the list (owner, Dec 19: "a menu that appears")
                    var chimeraFormatMenu by remember { mutableStateOf(false) }
                    Box(Modifier.padding(bottom = 12.dp).testTag("home-format")) {
                        DeckChip("${ChimeraFormats.format.uppercase()}  ▾", true) { if (!argentumActive) chimeraFormatMenu = true }
                        androidx.compose.material3.DropdownMenu(expanded = chimeraFormatMenu, onDismissRequest = { chimeraFormatMenu = false }) {
                            (listOf(ChimeraFormats.COMMANDER) + ChimeraFormats.SIXTY).forEach { f ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(f, fontWeight = if (f == ChimeraFormats.format) FontWeight.Black else FontWeight.Normal,
                                        color = if (f == ChimeraFormats.format) Mint else SoftWhite) },
                                    onClick = { chimeraFormatMenu = false; ChimeraFormats.choose(chimeraFormatContext, f, deck?.id) })
                            }
                        }
                    }
                    StudioText("HomeScreen.Text.11", "Home and setup", false, "YOUR DECK",''')
sub("HomeScreen.kt",
    'if (deck == null) "NO DECK YET" else "NO COMMANDER"',
    'if (deck == null) "NO DECK YET" else if (ChimeraFormats.on) "${ChimeraFormats.format.uppercase()} · 60 CARDS" else "NO COMMANDER"')
sub("HomeScreen.kt",
    'deck?.name ?: "Import your deck to play"',
    'deck?.name ?: if (ChimeraFormats.on) "Import a ${ChimeraFormats.format} deck to play" else "Import your deck to play"')

# ---- Play screen on a 60-card format: you against one AI, offline ----
# Owner, Dec 20 ("only the maximum allowed players per format"): Commander up to 4 players, 60-card formats 1 on 1
sub("HomeScreen.kt",
    '''                    DeckChip("2 · you vs AI", aiCount == 1) { onAiCount(1) }
                    if (ReleaseFeatures.multiplayerPreviewEnabled) {
                        DeckChip("3 players", aiCount == 2) { onAiCount(2) }
                        DeckChip("4 players", aiCount == 3) { onAiCount(3) }''',
    '''                    DeckChip("2 · you vs AI", aiCount == 1 || ChimeraFormats.maxPlayers() == 2) { onAiCount(1) }
                    if (ReleaseFeatures.multiplayerPreviewEnabled && ChimeraFormats.maxPlayers() > 2) {
                        DeckChip("3 players", aiCount == 2) { onAiCount(2) }
                        DeckChip("4 players", aiCount == 3) { onAiCount(3) }''')
sub("HomeScreen.kt",
    "                for (aiSeat in 0 until aiCount.coerceIn(1, 3)) {",
    "                for (aiSeat in 0 until aiCount.coerceIn(1, ChimeraFormats.maxPlayers() - 1)) {")
sub("HomeScreen.kt",
    '''                for (seat in 0 until aiCount.coerceIn(1, 3)) {
                    AiDifficultySlider(''',
    '''                for (seat in 0 until aiCount.coerceIn(1, ChimeraFormats.maxPlayers() - 1)) {
                    AiDifficultySlider(''')
sub("HomeScreen.kt",
    'friendMode == 7 -> "JOIN ONLINE LOBBY"; aiCount > 1 ->',
    'friendMode == 7 -> "JOIN ONLINE LOBBY"; aiCount > 1 && ChimeraFormats.maxPlayers() > 2 ->')
sub("HomeScreen.kt",
    '                        DeckChip("Random", selected == null) { onAiDeckForSeat(aiSeat, null) }',
    '                        DeckChip(if (ChimeraFormats.on) "Random ${ChimeraFormats.format} deck" else "Random", selected == null) { onAiDeckForSeat(aiSeat, null) }')
sub("HomeScreen.kt", # owner, Dec 20: multiplayer on every format; the room plays Home's format
    '            PlayOption("Multiplayer", "Host or join 2–4 player Commander over the internet or Wi-Fi.",',
    '            PlayOption("Multiplayer", if (ChimeraFormats.on) "Host or join ${ChimeraFormats.format}: 1 on 1, or Free-for-All up to 4 players, over the internet or Wi-Fi." else "Host or join 2–4 player ${ChimeraFormats.format} over the internet or Wi-Fi.",')

# ---- Deck lists follow the format; a switch brings back that format's last deck ----
sub("TableOverlays.kt",
    "            val deckChoices = remember(savedDecks, premadeDecks, preconDecks) {",
    '''            ChimeraFormats.load(context)
            androidx.compose.runtime.LaunchedEffect(ChimeraFormats.switches) {
                // Chimera (owner, Dec 19): Home's format switch puts that format's last deck back
                // Owner, Dec 20 ("doesn't keep the last deck used after a game"): once per switch, not every time Home comes back
                val (fresh, id) = ChimeraFormats.takeSwitch()
                if (fresh) { activeDeckId = id; saveActiveDeck(context, id) }
            }
            // Owner, Dec 20 (Commander after a 60-card format started at 20 life): Home's deck always belongs to Home's format
            androidx.compose.runtime.LaunchedEffect(ChimeraFormats.format, activeDeckId, savedDecks) {
                val fitted = ChimeraFormats.fitDeck(context, activeDeckId, savedDecks)
                if (fitted != activeDeckId) { activeDeckId = fitted; saveActiveDeck(context, fitted) }
            }
            val deckChoices = remember(savedDecks, premadeDecks, preconDecks, ChimeraFormats.on) {''')
sub("TableOverlays.kt",
    '                ReleaseFeatures.availableDecks(preconDecks.map { DeckChoice("precon:${it.id}", it.name, it.commander, builtIn = true, category = DeckChoiceCategory.PRECON) } +',
    '                ReleaseFeatures.availableDecks(preconDecks.filter { !ChimeraFormats.on }.map { DeckChoice("precon:${it.id}", it.name, it.commander, builtIn = true, category = DeckChoiceCategory.PRECON) } +')
sub("TableOverlays.kt",
    "                    savedDecks.map { DeckChoice(it.name, it.name, it.commander ?: parseDeckList(it.text)",
    "                    savedDecks.filter(ChimeraFormats::inFormat).map { DeckChoice(it.name, it.name, it.commander ?: parseDeckList(it.text)")
sub("TableOverlays.kt",
    '                ?: seat?.takeIf { it.deckLoaded && ReleaseFeatures.deckImportEnabled }?.let { DeckChoice("table"',
    '                ?: seat?.takeIf { !ChimeraFormats.on && it.deckLoaded && ReleaseFeatures.deckImportEnabled }?.let { DeckChoice("table"')
sub("TableOverlays.kt",
    '''                aiDecks = preconDecks.map { DeckChoice("precon:${it.id}", it.name, it.commander, builtIn = true) } +
                    savedDecks.map { DeckChoice("saved:${it.name}", it.name, it.commander, builtIn = false) },''',
    '''                aiDecks = preconDecks.filter { !ChimeraFormats.on }.map { DeckChoice("precon:${it.id}", it.name, it.commander, builtIn = true) } +
                    savedDecks.filter(ChimeraFormats::inFormat).map { DeckChoice("saved:${it.name}", it.name, it.commander, builtIn = false) },''')

# ---- Import and the deck builder: a deck without a commander saved on a 60-card format is a deck of that format ----
sub("TableController.kt",
    "                    val saved = SavedDeck(savedName, text.trim(), importedCommander?.name, updatedAt = System.currentTimeMillis())",
    "                    val saved = SavedDeck(savedName, text.trim(), importedCommander?.name, updatedAt = System.currentTimeMillis(), tags = ChimeraFormats.tagsFor(importedCommander?.name))")
sub("DeckBuilderScreen.kt",
    "        onSave(persistedName, SavedDeck(deckName, text, commander))",
    "        onSave(persistedName, SavedDeck(deckName, text, commander, tags = ChimeraFormats.tagsFor(commander)))")

# ---- Starting a 60-card game: check the deck, then you against one AI ----
sub("TableController.kt",
    '''                val (names, commander) = activeDeckCards()
                val started = System.currentTimeMillis()''',
    '''                val (names, commander) = activeDeckCards()
                // Chimera (owner, Dec 19): a 60-card game needs a legal deck of Home's format
                if (ChimeraFormats.on) {
                    val sixtyFormat = ChimeraFormats.format
                    val sixtyDeck = activeDeckId?.let { id -> savedDecks.firstOrNull { it.name == id && ChimeraFormats.formatOf(it) == sixtyFormat } }
                    val sixtyProblems = if (sixtyDeck == null || names.isEmpty()) listOf("Choose or import a $sixtyFormat deck first (Change or Import new on Home).")
                        else ChimeraFormats.problems(sixtyFormat, names) { path -> runCatching { context.assets.open(path) }.getOrNull() }
                    if (sixtyProblems.isNotEmpty()) {
                        message = "This deck can't be played in $sixtyFormat. " + sixtyProblems.joinToString(" ")
                        recordDiagnostic("$sixtyFormat game not started: ${sixtyProblems.joinToString(" ")}", DiagnosticCategory.ACTION)
                        return@launch
                    }
                }
                val started = System.currentTimeMillis()''')
sub("TableController.kt",
    "                val chosen = (0 until offlineAiCount.coerceIn(1, 3)).map { index ->",
    "                val chosen = if (ChimeraFormats.on) emptyList<com.arcanatable.engine.LocalSeat>() else (0 until offlineAiCount.coerceIn(1, 3)).map { index ->")
sub("TableController.kt",
    "                val setup = preparedSetup.copy(ai = chosen.first(), extraAis = chosen.drop(1))",
    '''                val setup = if (ChimeraFormats.on) ChimeraFormats.offlineSetup(preparedSetup, lobbyPlayerName.ifBlank { "You" }, names,
                        chimeraAiDeckIds, levels, savedDecks, offlineAiCount) // owner, Dec 20: one to three AIs
                    else preparedSetup.copy(ai = chosen.first(), extraAis = chosen.drop(1))''')

# Owner, Dec 20 (diagnostics 09:12, "Portal vs Red (Portal) (4 players)", everyone at 20 life on Commander): with no deck
# picked, you and AI 1 got the beginner Portal duel while AIs 2-3 kept Commander precons, a table without Commander rules.
# A Commander game needs your Commander deck whenever an AI has one; the Portal duel stays for a table of Portal decks.
sub("TableController.kt",
    '''                recordDiagnostic("Offline game prepared in ${System.currentTimeMillis() - started} ms: ${setup.you.commander ?: "Portal"}''',
    '''                if (!ChimeraFormats.on && setup.you.commander == null && (listOf(setup.ai) + setup.extraAis).any { it.commander != null }) {
                    message = "Choose your Commander deck on Home first (Change, or Import new). The AIs have Commander decks, so the game needs yours too."
                    recordDiagnostic("Commander game not started: no Commander deck picked (AIs had Commander decks)", DiagnosticCategory.ACTION)
                    return@launch
                }
                recordDiagnostic("Offline game prepared in ${System.currentTimeMillis() - started} ms: ${setup.you.commander ?: if (ChimeraFormats.on) "a ${ChimeraFormats.format} deck" else "Portal"}''')

# ---- The deck builder on a 60-card format (owner, Dec 19: "update the deck builder") ----
# Checks: 60+ cards, copy limits across deck and sideboard, legality, sideboard of up to 15, no commander.
sub("DeckBuilder.kt",
    "fun validateCommanderDeck(deck: DeckDraft, catalog: SupportedCardCatalog): List<DeckIssue> {\n",
    "fun validateCommanderDeck(deck: DeckDraft, catalog: SupportedCardCatalog): List<DeckIssue> {\n"
    "    if (ChimeraFormats.on) return ChimeraFormats.validateDraft(deck, catalog) // Chimera: Home is on a 60-card format\n")
# A deck saved in the builder keeps its labels and gains Home's format when it has no commander (a new deck had none).
sub("DeckBuilderScreen.kt",
    "deck.copy(tags = previous?.tags.orEmpty(),",
    "deck.copy(tags = ChimeraFormats.tagsFor(deck.commander, previous?.tags.orEmpty()),")
# Deck tiles and the editor's header count to 60 instead of 100.
sub("DeckBuilderScreen.kt",
    '.ifBlank { "No commander yet" }',
    '.ifBlank { if (ChimeraFormats.on) ChimeraFormats.format else "No commander yet" }')
sub("DeckBuilderScreen.kt",
    '"${summary?.cards ?: "…"}/100"',
    'if (ChimeraFormats.on) "${summary?.cards ?: "…"} cards" else "${summary?.cards ?: "…"}/100"')
sub("DeckBuilderScreen.kt",
    '" cards · no max" else "/100"}',
    '" cards · no max" else if (ChimeraFormats.on) " cards · ${ChimeraFormats.format}" else "/100"}')
# The library: no commander picking, and only cards legal in Home's format.
sub("DeckBuilderScreen.kt",
    "mutableStateOf(draft.commanders.isEmpty())",
    "mutableStateOf(draft.commanders.isEmpty() && !ChimeraFormats.on)")
sub("DeckBuilderScreen.kt",
    '            StudioFilterChip("DeckBuilderScreen.FilterChip.6",',
    '            if (!ChimeraFormats.on) StudioFilterChip("DeckBuilderScreen.FilterChip.6",')
sub("DeckBuilderScreen.kt",
    "            val cards = r.cards.distinctBy { it.name }.let { cs -> if (rulebreakFit) cs.filter { ChimeraRulebreaker.fits(rulebreak, it, identity) } else cs }",
    "            val cards = r.cards.distinctBy { it.name }.let { cs -> if (rulebreakFit) cs.filter { ChimeraRulebreaker.fits(rulebreak, it, identity) } else cs }\n"
    "                .filter { ChimeraFormats.allows(it.name) } // Chimera: on a 60-card format, only cards legal in it")
sub("DeckBuilderScreen.kt",
    "canCommand = CardLibrary.isCommanderEligible(card),",
    "canCommand = CardLibrary.isCommanderEligible(card) && !ChimeraFormats.on,")
# The deck pane's headings.
sub("DeckBuilderScreen.kt",
    '"COMMANDER", color = CounterGold',
    'if (ChimeraFormats.on) "${ChimeraFormats.format.uppercase()} · 60+ CARDS · UP TO 4 OF A CARD" else "COMMANDER", color = CounterGold')
sub("DeckBuilderScreen.kt",
    'if (draft.commanders.isEmpty()) StudioText("DeckBuilderScreen.Text.94"',
    'if (draft.commanders.isEmpty() && !ChimeraFormats.on) StudioText("DeckBuilderScreen.Text.94"')
sub("DeckBuilderScreen.kt",
    '(not in the 100)", color',
    '${if (ChimeraFormats.on) "(up to 15; best-of-1 plays the main deck)" else "(not in the 100)"}", color')
sub("DeckBuilderScreen.kt",
    "(considering; not in the 100)",
    "(considering; ${if (ChimeraFormats.on) \"not in the deck\" else \"not in the 100\"})")
# The editor's verdict names the format it checked (it said "Commander-legal" on a Historic deck, owner Dec 19).
sub("DeckBuilderScreen.kt",
    'errors.isEmpty() && warnings.isEmpty() -> "✓ Commander-legal and every card is in this build\'s library"',
    'errors.isEmpty() && warnings.isEmpty() -> "✓ ${if (ChimeraFormats.on) ChimeraFormats.format else "Commander"}-legal and every card is in this build\'s library"')
# Home's picture for a 60-card deck: its face card (ChimeraFormats.faceCard) where a Commander deck shows its commander.
sub("TableOverlays.kt",
    "            val commanderName = activeDeck?.commander\n",
    """            val chimeraFaceCard by androidx.compose.runtime.produceState<String?>(null, activeDeck?.id, ChimeraFormats.on, savedDecks) {
                value = if (!ChimeraFormats.on) null else savedDecks.firstOrNull { it.name == activeDeck?.id && ChimeraFormats.inFormat(it) }
                    ?.let { d -> ChimeraFormats.faceCard(d, loadSupportCatalog()) }
            }
            val commanderName = activeDeck?.commander ?: chimeraFaceCard
""")
# The deck list shows the current format's decks; edits keep the other formats' decks.
sub("TableOverlays.kt",
    """            decks = savedDecks,
            loadCatalog = { loadSupportCatalog() },
            onDecksChanged = { updated -> savedDecks = updated; saveSavedDecks(context, updated) },""",
    """            decks = savedDecks.filter(ChimeraFormats::inFormat),
            loadCatalog = { loadSupportCatalog() },
            onDecksChanged = { updated ->
                // Chimera (owner, Dec 19): the list shows Home's format; decks of other formats are kept as they were
                val names = updated.map { it.name.lowercase() }.toSet()
                val merged = updated + savedDecks.filter { !ChimeraFormats.inFormat(it) && it.name.lowercase() !in names }
                savedDecks = merged; saveSavedDecks(context, merged)
            },""")

print(f"{NAME}: 60-card formats wired into Home, Play, deck lists, import, the deck builder and game start")
