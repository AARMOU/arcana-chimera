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
   Many effects also ask the same question ("Slivers you control"): from the ability layer on, where the answer can't
   change during one check, it is worked out once per check instead of once per effect.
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
CONT = G + "staticability/StaticAbilityContinuous.java"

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
    # 2b. the same "what does this apply to" is worked out once per check
    (ACTION, 1, """        for (final StaticAbilityLayer layer : StaticAbilityLayer.CONTINUOUS_LAYERS) {
            List<StaticAbility> toAdd = Lists.newArrayList();
""", """        for (final StaticAbilityLayer layer : StaticAbilityLayer.CONTINUOUS_LAYERS) {
            if (layer == StaticAbilityLayer.ABILITIES && CHIMERA_ADD_ONLY) {
                StaticAbilityContinuous.chimeraMemoBegin();
            }
            List<StaticAbility> toAdd = Lists.newArrayList();
"""),
    (ACTION, 1, """        final Map<StaticAbility, CardCollectionView> affectedPerAbility = Maps.newHashMap();
        ChimeraStacks.uniformBegin();
        try {
""", """        final Map<StaticAbility, CardCollectionView> affectedPerAbility = Maps.newHashMap();
        final Map<String, CardCollection> chimeraOuterMemo = StaticAbilityContinuous.chimeraMemoTake();
        ChimeraStacks.uniformBegin();
        try {
"""),
    (ACTION, 1, """                affected.forEach(affectedCards::add);
            }
        }
        } finally {
            ChimeraStacks.uniformEnd();
""", """                affected.forEach(affectedCards::add);
            }
        }
        } finally {
            StaticAbilityContinuous.chimeraMemoRestore(chimeraOuterMemo);
            ChimeraStacks.uniformEnd();
"""),
    (CONT, 1, """    public static CardCollectionView getAffectedCards(final StaticAbility stAb, final CardCollectionView preList) {
        final Card hostCard = stAb.getHostCard();
        final Game game = hostCard.getGame();
        final Player controller = hostCard.getController();
""", """    // Chimera, Dec 26 (speed only): from the ability layer on, nothing a check applies changes card types, control or
    // zones, so a filter resting on those alone, and not on the asking card, has one answer for the rest of the check.
    private static final ThreadLocal<Map<String, CardCollection>> CHIMERA_MEMO = new ThreadLocal<>();
    private static final Map<String, Boolean> CHIMERA_SHARED = new java.util.concurrent.ConcurrentHashMap<>();
    public static Map<String, CardCollection> chimeraMemoTake() {
        final Map<String, CardCollection> outer = CHIMERA_MEMO.get();
        CHIMERA_MEMO.remove();
        return outer;
    }
    public static void chimeraMemoBegin() { CHIMERA_MEMO.set(new java.util.HashMap<>()); }
    public static void chimeraMemoRestore(final Map<String, CardCollection> outer) {
        if (outer == null) {
            CHIMERA_MEMO.remove();
        } else {
            CHIMERA_MEMO.set(outer);
        }
    }
    private static String chimeraMemoKey(final StaticAbility stAb, final CardCollectionView preList) {
        final String affected = stAb.getParam("Affected");
        if (affected == null || stAb.hasParam("AffectedDefined") || stAb.hasParam("MayPlay")) {
            return null;
        }
        if (!CHIMERA_SHARED.computeIfAbsent(affected, a -> forge.game.replacement.ReplacementHandler.chimeraSafeValid(a)
                && Arrays.stream(a.split("[.,+!]")).noneMatch(w -> w.contains("Self") || w.contains("Other") || w.contains("Remembered")
                        || w.contains("Source") || w.contains("Enchanted")))) {
            return null;
        }
        return affected + "|" + stAb.getParam("AffectedZone") + "|" + stAb.getHostCard().getController().getId() + "|" + preList.isEmpty();
    }

    public static CardCollectionView getAffectedCards(final StaticAbility stAb, final CardCollectionView preList) {
        final Map<String, CardCollection> memo = CHIMERA_MEMO.get();
        final String key = memo == null || stAb.isCharacteristicDefining() ? null : chimeraMemoKey(stAb, preList);
        if (key == null) {
            return chimeraAffectedCards(stAb, preList);
        }
        final CardCollection known = memo.get(key);
        if (known == null || StaticAbilitySources.CHECK) {
            // the effect's own exceptions are left out of the shared answer
            final CardCollection all = new CardCollection(chimeraAffectedCards(stAb, preList));
            if (known != null) {
                final CardCollection want = new CardCollection(known);
                want.removeAll(stAb.getIgnoreEffectCards());
                if (!want.equals(all)) {
                    throw new IllegalStateException("Chimera shared filter: " + stAb + " applies to " + all + ", not " + want);
                }
            } else if (stAb.getIgnoreEffectCards().isEmpty()) {
                memo.put(key, new CardCollection(all));
            }
            return all;
        }
        final CardCollection result = new CardCollection(known);
        result.removeAll(stAb.getIgnoreEffectCards());
        return result;
    }

    private static CardCollectionView chimeraAffectedCards(final StaticAbility stAb, final CardCollectionView preList) {
        final Card hostCard = stAb.getHostCard();
        final Game game = hostCard.getGame();
        final Player controller = hostCard.getController();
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
