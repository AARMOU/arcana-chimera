#!/usr/bin/env python3
"""Owner's Sliver game, Dec 26 (Build 164). Applied after patch_forge_static_passes.py and patch_forge_token_stacks.py.

1. Replicate, Multikicker, Squad, Offspring, Kicker...: Forge offered any number (0 to 2,147,483,647) or a yes/no you
   could not pay for, and the whole spell was cancelled with "Not enough mana". The host now gives the most your mana
   can pay for (PlayerControllerHuman.chimeraLimit); several Replicates on one spell each see what the earlier ones cost.
2. Speed only: a 17-Sliver attack took 66 s. In the ability and power/toughness-setting layers Forge finds which effect
   to apply first (CR 613.8) by trying every other effect on and off again, for every effect, on every check. An effect
   that only adds abilities can't remove another effect's ability, and where what an effect applies to rests on card
   types and control alone (chimeraAffectedStable) it can't change that either, so there is no dependency and nothing
   to try. -Dchimera.addOnlyStatics=false turns it off; -Dchimera.checkStatics=true tries anyway and stops on a difference.
3. Text: a search that puts a card on top of the library said "puts it , then shuffles".

Fail-closed: every anchor must match exactly the expected number of times.
"""
import sys
from pathlib import Path

NAME = "patch_forge_sliver_board"
G = "forge-game/src/main/java/forge/game/"
ACTION = G + "GameAction.java"
UTIL = G + "GameActionUtil.java"
HUMAN = "forge-gui/src/main/java/forge/player/PlayerControllerHuman.java"
ZONE = G + "ability/effects/ChangeZoneEffect.java"

