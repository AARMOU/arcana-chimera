#!/usr/bin/env python3
"""Owner, Dec 27: decks with two commanders (Partner, "Partner with", Friends forever and the other Partner groups,
Choose a Background, Doctor's companion) can be imported and played, not only built and saved.

- Both start in the command zone; the library is the other 98 cards. Offline, Wi-Fi, online, AI seats, saved games.
- Bundled precons with two commanders no longer shuffle the second one into the library.
- The pairing rule is Forge's (ChimeraPartners). A pair that can't share command is refused with the reason.
- The deck builder accepts Backgrounds and offers "second commander" only for cards that can join the first.
- Table: a chip for each commander, both names on the player's card; "Cast commander" picks one still castable.

Needs ChimeraPartners.kt. Fail-closed: every anchor must match exactly the expected number of times.
Usage: patch_two_commanders.py APP_DIR
"""
import sys
from pathlib import Path

NAME = "patch_two_commanders"
src = Path(sys.argv[1]) / "src/main/java/com/arcanatable"


def sub(name, old, new, count=1):
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(old) != count:
        sys.exit(f"{NAME}: {name}: expected {count} match(es), found {s.count(old)}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


# ---- Deck text: two commanders are fine when they can share command ----
sub("DeckImportParser.kt",
    '''        if (commanders.sumOf { it.count } > 1) add("Two commanders require game and save support; both were preserved in the import preview.")''',
    '''        // Chimera (owner, Dec 27): two commanders play when they can share command (null: no catalog to check with yet)
        if (commanders.sumOf { it.count } > 2) add("A deck can have at most two commanders.")
        else if (commanders.any { it.count > 1 } || partnerPairEligible == false) add(ChimeraPartners.CANNOT_PAIR)''')
p = src / "DeckImportParser.kt"
s = p.read_text(encoding="utf-8")
if "return ChimeraPartners.canPair(" not in s:
    start = s.index("    if (names.size != 2 || names[0].equals(names[1], true)) return false\n")
    end_text = "    return aText.contains(aPartnerWith) && bText.contains(bPartnerWith)\n"
    end = s.index(end_text, start) + len(end_text)
    if s.count(end_text) != 1:
        sys.exit(f"{NAME}: DeckImportParser.kt: pair rule changed")
    s = s[:start] + "    if (names.size != 2) return false\n    return ChimeraPartners.canPair(catalog.find(names[0]), catalog.find(names[1])) // Forge's pairing rule\n" + s[end:]
    p.write_text(s, encoding="utf-8")

# ---- Deck builder ----
sub("DeckBuilder.kt",
    "            commanders.filter { (_, c) -> c != null && !CardLibrary.isCommanderEligible(c) }.forEach { (n, _) ->",
    "            // Chimera (owner, Dec 27): a Background leads beside a commander that chooses one\n"
    "            val chimeraPair = commanders.size == 2 && hasLegalCommanderPair(deck.commanders, catalog)\n"
    "            commanders.filter { (_, c) -> c != null && !chimeraPair && !CardLibrary.isCommanderEligible(c) }.forEach { (n, _) ->")
sub("DeckBuilder.kt",
    '''                if (!hasLegalCommanderPair(deck.commanders, catalog)) issues += DeckIssue(IssueLevel.ERROR,
                    "These two can't share command: both need Partner, Friends forever, matching “Partner with”, or a Background pair.", deck.commanders)
                issues += DeckIssue(IssueLevel.WARNING, "Arcana games have one commander slot for now, so this deck can be built and saved but not played yet.", deck.commanders)
''',
    '''                if (!chimeraPair) issues += DeckIssue(IssueLevel.ERROR, ChimeraPartners.CANNOT_PAIR, deck.commanders)
''')
sub("DeckBuilderScreen.kt",
    "                    hasOneCommander = draft.commanders.size == 1,\n",
    "                    hasOneCommander = draft.commanders.size == 1 && ChimeraPartners.canPair(cat.find(draft.commanders.single()), cat.find(line.name)), // can join the first\n")
sub("DeckBuilderScreen.kt",
    '                if (canCommand && hasOneCommander) StudioDropdownMenuItem("DeckBuilderScreen.DropdownMenuItem.20"',
    '                if (hasOneCommander) StudioDropdownMenuItem("DeckBuilderScreen.DropdownMenuItem.20"')
sub("DeckBuilderScreen.kt",
    "        CardPreviewDialog(name, cat, draft, onAdd = { edit { it.add(name) } }, onCommander = { edit { it.setCommander(name) } },",
    "        CardPreviewDialog(name, cat, draft, onAdd = { edit { it.add(name) } }, onCommander = { edit { it.setCommander(name) } }, onPartner = { edit { it.setCommander(name, asSecond = true) } },")
sub("DeckBuilderScreen.kt",
    "draft: DeckDraft, onAdd: () -> Unit, onCommander: () -> Unit, onMaybe: () -> Unit, onDismiss: () -> Unit) {",
    "draft: DeckDraft, onAdd: () -> Unit, onCommander: () -> Unit, onPartner: () -> Unit, onMaybe: () -> Unit, onDismiss: () -> Unit) {")
sub("DeckBuilderScreen.kt",
    "                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {\n"
    "                        if (CardLibrary.isCommanderEligible(card) && draft.commanders.none",
    "                    if (!ChimeraFormats.on && draft.commanders.size == 1 && ChimeraPartners.canPair(cat.find(draft.commanders.single()), card))\n"
    "                        androidx.compose.material3.OutlinedButton(onClick = { onPartner(); onDismiss() }, modifier = Modifier.padding(top = 10.dp).heightIn(min = 48.dp).testTag(\"second-commander\")) {\n"
    "                            androidx.compose.material3.Text(\"ADD AS SECOND COMMANDER\", color = CounterGold)\n"
    "                        }\n"
    "                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {\n"
    "                        if (CardLibrary.isCommanderEligible(card) && draft.commanders.none")

# ---- The deck picked on Home ----
sub("TableController.kt",
    "    /** Loads the card library and builds an offline game's seats (on a large-stack thread). */\n",
    '''    /** Chimera (owner, Dec 27): the other commander of the deck picked on Home, or null. */
    fun activeSecondCommander(): String? {
        if (ChimeraFormats.on) return null
        val active = activeDeckId ?: return null
        val text = active.takeIf { it.startsWith("precon:") }?.removePrefix("precon:")?.let { id -> preconDecks.firstOrNull { it.id == id }?.decklist }
            ?: savedDecks.takeIf { ReleaseFeatures.deckImportEnabled }?.firstOrNull { it.name == active }?.text ?: return null
        return ChimeraPartners.secondOf(parseDeckListDetailed(text, supportCatalog), activeDeckCards().second)
    }

    /** Why the two commanders of the deck picked on Home can't be played together, or null. */
    suspend fun activePairProblem(): String? {
        val catalog = loadSupportCatalog()
        return ChimeraPartners.problem(activeDeckCards().second, activeSecondCommander(), catalog)
    }

    /** Loads the card library and builds an offline game's seats (on a large-stack thread). */
''')
sub("TableController.kt",
    "    suspend fun prepareOfflineSetup(names: List<String>, commander: String?, aiDeckId: String?, aiCount: Int = 1):",
    "    suspend fun prepareOfflineSetup(names: List<String>, commander: String?, aiDeckId: String?, aiCount: Int = 1, secondCommander: String? = activeSecondCommander()):")
sub("TableController.kt",
    "aiDeckId = aiDeckId, aiCount = ReleaseFeatures.aiCount(aiCount))",
    "aiDeckId = aiDeckId, aiCount = ReleaseFeatures.aiCount(aiCount), secondCommander = secondCommander)")
sub("TableController.kt",
    "        ?: commander?.substringBefore(',')",
    "        ?: activeSecondCommander()?.takeIf { commander != null && activeDeckCards().second?.let { c -> ChimeraPartners.same(c, commander) } == true }?.let { ChimeraPartners.short(commander, it) }\n"
    "        ?: commander?.substringBefore(',')")
sub("TableController.kt",
    "${setup.you.commander ?: if (ChimeraFormats.on)",
    "${ChimeraPartners.full(setup.you.commander, setup.you.secondCommander) ?: if (ChimeraFormats.on)")
sub("TableController.kt",
    '''${if (importedCommander != null) " plus ${importedCommander!!.name} as commander" else ""}.")''',
    '''${if (importedCommander != null) " plus ${importedCommander!!.name} as commander" else ""}${if (parsed.commanders.size == 2) " (two commanders; the second is counted with the main deck here)" else ""}.")''')

# ---- AI seats with a chosen deck ----
sub("TableController.kt",
    '''        val parsed = parseDeckListDetailed(pair.first)
        if (parsed.gameBlockers.isNotEmpty()) error("AI ${seat + 1}: ${parsed.gameBlockers.joinToString(" ")}")''',
    '''        val parsed = parseDeckListDetailed(pair.first, supportCatalog)
        if (parsed.gameBlockers.isNotEmpty()) error("AI ${seat + 1}: ${parsed.gameBlockers.joinToString(" ")}")''')
sub("TableController.kt",
    '''        if (commanderIndex >= 0) cards.removeAt(commanderIndex)
        if (cards.size < 99) error("AI ${seat + 1}: expected at least 99 main-deck cards; found ${cards.size}.") // Chimera: Rulebreaker decks can be bigger
        return com.arcanatable.engine.LocalSeat("AI ${seat + 1}", cards.toList(), commander)''',
    '''        if (commanderIndex >= 0) cards.removeAt(commanderIndex)
        val second = ChimeraPartners.secondOf(parsed, commander) // owner, Dec 27
        val library = ChimeraPartners.without(cards, second)
        val expected = if (second == null) 99 else 98
        if (library.size < expected) error("AI ${seat + 1}: expected at least $expected main-deck cards; found ${library.size}.") // Chimera: Rulebreaker decks can be bigger
        return com.arcanatable.engine.LocalSeat("AI ${seat + 1}", library, commander, secondCommander = second)''')

# ---- Seats: 98 cards beside two commanders ----
G = "engine/OfflineGame.kt"
sub(G, "        aiCount: Int = 1,\n    ): Pair<OfflineSetup, CardRegistry> {",
       "        aiCount: Int = 1,\n        secondCommander: String? = null,\n    ): Pair<OfflineSetup, CardRegistry> {")
sub(G, "        val yourList = argentumLibraryList(deckNames, yourCommander)\n",
       "        val yourSecond = secondCommander?.let { library.canonical(it) ?: it } // Chimera (owner, Dec 27)\n"
       "        val yourList = com.arcanatable.ChimeraPartners.without(argentumLibraryList(deckNames, yourCommander), yourSecond)\n")
sub(G, "        val cards = library.load((supported + aiList + yourCommander + premade.commander +",
       "        val cards = library.load((supported + aiList + yourCommander + listOfNotNull(yourSecond) + premade.commander +")
sub(G, '''        fun filled(list: List<String>, commanderName: String): List<String> {
            if (list.size >= 99) return list''',
       '''        fun filled(list: List<String>, commanderName: String, second: String? = null): List<String> {
            val size = if (second == null) 99 else 98
            if (list.size >= size) return list''')
sub(G, "            val identity = registry.getCard(commanderName)?.colorIdentity.orEmpty()\n",
       "            val identity = (registry.getCard(commanderName)?.colorIdentity.orEmpty() + second?.let { registry.getCard(it)?.colorIdentity }.orEmpty()).toSet()\n")
sub(G, "            return list + List(99 - list.size) { basics[it % basics.size] }",
       "            return list + List(size - list.size) { basics[it % basics.size] }")
sub(G, "        val you = LocalSeat(playerName, filled(supported, yourCommander), yourCommander)\n",
       "        val you = LocalSeat(playerName, filled(supported, yourCommander, yourSecond), yourCommander, secondCommander = yourSecond)\n")
sub(G, "playerName: String, deckNames: List<String>, commander: String?): Pair<LocalSeat?, List<String>> {",
       "playerName: String, deckNames: List<String>, commander: String?, secondCommander: String? = null): Pair<LocalSeat?, List<String>> {")
sub(G, "        val list = argentumLibraryList(deckNames, cmd)\n",
       "        val second = secondCommander?.let { library.canonical(it) ?: it } // Chimera (owner, Dec 27)\n"
       "        val size = if (second == null) 99 else 98\n"
       "        val list = com.arcanatable.ChimeraPartners.without(argentumLibraryList(deckNames, cmd), second)\n")
sub(G, "        val toLoad = (supported + cmd).toSet()", "        val toLoad = (supported + cmd + listOfNotNull(second)).toSet()")
sub(G, "        val identity = registry.getCard(cmd)?.colorIdentity.orEmpty()\n",
       "        val identity = (registry.getCard(cmd)?.colorIdentity.orEmpty() + second?.let { registry.getCard(it)?.colorIdentity }.orEmpty()).toSet()\n")
sub(G, "        val filled = if (supported.size >= 99) supported ", "        val filled = if (supported.size >= size) supported ")
sub(G, "else supported + List(99 - supported.size) { basics[it % basics.size] }", "else supported + List(size - supported.size) { basics[it % basics.size] }")
sub(G, "        return LocalSeat(playerName, filled, cmd) to notes", "        return LocalSeat(playerName, filled, cmd, secondCommander = second) to notes")

# ---- Saved offline games ----
sub("OfflineCheckpointStore.kt",
    '''        .put("commander", seat.commander ?: JSONObject.NULL)
''',
    '''        .put("commander", seat.commander ?: JSONObject.NULL)
        .put("secondCommander", seat.secondCommander ?: JSONObject.NULL)
''')
sub("OfflineCheckpointStore.kt",
    '''fromName(json.optString("difficulty").takeUnless { it.isBlank() }))''',
    '''fromName(json.optString("difficulty").takeUnless { it.isBlank() }),
            secondCommander = json.optString("secondCommander").takeUnless { it.isBlank() || it == "null" })''')
sub("TableController.kt",
    "savedSeats.flatMap { it.deck + listOfNotNull(it.commander) }",
    "savedSeats.flatMap { it.deck + listOfNotNull(it.commander, it.secondCommander) }")

# ---- Wi-Fi and online rooms (both phones already need the same build) ----
sub("TableWifi.kt",
    "            val (prepared, registry) = prepareOfflineSetup(names, commander, null, aiCount = 3)\n",
    "            activePairProblem()?.let { problem -> message = problem; return@launch } // owner, Dec 27\n"
    "            val (prepared, registry) = prepareOfflineSetup(names, commander, null, aiCount = 3)\n", count=2)
sub("TableWifi.kt",
    '        .put("commander", commander).put(BuildCompatibility.FIELD, BuildCompatibility.current)',
    '        .put("commander", commander).put("secondCommander", activeSecondCommander() ?: JSONObject.NULL).put(BuildCompatibility.FIELD, BuildCompatibility.current)')
sub("TableWifi.kt",
    '                .put("deck", JSONArray(names)).put("commander", commander)\n',
    '                .put("deck", JSONArray(names)).put("commander", commander)\n'
    '                .put("secondCommander", activeSecondCommander() ?: JSONObject.NULL)\n')
sub("TableWifi.kt",
    '''    val commander = hello.optString("commander").takeUnless { it.isBlank() || it == "null" }
''',
    '''    val commander = hello.optString("commander").takeUnless { it.isBlank() || it == "null" }
    val secondCommander = hello.optString("secondCommander").takeUnless { it.isBlank() || it == "null" } // owner, Dec 27
    val pairProblem = if (secondCommander == null || room.format != ChimeraFormats.COMMANDER) null
        else ChimeraPartners.problem(commander, secondCommander, loadSupportCatalog())
''', count=2)
sub("TableWifi.kt",
    "    ChimeraFormats.deckProblem(room.format, names, commander)?.let { problem ->",
    "    (ChimeraFormats.deckProblem(room.format, names, commander) ?: pairProblem)?.let { problem ->")
sub("TableWifi.kt",
    "    ChimeraFormats.deckProblem(room.format, cards, commander)?.let { problem ->",
    "    (ChimeraFormats.deckProblem(room.format, cards, commander) ?: pairProblem)?.let { problem ->")
sub("TableWifi.kt", "lanSeat(offlineLibrary(), registry, name, names, commander)", "lanSeat(offlineLibrary(), registry, name, names, commander, secondCommander)")
sub("TableWifi.kt", "            offlineLibrary(), registry, guestName, cards, commander)", "            offlineLibrary(), registry, guestName, cards, commander, secondCommander)")
sub("TableWifi.kt",
    '''seat.copy(name = "AI · ${seat.commander.orEmpty().substringBefore(',').trim()}")''',
    '''seat.copy(name = "AI · ${ChimeraPartners.short(seat.commander, seat.secondCommander)}")''')
sub("TableWifi.kt",
    '''            val parsed = parseDeckListDetailed(list)
            if (parsed.gameBlockers.isNotEmpty()) error(parsed.gameBlockers.joinToString(" "))''',
    '''            val parsed = parseDeckListDetailed(list, supportCatalog)
            if (parsed.gameBlockers.isNotEmpty()) error(parsed.gameBlockers.joinToString(" "))''')
s = (src / "TableWifi.kt").read_text(encoding="utf-8")
OLD_LINK = '''            com.arcanatable.engine.LocalSeat("AI · ${commander.substringBefore(',').trim()}", cards.toList(), commander)'''
if "ChimeraPartners.secondOf(parsed, commander)" not in s:
    import re
    size_line = re.findall(r'            if \(cards\.size (?:!=|<) 99\) error\("expected [^\n]*\n', s)
    if len(size_line) != 1 or s.count(OLD_LINK) != 1:
        sys.exit(f"{NAME}: TableWifi.kt: AI deck link changed")
    s = s.replace(size_line[0], '''            val second = ChimeraPartners.secondOf(parsed, commander) // owner, Dec 27
            val library = ChimeraPartners.without(cards, second)
            val expected = if (second == null) 99 else 98
            if (library.size < expected) error("expected at least $expected main-deck cards; found ${library.size}.")
''').replace(OLD_LINK, '''            com.arcanatable.engine.LocalSeat("AI · ${ChimeraPartners.short(commander, second)}", library, commander, secondCommander = second)''')
    (src / "TableWifi.kt").write_text(s, encoding="utf-8")
sub("TableWifi.kt", "now plays ${seat.commander ?:", "now plays ${ChimeraPartners.full(seat.commander, seat.secondCommander) ?:")

sub("ArgentumWaitingLobby.kt",
    '''                    .put("commander", if (kind == "waiting") JSONObject.NULL else seat.commander ?: JSONObject.NULL)
''',
    '''                    .put("commander", if (kind == "waiting") JSONObject.NULL else seat.commander ?: JSONObject.NULL)
                    .put("secondCommander", if (kind == "waiting") JSONObject.NULL else seat.secondCommander ?: JSONObject.NULL)
''')
sub("ArgentumWaitingLobby.kt",
    "ChimeraBracket.of(seat.deck + listOfNotNull(seat.commander))",
    "ChimeraBracket.of(seat.deck + listOfNotNull(seat.commander, seat.secondCommander))")
sub("TableMultiLobby.kt",
    "    val bracket: Int = 0,\n)",
    "    val bracket: Int = 0,\n    val secondCommander: String? = null,\n)")
sub("TableMultiLobby.kt",
    '            bracket = seat.optInt("bracket", 0),\n',
    '            bracket = seat.optInt("bracket", 0),\n'
    '            secondCommander = seat.optString("secondCommander").takeUnless { it.isBlank() || it == "null" },\n')
sub("TableMultiLobby.kt",
    "                    seat.commander?.let {\n",
    "                    ChimeraPartners.full(seat.commander, seat.secondCommander)?.let {\n")
sub("TableMultiLobby.kt",
    "                            color = CounterGold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)",
    "                            color = CounterGold, fontSize = 12.sp, maxLines = if (seat.secondCommander == null) 1 else 2, overflow = TextOverflow.Ellipsis)")

# ---- The table ----
sub("ArgentumBackend.kt",
    "                val commander = command.firstOrNull { it.isCommander } ?:",
    "                // Chimera (owner, Dec 27): with two commanders the same one stays first when it leaves the command zone\n"
    "                val chimeraOrder = source.optJSONArray(\"chimeraCommanders\")?.takeIf { it.length() > 1 }\n"
    "                    ?.let { ids -> (0 until ids.length()).mapNotNull { displayIds[ids.optString(it)] } }.orEmpty()\n"
    "                val commander = chimeraOrder.firstNotNullOfOrNull { id -> (command + battlefield + hand + graveyard + exile).firstOrNull { it.id == id } }\n"
    "                    ?: command.firstOrNull { it.isCommander } ?:")
sub("TableBoardViews.kt", '"COMMANDER · ${player.commanderName}"',
    '"${if (ChimeraCommanders.forSeat(player.id).size > 1) "COMMANDERS" else "COMMANDER"} · ${ChimeraCommanders.names(player.id, player.commanderName)}"')
sub("TableBoardViews.kt",
    "onSearchLibrary: () -> Unit, onCastCommander: () -> Unit, onConcede: () -> Unit,\n",
    "onSearchLibrary: () -> Unit, onCastCommander: () -> Unit, onConcede: () -> Unit,\n"
    "    /** Chimera (owner, Dec 27): cast this one of two commanders. */\n"
    "    chimeraCastThis: ((GameCard) -> Unit)? = null,\n")
sub("TableBoardViews.kt",
    '''                    "CAST_COMMANDER" -> player.commanderCard?.takeIf { studioPieceShown("commanderChip") }?.let { commander ->
                        // Commander as a chip: art + name; tap to see Argentum's actions for it (cast).
''',
    '''                    "CAST_COMMANDER" -> (if (studioPieceShown("commanderChip")) ChimeraCommanders.chips(player.id, player.commanderCard) else emptyList()).forEach { commander ->
                        // Commander as a chip: art + name; tap to see Argentum's actions for it (cast). Two commanders: two chips.
                        @Suppress("NAME_SHADOWING") val commanderUnavailable = ChimeraCommanders.unavailable(player.id, commander, commanderUnavailable)
                        @Suppress("NAME_SHADOWING") val onCastCommander: () -> Unit = { chimeraCastThis?.invoke(commander) ?: onCastCommander() }
''')
sub("TableMainLayout.kt",
    "            onCastCommander = { run {\n",
    "            chimeraCastThis = if (argentumEnabled && boardIndex == localSeat) { c -> openArgentumActions(c) } else null,\n"
    "            onCastCommander = { run {\n")
sub("TableBoardViews.kt",
    "        onCast = { c -> chimeraCommanderOpen = false; chimeraCastCommander(c) }, onPreview = onPreview, onDismiss = { chimeraCommanderOpen = false })\n",
    "        onCast = { c -> chimeraCommanderOpen = false; chimeraCastCommander(c) }, onPreview = onPreview, onDismiss = { chimeraCommanderOpen = false })\n"
    "    // Owner, Dec 27: with two commanders waiting, \"Cast commander\" asks which\n"
    "    @Suppress(\"NAME_SHADOWING\") val onCastCommander: () -> Unit =\n"
    "        if (chimeraCommanders.count { it.zone == \"Command zone\" } > 1) ({ chimeraCommanderOpen = true }) else onCastCommander\n")
sub("TableOverlays.kt",
    "                        commanderCanCast = players[handSeat].commanderCard?.let { commander ->",
    "                        commanderCanCast = argentumEnabled && !players[handSeat].isEliminated && ChimeraCommanders.anyInCommandZone(players[handSeat].id) || players[handSeat].commanderCard?.let { commander ->")
sub("TableOverlays.kt",
    "commanderAffordable = argentumEnabled && players.getOrNull(handSeat)?.commanderCard?.id?.let { it in argentumPlayableIds } == true,",
    "commanderAffordable = argentumEnabled && ChimeraCommanders.chips(players.getOrNull(handSeat)?.id, players.getOrNull(handSeat)?.commanderCard).any { it.id in argentumPlayableIds },")
sub("TableOverlays.kt",
    "                            val commander = players.getOrNull(handSeat)?.commanderCard\n",
    "                            val commander = players.getOrNull(handSeat).let { p -> if (argentumEnabled) ChimeraCommanders.toCast(p?.id, argentumPlayableIds, p?.commanderCard) else p?.commanderCard }\n")
print(f"{NAME}: ok")
