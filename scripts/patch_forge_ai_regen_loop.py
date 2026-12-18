#!/usr/bin/env python3
"""The AI no longer loops for ever deciding whether a blocker can regenerate (Dec 13). Applied after
patch_forge_trigger_reset_speed.py.

Found by the side-by-side stacks check (soak bot playing Rocco against Hazel's Squirrels, Pantlaza and Minstrel, seed
21, with stacks on and off alike): "Forge hit an error and stopped this game" (StackOverflowError). Whether a blocker
dies asks whether it can regenerate (ComputerUtil.canRegenerate); paying for that looks for mana; a mana ability that
sacrifices a creature ranks the creatures to give up (getCardPreference), and the ranking asks which ones die this turn:
back to canRegenerate, without end. Asked again while it is being worked out (only inside that ranking), the answer is
now no. Forge's own code (2.0.16), not one of these patches.

Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

NAME = "patch_forge_ai_regen_loop"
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
    ('forge-ai/src/main/java/forge/ai/ComputerUtil.java',
     '        return c;\n    }\n\n    public static boolean canRegenerate(Player ai, final Card card) {\n        if (!card.canBeShielded()) {\n            return false;\n        }',
     '        return c;\n    }\n\n    /**\n     * Chimera, Dec 13 (side-by-side seed 21: "Forge hit an error", StackOverflowError): whether a blocker dies asks\n     * whether it can regenerate; paying for that looks for mana, a mana ability that sacrifices a creature ranks the\n     * creatures to give up, and the ranking asks which ones die this turn: back here, without end. Asked again while\n     * this is being worked out (only inside that ranking), the answer is no.\n     */\n    private static final ThreadLocal<int[]> CHIMERA_REGEN_DEPTH = ThreadLocal.withInitial(() -> new int[1]);\n\n    public static boolean canRegenerate(Player ai, final Card card) {\n        final int[] depth = CHIMERA_REGEN_DEPTH.get();\n        if (depth[0] > 0) {\n            return false;\n        }\n        depth[0]++;\n        try {\n            return chimeraCanRegenerate(ai, card);\n        } finally {\n            depth[0]--;\n        }\n    }\n\n    private static boolean chimeraCanRegenerate(Player ai, final Card card) {\n        if (!card.canBeShielded()) {\n            return false;\n        }'),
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