PATCHES = [
    # 1. what earlier instances of the keyword already cost is part of the spell the next question is asked about
    (UTIL, 4, "pc.chooseNumberForKeywordCost(sa, cost, ki, str, Integer.MAX_VALUE)",
     "pc.chooseNumberForKeywordCost(result == null || pc.isAI() ? sa : result, cost, ki, str, Integer.MAX_VALUE)"),
    (UTIL, 3, "if (pc.addKeywordCost(sa, cost, ki, str)) {",
     "if (pc.addKeywordCost(result == null || pc.isAI() ? sa : result, cost, ki, str)) {"),
    (HUMAN, 1, """        if (max == 1) {
            return InputConfirm.confirm(this, sa, prompt) ? 1 : 0;
        }

        Integer v = getGui().getInteger(prompt, 0, max, 9);
""", """        // Chimera, Dec 26: no more than your mana can pay for; nothing payable, nothing asked
        final ChimeraLimit limit = chimeraLimit;
        final int payable = limit == null ? max : Math.min(max, limit.most(this, sa, cost, max));
        if (payable <= 0) {
            return 0;
        }
        if (max == 1) {
            return InputConfirm.confirm(this, sa, prompt) ? 1 : 0;
        }
        int of = 0, at = 0;
        for (final KeywordInterface k : sa.getHostCard().getKeywords(keyword.getKeyword())) {
            of++;
            if (k == keyword) {
                at = of;
            }
        }
        Integer v = getGui().getInteger(of > 1 && at > 0 ? prompt + " (" + at + " of " + of + ")" : prompt, 0, payable, 9);
"""),
    (HUMAN, 1, """    @Override
    public List<OptionalCostValue> chooseOptionalCosts(SpellAbility choosen, List<OptionalCostValue> optionalCost) {
""", """    /** Chimera, Dec 26: how many times {@code cost} can be paid on top of {@code sa}, at most {@code max}. Never asks. */
    public interface ChimeraLimit { int most(PlayerControllerHuman who, SpellAbility sa, Cost cost, int max); }
    public static volatile ChimeraLimit chimeraLimit;

    @Override
    public List<OptionalCostValue> chooseOptionalCosts(SpellAbility choosen, List<OptionalCostValue> optionalCost) {
        final ChimeraLimit limit = chimeraLimit;
        if (limit != null) {
            optionalCost = optionalCost.stream().filter(o -> o.getCost() == null || limit.most(this, choosen, o.getCost(), 1) > 0)
                    .collect(java.util.stream.Collectors.toList());
            if (optionalCost.isEmpty()) {
                return optionalCost;
            }
        }
"""),
    # 2. no dependency to look for
    (ACTION, 1, """    private StaticAbility findStaticAbilityToApply(""", """    private static final boolean CHIMERA_ADD_ONLY = Boolean.parseBoolean(System.getProperty("chimera.addOnlyStatics", "true"));
    /** Everything such an effect may say. Any other parameter: Forge's full comparison. */
    private static final java.util.Set<String> CHIMERA_ADD_ONLY_KEYS = com.google.common.collect.ImmutableSet.of(
            "Mode", "Affected", "AffectedZone", "AffectedDefined", "EffectZone", "Description", "Secondary",
            "AddKeyword", "AddAbility", "AddTrigger", "AddReplacementEffect", "AddSVar", "AddPower", "AddToughness",
            "SetPower", "SetToughness", "Condition", "IsPresent", "PresentCompare", "PresentZone", "CheckSVar", "SVarCompare");

    /** Applying it can't take an ability away from any card. */
    private static boolean chimeraAddOnly(final StaticAbility stAb) {
        for (final String key : stAb.getMapParams().keySet()) {
            if (!CHIMERA_ADD_ONLY_KEYS.contains(key)) {
                return false;
            }
        }
        return true;
    }

    /** What it applies to, and whether it exists, can only change through an effect that is not {@link #chimeraAddOnly}. */
    private static boolean chimeraIndependent(final StaticAbility stAb, final StaticAbilityLayer layer, final boolean affectedKnown) {
        return (layer == StaticAbilityLayer.ABILITIES || layer == StaticAbilityLayer.CHARACTERISTIC || layer == StaticAbilityLayer.SETPT)
                && stAb.getKeyword() == null && (affectedKnown || chimeraAffectedStable(stAb, layer))
                && stAb.getHostCard().getStaticAbilities().contains(stAb);
    }

    private StaticAbility findStaticAbilityToApply("""),
    (ACTION, 1, """        DefaultDirectedGraph<StaticAbility, DefaultEdge> dependencyGraph = new DefaultDirectedGraph<>(DefaultEdge.class);

        for (StaticAbility stAb : staticsForLayer) {
            dependencyGraph.addVertex(stAb);
""", """        // Chimera, Dec 26 (owner's Sliver attack, speed only): see patch_forge_sliver_board.py
        final boolean chimeraCheck = forge.game.staticability.StaticAbilitySources.CHECK;
        final Set<StaticAbility> chimeraAdders = Sets.newIdentityHashSet();
        if (CHIMERA_ADD_ONLY) {
            for (final StaticAbility st : staticsForLayer) {
                if (chimeraAddOnly(st)) {
                    chimeraAdders.add(st);
                }
            }
            final int others = chimeraAdders.size() - (chimeraAdders.contains(first) ? 1 : 0);
            if (!chimeraCheck && others == staticsForLayer.size() - 1
                    && chimeraIndependent(first, layer, affectedPerAbility.get(first) != null)) {
                return first;
            }
        }

        DefaultDirectedGraph<StaticAbility, DefaultEdge> dependencyGraph = new DefaultDirectedGraph<>(DefaultEdge.class);

        for (StaticAbility stAb : staticsForLayer) {
            dependencyGraph.addVertex(stAb);
"""),
    (ACTION, 1, """            Iterable<Object> effectResults = generateContinuousEffectChanges(layer, stAb);

            for (StaticAbility otherStAb : staticsForLayer) {
                if (stAb == otherStAb) {
                    continue;
                }
""", """            Iterable<Object> effectResults = generateContinuousEffectChanges(layer, stAb);
            final boolean chimeraAlone = !chimeraAdders.isEmpty() && chimeraIndependent(stAb, layer, !compareAffected);

            for (StaticAbility otherStAb : staticsForLayer) {
                if (stAb == otherStAb) {
                    continue;
                }
                final boolean chimeraNone = chimeraAlone && chimeraAdders.contains(otherStAb);
                if (chimeraNone && !chimeraCheck) {
                    continue;
                }
"""),
    (ACTION, 1, """                if (dependency) {
                    dependencyGraph.addVertex(otherStAb);
""", """                if (dependency && chimeraNone) {
                    throw new IllegalStateException("Chimera dependency check: " + otherStAb + " changed " + stAb + " in " + layer);
                }
                if (dependency) {
                    dependencyGraph.addVertex(otherStAb);
"""),
    # 3. "reveals it, shuffles, then puts it on top of their library."
    (ZONE, 1, """                    sb.append(thirdPerson ? "exiles them" : "exile them");
                }
            } else {
                final String put = thirdPerson ? "puts " : "put ";
""", """                    sb.append(thirdPerson ? "exiles them" : "exile them");
                }
            } else if (destination.equals("Library")) {
                final String at = sa.getParamOrDefault("LibraryPosition", "0");
                sb.append(thirdPerson ? "shuffles, then puts " : "shuffle, then put ").append(num == 1 ? "it " : "them ");
                sb.append(at.equals("0") ? "on top of" : at.equals("-1") ? "on the bottom of" : "into").append(" that library");
            } else {
                final String put = thirdPerson ? "puts " : "put ";
"""),
    (ZONE, 1, """            sb.append(thirdPerson ? ", then shuffles" : ", then shuffle").append(originAlt ? " if they searched their library." : ".");
""", """            if (destination.equals("Library")) {
                sb.append(".");
            } else {
                sb.append(thirdPerson ? ", then shuffles" : ", then shuffle").append(originAlt ? " if they searched their library." : ".");
            }
"""),
]


def apply(root):
    texts = {p: (root / p).read_text(encoding="utf-8") for p in {x[0] for x in PATCHES}}
    for path, count, old, new in PATCHES:
        if texts[path].count(new) == count:
            continue  # already applied
        found = texts[path].count(old)
        if found != count:
            sys.exit(f"{NAME}: {path}: expected {count} match(es), found {found}:\n{old[:160]}")
        texts[path] = texts[path].replace(old, new)
    for path, text in texts.items():
        (root / path).write_text(text, encoding="utf-8")
    print(f"{NAME}: {len(PATCHES)} changes")


if __name__ == "__main__":
    apply(Path(sys.argv[1] if len(sys.argv) > 1 else "third_party/forge"))
