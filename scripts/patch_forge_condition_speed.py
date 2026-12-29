#!/usr/bin/env python3
"""Conditions counted once, not once per card or per pair (owner, Dec 29: "I'm talking about all cards/combos in general").

SlowCardAudit times every permanent card in Forge on the same board. Three shared causes were behind most of the slow
ones, each far from the owner's own deck. Speed only; every answer is the same:

1. "As long as ..." effects (Common Cause, Angelic Field Marshal, Crabapple Cohort): looking through a hand asks which
   effects reach the hand or the stack, and tested each effect's condition (a count over the board) before noticing that
   it is about something else. The free tests come first now.
2. Attack and block triggers with a condition (training, mentor, renown, battle cry): an AI's combat plan tested the
   condition for every attacker and blocker pair. While an AI decides, nothing in the game changes but the attacks and
   blocks being declared, so the answer is kept until those change. A trigger about its own card is skipped for others.
3. "Prevent the next 1 damage" abilities (Cautery Sliver, clerics): the AI worked out whether it could pay for each one
   again for every creature it looked at. Which are affordable, whom they can protect and by how much is kept the same way.

4. "Can't be blocked as long as ..." (Gutter Skulker) and every other rule with a condition are kept in the same way, and an effect on cards in hand or in a
   library is tested on the card in question instead of on every card there.

5. Whether a creature's own pump ability can be paid for (Fangblade Brigand, Expanding Ooze) is kept too.

6. Effects on "each white creature" (Scion of Draco, Crusade) no longer re-check who is white after every other ability,
   as colors are settled by then, and "shares a creature type" (Coat of Arms) is counted once per creature.

-Dchimera.checkStatics=true works out every kept answer again and stops on any difference.
Fail-closed: every anchor must match exactly once. Applied after patch_forge_self_rule_speed.py.
"""
import sys
from pathlib import Path

NAME = "patch_forge_condition_speed"
forge = Path(sys.argv[1] if len(sys.argv) > 1 else "third_party/forge")
G = "forge-game/src/main/java/forge/game/"
A = "forge-ai/src/main/java/forge/ai/"


