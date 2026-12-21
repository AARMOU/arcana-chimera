#!/usr/bin/env python3
"""Owner, Dec 20: "I want all the newly added formats available in multiplayer".

Rooms (Wi-Fi and online, 2–4 players) play Home's format when the host opens them: Commander as before, or Standard,
Pioneer, Historic, Modern, Legacy, Vintage or Pauper with 60-card decks, 20 life, no commanders (Forge plays every
commander-less table by its normal multiplayer rules; ArcanaForgeHost refuses a mixed table).

- Hosting: the host's deck must be a legal deck of that format (the same check as an offline game).
- Joining: a friend's deck is checked against the room's format; a wrong one is refused with what to change on Home.
- AI seats: a random legal deck of the format that Forge builds at the start, or one of the host's saved decks of that
  format, or a pasted deck link (checked the same way).
- The lobby says the format ("WI-FI MODERN LOBBY"), for host and friends alike.

Fail-closed: every anchor must match exactly once. Usage: patch_multiplayer_formats.py APP_DIR
"""
import sys
from pathlib import Path

NAME = "patch_multiplayer_formats"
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


# ---- The room knows its format, and says it ----
sub("ArgentumWaitingLobby.kt",
    '''    enum class Kind { FRIEND, AI }
''',
    '''    enum class Kind { FRIEND, AI }

    /** Chimera (owner, Dec 20): the format this room plays, fixed when it opens (Commander or a 60-card format). */
    var format: String = ChimeraFormats.COMMANDER
''')
sub("ArgentumWaitingLobby.kt",
    '''        .put("seatCount", seatCount)
        .put("canStart", canStart())''',
    '''        .put("seatCount", seatCount)
        .put("format", format)
        .put("canStart", canStart())''')

# ---- Hosting, Wi-Fi and online: the host's deck must fit Home's format; AI seats get that format's decks ----
HOST_OLD = '''            val (setup, registry) = prepareOfflineSetup(names, commander, null, aiCount = 3)
            if (setup.you.commander == null) {
                message = "Choose a Commander deck before hosting{MSG}"
                return@launch
            }
            val you = setup.you.copy(name = friendlyName(setup.you.commander))
            val room = ArgentumWaitingLobby(you, listOf(setup.ai) + setup.extraAis, count)
'''
HOST_NEW = '''            // Chimera (owner, Dec 20): the room plays Home's format
            val roomFormat = ChimeraFormats.format
            ChimeraFormats.deckProblem(roomFormat, names, commander)?.let { problem ->
                message = if (roomFormat == ChimeraFormats.COMMANDER) "Choose a Commander deck before hosting{MSG}" else problem
                return@launch
            }
            val (prepared, registry) = prepareOfflineSetup(names, commander, null, aiCount = 3)
            val setup = if (roomFormat == ChimeraFormats.COMMANDER) prepared
                else prepared.copy(you = com.arcanatable.engine.LocalSeat(lobbyPlayerName, names, null),
                    ai = ChimeraFormats.roomAis(roomFormat).first(), extraAis = ChimeraFormats.roomAis(roomFormat).drop(1))
            if (setup.you.commander == null && roomFormat == ChimeraFormats.COMMANDER) {
                message = "Choose a Commander deck before hosting{MSG}"
                return@launch
            }
            val you = setup.you.copy(name = friendlyName(setup.you.commander ?: activeDeckId))
            val room = ArgentumWaitingLobby(you, listOf(setup.ai) + setup.extraAis, count)
            room.format = roomFormat
'''
for msg in (" a multiplayer game.", "."):
    sub("TableWifi.kt", HOST_OLD.replace("{MSG}", msg), HOST_NEW.replace("{MSG}", msg))
sub("TableWifi.kt",
    "            server = ArgentumLanMultiServer(friendlyName(commander), room.friendSeatIds(),",
    "            server = ArgentumLanMultiServer(friendlyName(commander ?: activeDeckId), room.friendSeatIds(),")
sub("TableWifi.kt",
    "            host = ArgentumCloudMultiHost(lobbyCloudEndpoint, friendlyName(commander), kinds,",
    "            host = ArgentumCloudMultiHost(lobbyCloudEndpoint, friendlyName(commander ?: activeDeckId), kinds,")

