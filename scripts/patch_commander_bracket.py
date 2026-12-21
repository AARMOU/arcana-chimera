#!/usr/bin/env python3
"""Owner, Dec 19 (power level): a Commander deck's bracket, from Forge's own bracket lists (ChimeraBracket.kt).

- Deck builder (Commander only): a panel under the legality banner, "Bracket 3 · Upgraded", tap for the reasons
  (Game Changers, mass land denial, extra turns, two-card combos), with the cards named.
- Online rooms (LAN and cloud; one lobby message feeds both): the host works out each seat's bracket from the deck it
  already holds and sends only the number, never the list. Each seat shows it next to its commander ("B3").

Fail-closed: every anchor must match exactly once. Usage: patch_commander_bracket.py APP_DIR
"""
import sys
from pathlib import Path

NAME = "patch_commander_bracket"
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


# ---- Deck builder: the panel under the legality banner ----
sub("DeckBuilderScreen.kt",
    "        item { IssueSummary(issues) }\n",
    "        item { IssueSummary(issues) }\n"
    "        if (!ChimeraFormats.on) item { ChimeraBracketPanel(draft) } // owner, Dec 19: power level\n")

sub("DeckBuilderScreen.kt",
    "@Composable\nprivate fun IssueSummary(issues: List<DeckIssue>) {\n",
    '''/** Owner, Dec 19: the deck's Commander bracket (ChimeraBracket, Forge's lists); tap for why. */
@Composable
private fun ChimeraBracketPanel(draft: DeckDraft) {
    val result = remember(draft.commanders, draft.main, draft.companion) { ChimeraBracket.of(draft) } ?: return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val reasons = result.reasons
    Column(Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(10.dp)).background(Panel)
        .clickable { expanded = !expanded }.padding(10.dp)) {
        StudioText("DeckBuilderScreen.Text.Bracket1", "Decks", true, "POWER · ${result.label.uppercase()}",
            color = if (result.bracket >= 4) CounterGold else Mint, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        if (!expanded) StudioText("DeckBuilderScreen.Text.Bracket2", "Decks", true,
            if (reasons.isEmpty()) "No Game Changers, mass land denial, extra-turn chains or known two-card combos. Tap for more."
            else "${reasons.size} reason${if (reasons.size == 1) "" else "s"} · tap to show", color = Muted, fontSize = 11.sp)
        else {
            reasons.forEach { line ->
                StudioText("DeckBuilderScreen.Text.Bracket3", "Decks", true, "• $line", color = SoftWhite, fontSize = 12.sp,
                    lineHeight = 16.sp, modifier = Modifier.padding(top = 4.dp))
            }
            StudioText("DeckBuilderScreen.Text.Bracket4", "Decks", true,
                "A minimum, from Forge's bracket lists. Brackets 1 and 2 (and 5, cEDH) depend on how the deck is built and played, " +
                "so agree on them at the table.", color = Muted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun IssueSummary(issues: List<DeckIssue>) {
''')

# ---- Rooms: the host sends each seat's bracket (a number, never the deck) ----
sub("ArgentumWaitingLobby.kt",
    '''                    .put("commander", if (kind == "waiting") JSONObject.NULL else seat.commander ?: JSONObject.NULL))''',
    '''                    .put("commander", if (kind == "waiting") JSONObject.NULL else seat.commander ?: JSONObject.NULL)
                    // owner, Dec 19: power level per seat; 0 = unknown (open seat, or an engine without the lists)
                    .put("bracket", if (kind == "waiting" || seat.commander == null) 0 else runCatching {
                        com.arcanatable.ChimeraBracket.of(seat.deck + listOfNotNull(seat.commander))?.bracket ?: 0
                    }.getOrDefault(0)))''')

sub("TableMultiLobby.kt",
    '''    val ready: Boolean,
    val difficulty: AiDifficulty = AiDifficulty.DEFAULT,
)''',
    '''    val ready: Boolean,
    val difficulty: AiDifficulty = AiDifficulty.DEFAULT,
    /** Owner, Dec 19: the seat's Commander bracket from the host; 0 = unknown (older host or open seat). */
    val bracket: Int = 0,
)''')

sub("TableMultiLobby.kt",
    '''            difficulty = AiDifficulty.fromName(seat.optString("difficulty")),
        )''',
    '''            difficulty = AiDifficulty.fromName(seat.optString("difficulty")),
            bracket = seat.optInt("bracket", 0),
        )''')

sub("TableMultiLobby.kt",
    '''                        StudioText("TableMultiLobby.Text.43", "Rooms and lobby", true, it, color = CounterGold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)''',
    '''                        StudioText("TableMultiLobby.Text.43", "Rooms and lobby", true,
                            when { seat.bracket >= 2 -> "$it · B${seat.bracket}"; seat.bracket == 1 -> "$it · B1–2"; else -> it },
                            color = CounterGold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)''')

print(f"{NAME}: ok")
