#!/usr/bin/env python3
"""Owner, Dec 21 (audit of what reaches the screen): public state the Forge host sends that Arcana never showed.

- Player counters and designations (ChimeraPlayerStatus.kt): poison, energy, experience, rad, tickets..., MONARCH,
  INITIATIVE, CITY'S BLESSING, Ring tempted, Speed, in the player's trackers line (where manual games show them).
- Command-zone cards other than commanders (emblems, dungeons, the Ring) in a COMMAND ZONE row on the player's area.
- DAY / NIGHT on the turn line.

Fail-closed: every anchor must match exactly once. Usage: patch_player_status.py APP_DIR
"""
import sys
from pathlib import Path

NAME = "patch_player_status"
src = Path(sys.argv[1]) / "src/main/java/com/arcanatable"


def sub(name, old, new):
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(old) != 1:
        sys.exit(f"{NAME}: {name}: expected 1 match, found {s.count(old)}:\n{old[:160]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


sub("ArgentumBackend.kt",
    "                    commanderDamageReceived = commanderDamage,\n",
    "                    commanderDamageReceived = commanderDamage,\n"
    "                    playerCounters = ChimeraPlayerStatus.counters(source.optJSONObject(\"chimeraStatus\")), // owner, Dec 21\n")
sub("ArgentumBackend.kt",
    "            val nameById = projected.associate { it.id to it.name }\n",
    "            val nameById = projected.associate { it.id to it.name }\n"
    "            ChimeraPlayerStatus.update(state.optString(\"chimeraDayNight\").takeUnless { it.isBlank() || it == \"null\" }, // owner, Dec 21\n"
    "                projected.associate { p -> p.id to zone(p.id, \"COMMAND\").filterNot { it.isCommander || it.id == p.commanderCard?.id } })\n")
sub("TableArgentum.kt",
    "            ChimeraRevealedCards.clear() // owner, Dec 20: none left over from the last game\n",
    "            ChimeraRevealedCards.clear() // owner, Dec 20: none left over from the last game\n"
    "            ChimeraPlayerStatus.clear() // owner, Dec 21\n")

# Trackers line: designations by name ("MONARCH"), counters with their number ("Energy 3")
sub("TableBoardViews.kt",
    '                visibleCounters.forEach { (name, amount) -> add("$name $amount") }\n',
    '                visibleCounters.forEach { (name, amount) -> add(if (amount == 1 && name == name.uppercase() && name.any(Char::isLetter)) name else "$name $amount") }\n')

# Day / night on the turn line
sub("TableBoardViews.kt",
    '"TURN $turnNumber · $phaseName${',
    '"TURN $turnNumber · $phaseName${ChimeraPlayerStatus.dayNight?.let { " · " + it.uppercase() } ?: ""}${')

# Command zone: emblems, dungeons, the Ring
sub("TableBoardViews.kt",
    '        ChimeraKnownLibrary.top(player.id)?.let { top ->\n',
    '        // Chimera (owner, Dec 21): emblems, dungeons, the Ring: what sits in the command zone besides commanders\n'
    '        ChimeraPlayerStatus.commandCards[player.id]?.let { extras ->\n'
    '            Row(Modifier.fillMaxWidth().studioPanel("TableBoardViews.Panel.CommandZone", "Table and player", "Command zone", RoundedCornerShape(10.dp), Panel).padding(6.dp),\n'
    '                verticalAlignment = Alignment.CenterVertically) {\n'
    '                StudioText("TableBoardViews.Text.CommandZone", "Table and player", false, "COMMAND ZONE", color = CounterGold, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 7.dp))\n'
    '                Row(Modifier.hintedHorizontalScroll(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {\n'
    '                    extras.take(10).forEach { card -> CardFace(card, Modifier.width(40.dp), onClick = { onPublicPreview(card) }, onLongClick = { onPublicPreview(card) }, showCounters = true) }\n'
    '                }\n'
    '            }\n'
    '        }\n'
    '        ChimeraKnownLibrary.top(player.id)?.let { top ->\n')

# Zoom: a face-down card you may look at (your own morph, Gonti) shows its real face, marked FACE DOWN; others stay blank
sub("CardZoom.kt",
    "                        card.isFaceDown -> StudioText(\"CardZoom.Text.1\"",
    "                        card.isFaceDown && url.isNullOrBlank() -> StudioText(\"CardZoom.Text.1\"")
sub("CardZoom.kt",
    "                ChimeraZoomCounters(card, width)\n",
    "                if (card.isFaceDown && !card.imageUrl.isNullOrBlank()) StudioText(\"CardZoom.Text.FaceDownYours\", \"Dialogs and overlays\", false, // owner, Dec 21\n"
    "                    \"FACE DOWN \u00b7 only you can see this\" + (if (card.power != null && card.toughness != null) \" \u00b7 ${card.power}/${card.toughness}\" else \"\"),\n"
    "                    color = Mint, fontSize = 13.sp, fontWeight = FontWeight.Black)\n"
    "                ChimeraZoomCounters(card, width)\n")

print(f"{NAME}: ok")