# ---- Friends joining: checked against the room's format ----
sub("TableWifi.kt",
    '''    val (seat, notes) = withContext(Dispatchers.IO) {
        com.arcanatable.engine.OfflineGameSetup.lanSeat(offlineLibrary(), registry, name, names, commander)
    }''',
    '''    // Chimera (owner, Dec 20): the deck must fit the room's format
    ChimeraFormats.deckProblem(room.format, names, commander)?.let { problem ->
        recordDiagnostic("Wi-Fi guest refused: deck doesn't fit the room's ${room.format} format", DiagnosticCategory.CONNECTION)
        server.rejectGuest(id, problem)
        return
    }
    val (seat, notes) = if (room.format != ChimeraFormats.COMMANDER) com.arcanatable.engine.LocalSeat(name, names, null) to emptyList()
    else withContext(Dispatchers.IO) {
        com.arcanatable.engine.OfflineGameSetup.lanSeat(offlineLibrary(), registry, name, names, commander)
    }''')
sub("TableWifi.kt",
    '''    val (seat, notes) = withContext(Dispatchers.IO) {
        com.arcanatable.engine.OfflineGameSetup.lanSeat(
            offlineLibrary(), registry, guestName, cards, commander)
    }''',
    '''    // Chimera (owner, Dec 20): the deck must fit the room's format
    ChimeraFormats.deckProblem(room.format, cards, commander)?.let { problem ->
        recordDiagnostic("Online guest refused: deck doesn't fit the room's ${room.format} format", DiagnosticCategory.CONNECTION)
        host.sendTo(id, JSONObject().put("type", "error").put("code", "WIFI").put("message", problem))
        host.rejectGuest(id)
        return
    }
    val (seat, notes) = if (room.format != ChimeraFormats.COMMANDER) com.arcanatable.engine.LocalSeat(guestName, cards, null) to emptyList()
    else withContext(Dispatchers.IO) {
        com.arcanatable.engine.OfflineGameSetup.lanSeat(
            offlineLibrary(), registry, guestName, cards, commander)
    }''')

# ---- The friend's side: a 60-card deck may join (the host checks it against the room) ----
sub("TableWifi.kt",
    '''    if (commander == null) {
        wifiConnecting = false
        message = "Pick a Commander deck before joining online multiplayer."
        return
    }
    val hello = JSONObject().put("type", "lanHello")
        .put("name", friendlyName(commander)).put("deck", JSONArray(names))''',
    '''    if (commander == null && !ChimeraFormats.on) {
        wifiConnecting = false
        message = "Pick a Commander deck before joining online multiplayer."
        return
    }
    if (ChimeraFormats.on && names.size < 60) { // owner, Dec 20: rooms play 60-card formats too
        wifiConnecting = false
        message = "Pick a ${ChimeraFormats.format} deck on Home before joining."
        return
    }
    val hello = JSONObject().put("type", "lanHello")
        .put("name", friendlyName(commander ?: activeDeckId)).put("deck", JSONArray(names))''')
sub("TableWifi.kt",
    "    val guest = ArgentumCloudMultiGuest(lobbyCloudEndpoint, clean, friendlyName(commander))",
    "    val guest = ArgentumCloudMultiGuest(lobbyCloudEndpoint, clean, friendlyName(commander ?: activeDeckId))")
sub("TableWifi.kt",
    '''            if (commander == null) { message = "Wi-Fi games use Commander decks. Pick a Commander deck on the home screen first."; return@launch }
            val hello = JSONObject().put("type", "lanHello").put("name", friendlyName(commander))''',
    '''            if (commander == null && !ChimeraFormats.on) { message = "Wi-Fi games use Commander decks. Pick a Commander deck on the home screen first."; return@launch }
            if (ChimeraFormats.on && names.size < 60) { message = "Pick a ${ChimeraFormats.format} deck on Home before joining."; return@launch }
            val hello = JSONObject().put("type", "lanHello").put("name", friendlyName(commander ?: activeDeckId))''')

# ---- Room AI seats: decks of the room's format ----
sub("TableWifi.kt",
    '''    val seat = runCatching { chimeraAiSeat(index - 1, deckId) }.getOrElse {''',
    '''    val seat = runCatching {
        if (room.format != ChimeraFormats.COMMANDER) ChimeraFormats.roomAiSeat(room.format, deckId, savedDecks) // owner, Dec 20
        else chimeraAiSeat(index - 1, deckId)
    }.getOrElse {''')
sub("TableWifi.kt",
    '''    val named = seat.copy(name = "AI · ${seat.commander.orEmpty().substringBefore(',').trim()}")''',
    '''    val named = if (seat.commander == null) seat else seat.copy(name = "AI · ${seat.commander.orEmpty().substringBefore(',').trim()}")''')
