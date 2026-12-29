#!/usr/bin/env python3
"""Owner, Dec 28: "I also want it to forget auto turn stops after the game ends. Clear everything from the old game after it is done."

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


T = "TableArgentum.kt"
sub(T, '        "gameStarted" -> {\n',
    '        "gameStarted" -> {\n'
    '            // The same game again (resumed, or rejoined after a dropped connection) keeps its stops and log.\n'
    '            if (!offlineRestoreRequested && !incoming.optBoolean("chimeraResumed")) chimeraForgetGame()\n')
sub(T, '            ChimeraReveal.data = incoming.optJSONObject("chimeraReveal")\n',
    '            ChimeraReveal.data = incoming.optJSONObject("chimeraReveal")\n            chimeraForgetChoices()\n')
sub(T, "    // A finished or abandoned session's last error must not reappear on the home screen.\n",
    "    chimeraForgetGame(keepChoices = !gameEndedOnline && offlineResumeAvailable)\n    chatMessages = emptyList(); unreadChatCount = 0\n"
    "    // A finished or abandoned session's last error must not reappear on the home screen.\n")
W = "TableWifi.kt"
sub(W, "    wifiServer = null\n    closeArgentumSession(concede = false)\n    wifiServer = server\n",
    "    wifiServer = null\n    val chat = chatMessages // the room goes on, and so does its chat\n    closeArgentumSession(concede = false)\n    chatMessages = chat\n    wifiServer = server\n")
sub(W, "    recordDiagnostic(\"The host reopened the room after the game\", DiagnosticCategory.CONNECTION)\n",
    "    recordDiagnostic(\"The host reopened the room after the game\", DiagnosticCategory.CONNECTION)\n    chimeraForgetGame()\n")
print(f"{NAME}: ok")
