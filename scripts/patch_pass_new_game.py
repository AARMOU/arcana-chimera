#!/usr/bin/env python3
"""Chimera-only: "Pass to my turn" never carries over into the next game (owner, Dec 7, Build 151).

"It sometimes auto skips my turn when I have auto pass on": the owner left a game with Pass to my turn running
(started on turn 11) and began a new one. The setting remembered "started on turn 11", and a turn only counts as
"your next turn" once it is past that, so the new game's turn 3 (Sheoldred, 10 legal actions) was passed straight
through to the cleanup discard. Its once-a-turn memories (the attack it declared, the stop for a lethal attack, the
spell it stopped for, the blocks it skipped) could likewise line up with the new game's turn numbers.

1. A new offline game clears Pass to my turn and those memories.
2. If the turn number ever goes backwards while it runs (any new game, hosted or joined), it stops and says so.

Fail-closed: every anchor must match exactly once. Apply to an ephemeral staged Arcana donor, NEVER to arcana_table.
"""
from pathlib import Path
import sys

J = "src/main/java/com/arcanatable/"

PREP_OLD = '                setup.notes.forEach { recordDiagnostic("Offline: $it", DiagnosticCategory.ENGINE) }\n'
PREP_NEW = PREP_OLD + (
    '                // Chimera (owner, Dec 7): Pass to my turn and its once-a-turn memories never carry into a new game\n'
    '                if (passToMyTurnFrom != null) recordDiagnostic("Pass to my turn: cleared for the new game", DiagnosticCategory.ACTION)\n'
    '                passToMyTurnFrom = null\n'
    '                ChimeraPlayState.newGame()\n')

GUARD_OLD = ('        if (!argentumEnabled || argentumStatus != ArgentumConnectionStatus.CONNECTED) { passToMyTurnFrom = null; return@LaunchedEffect }\n')
GUARD_NEW = GUARD_OLD + (
    '        if (snapshot.turnNumber < start) { // Chimera (owner, Dec 7): a new game began; never pass its turns for the old one\n'
    '            passToMyTurnFrom = null\n'
    '            ChimeraPlayState.newGame()\n'
    '            recordDiagnostic("Pass to my turn: stopped (a new game began)", DiagnosticCategory.ACTION)\n'
    '            return@LaunchedEffect\n'
    '        }\n')

STATE_OLD = '''    /** Studio's "Start practice game": reopen Studio once the game is up and the opening hand is kept. */
    var studioAfterPractice by mutableStateOf(false)
}'''
STATE_NEW = '''    /** Studio's "Start practice game": reopen Studio once the game is up and the opening hand is kept. */
    var studioAfterPractice by mutableStateOf(false)

    /** Owner, Dec 7: a new game starts with none of Pass to my turn's once-a-turn memories from the last one. */
    fun newGame() {
        autoAttackTurn = -1
        stackStopSeen = ""
        attackStopTurn = -1
        ChimeraAssist.autoBlockTurn = -1
        ChimeraAssist.toEndOfTurn = false
        ChimeraAssist.pendingEndOfTurn = false
    }
}'''


def once(text: str, old: str, new: str, what: str) -> str:
    if text.count(old) != 1:
        raise RuntimeError(f"pass-new-game patch: anchor for {what} found {text.count(old)} times")
    return text.replace(old, new)


def patch(app: Path) -> None:
    controller, effects, choice = (app / (J + f) for f in ("TableController.kt", "TableEffects.kt", "ChimeraChoice.kt"))
    c = choice.read_text(encoding="utf-8")
    if "fun newGame()" in c:
        raise RuntimeError("pass-new-game patch already applied")
    choice.write_text(once(c, STATE_OLD, STATE_NEW, "play state"), encoding="utf-8")
    controller.write_text(once(controller.read_text(encoding="utf-8"), PREP_OLD, PREP_NEW, "new offline game"), encoding="utf-8")
    effects.write_text(once(effects.read_text(encoding="utf-8"), GUARD_OLD, GUARD_NEW, "turn guard"), encoding="utf-8")
    print("Pass to my turn: cleared for each new game; stops if the turn number goes backwards")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: patch_pass_new_game.py STAGED_ANDROID_APP")
    patch(Path(sys.argv[1]))
