#!/usr/bin/env python3
"""Owner, Dec 28: "always show the commanders real name" and "when making a copy of another card, there is nothing to
signify which is the copy -- this happens for any copier".

- Every copy carries a purple COPY tag wherever a card is drawn (table, combat, card picks, the enlarged card, text
  lists); a card that became a copy also says which card it really is. A copy never shares a pile with the original.
- States, choices and what a card exiled ("facts" and "tags" from the engine) show the same way.
- Commanders are named by the card itself on the player's card, chips, history, stats and commander damage, also while
  they are a copy of something else.

The engine says what is a copy (ArcanaForgeHost.copyKind); nothing here lists card names. Run after
patch_two_commanders.py. Fail-closed: every anchor must match exactly the expected number of times.
Usage: patch_copies.py APP_DIR
"""
import sys
from pathlib import Path

NAME = "patch_copies"
src = Path(sys.argv[1]) / "src/main/java/com/arcanatable"


def sub(name, old, new, count=1):
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(old) != count:
        sys.exit(f"{NAME}: {name}: expected {count} match(es), found {s.count(old)}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


# ---- What the table knows about a card ----
sub("TableModel.kt",
    "    val attachments: List<String> = emptyList(),\n)",
    "    val attachments: List<String> = emptyList(),\n"
    "    /** Chimera (owner, Dec 28): how this is a copy (\"clone\", \"token\", \"spell\"), null when it isn't one. */\n"
    "    val copyKind: String? = null,\n"
    "    /** Chimera: the name printed on the card, when it differs from [name] because it is a copy. */\n"
    "    val ownName: String? = null,\n"
    "    /** Chimera (owner, Dec 28): what is true of it now beyond its text, in full lines and as short tags. */\n"
    "    val facts: List<String> = emptyList(),\n"
    "    val tags: List<String> = emptyList(),\n)")
sub("ArgentumBackend.kt",
    "                        isToken = card.optBoolean(\"isToken\"),\n",
    "                        isToken = card.optBoolean(\"isToken\"),\n"
    "                        copyKind = card.optString(\"chimeraCopy\").takeUnless { it.isBlank() || it == \"null\" },\n"
    "                        ownName = card.optString(\"chimeraOwnName\").takeUnless { it.isBlank() || it == \"null\" },\n"
    "                        facts = card.optJSONArray(\"chimeraFacts\").names(),\n"
    "                        tags = card.optJSONArray(\"chimeraTags\").names(),\n")
sub("BattlefieldLayout.kt", "val chosenType: String?, val image: String?)", "val chosenType: String?, val image: String?, val copy: String?, val facts: List<String>)")
sub("BattlefieldLayout.kt", "card.chosenCreatureType, card.imageUrl)", "card.chosenCreatureType, card.imageUrl, card.copyNote, card.facts)")

# ---- Commanders by their own name ----
sub("ArgentumBackend.kt",
    "                val pool = source.optJSONObject(\"manaPool\")?.let { mana ->",
    "                val chimeraNames = source.optJSONArray(\"chimeraCommanderNames\")?.let { n -> (0 until n.length()).map { n.optString(it) } }\n"
    "                    ?.filter(String::isNotBlank).orEmpty()\n"
    "                ChimeraCommanders.recordNames(serverId, chimeraNames)\n"
    "                val pool = source.optJSONObject(\"manaPool\")?.let { mana ->")
sub("ArgentumBackend.kt", "commanderName = commander?.name, commanderCard = commander,",
    "commanderName = chimeraNames.firstOrNull() ?: commander?.name, commanderCard = commander,")
sub("TableBoardViews.kt", "                        label = commander.name\n", "                        label = commander.ownCardName\n")
sub("TableBoardViews.kt", "\"COMMAND ZONE\"} · ${commander.name}\"", "\"COMMAND ZONE\"} · ${commander.ownCardName}\"")
sub("TableBoardViews.kt", '"Table and player", true, commander.name, color = CounterGold', '"Table and player", true, commander.ownCardName, color = CounterGold')
sub("TableMainLayout.kt", "artLabel = player.commanderCard?.name,", "artLabel = player.commanderCard?.ownCardName,")
# combat's commander-damage sums are looked up by the same name the engine records it under
sub("CombatStacks.kt", "        p.name to combatPower(card) *", "        card.ownCardName to combatPower(card) *")
sub("CombatStacks.kt", "if (p.card?.isCommander != true) null else p.name to damageThrough(", "if (p.card?.isCommander != true) null else p.card.ownCardName to damageThrough(")
sub("CombatStacks.kt", "commanderDamageReceived[attackerPiece.name]", "commanderDamageReceived[it.ownCardName]")

# ---- The COPY tag ----
sub("TableBoardViews.kt", "        if (card.isToken && !card.isFaceDown) StudioText(\"TableBoardViews.Text.64\"",
    "        if (card.isToken && !card.isFaceDown && card.copyKind == null) StudioText(\"TableBoardViews.Text.64\"")
sub("ArgentumCardPick.kt", "    val detail: String? = null,\n)",
    "    val detail: String? = null,\n    /** Chimera (owner, Dec 28): see GameCard.copyKind and ownName. */\n    val copyKind: String? = null,\n    val copyOwnName: String? = null,\n)")
sub("ArgentumCardPick.kt", "            if (item.isToken) StudioText(\"ArgentumCardPick.Text.5\"",
    "            item.copyKind?.let { ChimeraCopyBadge(it, item.copyOwnName, 8.sp, Modifier.align(Alignment.TopStart).padding(4.dp).widthIn(max = width * 0.7f)) }\n"
    "            if (item.isToken && item.copyKind == null) StudioText(\"ArgentumCardPick.Text.5\"")
p = src / "ArgentumCardPick.kt"
s = p.read_text(encoding="utf-8")
if "layout.widthIn\n" not in s:
    p.write_text(s.replace("import androidx.compose.foundation.layout.width\n", "import androidx.compose.foundation.layout.width\nimport androidx.compose.foundation.layout.widthIn\n", 1), encoding="utf-8")
sub("TableArgentum.kt", "isYou = seat == you, isToken = card.isToken)", "isYou = seat == you, isToken = card.isToken, copyKind = card.copyKind, copyOwnName = card.ownName)")
for f in ("ArgentumCombatBoard.kt", "CombatStackBoard.kt"):
    sub(f, "groupOrder = 0, isToken = isToken)", "groupOrder = 0, isToken = isToken, copyKind = copyKind, copyOwnName = ownName)")
sub("ArgentumCombatBoard.kt", "groupOrder = 0, isToken = card.isToken)", "groupOrder = 0, isToken = card.isToken, copyKind = card.copyKind, copyOwnName = card.ownName)")
# ---- Commander damage: 21 counts from one commander, so a sum over several read as lethal when it wasn't (display audit) ----
sub("TableBoardViews.kt", "                if (commanderDamageTotal > 0) add(\"CMD DAMAGE $commanderDamageTotal\")",
    "                if (commanderDamageTotal > 0) add(\"CMD DAMAGE \" + player.commanderDamageReceived.filterValues { it > 0 }.entries.sortedByDescending { it.value }\n"
    "                    .joinToString(\", \") { \"${it.value} ${it.key.substringBefore(',')}\" })")
print(f"{NAME}: ok")
