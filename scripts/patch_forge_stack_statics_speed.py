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
     '     *         a possible alternative cost the provided activator can use to pay\n     *         the provided {@link SpellAbility}.\n     */\n    public static List<SpellAbility> getAlternativeCosts(final SpellAbility sa, final Player activator, boolean altCostOnly) {\n        final List<SpellAbility> alternatives = Lists.newArrayList();\n',
     '     *         a possible alternative cost the provided activator can use to pay\n     *         the provided {@link SpellAbility}.\n     */\n    /**\n     * Chimera, Dec 12: could any static ability apply to this spell\'s copy on the stack? Looks at the same statics as\n     * GameAction.checkStaticAbilities would (the copy\'s own in place of its card\'s). Conservative: true for any that\n     * names cards directly, or reaches the stack and changes copy, control, text, type or color (those could make\n     * another apply), or reaches the stack and either has no Affected or its Affected includes this copy.\n     */\n    private static final java.util.concurrent.atomic.AtomicLong CHIMERA_STACK_SKIPS = new java.util.concurrent.atomic.AtomicLong();\n    /** How many times the passes were skipped (StackStaticsAudit). */\n    public static long chimeraStackSkips() {\n        return CHIMERA_STACK_SKIPS.get();\n    }\n\n    static boolean chimeraStackStaticsReach(final Game game, final Card stackCopy) {\n        final boolean[] reach = {false};\n        game.chimeraForEachAwakeCard(c -> {\n            if (c.isChimeraDormant()) {\n                return true;\n            }\n            final Card co = c.equals(stackCopy) ? stackCopy : c;\n            for (final StaticAbility stAb : co.getStaticAbilities()) {\n                if (stAb.checkMode(StaticAbilityMode.Continuous) && stAb.zonesCheck() && chimeraReaches(stAb, stackCopy)) {\n                    reach[0] = true;\n                    return false;\n                }\n            }\n            for (final StaticAbility stAb : co.getHiddenStaticAbilities()) {\n                if (stAb.checkMode(StaticAbilityMode.Continuous) && stAb.zonesCheck() && chimeraReaches(stAb, stackCopy)) {\n                    reach[0] = true;\n                    return false;\n                }\n            }\n            return true;\n        }, true);\n        return reach[0];\n    }\n\n    private static boolean chimeraReaches(final StaticAbility stAb, final Card stackCopy) {\n        if (stAb.hasParam("AffectedDefined")) {\n            return true;\n        }\n        if (!stAb.hasParam("AffectedZone") || !ZoneType.listValueOf(stAb.getParam("AffectedZone")).contains(ZoneType.Stack)) {\n            return false;\n        }\n        for (final StaticAbilityLayer layer : stAb.getLayers()) {\n            if (layer.compareTo(StaticAbilityLayer.ABILITIES) < 0) {\n                return true;\n            }\n        }\n        if (!stAb.hasParam("Affected")) {\n            return true;\n        }\n        final Card host = stAb.getHostCard();\n        return !CardLists.getValidCards(new CardCollection(stackCopy), stAb.getParam("Affected"), host.getController(), host, stAb).isEmpty();\n    }\n\n    /** -Dchimera.checkStatics=true: run the skipped passes on a fresh copy; the abilities they find must be the same. */\n    private static void chimeraCheckStackSkip(final Game game, final Card source, final SpellAbility sa, final Zone oldZone,\n            final Player activator, final boolean altCostOnly, final List<SpellAbility> found) {\n        final Card copy = CardCopyService.getLKICopy(source);\n        copy.setLastKnownZone(game.getStackZone());\n        copy.setCastFrom(oldZone);\n        copy.setCastSA(sa);\n        copy.clearStaticChangedCardKeywords(false);\n        game.getAction().checkStaticAbilities(false, Sets.newHashSet(copy), new CardCollection(copy));\n        final List<String> full = Lists.newArrayList();\n        for (final KeywordInterface inst : copy.getUnhiddenKeywords()) {\n            for (SpellAbility iSa : inst.getAbilities()) {\n                if (iSa.isSpell() && !iSa.isIntrinsic()) {\n                    full.add(iSa.toString());\n                    for (SpellAbility o : getMayPlaySpellOptions(iSa, copy, activator, altCostOnly)) {\n                        full.add(o.toString());\n                    }\n                }\n            }\n        }\n        game.getAction().checkStaticAbilities(false);\n        game.getTracker().clearDelayed();\n        game.getTracker().unfreeze();\n        final List<String> got = Lists.newArrayList();\n        for (SpellAbility f : found) {\n            got.add(f.toString());\n        }\n        if (!full.equals(got)) {\n            throw new IllegalStateException("Chimera stack statics check: " + source + " (" + sa + ") would get " + full + " but got " + got);\n        }\n    }\n\n    public static List<SpellAbility> getAlternativeCosts(final SpellAbility sa, final Player activator, boolean altCostOnly) {\n        final List<SpellAbility> alternatives = Lists.newArrayList();\n'),
    ('forge-game/src/main/java/forge/game/GameActionUtil.java',
     '                    stackCopy.setLastKnownZone(game.getStackZone());\n                    stackCopy.setCastFrom(oldZone);\n                    stackCopy.setCastSA(sa);\n                    lkicheck = true;\n\n                    stackCopy.clearStaticChangedCardKeywords(false);\n                    CardCollection preList = new CardCollection(stackCopy);\n                    game.getAction().checkStaticAbilities(false, Sets.newHashSet(stackCopy), preList);\n\n                    stackCopy.setMayPlay(oldMayPlay);\n\n                    for (final KeywordInterface inst : stackCopy.getUnhiddenKeywords()) {\n                        for (SpellAbility iSa : inst.getAbilities()) {\n                            // do only non intrinsic',
     '                    stackCopy.setLastKnownZone(game.getStackZone());\n                    stackCopy.setCastFrom(oldZone);\n                    stackCopy.setCastSA(sa);\n\n                    // Chimera, Dec 12 (owner\'s four-player game, the Sliver AI\'s turns): the two passes over every static\n                    // ability below ran for every spell any player could cast whenever one card in play gives spells an\n                    // ability on the stack (Hatchery Sliver: "Each Sliver spell you cast has replicate"), 83% of the AI\'s\n                    // time on that board. They can only change this spell if a static that reaches the stack applies to\n                    // it, so they now run only then; otherwise the spell gets exactly what those passes would leave it\n                    // (no static keywords on the stack). -Dchimera.checkStatics=true also runs the passes and compares.\n                    stackCopy.clearStaticChangedCardKeywords(false);\n                    final boolean reached = chimeraStackStaticsReach(game, stackCopy);\n                    if (reached) {\n                        lkicheck = true;\n                        CardCollection preList = new CardCollection(stackCopy);\n                        game.getAction().checkStaticAbilities(false, Sets.newHashSet(stackCopy), preList);\n                    }\n\n                    stackCopy.setMayPlay(oldMayPlay);\n\n                    final int before = alternatives.size();\n                    for (final KeywordInterface inst : stackCopy.getUnhiddenKeywords()) {\n                        for (SpellAbility iSa : inst.getAbilities()) {\n                            // do only non intrinsic'),
    ('forge-game/src/main/java/forge/game/GameActionUtil.java',
     '                            }\n                        }\n                    }\n                    // need to reset to Old Zone, or canPlay would fail\n                    stackCopy.setLastKnownZone(oldZone);\n                }',
     '                            }\n                        }\n                    }\n                    if (!reached) {\n                        CHIMERA_STACK_SKIPS.incrementAndGet();\n                    }\n                    if (!reached && forge.game.staticability.StaticAbilitySources.CHECK && !source.isLKI()) {\n                        chimeraCheckStackSkip(game, source, sa, oldZone, activator, altCostOnly, alternatives.subList(before, alternatives.size()));\n                    }\n                    // need to reset to Old Zone, or canPlay would fail\n                    stackCopy.setLastKnownZone(oldZone);\n                }'),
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
