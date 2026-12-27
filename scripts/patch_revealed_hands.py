#!/usr/bin/env python3
"""Owner, Dec 20 ("how it works when a player plays with their hand revealed"): another player's hand cards that you may
see (Telepathy, Revelation, a card revealed from a hand...) come from the Forge host in that player's hand zone, which
stays marked hidden. Arcana shows them as that player's REVEALED cards: the REVEALED button appears on their area and
opens the cards, and it follows their hand as it changes. Your own hand is unchanged.

Also (same day, "look at / reveal" effects): Forge's reveals to you (Peek, Gitaxian Probe, a tutor's "reveal it")
arrive as "chimeraRevealCards" and open in a window (ChimeraRevealedCards.kt); a new game clears any left over.

Fail-closed: every anchor must match exactly once. Usage: patch_revealed_hands.py APP_DIR
"""
import sys
from pathlib import Path

NAME = "patch_revealed_hands"
p = Path(sys.argv[1]) / "src/main/java/com/arcanatable/ArgentumBackend.kt"
s = p.read_text(encoding="utf-8")
old = "                    exile = exile, revealed = emptyList(), isEliminated = source.optBoolean(\"hasLost\")"
new = ("                    // Chimera (owner, Dec 20): another player's hand cards you may see (Telepathy...) show as REVEALED\n"
       "                    exile = exile, revealed = if (serverId != state.optString(\"viewingPlayerId\")) handVisible else emptyList(),"
       " isEliminated = source.optBoolean(\"hasLost\")")
if new not in s:
    if s.count(old) != 1:
        sys.exit(f"{NAME}: ArgentumBackend.kt: expected 1 match, found {s.count(old)}")
    p.write_text(s.replace(old, new), encoding="utf-8")
t = Path(sys.argv[1]) / "src/main/java/com/arcanatable/TableArgentum.kt"
ts = t.read_text(encoding="utf-8")
for old, new in [
    ('        "mulliganComplete" -> { argentumMulliganPrompt = false;',
     '        "chimeraRevealCards" -> ChimeraRevealedCards.receive(incoming) // owner, Dec 20: cards Forge showed you\n'
     '        "mulliganComplete" -> { argentumMulliganPrompt = false;'),
    ('        "gameStarted" -> {\n',
     '        "gameStarted" -> {\n            ChimeraRevealedCards.clear() // owner, Dec 20: none left over from the last game\n'),
]:
    if new in ts:
        continue
    if ts.count(old) != 1:
        sys.exit(f"{NAME}: TableArgentum.kt: expected 1 match, found {ts.count(old)}:\n{old[:120]}")
    ts = ts.replace(old, new)
t.write_text(ts, encoding="utf-8")
print(f"{NAME}: ok")
