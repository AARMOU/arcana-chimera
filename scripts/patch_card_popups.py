#!/usr/bin/env python3
"""Owner, Dec 28: revealed cards look and act like played cards, with their own switch and time beside the played ones.

Fail-closed: every anchor must match exactly the expected number of times.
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


sub("TableController.kt", "    var showRecentPlays by run {",
    "    var showRevealedPopup by run { mutableStateOf(optionPrefs.getBoolean(\"chimera_reveal_popup\", true)) }\n"
    "    var revealedPopupSeconds by run { mutableFloatStateOf(optionPrefs.getFloat(\"chimera_reveal_seconds\", 4f).coerceIn(1f, 15f)) }\n"
    "    var showRecentPlays by run {")
sub("TableArgentum.kt", '"chimeraRevealCards" -> ChimeraRevealedCards.receive(incoming) //',
    '"chimeraRevealCards" -> ChimeraRevealedCards.receive(incoming, showRevealedPopup)?.let { playFeed = (playFeed + it).takeLast(8) } //')
O = "TableOverlays.kt"
sub(O, "PlayFeedOverlay(if (showPlayedPopup) playPopup else null,", "PlayFeedOverlay(if (showPlayedPopup && !ChimeraRevealedCards.showing) playPopup else null,")
sub(O, "onPreview = { playPopup = it },\n", "onPreview = { if (!ChimeraRevealedCards.reopen(it.key)) playPopup = it },\n")
sub(O, "            onDismissBanner = { playBanner = null }, onDismissRecap = { recapText = null })\n",
    "            onDismissBanner = { playBanner = null }, onDismissRecap = { recapText = null })\n"
    "        if (argentumEnabled && !homeOpen) ChimeraRevealedPopup(playPopup?.key?.takeIf { showPlayedPopup }, revealedPopupSeconds)\n")
A = "AdjustUiPage.kt"
# At the end with defaults: Arcana's own tests call this page with its settings in order.
sub(A, "    autoOpenHand: Boolean = true, onAutoOpenHand: (Boolean) -> Unit = {},\n",
    "    autoOpenHand: Boolean = true, onAutoOpenHand: (Boolean) -> Unit = {},\n"
    "    revealed: Boolean = true, onRevealed: (Boolean) -> Unit = {}, revealedSeconds: Float = 4f, onRevealedSeconds: (Float) -> Unit = {},\n")
sub(A, "                    Text(\"This time is exact for played cards;",
    "                    AdjustToggle(\"Show revealed card pop-up\", \"Show cards that are revealed to you or that you look at.\", revealed, onRevealed)\n"
    "                    AdjustSlider(\"Revealed-card popup time\", revealedSeconds, 1f..15f, { \"${\"%.1f\".format(it)} sec\" }, onRevealedSeconds)\n"
    "                    Text(\"This time is exact for played and revealed cards;")
B = "TableOverlaysB.kt"
sub(B, "        combatSize = combatCardScale, onCombatSize =",
    "        revealed = showRevealedPopup, onRevealed = { v -> showRevealedPopup = v; optionPrefs.edit().putBoolean(\"chimera_reveal_popup\", v).apply() },\n"
    "        revealedSeconds = revealedPopupSeconds, onRevealedSeconds = { v -> revealedPopupSeconds = v.coerceIn(1f, 15f); optionPrefs.edit().putFloat(\"chimera_reveal_seconds\", revealedPopupSeconds).apply() },\n"
    "        combatSize = combatCardScale, onCombatSize =")
sub(B, "            playedPopupSeconds = 4f; combatCardScale = 1f\n",
    "            playedPopupSeconds = 4f; combatCardScale = 1f\n"
    "            showRevealedPopup = true; revealedPopupSeconds = 4f; optionPrefs.edit().remove(\"chimera_reveal_popup\").remove(\"chimera_reveal_seconds\").apply()\n")
sub(B, "    androidx.compose.runtime.SideEffect { ChimeraGameOptions.content = { chimeraGameOptions(true) } }\n",
    "    androidx.compose.runtime.SideEffect { ChimeraGameOptions.content = { chimeraGameOptions(true) } }\n"
    "    androidx.compose.runtime.SideEffect { ChimeraCardPopups.content = { ChimeraCardPopupRows(\n"
    "        showPlayedPopup, { v -> showPlayedPopup = v; optionPrefs.edit().putBoolean(\"adjust_play_popup\", v).apply() },\n"
    "        playedPopupSeconds, { v -> playedPopupSeconds = v.coerceIn(1f, 8f); optionPrefs.edit().putFloat(\"adjust_notice_seconds\", playedPopupSeconds).apply() },\n"
    "        showRevealedPopup, { v -> showRevealedPopup = v; optionPrefs.edit().putBoolean(\"chimera_reveal_popup\", v).apply() },\n"
    "        revealedPopupSeconds, { v -> revealedPopupSeconds = v.coerceIn(1f, 15f); optionPrefs.edit().putFloat(\"chimera_reveal_seconds\", revealedPopupSeconds).apply() }) } }\n")
sub("TableDialogs.kt", "                ChimeraFeatureSettingsRows()\n",
    "                ChimeraFeatureSettingsRows()\n                ChimeraCardPopups.content?.let { Section(\"CARD POP-UPS\"); it() }\n")
print(f"{NAME}: ok")
