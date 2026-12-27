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

Forge upgrade (Dec 19): no longer needed and now changes nothing. Forge's own check (#12520, GameAction.hasStaticAbilityAffectingCard) asks what each static actually affects, which already rules out equipment and "this card gets ..." statics on a spell; patch_forge_stack_statics_speed.py now uses it. Kept so the patch order and its history stay readable.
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
]

NEW_FILES = {
}

for path, old, new in PATCHES:
    sub(path, old, new)
for path, text in NEW_FILES.items():
    target = forge / path
    target.parent.mkdir(parents=True, exist_ok=True)
    if not target.exists() or target.read_text(encoding="utf-8") != text:
        target.write_text(text, encoding="utf-8")
print(f"{NAME}: {len(PATCHES)} changes, {len(NEW_FILES)} new file(s)")
