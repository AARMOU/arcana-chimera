#!/usr/bin/env python3
"""The too-large warning also watches memory (owner, Dec 13). Applied after patch_forge_waiting_triggers_safe.py.

Owner's game, turn 40 (Rocco: 34 Ocelot Pride copies, Exalted Sunborn and Anointed Procession, Avacyn): the end step
grew the board and Forge ran out of memory ("OutOfMemoryError") without the too-large warning. The warning counted
cards, at ~96 KB each; these were heavier (copies of Ocelot Pride with their triggers, Food and Treasure with their
abilities), and memory ran out below the count (a test board: memory nearly full at 3,125 cards, the warning at
3,300). Now the warning is also asked when memory is still nearly full (80%) after a clean-up: checked only once 85%
is in use, at most every 5 s. Answers work as before; "Continue" asks again only if the board grows by half again.

Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

NAME = "patch_forge_storm_guard_memory"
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
    ('forge-game/src/main/java/forge/game/StormGuard.java',
     '        int nextAt = threshold();\n        boolean quiet;\n        boolean asking;\n    }\n\n    private static volatile Asker asker;',
     '        int nextAt = threshold();\n        boolean quiet;\n        boolean asking;\n        long memoryCheckedAt;\n        int memoryNextAt;\n    }\n\n    /**\n     * Owner, Dec 13 (turn 40: "OutOfMemoryError" and no warning). The warning counted cards, at ~96 KB each; that end\n     * step\'s cards were heavier (copies of Ocelot Pride with their triggers, Food and Treasure with their abilities,\n     * each touched by Avacyn), and memory ran out below the count. So the warning is also asked when memory is nearly\n     * full after cleaning up: at most one clean-up every 5 s, and only once 85% is in use (garbage included).\n     */\n    static boolean memoryTight(final State st, final int cards) {\n        if (cards < st.memoryNextAt) {\n            return false;\n        }\n        final Runtime rt = Runtime.getRuntime();\n        final long max = rt.maxMemory();\n        if (rt.totalMemory() - rt.freeMemory() < max / 100 * 85) {\n            return false;\n        }\n        final long now = System.nanoTime();\n        if (now - st.memoryCheckedAt < 5_000_000_000L) {\n            return false;\n        }\n        st.memoryCheckedAt = now;\n        System.gc();\n        return rt.totalMemory() - rt.freeMemory() >= max / 100 * 80;\n    }\n\n    private static volatile Asker asker;'),
    ('forge-game/src/main/java/forge/game/StormGuard.java',
     '            n += p.getZone(ZoneType.Battlefield).size();\n        }\n        // (memory in use is no guide here: it counts garbage not yet collected, and warned at 1,456 permanents)\n        if (n < st.nextAt) {\n            return;\n        }\n        final Player causer = causer(game);',
     '            n += p.getZone(ZoneType.Battlefield).size();\n        }\n        // (memory in use is no guide here: it counts garbage not yet collected, and warned at 1,456 permanents)\n        final boolean tight = n < st.nextAt && memoryTight(st, n);\n        if (n < st.nextAt && !tight) {\n            return;\n        }\n        final Player causer = causer(game);'),
    ('forge-game/src/main/java/forge/game/StormGuard.java',
     '            st.asking = false;\n        }\n        if (c == null || c == Choice.CONTINUE) {\n            st.nextAt = Math.max(n + 1, n * 3 / 2);   // ask again if it grows by half again\n            return;\n        }\n        if (c == Choice.CONTINUE_QUIETLY) {',
     '            st.asking = false;\n        }\n        if (c == null || c == Choice.CONTINUE) {\n            if (tight) {\n                st.memoryNextAt = Math.max(n + 1, n * 3 / 2);   // memory: ask again if it grows by half again\n            } else {\n                st.nextAt = Math.max(n + 1, n * 3 / 2);   // ask again if it grows by half again\n            }\n            return;\n        }\n        if (c == Choice.CONTINUE_QUIETLY) {'),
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
