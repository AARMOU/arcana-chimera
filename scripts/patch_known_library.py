#!/usr/bin/env python3
"""Owner, Dec 21 ("cards that let you look at the top card of your library at any time": "I want both fixed. I also want
known cards to show up when you tap the library button from the hand drawer").

- Every library card Forge lets you see, for every player, is kept with its place (ChimeraKnownLibrary.kt). Arcana kept
  only your own top card and ignored other players' libraries, so an opponent's Courser of Kruphix showed nothing.
- Each player's area shows TOP OF LIBRARY when you may see that card: yours privately (Future Sight, Bolas's Citadel...),
  an opponent's when it's revealed (Courser...). It follows the card as it changes. Tap yours for the top-card window
  (CAST / PLAY when Forge allows); tap an opponent's to look at it.
- The hand drawer's LIBRARY button lists your known cards by place; tap the top one to open that window.
- The top-card window no longer says "private" (a revealed top card isn't).

Fail-closed: every anchor must match exactly once. Usage: patch_known_library.py APP_DIR
"""
import sys
from pathlib import Path

NAME = "patch_known_library"
src = Path(sys.argv[1]) / "src/main/java/com/arcanatable"


def sub(name, old, new):
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(old) != 1:
        sys.exit(f"{NAME}: {name}: expected 1 match, found {s.count(old)}:\n{old[:160]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


# ---- The engine update: keep every known library card, any player ----
sub("ArgentumBackend.kt",
    "            val knownViewerTop = mutableMapOf<String, String>()\n",
    "            val knownViewerTop = mutableMapOf<String, String>()\n"
    "            val chimeraKnownRaw = mutableMapOf<String, MutableList<Pair<Int, String>>>() // owner, Dec 21: every known library card\n")
sub("ArgentumBackend.kt",
    '                if (zoneType == "LIBRARY" && owner == state.optString("viewingPlayerId")) {\n',
    '                if (zoneType == "LIBRARY") zone.optJSONArray("positions")?.let { positions ->\n'
    '                    // Chimera (owner, Dec 21): the host sends only library cards this view may see, each with its place\n'
    '                    for (j in 0 until minOf(ids.length(), positions.length())) {\n'
    '                        val place = positions.optInt(j, -1)\n'
    '                        if (place >= 0 && cards.has(ids.optString(j))) chimeraKnownRaw.getOrPut(owner) { mutableListOf() }.add(place to ids.optString(j))\n'
    '                    }\n'
    '                }\n'
    '                if (zoneType == "LIBRARY" && owner == state.optString("viewingPlayerId")) {\n')
sub("ArgentumBackend.kt",
    "            val nameById = projected.associate { it.id to it.name }\n",
    "            val nameById = projected.associate { it.id to it.name }\n"
    "            ChimeraKnownLibrary.update(state.optString(\"viewingPlayerId\"), chimeraKnownRaw.mapValues { (owner, known) ->\n"
    "                known.mapNotNull { (place, raw) -> zoneCards[owner to \"LIBRARY\"]?.firstOrNull { it.id == displayIds[raw] }?.let { place to it } }\n"
    "            })\n")

# ---- A new game starts with nothing known ----
sub("TableArgentum.kt",
    "            ChimeraRevealedCards.clear() // owner, Dec 20: none left over from the last game\n",
    "            ChimeraRevealedCards.clear() // owner, Dec 20: none left over from the last game\n"
    "            ChimeraKnownLibrary.clear() // owner, Dec 21\n")

# ---- Each player's area: TOP OF LIBRARY when you may see it ----
sub("TableBoardViews.kt",
    '            "REVEALED" to {\n        if (player.revealed.isNotEmpty()) {\n',
    '            "REVEALED" to {\n'
    '        // Chimera (owner, Dec 21): a top card you may see, yours (Future Sight...) or a revealed one (Courser of Kruphix)\n'
    '        ChimeraKnownLibrary.top(player.id)?.let { top ->\n'
    '            val mine = ChimeraKnownLibrary.isMine(player.id)\n'
    '            Row(Modifier.fillMaxWidth().studioPanel("TableBoardViews.Panel.KnownTop", "Table and player", "Top of library", RoundedCornerShape(10.dp), Panel)\n'
    '                .clickable { if (mine) ChimeraKnownLibrary.openOwnTop = true else onPublicPreview(top) }.padding(6.dp),\n'
    '                verticalAlignment = Alignment.CenterVertically) {\n'
    '                StudioText("TableBoardViews.Text.KnownTop1", "Table and player", false, if (mine) "YOUR TOP CARD" else "TOP OF LIBRARY",\n'
    '                    color = CounterGold, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 7.dp))\n'
    '                CardFace(top, Modifier.width(40.dp), onClick = { if (mine) ChimeraKnownLibrary.openOwnTop = true else onPublicPreview(top) },\n'
    '                    onLongClick = { onPublicPreview(top) }, showCounters = false)\n'
    '                StudioText("TableBoardViews.Text.KnownTop2", "Table and player", true, top.name + if (mine) "  ·  tap to play or look" else "",\n'
    '                    color = SoftWhite, fontSize = 11.sp, modifier = Modifier.padding(start = 7.dp), maxLines = 2)\n'
    '            }\n'
    '        }\n'
    '        if (player.revealed.isNotEmpty()) {\n')

# ---- The hand drawer's LIBRARY button: your known cards ----
sub("TableBoardViews.kt",
    '        text = { StudioText("TableBoardViews.Text.75", "Table and player", true, "$libraryCount cards. Library cards stay hidden. Searches and reveals are available only when the game permits them.") ',
    '        text = { val chimeraKnown = ChimeraKnownLibrary.known(ChimeraKnownLibrary.viewerId) // owner, Dec 21: known cards\n'
    '            if (chimeraKnown.isEmpty()) StudioText("TableBoardViews.Text.75", "Table and player", true, "$libraryCount cards. Library cards stay hidden. Searches and reveals are available only when the game permits them.")\n'
    '            else Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {\n'
    '                StudioText("TableBoardViews.Text.KnownLib1", "Table and player", true, "$libraryCount cards · ${chimeraKnown.size} known to you", color = Muted, fontSize = 12.sp)\n'
    '                chimeraKnown.forEach { (place, card) ->\n'
    '                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Panel)\n'
    '                        .clickable { if (place == 0) { libraryInfo = false; ChimeraKnownLibrary.openOwnTop = true } else onPreview(card) }.padding(6.dp),\n'
    '                        verticalAlignment = Alignment.CenterVertically) {\n'
    '                        CardFace(card, Modifier.width(40.dp), onClick = { if (place == 0) { libraryInfo = false; ChimeraKnownLibrary.openOwnTop = true } else onPreview(card) },\n'
    '                            onLongClick = { onPreview(card) }, showCounters = false)\n'
    '                        Column(Modifier.padding(start = 8.dp)) {\n'
    '                            StudioText("TableBoardViews.Text.KnownLib2", "Table and player", true, ChimeraKnownLibrary.place(place).uppercase(), color = CounterGold, fontSize = 9.sp, fontWeight = FontWeight.Bold)\n'
    '                            StudioText("TableBoardViews.Text.KnownLib3", "Table and player", true, card.name + if (place == 0) "  ·  tap to play or look" else "", color = SoftWhite, fontSize = 12.sp)\n'
    '                        }\n'
    '                    }\n'
    '                }\n'
    '            }\n'
    '        ')

# ---- The top-card window: a revealed card isn't private ----
sub("TableOverlaysB.kt",
    '"Top of your library · private")',
    '"Top of your library")')

print(f"{NAME}: ok")
