#!/usr/bin/env python3
"""The AI's timed-out evaluation never runs next to the game (owner, Dec 12). Applied after patch_forge_ai_board_speed.py.

Owner's game, turn 31 (four players, 163 permanents, Brutal AI): during the Sliver AI's turn the game loop stopped and
the game could not go on. Forge's AI weighs its possible plays on a separate thread with a time limit. When the limit
passes, Forge asks that thread to stop, waits 2 s, then calls Thread.stop(), which Android (and Java 20+) refuse, and
goes on with the game while the evaluation keeps running. That thread changes the game as it works (it applies static
abilities and makes last-known copies of cards), so the game thread and it changed the same objects at once; anything
can break after that. Reproduced with the owner's decks (Rocco against the EDHREC average Pantlaza, Sliver Overlord and
The Wandering Minstrel decks, four AIs): the evaluation was seen still working next to the game, in
StaticEffect.remove and TrackableObject.set, after Forge had given up on it.

Now the game waits until the evaluation has stopped (it stops at its next time check: 160-250 ms in those games), and
only then goes on. Thread.stop() is still tried where the runtime allows it, and an evaluation stuck for a whole
minute (an endless loop, Forge issue #8302) is left behind as before rather than freezing the game for good. Nothing
else changes: the AI's choice in that case was already "nothing", as before.

Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

NAME = "patch_forge_ai_eval_wait"
forge = Path(sys.argv[1] if len(sys.argv) > 1 else "third_party/forge")


def sub(path, old, new, count=1):
    p = forge / path
    s = p.read_text(encoding="utf-8")
    if new in s:
        return  # already applied
    n = s.count(old)
    if n != count:
        sys.exit(f"{NAME}: {path}: expected {count} match(es), found {n}:\n{old[:160]}")
    p.write_text(s.replace(old, new), encoding="utf-8")




PATCHES = [
    ('forge-ai/src/main/java/forge/ai/AiController.java',
     '            // ask the eval thread to exit at the next SpellAbility check first: a brutal\n            // Thread.stop() mid-evaluation can leave partially mutated shared state behind\n            future.cancel(true);\n            try {\n                // join returns as soon as the eval thread exits, so the common case costs nothing. The full 2 s only matters\n                // for a thread inside code without check() (mana payment, threat prediction, simulation): giving up earlier\n                // just starts the stop() fallback sooner, and on Java 20+/Android stop() throws, so the thread would keep\n                // running next to the game thread\n                t.join(2000); // 2 seconds wait\n            } catch (InterruptedException ie) {\n                Thread.currentThread().interrupt();\n            }\n            if (t.isAlive()) {\n                // last resort, see #8302: the eval thread may be stuck inside a single\n                // evaluation or an infinite loop and never reach the cooperative exit\n                try {\n                    t.stop();\n                } catch (UnsupportedOperationException | NoSuchMethodError ex) {\n                    // Stop support: dropped by Android and Java 20 / 26 removed it completely - so sadly thread will keep running\n                }\n            }\n            // TODO mark some as skipped to increase chance to find something playable next priority\n            return Collections.emptyList();',
     '            // ask the eval thread to exit at the next SpellAbility check first: a brutal\n            // Thread.stop() mid-evaluation can leave partially mutated shared state behind\n            future.cancel(true);\n            // Chimera, Dec 12 (owner\'s game, turn 31: the game loop died during an AI\'s turn with 163 permanents): Forge\n            // used to wait 2 s here and then try Thread.stop(), which Android and Java 20+ refuse, so a slow evaluation\n            // kept changing the game (static abilities, last-known copies) on its own thread while the game went on, and\n            // the game thread could then fail on state changed under it. The evaluation now always finishes first: it\n            // stops at its next timeout check, so this is normally a short wait. Thread.stop() is still tried where it works.\n            // Only an evaluation stuck for a whole minute (#8302: an endless loop) is left behind, as before, rather than\n            // freezing the game for good.\n            boolean interrupted = false;\n            long waitStart = System.nanoTime();\n            while (t.isAlive() && System.nanoTime() - waitStart < TimeUnit.SECONDS.toNanos(60)) {\n                try {\n                    t.join(1000);\n                } catch (InterruptedException ie) {\n                    interrupted = true;\n                }\n                if (t.isAlive() && System.nanoTime() - waitStart > TimeUnit.SECONDS.toNanos(2)) {\n                    try {\n                        t.stop(); // last resort, see #8302 (an eval stuck in an infinite loop), where the runtime allows it\n                    } catch (UnsupportedOperationException | NoSuchMethodError ex) {\n                        // Android and Java 20+: keep waiting for the cooperative exit instead\n                    }\n                }\n            }\n            if (interrupted) {\n                Thread.currentThread().interrupt();\n            }\n            if (t.isAlive()) {\n                System.err.println("AI evaluation still running after 60 s; the game goes on without it");\n            }\n            // TODO mark some as skipped to increase chance to find something playable next priority\n            return Collections.emptyList();'),
]

NEW_FILES = {
}

for path, old, new in PATCHES:
    sub(path, old, new)
for path, body in NEW_FILES.items():
    target = forge / path
    if not target.exists() or target.read_text(encoding="utf-8") != body:
        target.write_text(body, encoding="utf-8")
print(f"{NAME}: {len(PATCHES)} changes, {len(NEW_FILES)} new file(s)")
