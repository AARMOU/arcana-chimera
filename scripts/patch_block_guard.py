#!/usr/bin/env python3
"""Chimera-only: the block screen opens for every attack (owner's frozen games, Dec 26, Build 163).

After you declare blocks, a latch keeps the declaration from being offered twice in the same combat. It was cleared
only when the app saw a step other than DECLARE_BLOCKERS. Forge passes the empty steps between two opponents' turns
itself, so the next state the app sees can be the next opponent's DECLARE_BLOCKERS: the latch stayed on, the only legal
action was hidden, and the game waited for ever for blocks you could not declare.

1. The latch belongs to one declaration: a new turn clears it, and so does an offer that went away and came back
   (a second combat in one turn).
2. Safety net: if Forge waits for your blocks and the app has hidden them for two seconds, the prompt comes back
   and the diagnostic log says so.

Fail-closed: every anchor must match exactly once. Apply to an ephemeral staged Arcana donor, NEVER to arcana_table.
"""
from pathlib import Path
import sys

J = "src/main/java/com/arcanatable/"

EDITS = {
    J + "ArgentumBlockSubmissionGuard.kt": [
        ('''    private var inBlockStep = false

    fun onStep(step: String) {
        val nowInBlockStep = step.equals("DECLARE_BLOCKERS", ignoreCase = true)
        if (!nowInBlockStep || !inBlockStep) submitted = false
        inBlockStep = nowInBlockStep
    }
''', '''    private var inBlockStep = false
    private var turn: Int? = null
    private var offered = true

    /** Chimera (Dec 26): [offered] = the engine asks for blocks now. A new turn or a fresh offer is a new declaration. */
    fun onStep(step: String, turn: Int? = null, offered: Boolean = true) {
        val nowInBlockStep = step.equals("DECLARE_BLOCKERS", ignoreCase = true)
        if (!nowInBlockStep || !inBlockStep || turn != this.turn || (offered && !this.offered)) submitted = false
        inBlockStep = nowInBlockStep
        this.turn = turn
        this.offered = offered
    }

    /** Chimera (Dec 26): the engine still waits for blocks the app has hidden; offer them again. */
    fun release() { submitted = false }
'''),
        ('''        submitted = false
        inBlockStep = false
''', '''        submitted = false
        inBlockStep = false
        turn = null
        offered = true
'''),
    ],
    J + "TableArgentum.kt": [
        ('''                argentumBlockGuard.onStep(snapshot.stepKey)
''', '''                argentumBlockGuard.onStep(snapshot.stepKey, snapshot.turnNumber,
                    snapshot.legalActions.any { it.optJSONObject("action")?.optString("type") == "DeclareBlockers" })
'''),
        # Dec 26: these notes also come in games on this device ("Forge is still working"), so not "Online"
        ('''recordDiagnostic("Online: ${incoming.optString("message")}"''', '''recordDiagnostic("Table note: ${incoming.optString("message")}"'''),
    ],
    J + "TableEffects.kt": [
        ('''    // Following turns navigates only between player boards. Table view is sticky.
''', '''    // Chimera (Dec 26): never leave the engine waiting for blocks the app has hidden.
    LaunchedEffect(argentumSnapshot, argentumAwaitingUpdate, argentumBlockGuard.submitted) {
        val snapshot = argentumSnapshot ?: return@LaunchedEffect
        if (!argentumEnabled || argentumAwaitingUpdate || !argentumBlockGuard.submitted || snapshot.gameOver) return@LaunchedEffect
        if (snapshot.legalActions.none { it.optJSONObject("action")?.optString("type") == "DeclareBlockers" }) return@LaunchedEffect
        delay(2000)
        argentumBlockGuard.release()
        recordDiagnostic("Block prompt was hidden while the engine waited for blocks; offered again (turn ${snapshot.turnNumber})", DiagnosticCategory.ERROR)
    }
    // Following turns navigates only between player boards. Table view is sticky.
'''),
    ],
}


def patch(app: Path) -> None:
    staged = {}
    for name, edits in EDITS.items():
        text = (app / name).read_text(encoding="utf-8")
        for old, new in edits:
            if text.count(old) != 1:
                raise ValueError(f"{name}: block-guard anchor found {text.count(old)} times, expected 1: {old[:70]!r}")
            text = text.replace(old, new)
        staged[name] = text
    for name, text in staged.items():
        (app / name).write_text(text, encoding="utf-8")
    print("Block screen: opens for every attack, also straight after another opponent's")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: patch_block_guard.py STAGED_ANDROID_APP")
    patch(Path(sys.argv[1]))