sub("TableWifi.kt",
    '''        val built = runCatching {
            val parsed = parseDeckListDetailed(list)
            if (parsed.gameBlockers.isNotEmpty()) error(parsed.gameBlockers.joinToString(" "))''',
    '''        val sixty = wifiMultiLobby?.format?.takeIf { it != ChimeraFormats.COMMANDER } // owner, Dec 20
        val built = runCatching {
            val parsed = parseDeckListDetailed(list)
            if (parsed.gameBlockers.isNotEmpty()) error(parsed.gameBlockers.joinToString(" "))
            if (sixty != null) return@runCatching ChimeraFormats.linkedAiSeat(sixty,
                parsed.playableEntries.flatMap { entry -> List(entry.count) { entry.name } }, "linked $sixty deck")''')
sub("TableWifi.kt",
    '''            say("AI seat ${index + 1} now plays ${seat.commander}.")''',
    '''            say("AI seat ${index + 1} now plays ${seat.commander ?: "that $sixty deck"}.")''')

# ---- The lobby screen: the format in the title; AI deck lists of the room's format ----
sub("TableMultiLobby.kt",
    '''if (online) "ONLINE COMMANDER LOBBY" else "WI-FI COMMANDER LOBBY"''',
    '''(if (online) "ONLINE " else "WI-FI ") + (state?.optString("format")?.takeIf { it.isNotBlank() } ?: "Commander").uppercase() + " LOBBY"''')
sub("TableMultiLobby.kt",
    '''                            aiDecks = savedDecks.map { "saved:${it.name}" to it.name } + preconDecks.map { "precon:${it.id}" to it.name },''',
    '''                            aiDecks = wifiMultiLobby?.format?.takeIf { it != ChimeraFormats.COMMANDER }?.let { ChimeraFormats.roomAiDecks(it, savedDecks) }
                                ?: (savedDecks.filter { ChimeraFormats.formatOf(it) == null }.map { "saved:${it.name}" to it.name } + preconDecks.map { "precon:${it.id}" to it.name }),''')

sub("TableWifi.kt",
    "    ChimeraGuestSeat.name = friendlyName(commander)",
    "    ChimeraGuestSeat.name = friendlyName(commander ?: activeDeckId)")
sub("TableWifi.kt",
    '''        message = "Joined online Commander; waiting for host and other players."''',
    '''        message = "Joined the online room; waiting for host and other players."''')
sub("TableWifi.kt",
    '''            message = "Could not submit your Commander deck to the online host."''',
    '''            message = "Could not submit your deck to the online host."''')

# ---- Owner, Dec 20 ("only the maximum allowed players per format"): Commander rooms 2–4, 60-card rooms 1 on 1 ----
sub("TableWifi.kt",
    "    val count = wifiMultiSeatCount.coerceIn(2, 4)",
    "    val count = wifiMultiSeatCount.coerceIn(2, ChimeraFormats.maxPlayers())", count=2)
sub("TableWifi.kt",
    "                        (2..4).forEach { size ->",
    "                        (2..ChimeraFormats.maxPlayers()).forEach { size ->")
sub("TableWifi.kt",
    "                    (1 until wifiMultiSeatCount).forEach { seat ->",
    "                    (1 until wifiMultiSeatCount.coerceAtMost(ChimeraFormats.maxPlayers())).forEach { seat ->")
sub("TableWifi.kt",
    "                enabled = (1 until wifiMultiSeatCount).any(wifiMultiFriendSlots::contains),",
    "                enabled = (1 until wifiMultiSeatCount.coerceAtMost(ChimeraFormats.maxPlayers())).any(wifiMultiFriendSlots::contains),")
sub("TableWifi.kt",
    '''if (wifiMultiOnline) "Host online Commander" else "Host Wi-Fi Commander"''',
    '''(if (wifiMultiOnline) "Host online " else "Host Wi-Fi ") + ChimeraFormats.format''')
sub("TableWifi.kt",
    '''if (wifiMultiOnline) "Choose 2–4 seats.''',
    '''if (ChimeraFormats.on) "Choose 2–4 seats: 2 is 1 on 1, 3 or 4 is Free-for-All (20 life each, last one standing wins). " + (if (wifiMultiOnline) "Friends join with the room code." else "Friends must be on the same Wi-Fi.") else if (wifiMultiOnline) "Choose 2–4 seats.''')
sub("ArgentumWaitingLobby.kt",
    "        !started && newCount in 2..4 && aiOptions.size >= newCount - 1 &&",
    "        !started && newCount in 2..ChimeraFormats.maxPlayers(format) && aiOptions.size >= newCount - 1 &&")

print(f"{NAME}: ok")
