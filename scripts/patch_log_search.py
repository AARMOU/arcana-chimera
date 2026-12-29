#!/usr/bin/env python3
"""Owner, Dec 28: search and filters in the game log, over the whole game. See ChimeraLogSearch.kt.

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


A = "ArgentumBackend.kt"
sub(A, "    val details: List<String> = emptyList()) {\n    /** Argentum's \"--- Turn N ---\"", "    val details: List<String> = emptyList(),\n"
    "    /** Chimera: its place in the whole game's log, or -1. */\n    val index: Int = -1) {\n    /** Argentum's \"--- Turn N ---\"")
sub(A, "d.optString(it) }.filter { it.isNotBlank() } }.orEmpty())\n            }", "d.optString(it) }.filter { it.isNotBlank() } }.orEmpty(),\n                    e.optInt(\"eventIndex\", -1))\n            }")
O = "TableOverlaysB.kt"
sub(O, "    if (logOpen) StudioScreen(\"Game log\") { GameLogDialog(\n",
    "    if (logOpen) StudioScreen(\"Game log\") { val chimeraLines = if (argentumEnabled) argentumSnapshot?.let { ChimeraLogHistory.merge(ChimeraLogHistory.lines, it.fullLog) } else null\n        GameLogDialog(\n")
sub(O, "entries = if (argentumEnabled && argentumSnapshot != null) argentumSnapshot!!.fullLog.map { it.description } else gameLog,",
    "entries = chimeraLines?.map { it.description } ?: gameLog, types = chimeraLines?.map { it.type },")
sub(O, "ownership = if (argentumEnabled && argentumSnapshot != null) argentumSnapshot!!.fullLog.map { if (it.isTurnMarker) null else it.isYours } else null,",
    "ownership = chimeraLines?.map { if (it.isTurnMarker) null else it.isYours },")
for name, field in (("turnMarkers", "isTurnMarker"), ("groupingKeys", "groupingKey"), ("details", "details")):
    sub(O, f"{name} = if (argentumEnabled && argentumSnapshot != null) argentumSnapshot!!.fullLog.map {{ it.{field} }} else null,", f"{name} = chimeraLines?.map {{ it.{field} }},")
D = "TableDialogs.kt"
sub(D, "onDismiss: () -> Unit, groupingKeys: List<String?>? = null, details: List<List<String>>? = null) {\n    // Chimera (owner, Nov 9): medium detail",
    "onDismiss: () -> Unit, groupingKeys: List<String?>? = null, details: List<List<String>>? = null, types: List<String>? = null) {\n"
    "    var chimeraFilter by remember { mutableStateOf(ChimeraLogFilter()) }\n"
    "    val chimeraKeep = remember(entries, ownership, turnMarkers, types, details, chimeraFilter) { chimeraFilter.indices(entries, ownership, turnMarkers, types, details) }\n"
    "    val chimeraTotal = entries.size\n"
    "    ChimeraGameLogList(chimeraFilter, { chimeraFilter = it }, chimeraTotal, chimeraKeep.map { entries[it] }, ownership?.let { o -> chimeraKeep.map { o.getOrNull(it) } },\n"
    "        turnMarkers?.let { m -> chimeraKeep.map { m.getOrNull(it) == true } }, previewableCards, onPreviewCard, onDismiss,\n"
    "        groupingKeys?.let { g -> chimeraKeep.map { g.getOrNull(it) } }, details?.let { d -> chimeraKeep.map { d.getOrNull(it).orEmpty() } })\n}\n\n"
    "/** The log's window, showing the lines the filter keeps. */\n@Composable\n"
    "private fun ChimeraGameLogList(chimeraFilter: ChimeraLogFilter, onChimeraFilter: (ChimeraLogFilter) -> Unit, chimeraTotal: Int, entries: List<String>, ownership: List<Boolean?>?, turnMarkers: List<Boolean>?, previewableCards: List<Pair<Int, GameCard>>, onPreviewCard: (Int, GameCard) -> Unit, onDismiss: () -> Unit, groupingKeys: List<String?>?, details: List<List<String>>?) {\n"
    "    // Chimera (owner, Nov 9): medium detail")
sub(D, "    var openDetails by remember { mutableStateOf<Set<Int>>(emptySet()) }\n    val rows = remember(entries, ownership, turnMarkers, groupingKeys)",
    "    var openDetails by remember(chimeraFilter) { mutableStateOf(\n"
    "        // Found in the detail behind a line, not in the line itself: open it, so the match is in sight.\n"
    "        if (chimeraFilter.query.isBlank()) emptySet<Int>() else entries.indices.filter { !matchesSearch(entries[it], chimeraFilter.query) && turnMarkers?.getOrNull(it) != true }.toSet()) }\n"
    "    val rows = remember(entries, ownership, turnMarkers, groupingKeys)")
sub(D, "    var expandedCounts by remember { mutableStateOf<Map<Int, Int>>(emptyMap()) }\n    StudioDialog(StudioNames.GAME_LOG_SCREEN",
    "    var expandedCounts by remember(chimeraFilter) { mutableStateOf<Map<Int, Int>>(emptyMap()) }\n    StudioDialog(StudioNames.GAME_LOG_SCREEN")
sub(D, "true, \"GAME LOG · ${entries.size}\",", "true, if (chimeraFilter.active) \"GAME LOG · ${entries.size - turnMarkers.orEmpty().count { it }} OF $chimeraTotal\" else \"GAME LOG · $chimeraTotal\",")
sub(D, "                if (entries.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { StudioText(\"TableDialogs.Text.318\", \"Dialogs and overlays\", false, \"No actions logged yet\", color = Muted) }",
    "                if (chimeraTotal > 0) ChimeraLogSearchBar(chimeraFilter, ownership != null, onChimeraFilter)\n"
    "                if (entries.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { StudioText(\"TableDialogs.Text.318\", \"Dialogs and overlays\", false, if (chimeraFilter.active) \"Nothing in the log matches\" else \"No actions logged yet\", color = Muted) }")
print(f"{NAME}: ok")