def sub(path, old, new):
    p = forge / path
    s = p.read_text(encoding="utf-8")
    if new in s:
        return  # already applied
    n = s.count(old)
    if n != 1:
        sys.exit(f"{NAME}: {path}: expected 1 match, found {n}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


# 1. the free tests first
sub(G + "GameAction.java", """                if (!stAb.checkConditions(StaticAbilityMode.Continuous)) {
                    continue;
                }
                if (layer != null && !stAb.getLayers().contains(layer)) {
                    continue;
                }
                if (ZoneType.listValueOf(stAb.getParamOrDefault("AffectedZone", ZoneType.Battlefield.toString())).contains(zone)) {
                    return true;
                }
""", """                if (!stAb.checkMode(StaticAbilityMode.Continuous)) {
                    continue;
                }
                if (layer != null && !stAb.getLayers().contains(layer)) {
                    continue;
                }
                // Chimera, Dec 29 (speed only): its condition is tested last, as it may count the whole board
                if (ZoneType.listValueOf(stAb.getParamOrDefault("AffectedZone", ZoneType.Battlefield.toString())).contains(zone)
                        && stAb.checkConditions(StaticAbilityMode.Continuous)) {
                    return true;
                }
""")
sub(G + "GameAction.java", """                if (!stAb.checkConditions(StaticAbilityMode.Continuous)) {
                    continue;
                }
                if (!ZoneType.listValueOf(stAb.getParamOrDefault("AffectedZone", ZoneType.Battlefield.toString())).contains(zone)) {
                    continue;
                }
                if (StaticAbilityContinuous.getAffectedCards""", """                if (!stAb.checkMode(StaticAbilityMode.Continuous)
                        || !ZoneType.listValueOf(stAb.getParamOrDefault("AffectedZone", ZoneType.Battlefield.toString())).contains(zone)) {
                    continue;
                }
                if (!stAb.checkConditions(StaticAbilityMode.Continuous)) {   // Chimera, Dec 29 (speed only): last, as above
                    continue;
                }
                if (StaticAbilityContinuous.getAffectedCards""")
sub(G + "GameAction.java", """                if (!stAb.checkConditions(StaticAbilityMode.Continuous)) {
                    continue;
                }
                // an effect that names its cards ("the exiled card") reaches them wherever they are
                if (!stAb.hasParam("AffectedDefined")
                        && !ZoneType.listValueOf(stAb.getParamOrDefault("AffectedZone", ZoneType.Battlefield.toString())).contains(zone)) {
                    continue;
                }
""", """                // an effect that names its cards ("the exiled card") reaches them wherever they are
                if (!stAb.checkMode(StaticAbilityMode.Continuous) || !stAb.hasParam("AffectedDefined")
                        && !ZoneType.listValueOf(stAb.getParamOrDefault("AffectedZone", ZoneType.Battlefield.toString())).contains(zone)) {
                    continue;
                }
                if (stAb.hasParam("AffectedDefined") && CHIMERA_OWN_BOARD.contains(stAb.getParam("AffectedDefined")) && ca.isInPlay()) {
                    continue;   // itself, or what it is attached to: on the battlefield, so neither of these two
                }
                if (!stAb.checkConditions(StaticAbilityMode.Continuous)) {
                    continue;
                }
""")
sub(G + "GameAction.java", "    /** Keywords that change how a spell is paid for or what happens to it, and add no other way to cast it. */\n",
    """    private static final Set<String> CHIMERA_OWN_BOARD = com.google.common.collect.ImmutableSet.of("Self", "Equipped", "Enchanted", "Fortified");

    /** Keywords that change how a spell is paid for or what happens to it, and add no other way to cast it. */
""")
sub(G + "GameAction.java", """                if (!stAb.checkConditions(StaticAbilityMode.Continuous)
                        || !ZoneType.listValueOf(stAb.getParamOrDefault("AffectedZone", ZoneType.Battlefield.toString())).contains(ZoneType.Stack)) {
""", """                if (!stAb.checkMode(StaticAbilityMode.Continuous)
                        || !ZoneType.listValueOf(stAb.getParamOrDefault("AffectedZone", ZoneType.Battlefield.toString())).contains(ZoneType.Stack)
                        || !stAb.checkConditions(StaticAbilityMode.Continuous)) {
""")

sub(G + "GameAction.java", """                final CardCollectionView affected = StaticAbilityContinuous.getAffectedCards(stAb, both);
                if (affected.contains(face) || affected.contains(real)) {
                    return false;
                }
""", """                if (!stAb.hasParam("AffectedDefined") && stAb.hasParam("Affected")) {
                    // only these two cards are asked about, not every card in the zone
                    final String[] valid = stAb.getParam("Affected").split(",");
                    if (face.isValid(valid, ca.getController(), ca, stAb) || real.isValid(valid, ca.getController(), ca, stAb)) {
                        return false;
                    }
                    continue;
                }
                final CardCollectionView affected = StaticAbilityContinuous.getAffectedCards(stAb, both);
                if (affected.contains(face) || affected.contains(real)) {
                    return false;
                }
""")

# the kept answers
S = G + "staticability/StaticAbilitySources.java"
sub(S, "        List<Card> blockRules; java.util.Set<Card> selfPreventers;   // Dec 29, patch_forge_self_rule_speed.py\n",
    "        List<Card> blockRules; java.util.Set<Card> selfPreventers;   // Dec 29, patch_forge_self_rule_speed.py\n"
    "        java.util.IdentityHashMap<Object, Object> kept, keptLeaders; long keptStamp; List<Object> keptCombat;   // Dec 29, patch_forge_condition_speed.py\n")
sub(S, "            s.blockRules = null; s.selfPreventers = null;\n", "            s.blockRules = null; s.selfPreventers = null; s.kept = null;\n")
sub(S, "    /** Start reusing static sources for this game on this thread (nestable; pair with {@link #end}). */\n",
    """    /** Who attacks whom and who blocks it, all that changes in the game while an AI decides its attacks or blocks. */
    private static List<Object> combatNow(final Game game) {
        final forge.game.combat.Combat combat = game.getCombat();
        if (combat == null) {
            return Collections.emptyList();
        }
        final List<Object> out = new ArrayList<>();
        for (final Card a : combat.getAttackers()) {
            out.add(a);
            out.add(combat.getDefenderByAttacker(a));
            out.add(combat.isBlocked(a));
            out.addAll(combat.getBlockers(a));
        }
        return out;
    }

    /**
     * Chimera, Dec 29 (speed only): an answer about the game (keyed by the trigger or player it is about) kept while an AI
     * decides, until an attack or block is declared; worked out every time outside a scope for this game.
     */
    /**
     * {@link #kept} for a rule's own condition. Only one that counts something is worth keeping, and one that looks at
     * tapped cards is worked out every time.
     */
    public static boolean keptCondition(final Game game, final forge.game.CardTraitBase rule, final java.util.function.Supplier<Boolean> work) {
        final Scope s = SCOPE.get();
        if (s == null || s.game != game || !rule.hasParam("IsPresent") && !rule.hasParam("CheckSVar")
                || rule.getParamOrDefault("IsPresent", "").contains("apped") || rule.getParamOrDefault("IsPresent2", "").contains("apped")
                || rule.hasParam("CheckSVar") && String.valueOf(rule.getSVar(rule.getParam("CheckSVar"))).contains("apped")) {
            return work.get();
        }
        return kept(game, rule, work);
    }

    /** {@link #kept} for what {@code payer} could pay for: worked out again too when one of their permanents taps or untaps. */
    public static <T> T keptPayment(final Player payer, final Object about, final java.util.function.Supplier<T> work) {
        final Scope s = SCOPE.get();
        if (s == null || s.game != payer.getGame()) {
            return work.get();
        }
        int tapped = 1;
        for (final Card c : payer.getCardsIn(ZoneType.Battlefield)) {
            tapped = tapped * 31 + (c.isTapped() ? c.getId() : 0);
        }
        final Object[] had = kept(payer.getGame(), about, () -> new Object[2]);
        if (had[0] == null || (Integer) had[1] != tapped) {
            had[0] = work.get();
            had[1] = tapped;
        } else if (CHECK && had[0] instanceof Boolean && !had[0].equals(work.get())) {
            throw new IllegalStateException("Chimera kept payment went stale: " + about + ": " + had[0]);
        }
        @SuppressWarnings("unchecked") final T found = (T) had[0];
        return found;
    }

    @SuppressWarnings("unchecked")
    public static <T> T kept(final Game game, final Object about, final java.util.function.Supplier<T> work) {
        final Scope s = SCOPE.get();
        if (s == null || s.game != game) {
            return work.get();
        }
        final List<Object> combat = combatNow(game);
        if (s.kept == null || s.keptStamp != game.getTimestamp() || !combat.equals(s.keptCombat)) {
            s.kept = new java.util.IdentityHashMap<>();
            s.keptLeaders = new java.util.IdentityHashMap<>();
            s.keptStamp = game.getTimestamp();
            s.keptCombat = combat;
        }
        // stacked tokens read as one card or as all of them: two views, two sets of answers
        final java.util.IdentityHashMap<Object, Object> kept = forge.game.ChimeraStacks.isLeadersOnly() ? s.keptLeaders : s.kept;
        T had = (T) kept.get(about);
        if (had == null) {
            had = work.get();
            kept.put(about, had);
        } else if (CHECK && had instanceof Boolean && !had.equals(work.get())) {
            throw new IllegalStateException("Chimera kept answer went stale: " + about + ": " + had);
        }
        return had;
    }

    /** Start reusing static sources for this game on this thread (nestable; pair with {@link #end}). */
""")

sub(G + "staticability/StaticAbilityCantAttackBlock.java", """                if (!stAb.checkConditions(StaticAbilityMode.CantBlockBy)) {
                    continue;
                }
                if (applyCantBlockByAbility(stAb, attacker, blocker)) {
                    return true;
                }
""", """                if (!stAb.checkMode(StaticAbilityMode.CantBlockBy)) {
                    continue;
                }
                // Chimera, Dec 29 (speed only): "as long as it's attacking alone" is counted once per decision
                if (applyCantBlockByAbility(stAb, attacker, blocker)
                        && stAb.checkConditions(StaticAbilityMode.CantBlockBy)) {
                    return true;
                }
""")

# every other rule with a condition: "can't attack or block as long as ...", replacement effects ("if ... control")
sub(G + "staticability/StaticAbility.java", """    public final boolean checkConditions(StaticAbilityMode mode) {
        return checkMode(mode) && checkConditions();
    }
""", """    public final boolean checkConditions(StaticAbilityMode mode) {
        // Chimera, Dec 29 (speed only): see patch_forge_condition_speed.py; the continuous effects are always recounted
        return checkMode(mode) && (mode == StaticAbilityMode.Continuous ? checkConditions()
                : StaticAbilitySources.keptCondition(getHostCard().getGame(), this, this::checkConditions));
    }
""")
R = G + "replacement/ReplacementEffect.java"
s = (forge / R).read_text(encoding="utf-8")
if "chimeraRequirements" not in s:
    sub(R, "    public boolean requirementsCheck(Game game) {\n", """    public boolean requirementsCheck(Game game) {
        return forge.game.staticability.StaticAbilitySources.keptCondition(game, this, () -> chimeraRequirements(game));
    }
    private boolean chimeraRequirements(Game game) {
""")

# 2. attack and block triggers
C = A + "ComputerUtilCombat.java"
sub(C, """        if (!trigger.zonesCheck(game.getZoneOf(trigger.getHostCard()))) {
            return false;
        }
        if (!trigger.requirementsCheck(game)) {
            return false;
        }

        if (mode == TriggerType.Attacks) {
            willTrigger = true;
""", """        if (!trigger.zonesCheck(game.getZoneOf(trigger.getHostCard()))) {
            return false;
        }
        // Chimera, Dec 29 (speed only): a trigger about its own card can't be set off by another one
        if (mode != TriggerType.Attacks && mode != TriggerType.DamageDone && trigger.chimeraSelfOnly("ValidCard")
                && !trigger.hasParam("InvertValidCard") && !source.equals(mode == TriggerType.Blocks ? defender : attacker)) {
            return false;
        }
        if (!forge.game.staticability.StaticAbilitySources.keptCondition(game, trigger, () -> trigger.requirementsCheck(game))) {
            return false;
        }

        if (mode == TriggerType.Attacks) {
            willTrigger = true;
""")

# 5. pump abilities: whether one can be paid for doesn't depend on the pair looked at
p = forge / C
t = p.read_text(encoding="utf-8")
if "chimeraCanPay" not in t:
    calls = [("ability", "blocker.getController()", 2), ("ability", "attacker.getController()", 2), ("ability", "controller", 1), ("sa", "original.getController()", 1)]
    for sa, who, n in calls:
        old = f"ComputerUtilCost.canPayCost({sa}, {who}, false)"
        if t.count(old) != n:
            sys.exit(f"{NAME}: {C}: expected {n} of {old}, found {t.count(old)}")
        t = t.replace(old, f"chimeraCanPay({sa}, {who})")
    head = "    public static boolean combatTriggerWillTrigger(final Card attacker, final Card defender, final Trigger trigger,\n            Combat combat) {\n"
    if t.count(head) != 1:
        sys.exit(f"{NAME}: {C}: combatTriggerWillTrigger not found once")
    t = t.replace(head, """    /** Chimera, Dec 29 (speed only): kept while an AI decides; see patch_forge_condition_speed.py. */
    private static boolean chimeraCanPay(final SpellAbility sa, final Player payer) {
        return forge.game.staticability.StaticAbilitySources.keptPayment(payer, sa, () -> ComputerUtilCost.canPayCost(sa, payer, false));
    }

""" + head)
    p.write_text(t, encoding="utf-8")

# 3. damage prevention
U = A + "ComputerUtil.java"
sub(U, """        final boolean knownEmpty = scan != null && scan.noPrevention();
        if (knownEmpty && !CHIMERA_CHECK_PREVENTION) return 0;
""", """        final boolean knownEmpty = scan != null && scan.noPrevention();
        if (knownEmpty && !CHIMERA_CHECK_PREVENTION) return 0;
        if (!knownEmpty) {
            // Chimera, Dec 29 (speed only): see patch_forge_condition_speed.py
            final boolean[] any = { false };
            int sum = 0;
            for (final Shield s : forge.game.staticability.StaticAbilitySources.keptPayment(controller, controller, () -> {
                final List<Shield> found = shields(controller, any);
                if (!any[0] && scan != null) scan.noPreventionFound();
                return found;
            })) {
                if (s.defined.contains(card)) sum += s.amount;
                if (s.targets != null && s.targets.contains(card)) sum += s.amount;
            }
            if (!CHIMERA_CHECK_PREVENTION) return sum;
            int full = 0;
            for (final Shield s : shields(controller, any)) {
                if (s.defined.contains(card)) full += s.amount;
                if (s.targets != null && s.targets.contains(card)) full += s.amount;
            }
            if (sum != full) throw new AssertionError("Chimera kept prevention for " + card + ": " + sum + ", not " + full);
        }
""")
sub(U, "    private static final boolean CHIMERA_PREVENTION = ", """    /** One affordable "prevent damage" ability: whom it protects by itself, whom it could target, how much. */
    private record Shield(CardCollectionView defined, CardCollectionView targets, int amount) { }

    private static List<Shield> shields(final Player controller, final boolean[] any) {
        final List<Shield> out = new java.util.ArrayList<>();
        for (final Card c : controller.getCardsIn(ZoneType.Battlefield)) {
            for (final SpellAbility sa : c.getSpellAbilities()) {
                if (!sa.isActivatedAbility() || sa.getApi() != ApiType.PreventDamage) {
                    continue;
                }
                any[0] = true;
                if (!(sa.canPlay() && ComputerUtilCost.canPayCost(sa, controller, false))) {
                    continue;
                }
                final TargetRestrictions tgt = sa.getTargetRestrictions();
                out.add(new Shield(AbilityUtils.getDefinedCards(sa.getHostCard(), sa.getParam("Defined"), sa),
                        tgt == null ? null : CardLists.getValidCards(controller.getGame().getCardsIn(ZoneType.Battlefield), tgt.getValidTgts(), controller, sa.getHostCard(), sa),
                        AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParam("Amount"), sa)));
            }
        }
        return out;
    }

    private static final boolean CHIMERA_PREVENTION = """)

# 6. filters on color, and counts of cards that share a type or a color
RH = G + "replacement/ReplacementHandler.java"
sub(RH, "    private static boolean chimeraSafeWord(String w) {\n", """    private static final Set<String> CHIMERA_COLOR_WORDS = Sets.newHashSet("White", "Blue", "Black", "Red", "Green", "Colorless", "MultiColor", "MonoColor");

    /** {@link #chimeraSafeValid} once the color layer is done: from the ability layer on, colors are settled too. */
    public static boolean chimeraSafeLate(final String valid) {
        if (valid == null) {
            return true;
        }
        final StringBuilder rest = new StringBuilder();
        for (final String word : valid.split("(?=[.,+])")) {
            final String bare = word.replaceAll("^[.,+]", "").replaceAll("^!", "").replaceAll("^non(?=[A-Z])", "");
            rest.append(CHIMERA_COLOR_WORDS.contains(bare) ? word.replaceAll("[A-Za-z!]+", "Permanent") : word);
        }
        return chimeraSafeValid(rest.toString());
    }

    private static boolean chimeraSafeWord(String w) {
""")
sub(G + "GameAction.java", "        return forge.game.replacement.ReplacementHandler.chimeraSafeValid(stAb.getParam(\"Affected\"));\n",
    "        return forge.game.replacement.ReplacementHandler.chimeraSafeLate(stAb.getParam(\"Affected\"));\n")
SC = G + "staticability/StaticAbilityContinuous.java"
sub(SC, "a -> forge.game.replacement.ReplacementHandler.chimeraSafeValid(a)\n", "a -> forge.game.replacement.ReplacementHandler.chimeraSafeLate(a)\n")
sub(SC, "!forge.game.replacement.ReplacementHandler.chimeraSafeValid(rest.toString())", "!forge.game.replacement.ReplacementHandler.chimeraSafeLate(rest.toString())")
sub(SC, 'if (w.equals("Other") || w.equals("sharesNameWith")) {', 'if (w.equals("Other") || w.equals("sharesNameWith") || w.equals("sharesCreatureTypeWith") || w.equals("SharesColorWith") || w.equals("sharesCardTypeWith")) {')
print(f"{NAME}: applied")
