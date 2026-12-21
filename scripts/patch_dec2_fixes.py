#!/usr/bin/env python3
"""Chimera-only: the owner's Dec 2 list (overlay: ChimeraStackStrip.kt).

* Status & stack strip: one short line ("Bello · Goreclaw", "Pantlaza · Zacama ability → your Copter" with the target
  in red when it's you or yours, "You · Starfield Vocalist (warp)", "+2"). Tap it to read the card in full.
  Stack items keep their type line, rules text, mana cost, what an ability will do, how a spell was cast, and which
  targets are you or yours (Forge sends them; Arcana dropped them).
* The game and turn clocks start at 0 for every new game (they carried over from the previous game); a resumed
  offline game keeps its time.
* No build number on the home screen (the diagnostic report still has it).

Run after patch_quick_studio.py. Fail-closed: every anchor must match exactly once; nothing is written unless all
match. Apply to an ephemeral staged Arcana donor, NEVER to arcana_table.
"""
from pathlib import Path
import sys

MARK = "ChimeraStackStripLine"

EDITS = {
    "ArgentumBackend.kt": [
        ("    val targetCount: Int = targetIds.size,\n)\n",
         "    val targetCount: Int = targetIds.size,\n"
         "    /** Chimera (owner, Dec 2): what the card says and how it was cast, for the stack strip's card view. */\n"
         "    val typeLine: String = \"\", val oracleText: String = \"\", val manaCost: String = \"\",\n"
         "    /** An ability's \"what it will do\" text (Forge's stack description). */\n"
         "    val stackText: String = \"\",\n"
         "    /** How a spell was cast when not the ordinary way: \"warp\", \"flashback\"... */\n"
         "    val castMode: String = \"\",\n"
         "    /** Per entry of [targetNames]: is it you or one of your cards / is it a player. */\n"
         "    val targetYours: List<Boolean> = emptyList(), val targetIsPlayer: List<Boolean> = emptyList(),\n)\n"),
        ("                    targetCount = chosen?.length() ?: 0,\n",
         "                    targetCount = chosen?.length() ?: 0,\n"
         "                    typeLine = card.optString(\"typeLine\").takeUnless { it == \"null\" }.orEmpty(),\n"
         "                    oracleText = card.optString(\"oracleText\").takeUnless { it == \"null\" }.orEmpty(),\n"
         "                    manaCost = card.optString(\"manaCost\").takeUnless { it == \"null\" }.orEmpty(),\n"
         "                    stackText = card.optString(\"stackText\").takeUnless { it == \"null\" }.orEmpty(),\n"
         "                    castMode = card.optString(\"castProvenanceLabel\").takeUnless { it == \"null\" }.orEmpty(),\n"
         "                    targetYours = (0 until (chosen?.length() ?: 0)).mapNotNull { pos ->\n"
         "                        chosen!!.optJSONObject(pos)?.takeIf { targetName(it) != null }?.let { t ->\n"
         "                            val pid = t.optString(\"playerId\").takeUnless { it.isBlank() || it == \"null\" }\n"
         "                            if (pid != null) pid == viewerId\n"
         "                            else cards.optJSONObject(t.optString(\"cardId\").ifBlank { t.optString(\"entityId\") })?.optString(\"controllerId\") == viewerId\n"
         "                        }\n"
         "                    },\n"
         "                    targetIsPlayer = (0 until (chosen?.length() ?: 0)).mapNotNull { pos ->\n"
         "                        chosen!!.optJSONObject(pos)?.takeIf { targetName(it) != null }?.let { t -> t.optString(\"playerId\").let { it.isNotBlank() && it != \"null\" } }\n"
         "                    },\n"),
    ],
    "ArgentumUi.kt": [
        ('''            if (model.stack.isNotEmpty()) Column(
                Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).background(PanelLight).padding(horizontal = 8.dp, vertical = 6.dp).testTag("argentum-stack")
            ) {
                StudioText("ArgentumUi.Text.9", "Table and player", true, "ON THE STACK · ${model.stack.size}", color = CounterGold, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 0.6.sp)
                model.stack.take(4).forEachIndexed { i, item ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                        StudioText("ArgentumUi.Text.10", "Table and player", true, if (i == 0) "▶" else "·", color = if (i == 0) Mint else Muted, fontSize = 10.sp, modifier = Modifier.width(14.dp))
                        StudioText("ArgentumUi.Text.11", "Table and player", true, item.name, color = SoftWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        StudioText("ArgentumUi.Text.12", "Table and player", true, " · ${if (item.isYours) "you" else item.controllerName}" + if (item.targetNames.isNotEmpty()) " → ${item.targetNames.joinToString()}" else "",
                            color = Muted, fontSize = 11.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
                if (model.stack.size > 4) StudioText("ArgentumUi.Text.13", "Table and player", true, "+${model.stack.size - 4} more", color = Muted, fontSize = 10.sp)
            }
''', '''            // Owner, Dec 2: one short line ("Bello · Goreclaw → your Copter", "+2"); tap it to read the card.
            if (model.stack.isNotEmpty()) ChimeraStackStripLine(model.stack)
'''),
    ],
    "TableArgentum.kt": [
        ('''            offlineRestoreRequested = false
            val roster = incoming.optJSONArray("players") ?: JSONArray()
''', '''            // Owner, Dec 2: a new game's clocks start at 0 (they carried over from the last game); a resumed one keeps its time.
            if (!offlineRestoreRequested) { elapsedGameSeconds = 0; elapsedTurnSeconds = 0 }
            offlineRestoreRequested = false
            val roster = incoming.optJSONArray("players") ?: JSONArray()
'''),
    ],
    "HomeScreen.kt": [
        ('''            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                StudioText("HomeScreen.Text.18", "Home and setup", true, "Build ${BuildConfig.VERSION_CODE} · Based on Build ${BuildConfig.BASE_BUILD}", color = Muted, fontSize = 12.sp)
            }
''', '''            // Owner, Dec 2: no build number on the home screen (the diagnostic report still has it).
            Spacer(Modifier.height(8.dp))
'''),
    ],
}


def patch(app: Path) -> None:
    src = app / "src/main/java/com/arcanatable"
    if MARK in (src / "ArgentumUi.kt").read_text(encoding="utf-8"):
        raise ValueError("dec2 patch already applied")
    if not (src / "ChimeraStackStrip.kt").exists():
        raise ValueError("ChimeraStackStrip.kt overlay missing")
    staged = {}
    for name, edits in EDITS.items():
        text = (src / name).read_text(encoding="utf-8")
        for old, new in edits:
            count = text.count(old)
            if count != 1:
                raise ValueError(f"{name}: dec2 anchor found {count} times, expected 1: {old[:70]!r}")
            text = text.replace(old, new)
        staged[name] = text
    for name, text in staged.items():
        (src / name).write_text(text, encoding="utf-8")
    print("Dec 2: concise stack strip with card view, clocks reset per game, no build number on home")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: patch_dec2_fixes.py STAGED_ANDROID_APP")
    patch(Path(sys.argv[1]))
