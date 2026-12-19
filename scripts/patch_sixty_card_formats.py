#!/usr/bin/env python3
"""Owner, Dec 19: 60-card formats, best-of-1, against the AI (random legal decks, or one of your own): Standard first,
then "may as well incorporate the rest of the formats": Pioneer, Modern, Legacy, Vintage, Pauper.

Wires ChimeraFormats.kt (overlay) into Arcana:
- Home: a format switch above YOUR DECK (Commander and the six). Each format remembers its own last deck.
- Deck lists (Home's deck picker and the AI deck chips) show only the current format's decks; a 60-card deck is a
  saved deck labelled with its format. Precons are Commander decks and stay on Commander.
- Import and the deck builder label a deck without a commander with Home's 60-card format.
- Play on a 60-card format: you against one AI, offline. The AI plays your chosen deck of that format or a random legal
  one that Forge builds when the game starts ("@random:<format>", ArcanaForgeHost). Multiplayer stays Commander for now.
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
                    FlowRow(Modifier.padding(bottom = 12.dp).testTag("home-format"), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        (listOf(ChimeraFormats.COMMANDER) + ChimeraFormats.SIXTY).forEach { f ->
                            DeckChip(f.uppercase(), ChimeraFormats.format == f) { if (!argentumActive) ChimeraFormats.choose(chimeraFormatContext, f, deck?.id) }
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
sub("HomeScreen.kt",
    '''                    if (ReleaseFeatures.multiplayerPreviewEnabled) {
                        DeckChip("3 players", aiCount == 2) { onAiCount(2) }''',
    '''                    if (ReleaseFeatures.multiplayerPreviewEnabled && !ChimeraFormats.on) { // 60-card formats: 1 against 1
                        DeckChip("3 players", aiCount == 2) { onAiCount(2) }''')
sub("HomeScreen.kt",
    "                for (aiSeat in 0 until aiCount.coerceIn(1, 3)) {",
    "                for (aiSeat in 0 until (if (ChimeraFormats.on) 1 else aiCount.coerceIn(1, 3))) {")
sub("HomeScreen.kt",
    '                        DeckChip("Random", selected == null) { onAiDeckForSeat(aiSeat, null) }',
    '                        DeckChip(if (ChimeraFormats.on) "Random ${ChimeraFormats.format} deck" else "Random", selected == null) { onAiDeckForSeat(aiSeat, null) }')
sub("HomeScreen.kt",
    '''                for (seat in 0 until aiCount.coerceIn(1, 3)) {
                    AiDifficultySlider(''',
    '''                for (seat in 0 until (if (ChimeraFormats.on) 1 else aiCount.coerceIn(1, 3))) {
                    AiDifficultySlider(''')
sub("HomeScreen.kt",
    '            PlayOption("Multiplayer", ',
    '            if (!ChimeraFormats.on) PlayOption("Multiplayer", ')
sub("HomeScreen.kt",
    'friendMode == 7 -> "JOIN ONLINE LOBBY"; aiCount > 1 ->',
    'friendMode == 7 -> "JOIN ONLINE LOBBY"; aiCount > 1 && !ChimeraFormats.on ->')

# ---- Deck lists follow the format; a switch brings back that format's last deck ----
sub("TableOverlays.kt",
    "            val deckChoices = remember(savedDecks, premadeDecks, preconDecks) {",
    '''            ChimeraFormats.load(context)
            androidx.compose.runtime.LaunchedEffect(ChimeraFormats.switches) {
                // Chimera (owner, Dec 19): Home's format switch puts that format's last deck back
                if (ChimeraFormats.switches > 0) { val id = ChimeraFormats.deckAfterSwitch; activeDeckId = id; saveActiveDeck(context, id) }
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
                        chimeraAiDeckIds.getOrNull(0), levels.firstOrNull() ?: com.arcanatable.engine.ai.AiDifficulty.DEFAULT, savedDecks)
                    else preparedSetup.copy(ai = chosen.first(), extraAis = chosen.drop(1))''')

print(f"{NAME}: 60-card formats wired into Home, Play, deck lists, import and game start")
