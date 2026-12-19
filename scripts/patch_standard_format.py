#!/usr/bin/env python3
"""Owner, Dec 19: Standard, best-of-1, against the AI (random legal Standard decks, or one of your own).

Wires ChimeraStandard.kt (overlay) into Arcana:
- Home: a COMMANDER / STANDARD switch above YOUR DECK. Each format remembers its own last deck.
- Deck lists (Home's deck picker and the AI deck chips) show only the current format's decks; a Standard deck is a
  saved deck with the "Standard" label. Precons are Commander decks and stay on Commander.
- Import and the deck builder label a deck without a commander as Standard while Home is on Standard.
- Play on Standard: you against one AI, offline. The AI plays your chosen Standard deck or a random legal one that
  Forge builds when the game starts (ArcanaForgeHost.RANDOM_STANDARD_DECK). Multiplayer stays Commander for now.
- Before a Standard game starts, the deck is checked: at least 60 cards, at most 4 of a card (basics aside), every card
  legal in Standard (assets/argentum/standard-legal.txt, written by ForgeCatalogExport from Forge's own Standard rules).

Fail-closed: every anchor must match exactly once. Usage: patch_standard_format.py APP_DIR
"""
import sys
from pathlib import Path

NAME = "patch_standard_format"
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


# ---- Home: the switch, and what the deck panel says for a Standard deck ----
sub("HomeScreen.kt",
    '''                Column(mod) {
                    StudioText("HomeScreen.Text.11", "Home and setup", false, "YOUR DECK",''',
    '''                Column(mod) {
                    // Chimera (owner, Dec 19): Commander or Standard. The deck here, the deck lists and Play follow it.
                    val chimeraFormatContext = androidx.compose.ui.platform.LocalContext.current
                    ChimeraStandard.load(chimeraFormatContext)
                    FlowRow(Modifier.padding(bottom = 12.dp).testTag("home-format"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DeckChip("COMMANDER", !ChimeraStandard.on) { if (!argentumActive) ChimeraStandard.choose(chimeraFormatContext, false, deck?.id) }
                        DeckChip("STANDARD", ChimeraStandard.on) { if (!argentumActive) ChimeraStandard.choose(chimeraFormatContext, true, deck?.id) }
                    }
                    StudioText("HomeScreen.Text.11", "Home and setup", false, "YOUR DECK",''')
sub("HomeScreen.kt",
    'if (deck == null) "NO DECK YET" else "NO COMMANDER"',
    'if (deck == null) "NO DECK YET" else if (ChimeraStandard.on) "STANDARD · 60 CARDS" else "NO COMMANDER"')
sub("HomeScreen.kt",
    'deck?.name ?: "Import your deck to play"',
    'deck?.name ?: if (ChimeraStandard.on) "Import a Standard deck to play" else "Import your deck to play"')

# ---- Play screen on Standard: you against one AI, offline ----
sub("HomeScreen.kt",
    '''                    if (ReleaseFeatures.multiplayerPreviewEnabled) {
                        DeckChip("3 players", aiCount == 2) { onAiCount(2) }''',
    '''                    if (ReleaseFeatures.multiplayerPreviewEnabled && !ChimeraStandard.on) { // Standard: 1 against 1
                        DeckChip("3 players", aiCount == 2) { onAiCount(2) }''')
sub("HomeScreen.kt",
    "                for (aiSeat in 0 until aiCount.coerceIn(1, 3)) {",
    "                for (aiSeat in 0 until (if (ChimeraStandard.on) 1 else aiCount.coerceIn(1, 3))) {")
sub("HomeScreen.kt",
    '                        DeckChip("Random", selected == null) { onAiDeckForSeat(aiSeat, null) }',
    '                        DeckChip(if (ChimeraStandard.on) "Random Standard deck" else "Random", selected == null) { onAiDeckForSeat(aiSeat, null) }')
sub("HomeScreen.kt",
    '''                for (seat in 0 until aiCount.coerceIn(1, 3)) {
                    AiDifficultySlider(''',
    '''                for (seat in 0 until (if (ChimeraStandard.on) 1 else aiCount.coerceIn(1, 3))) {
                    AiDifficultySlider(''')
sub("HomeScreen.kt",
    '            PlayOption("Multiplayer", ',
    '            if (!ChimeraStandard.on) PlayOption("Multiplayer", ')
sub("HomeScreen.kt",
    'friendMode == 7 -> "JOIN ONLINE LOBBY"; aiCount > 1 ->',
    'friendMode == 7 -> "JOIN ONLINE LOBBY"; aiCount > 1 && !ChimeraStandard.on ->')

# ---- Deck lists follow the format; a switch brings back that format's last deck ----
sub("TableOverlays.kt",
    "            val deckChoices = remember(savedDecks, premadeDecks, preconDecks) {",
    '''            ChimeraStandard.load(context)
            androidx.compose.runtime.LaunchedEffect(ChimeraStandard.switches) {
                // Chimera (owner, Dec 19): Home's Commander / Standard switch puts that format's last deck back
                if (ChimeraStandard.switches > 0) { val id = ChimeraStandard.deckAfterSwitch; activeDeckId = id; saveActiveDeck(context, id) }
            }
            val deckChoices = remember(savedDecks, premadeDecks, preconDecks, ChimeraStandard.on) {''')
