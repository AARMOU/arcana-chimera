#!/usr/bin/env python3
"""Say which part of a spell a question is for (Dec 14, owner: "when there is a spell that has two actions it doesn't
tell you what action is being taken when asked for input"). Applied after patch_forge_memory_release.py. Read only:
marks the part being carried out (AbilityUtils.CHIMERA_RESOLVING) and gives each part's own text
(SpellAbilityEffect.chimeraPartText); the host adds "Part 2 of 3: ..." to the question.

Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

NAME = "patch_forge_part_prompts"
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
    ('forge-game/src/main/java/forge/game/ability/AbilityUtils.java',
     '\n        // check conditions\n        if (sa.metConditions()) {\n            if (sa.isWrapper() || StringUtils.isBlank(sa.getParam("UnlessCost"))) {\n                sa.resolve();\n            } else {\n                handleUnlessCost(sa, game);\n                return;\n            }\n        }\n        resolveSubAbilities(sa, game);\n    }\n\n    private static void handleUnlessCost(final SpellAbility sa, final Game game) {\n        final Card source = sa.getHostCard();\n',
     '\n        // check conditions\n        if (sa.metConditions()) {\n            final SpellAbility chimeraOuter = CHIMERA_RESOLVING.get();\n            CHIMERA_RESOLVING.set(sa);\n            try {\n                if (sa.isWrapper() || StringUtils.isBlank(sa.getParam("UnlessCost"))) {\n                    sa.resolve();\n                } else {\n                    handleUnlessCost(sa, game);\n                    return;\n                }\n            } finally {\n                CHIMERA_RESOLVING.set(chimeraOuter);\n            }\n        }\n        resolveSubAbilities(sa, game);\n    }\n\n    /**\n     * Chimera, Dec 14 (owner: "when there is a spell that has two actions it doesn\'t tell you what action is being taken\n     * when asked for input"): the part of a spell or ability being carried out right now on this thread, so a question\n     * asked during it can say which part it is for. Read only; nothing in the game depends on it.\n     */\n    public static final ThreadLocal<SpellAbility> CHIMERA_RESOLVING = new ThreadLocal<>();\n\n    private static void handleUnlessCost(final SpellAbility sa, final Game game) {\n        final Card source = sa.getHostCard();\n'),
    ('forge-game/src/main/java/forge/game/ability/SpellAbilityEffect.java',
     '        return ZoneType.listValueOf(sa.getParam(param)).contains(ZoneType.Library);\n    }\n\n    protected String getStackDescription(final SpellAbility sa) {\n        // Unless overridden, let the spell description also be the stack description\n        return sa.getDescription();',
     '        return ZoneType.listValueOf(sa.getParam(param)).contains(ZoneType.Library);\n    }\n\n    /** Chimera, Dec 14: this one part\'s own text, as the stack shows it ("Destroy target creature."), for questions. */\n    public final String chimeraPartText(final SpellAbility sa) {\n        try {\n            final String own = sa.getParam("StackDescription");\n            if (own != null && !own.isEmpty() && !"SpellDescription".equals(own) && !"None".equals(own)) {\n                return own.replace("CARDNAME", sa.getHostCard() == null ? "" : sa.getHostCard().getName());\n            }\n            final String d = getStackDescription(sa);\n            return d == null || d.trim().isEmpty() ? sa.getDescription() : d;\n        } catch (final RuntimeException e) {\n            return sa.getDescription();\n        }\n    }\n\n    protected String getStackDescription(final SpellAbility sa) {\n        // Unless overridden, let the spell description also be the stack description\n        return sa.getDescription();'),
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
