#!/usr/bin/env python3
"""Waiting trigger events can't end the game (owner, Dec 13). Applied after patch_forge_token_entry_speed.py.

Owner's game, turn 21 (Rocco against Baylen, Bello and Hazel's squirrels): "ConcurrentModificationException at
TriggerHandler.collectTriggerForWaiting", and the game could not go on. That loop goes through the trigger events
waiting to be put on the stack; working one out can itself queue another (applying static abilities again reports
one), and a list changed while it is being gone through ends the loop with an error. The host also stopped doing
that work from another thread while the game runs (ArcanaForgeHost, gameTasks). Here, an event queued during the
loop is collected in the same pass, as the next pass would have done; nothing else changes.

Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

NAME = "patch_forge_waiting_triggers_safe"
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
    ('forge-game/src/main/java/forge/game/trigger/TriggerHandler.java',
     '        collectTriggerForWaiting(false);\n    }\n    public void collectTriggerForWaiting(final boolean exceptEntering) {\n        for (final TriggerWaiting wt : waitingTriggers) {\n            if (wt.getTriggers() != null)\n                continue;\n',
     "        collectTriggerForWaiting(false);\n    }\n    public void collectTriggerForWaiting(final boolean exceptEntering) {\n        // Chimera, Dec 13 (owner's game, turn 21: ConcurrentModificationException here, and the game could not go on):\n        // working out what a waiting event triggers can itself queue another event (applying static abilities again\n        // reports one), which ended this loop with an error. An event queued meanwhile is now collected in the same\n        // pass, as the next pass would have done.\n        for (int i = 0; i < waitingTriggers.size(); i++) {\n            final TriggerWaiting wt = waitingTriggers.get(i);\n            if (wt.getTriggers() != null)\n                continue;\n"),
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