sub("TableOverlays.kt",
    '                ReleaseFeatures.availableDecks(preconDecks.map { DeckChoice("precon:${it.id}", it.name, it.commander, builtIn = true, category = DeckChoiceCategory.PRECON) } +',
    '                ReleaseFeatures.availableDecks(preconDecks.filter { !ChimeraStandard.on }.map { DeckChoice("precon:${it.id}", it.name, it.commander, builtIn = true, category = DeckChoiceCategory.PRECON) } +')
sub("TableOverlays.kt",
    "                    savedDecks.map { DeckChoice(it.name, it.name, it.commander ?: parseDeckList(it.text)",
    "                    savedDecks.filter(ChimeraStandard::inFormat).map { DeckChoice(it.name, it.name, it.commander ?: parseDeckList(it.text)")
sub("TableOverlays.kt",
    '                ?: seat?.takeIf { it.deckLoaded && ReleaseFeatures.deckImportEnabled }?.let { DeckChoice("table"',
    '                ?: seat?.takeIf { !ChimeraStandard.on && it.deckLoaded && ReleaseFeatures.deckImportEnabled }?.let { DeckChoice("table"')
sub("TableOverlays.kt",
    '''                aiDecks = preconDecks.map { DeckChoice("precon:${it.id}", it.name, it.commander, builtIn = true) } +
                    savedDecks.map { DeckChoice("saved:${it.name}", it.name, it.commander, builtIn = false) },''',
    '''                aiDecks = preconDecks.filter { !ChimeraStandard.on }.map { DeckChoice("precon:${it.id}", it.name, it.commander, builtIn = true) } +
                    savedDecks.filter(ChimeraStandard::inFormat).map { DeckChoice("saved:${it.name}", it.name, it.commander, builtIn = false) },''')

# ---- Import and the deck builder: a deck without a commander saved on Standard is a Standard deck ----
sub("TableController.kt",
    "                    val saved = SavedDeck(savedName, text.trim(), importedCommander?.name, updatedAt = System.currentTimeMillis())",
    "                    val saved = SavedDeck(savedName, text.trim(), importedCommander?.name, updatedAt = System.currentTimeMillis(), tags = ChimeraStandard.tagsFor(importedCommander?.name))")
sub("DeckBuilderScreen.kt",
    "        onSave(persistedName, SavedDeck(deckName, text, commander))",
    "        onSave(persistedName, SavedDeck(deckName, text, commander, tags = ChimeraStandard.tagsFor(commander)))")

# ---- Starting a Standard game: check the deck, then you against one AI ----
sub("TableController.kt",
    '''                val (names, commander) = activeDeckCards()
                val started = System.currentTimeMillis()''',
    '''                val (names, commander) = activeDeckCards()
                // Chimera (owner, Dec 19): a Standard game needs a legal Standard deck
                if (ChimeraStandard.on) {
                    val standardDeck = activeDeckId?.let { id -> savedDecks.firstOrNull { it.name == id && ChimeraStandard.isStandard(it) } }
                    val standardProblems = if (standardDeck == null || names.isEmpty()) listOf("Choose or import a Standard deck first (Change or Import new on Home).")
                        else ChimeraStandard.problems(names, ChimeraStandard.legalNames { path -> runCatching { context.assets.open(path) }.getOrNull() })
                    if (standardProblems.isNotEmpty()) {
                        message = "This deck can't be played in Standard. " + standardProblems.joinToString(" ")
                        recordDiagnostic("Standard game not started: ${standardProblems.joinToString(" ")}", DiagnosticCategory.ACTION)
                        return@launch
                    }
                }
                val started = System.currentTimeMillis()''')
sub("TableController.kt",
    "                val chosen = (0 until offlineAiCount.coerceIn(1, 3)).map { index ->",
    "                val chosen = if (ChimeraStandard.on) emptyList<com.arcanatable.engine.LocalSeat>() else (0 until offlineAiCount.coerceIn(1, 3)).map { index ->")
sub("TableController.kt",
    "                val setup = preparedSetup.copy(ai = chosen.first(), extraAis = chosen.drop(1))",
    '''                val setup = if (ChimeraStandard.on) ChimeraStandard.offlineSetup(preparedSetup, lobbyPlayerName.ifBlank { "You" }, names,
                        chimeraAiDeckIds.getOrNull(0), levels.firstOrNull() ?: com.arcanatable.engine.ai.AiDifficulty.DEFAULT, savedDecks)
                    else preparedSetup.copy(ai = chosen.first(), extraAis = chosen.drop(1))''')

print(f"{NAME}: Standard format wired into Home, Play, deck lists, import and game start")
