#!/usr/bin/env python3
"""Equipment and "this card gets ..." no longer force the AI's whole-board passes (owner, Dec 13). Applied after
patch_forge_storm_guard_memory.py.

Owner's game (Tails vs Bello, Pantlaza, Avatar Aang): AI turns of 10–27 s at only 70–88 permanents. A soak test with
those decks found the time in the AI listing what it can cast: for each card Forge runs both passes over every static
ability (patch_forge_stack_statics_speed.py skips them only when no static could apply to the spell on the stack).
That check counted every static that names what it affects as reaching, and nearly every deck has one: equipment
("Equipped creature has haste": Lightning Greaves, Swiftfoot Boots, Skullclamp) and "this card gets ...". The four
forms Forge's cards use (Self, Enchanted, Equipped, AttachedBy Self) name only the card itself or what it is attached
to; such a static now reaches the spell only if that is the spell itself. Any other named target still counts.

Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

NAME = "patch_forge_stack_statics_named"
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
    ('forge-game/src/main/java/forge/game/GameActionUtil.java',
     '        return reach[0];\n    }\n\n    private static boolean chimeraReaches(final StaticAbility stAb, final Card stackCopy) {\n        if (stAb.hasParam("AffectedDefined")) {\n            return true;\n        }\n        if (!stAb.hasParam("AffectedZone") || !ZoneType.listValueOf(stAb.getParam("AffectedZone")).contains(ZoneType.Stack)) {\n            return false;',
     '        return reach[0];\n    }\n\n    /**\n     * Chimera, Dec 13 (AI turns of 10–27 s): equipment ("Equipped creature has haste") and "this card gets ..." name what\n     * they affect, and nearly every deck has some, so the check above always said yes. These four name only the card\n     * itself or what it is attached to: they reach the copy only if that is the copy (a spell on the stack is attached to\n     * nothing). Any other named target still counts as reaching.\n     */\n    private static final java.util.Set<String> CHIMERA_ATTACH_DEFINED = java.util.Set.of("Self", "Enchanted", "Equipped", "AttachedBy Self");\n\n    private static boolean chimeraDefinedReaches(final StaticAbility stAb, final Card stackCopy) {\n        if (!CHIMERA_ATTACH_DEFINED.contains(stAb.getParam("AffectedDefined"))) {\n            return true;\n        }\n        final Card host = stAb.getHostCard();\n        if (host == null) {\n            return true;\n        }\n        for (final Card d : AbilityUtils.getDefinedCards(host, stAb.getParam("AffectedDefined"), stAb)) {\n            if (d.equals(stackCopy)) {\n                return true;\n            }\n        }\n        return false;\n    }\n\n    private static boolean chimeraReaches(final StaticAbility stAb, final Card stackCopy) {\n        if (stAb.hasParam("AffectedDefined")) {\n            return chimeraDefinedReaches(stAb, stackCopy);\n        }\n        if (!stAb.hasParam("AffectedZone") || !ZoneType.listValueOf(stAb.getParam("AffectedZone")).contains(ZoneType.Stack)) {\n            return false;'),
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
