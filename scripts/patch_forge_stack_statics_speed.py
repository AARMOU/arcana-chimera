#!/usr/bin/env python3
"""Spells' options on the stack without two whole-board passes (owner, Dec 12). Applied after patch_forge_ai_eval_wait.py.

Owner's game, four players (Rocco against Pantlaza, Sliver Overlord and The Wandering Minstrel): the AIs' turns took
5-12 s at about 160 permanents, the Sliver AI's the longest. With those decks, 83% of the AI's time on a big Sliver
board was in one place. When any card in play gives spells an ability on the stack (Hatchery Sliver: "Each Sliver
spell you cast has replicate"; The First Sliver: cascade), Forge works out every castable spell's options by putting a
copy of it on the stack and re-applying every static ability in the game twice (once with the copy, once to undo it),
for every spell, for every player, every time an AI looks for something to play.

Speed only; every answer is the same: those passes can only change a spell if a static that reaches the stack could
apply to it. They now run only then (statics that name cards directly, or that change copy, control, text, type or
color on the stack, always count). Otherwise the spell gets exactly what the passes would leave it: no static abilities
from the stack. StackStaticsAudit checks this for every card in Forge with a static that reaches the stack (71), each
on both sides, against 30 varied spells in both hands, with -Dchimera.checkStatics=true, which also works out every
skipped spell the slow way and stops on any difference (9,088 checks, 6,750 skipped, all the same).

Fail-closed: every anchor must match exactly once.

Forge upgrade (Dec 19, owner: "I want the fixes and patches now"): anchors regenerated for upstream Forge d5ae75d13e; where Forge itself now fixes the same thing, Forge's fix is used and this keeps only what it adds.
"""
import sys
from pathlib import Path

NAME = "patch_forge_stack_statics_speed"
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
     '     *         the provided {@link SpellAbility}.\n     */\n    public static List<SpellAbility> getAlternativeCosts(final SpellAbility sa, final Player activator, boolean altCostOnly) {\n        final List<SpellAbility> alternatives = Lists.newArrayList();\n',
     '     *         the provided {@link SpellAbility}.\n     */\n    private static final java.util.concurrent.atomic.AtomicLong CHIMERA_STACK_SKIPS = new java.util.concurrent.atomic.AtomicLong();\n    /** How many times the passes were skipped (StackStaticsAudit). */\n    public static long chimeraStackSkips() {\n        return CHIMERA_STACK_SKIPS.get();\n    }\n\n    /** -Dchimera.checkStatics=true: run the skipped passes on a fresh copy; the abilities they find must be the same. */\n    private static void chimeraCheckStackSkip(final Game game, final Card source, final SpellAbility sa, final Zone oldZone,\n            final Player activator, final boolean altCostOnly, final List<SpellAbility> found) {\n        final Card copy = CardCopyService.getLKICopy(source);\n        copy.setLastKnownZone(game.getStackZone());\n        copy.setCastFrom(oldZone);\n        copy.setCastSA(sa);\n        copy.clearStaticChangedCardKeywords(false);\n        game.getAction().checkStaticAbilities(false, Sets.newHashSet(copy), new CardCollection(copy));\n        final List<String> full = Lists.newArrayList();\n        for (final KeywordInterface inst : copy.getUnhiddenKeywords()) {\n            for (SpellAbility iSa : inst.getAbilities()) {\n                if (iSa.isSpell() && !iSa.isIntrinsic()) {\n                    full.add(iSa.toString());\n                    for (SpellAbility o : getMayPlaySpellOptions(iSa, copy, activator, altCostOnly)) {\n                        full.add(o.toString());\n                    }\n                }\n            }\n        }\n        game.getAction().checkStaticAbilities(false);\n        game.getTracker().clearDelayed();\n        game.getTracker().unfreeze();\n        final List<String> got = Lists.newArrayList();\n        for (SpellAbility f : found) {\n            got.add(f.toString());\n        }\n        if (!full.equals(got)) {\n            throw new IllegalStateException("Chimera stack statics check: " + source + " (" + sa + ") would get " + full + " but got " + got);\n        }\n    }\n\n    public static List<SpellAbility> getAlternativeCosts(final SpellAbility sa, final Player activator, boolean altCostOnly) {\n        final List<SpellAbility> alternatives = Lists.newArrayList();\n'),
    ('forge-game/src/main/java/forge/game/GameActionUtil.java',
     '                    checkOnStack = stackCopy == source\n                            || game.getAction().hasStaticAbilityAffectingCard(ZoneType.Stack, stackCopy);\n                }\n                if (checkOnStack) {\n',
     "                    checkOnStack = stackCopy == source\n                            || game.getAction().hasStaticAbilityAffectingCard(ZoneType.Stack, stackCopy);\n                    if (!checkOnStack) {\n                        // Chimera (Forge upgrade, Dec 19): Forge's own check replaces Chimera's Dec 12 one (it looks at\n                        // what each static actually affects, so it skips more). The skip is still counted for\n                        // StackStaticsAudit, and -Dchimera.checkStatics=true still runs the passes and compares.\n                        CHIMERA_STACK_SKIPS.incrementAndGet();\n                        if (forge.game.staticability.StaticAbilitySources.CHECK) {\n                            chimeraCheckStackSkip(game, source, sa, oldZone, activator, altCostOnly, java.util.Collections.<SpellAbility>emptyList());\n                        }\n                    }\n                }\n                if (checkOnStack) {\n"),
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
