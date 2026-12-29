#!/usr/bin/env python3
"""Looking for a play on a big board without recalculating the board for each card (owner, Dec 29).

Owner's game (Sakashima and Rebbec, 150 permanents with several copies of Mirror Box and Ironheart, against Hazel and
The Wandering Minstrel): each trigger resolving on turn 43 took about 8 s, one batch 311 s. After every trigger each AI
looks through its cards for something to play, and that look recalculated every continuous effect in the game about 25
times. ArtifactBoardProbe rebuilds the board. Speed only; every answer is the same:

1. A card with a second face (an adventure or Town, a modal double-faced card, prototype, bestow, morph) is judged on a
   copy showing that face, and Forge re-applied every continuous effect in the game with the copy and again to undo it
   (CR 601.3e), then twice more for the copy "on the stack". Those passes can only matter if an effect applies to the
   copy or the card where it is, or if either has a working continuous effect of its own. Otherwise they are skipped.
2. An effect that only gives spells a keyword that adds no way to cast them (Ironheart's improvise) no longer makes
   Forge run the "on the stack" passes, whose one purpose is to find added ways to cast.
3. "For each other creature you control with the same name" (Mirror Box) was counted afresh for power, for toughness and
   for every copy of the effect. Within one recalculation the count can't change once types, names and control are
   settled, so it is counted once per creature (and plain "for each artifact you control" once per player).

-Dchimera.checkStatics=true works out every skipped or shared answer the slow way too and stops on any difference.
Fail-closed: every anchor must match exactly once. Applied after patch_forge_undo_casts.py.
"""
import sys
from pathlib import Path

NAME = "patch_forge_board_look_speed"
forge = Path(sys.argv[1] if len(sys.argv) > 1 else "third_party/forge")
G = "forge-game/src/main/java/forge/game/"


def sub(path, old, new):
    p = forge / path
    s = p.read_text(encoding="utf-8")
    if new in s:
        return  # already applied
    n = s.count(old)
    if n != 1:
        sys.exit(f"{NAME}: {path}: expected 1 match, found {n}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


sub(G + "GameActionUtil.java",
    "    public static List<SpellAbility> getAlternativeCosts(final SpellAbility sa, final Player activator, boolean altCostOnly) {\n        final List<SpellAbility> alternatives = Lists.newArrayList();\n",
    """    // Chimera, Dec 29 (speed only): see patch_forge_board_look_speed.py
    private static final java.util.concurrent.atomic.AtomicLong CHIMERA_LOOK_SKIPS = new java.util.concurrent.atomic.AtomicLong();
    /** How many times a card's passes were skipped by the Dec 29 rules (StackStaticsAudit). */
    public static long chimeraLookSkips() {
        return CHIMERA_LOOK_SKIPS.get();
    }

    /** The passes for a card's other face can't change anything: nothing applies to it, and it applies nothing. */
    private static boolean chimeraFaceUntouched(final Card original, final Card face) {
        if (face == original || original.getLastKnownZone() == null || original.isInPlay()
                || !original.getGame().getAction().chimeraNothingApplies(face, original)) {
            return false;
        }
        CHIMERA_LOOK_SKIPS.incrementAndGet();
        return true;
    }

    /** A way to cast it that something gave the card (the on-the-stack look would list it). */
    private static boolean chimeraGivenSpell(final Card c) {
        for (final KeywordInterface inst : c.getUnhiddenKeywords()) {
            for (SpellAbility iSa : inst.getAbilities()) {
                if (iSa.isSpell() && !iSa.isIntrinsic()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<String> chimeraDescribe(final List<SpellAbility> found) {
        final List<String> out = Lists.newArrayList();
        for (final SpellAbility f : found) {
            out.add(f + " | " + f.getPayCosts() + " | " + f.getAlternativeCost() + " | " + f.getMayPlay() + " | " + f.getHostCard()
                    + " | " + f.getRestrictions().getZone() + " | " + f.isIntrinsic());
        }
        return out;
    }

    public static List<SpellAbility> getAlternativeCosts(final SpellAbility sa, final Player activator, boolean altCostOnly) {
        if (!forge.game.staticability.StaticAbilitySources.CHECK) {
            return chimeraAlternativeCosts(sa, activator, altCostOnly, false);
        }
        final long before = CHIMERA_LOOK_SKIPS.get();
        final List<SpellAbility> found = chimeraAlternativeCosts(sa, activator, altCostOnly, false);
        if (CHIMERA_LOOK_SKIPS.get() != before) {
            final List<String> got = chimeraDescribe(found);
            final List<String> full = chimeraDescribe(chimeraAlternativeCosts(sa, activator, altCostOnly, true));
            if (!full.equals(got)) {
                throw new IllegalStateException("Chimera look check: " + sa.getHostCard() + " (" + sa + ") would get " + full + " but got " + got);
            }
        }
        return found;
    }

    private static List<SpellAbility> chimeraAlternativeCosts(final SpellAbility sa, final Player activator, boolean altCostOnly, final boolean chimeraFull) {
        final List<SpellAbility> alternatives = Lists.newArrayList();
""")
sub(G + "GameActionUtil.java",
    """                source = newHost;
                lkicheck = true;
            }

            // CR 601.3e
            if (lkicheck) {
""",
    """                source = newHost;
                lkicheck = true;
            }

            // Chimera, Dec 29 (speed only): nothing applies to this face, so there is nothing to work out or undo
            final boolean chimeraUntouched = lkicheck && !chimeraFull && chimeraFaceUntouched(sa.getHostCard(), source);
            if (chimeraUntouched) {
                source.clearStaticChangedCardKeywords(false);
                lkicheck = false;
            }

            // CR 601.3e
            if (lkicheck) {
""")
sub(G + "GameActionUtil.java",
    """                    checkOnStack = stackCopy == source
                            || game.getAction().hasStaticAbilityAffectingCard(ZoneType.Stack, stackCopy);
                    if (!checkOnStack) {
""",
    """                    checkOnStack = (stackCopy == source && !chimeraUntouched)
                            || game.getAction().hasStaticAbilityAffectingCard(ZoneType.Stack, stackCopy);
                    if (stackCopy == source && !checkOnStack) {
                        // the face is a throwaway copy of our own; a way to cast it that it already has still needs listing
                        checkOnStack = chimeraGivenSpell(stackCopy);
                    } else if (checkOnStack && !chimeraFull && (stackCopy != source || chimeraUntouched)
                            && !game.getAction().chimeraStackMayAddSpell(stackCopy) && !chimeraGivenSpell(stackCopy)) {
                        CHIMERA_LOOK_SKIPS.incrementAndGet();
                        checkOnStack = false;
                    }
                    if (!checkOnStack && stackCopy == source) {
                        stackCopy.setLastKnownZone(oldZone);
                    }
                    if (!checkOnStack) {
""")
sub(G + "GameActionUtil.java",
    """        Card newHost = sa.getAlternateHost(source);
        if (newHost != null) {
            source = newHost;
            lkicheck = true;
        }

        // CR 601.3e
""",
    """        Card newHost = sa.getAlternateHost(source);
        if (newHost != null) {
            source = newHost;
            lkicheck = true;
        }

        // Chimera, Dec 29 (speed only): nothing applies to this face, so there is nothing to work out or undo
        if (lkicheck && !chimeraFull && chimeraFaceUntouched(sa.getHostCard(), source)) {
            source.clearStaticChangedCardKeywords(false);
            lkicheck = false;
        }

        // CR 601.3e
""")
s = (forge / (G + "GameActionUtil.java")).read_text(encoding="utf-8")
i = s.find("    public static List<OptionalCostValue> getOptionalCostValues(final SpellAbility sa) {\n")
if i < 0:
    sys.exit(f"{NAME}: getOptionalCostValues not found")
if "chimeraOptionalCostValues" not in s:
    sub(G + "GameActionUtil.java",
        "    public static List<OptionalCostValue> getOptionalCostValues(final SpellAbility sa) {\n",
        """    public static List<OptionalCostValue> getOptionalCostValues(final SpellAbility sa) {
        if (!forge.game.staticability.StaticAbilitySources.CHECK) {
            return chimeraOptionalCostValues(sa, false);
        }
        final long before = CHIMERA_LOOK_SKIPS.get();
        final List<OptionalCostValue> found = chimeraOptionalCostValues(sa, false);
        if (CHIMERA_LOOK_SKIPS.get() != before) {
            final List<String> got = Lists.newArrayList(), full = Lists.newArrayList();
            found.forEach(v -> got.add(v.getType() + " " + v.getCost()));
            chimeraOptionalCostValues(sa, true).forEach(v -> full.add(v.getType() + " " + v.getCost()));
            if (!full.equals(got)) {
                throw new IllegalStateException("Chimera optional cost check: " + sa.getHostCard() + " (" + sa + ") would get " + full + " but got " + got);
            }
        }
        return found;
    }

    private static List<OptionalCostValue> chimeraOptionalCostValues(final SpellAbility sa, final boolean chimeraFull) {
""")

sub(G + "GameAction.java",
    "    private static long chimeraPassesSkipped;\n",
    """    /**
     * Chimera, Dec 29 (speed only): judging {@code face}, a copy of {@code real} showing its other side, where the card
     * is now. False when a continuous effect applies to either of them there, or when either has a continuous effect
     * that works there or a static command: then the copy must be judged with every effect worked out for it.
     */
    public boolean chimeraNothingApplies(final Card face, final Card real) {
        for (final Card c : new Card[] { face, real }) {
            if (c.getLastKnownZone() == null || !c.getStaticCommandList().isEmpty()) {
                return false;
            }
            for (final StaticAbility stAb : Iterables.concat(c.getStaticAbilities(), c.getHiddenStaticAbilities())) {
                if (stAb.checkMode(StaticAbilityMode.Continuous) && (stAb.isCharacteristicDefining() || stAb.zonesCheck())) {
                    return false;
                }
            }
        }
        final ZoneType zone = real.getLastKnownZone().getZoneType();
        final CardCollection both = new CardCollection(face);
        for (final Card ca : ChimeraStacks.leadersOnly(() -> game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES))) {
            for (final StaticAbility stAb : Iterables.concat(ca.getStaticAbilities(), ca.getHiddenStaticAbilities())) {
                if (!stAb.checkConditions(StaticAbilityMode.Continuous)) {
                    continue;
                }
                // an effect that names its cards ("the exiled card") reaches them wherever they are
                if (!stAb.hasParam("AffectedDefined")
                        && !ZoneType.listValueOf(stAb.getParamOrDefault("AffectedZone", ZoneType.Battlefield.toString())).contains(zone)) {
                    continue;
                }
                final CardCollectionView affected = StaticAbilityContinuous.getAffectedCards(stAb, both);
                if (affected.contains(face) || affected.contains(real)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Keywords that change how a spell is paid for or what happens to it, and add no other way to cast it. */
    private static final Set<String> CHIMERA_NO_NEW_SPELL = com.google.common.collect.ImmutableSet.of(
            "Improvise", "Convoke", "Delve", "Cascade", "Storm", "Split second");
    private static final Set<String> CHIMERA_KEYWORD_ONLY_KEYS = com.google.common.collect.ImmutableSet.of(
            "Mode", "Affected", "AffectedZone", "EffectZone", "AddKeyword", "Description", "Secondary",
            "Condition", "IsPresent", "PresentCompare", "PresentZone", "CheckSVar", "SVarCompare");

    /** Could an effect that reaches this spell on the stack give it another way to be cast? */
    public boolean chimeraStackMayAddSpell(final Card onStack) {
        final CardCollection preList = new CardCollection(onStack);
        boolean plainOnly = true, asksForKeyword = false;
        for (final Card ca : Iterables.concat(ChimeraStacks.leadersOnly(() -> game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)), preList)) {
            for (final StaticAbility stAb : Iterables.concat(ca.getStaticAbilities(), ca.getHiddenStaticAbilities())) {
                if (!stAb.checkConditions(StaticAbilityMode.Continuous)
                        || !ZoneType.listValueOf(stAb.getParamOrDefault("AffectedZone", ZoneType.Battlefield.toString())).contains(ZoneType.Stack)) {
                    continue;
                }
                boolean plain = true;
                for (final String key : stAb.getMapParams().keySet()) {
                    plain &= CHIMERA_KEYWORD_ONLY_KEYS.contains(key);
                }
                for (final String keyword : stAb.getParamOrDefault("AddKeyword", "none").split(" & ")) {
                    plain &= CHIMERA_NO_NEW_SPELL.contains(keyword.trim());
                }
                if (plain) {
                    continue;
                }
                // an effect for spells "with" something could begin to apply once a plain one has
                asksForKeyword |= stAb.getParamOrDefault("Affected", "").toLowerCase(java.util.Locale.ROOT).contains("with");
                plainOnly &= !StaticAbilityContinuous.getAffectedCards(stAb, preList).contains(onStack);
            }
        }
        return !plainOnly || asksForKeyword;
    }

    private static long chimeraPassesSkipped;
""")

C = G + "staticability/StaticAbilityContinuous.java"
sub(C, "    public static void chimeraMemoBegin() { CHIMERA_MEMO.set(new java.util.HashMap<>()); }\n",
    """    public static void chimeraMemoBegin() { CHIMERA_MEMO.set(new ChimeraMemo()); }

    // Chimera, Dec 29 (speed only): the power/toughness layers change neither names, types, control nor what is in play,
    // so "Count$Valid Creature.Other+sharesNameWith+YouCtrl" has one answer per creature for the rest of the check.
    private static final class ChimeraMemo extends java.util.HashMap<String, CardCollection> {
        private static final long serialVersionUID = 1L;
        private final transient Map<String, Integer> amounts = new java.util.HashMap<>();
    }
    private static final java.util.regex.Pattern CHIMERA_COUNT = java.util.regex.Pattern.compile("Count\\\\$Valid ([A-Za-z.+!]+)(/Twice|/Times\\\\.\\\\d+|/Plus\\\\.\\\\d+)?");
    /** 0: not a count that can be shared, 1: one answer per player, 2: one answer per card asking. */
    private static final Map<String, Integer> CHIMERA_COUNT_KIND = new java.util.concurrent.ConcurrentHashMap<>();
    private static int chimeraCountKind(final String text) {
        final java.util.regex.Matcher m = CHIMERA_COUNT.matcher(text);
        if (!m.matches()) {
            return 0;
        }
        boolean perCard = false;
        final StringBuilder rest = new StringBuilder();
        for (final String word : m.group(1).split("(?=[.+])")) {
            final String w = word.replaceAll("^[.+]", "");
            if (w.equals("Other") || w.equals("sharesNameWith")) {
                perCard = true;
            } else if (w.contains("Self") || w.contains("Remembered") || w.contains("Source") || w.contains("Enchanted")) {
                return 0;
            } else {
                rest.append(rest.length() == 0 ? "" : rest.indexOf(".") < 0 ? "." : "+").append(w);
            }
        }
        return !forge.game.replacement.ReplacementHandler.chimeraSafeValid(rest.toString()) ? 0 : perCard ? 2 : 1;
    }
    private static int chimeraAmount(final Card asking, final String amount, final StaticAbility stAb, final boolean maxto) {
        final Map<String, CardCollection> memo = CHIMERA_MEMO.get();
        if (!(memo instanceof ChimeraMemo known) || amount.isEmpty() || !Character.isLetter(amount.charAt(0))) {
            return AbilityUtils.calculateAmount(asking, amount, stAb, maxto);
        }
        String text = amount.indexOf('$') > 0 ? amount : stAb.getSVar(amount);
        final int kind = text == null || text.isEmpty() ? 0 : CHIMERA_COUNT_KIND.computeIfAbsent(text, StaticAbilityContinuous::chimeraCountKind);
        if (kind == 0) {
            return AbilityUtils.calculateAmount(asking, amount, stAb, maxto);
        }
        text = AbilityUtils.applyAbilityTextChangeEffects(text, stAb);
        final String key = text + "|" + (kind == 2 ? "c" + asking.getId() : "p" + asking.getController().getId()) + "|" + maxto;
        final Integer had = known.amounts.get(key);
        if (had != null && !StaticAbilitySources.CHECK) {
            return had;
        }
        final int now = AbilityUtils.calculateAmount(asking, amount, stAb, maxto);
        if (had != null && had != now) {
            throw new IllegalStateException("Chimera shared count: " + stAb + " for " + asking + " is " + now + ", not " + had);
        }
        known.amounts.put(key, now);
        return now;
    }
""")
for a, b in [
    ("                setPower = AbilityUtils.calculateAmount(hostCard, setP, stAb);\n", "                setPower = chimeraAmount(hostCard, setP, stAb, false);\n"),
    ("                setToughness = AbilityUtils.calculateAmount(hostCard, setT, stAb);\n", "                setToughness = chimeraAmount(hostCard, setT, stAb, false);\n"),
    ("                powerBonus = AbilityUtils.calculateAmount(hostCard, addP, stAb, true);\n", "                powerBonus = chimeraAmount(hostCard, addP, stAb, true);\n"),
    ("                toughnessBonus = AbilityUtils.calculateAmount(hostCard, addT, stAb, true);\n", "                toughnessBonus = chimeraAmount(hostCard, addT, stAb, true);\n"),
    ("                        setPower = AbilityUtils.calculateAmount(affectedCard, setP, stAb, true);\n", "                        setPower = chimeraAmount(affectedCard, setP, stAb, true);\n"),
    ("                        setToughness = AbilityUtils.calculateAmount(affectedCard, setT, stAb, true);\n", "                        setToughness = chimeraAmount(affectedCard, setT, stAb, true);\n"),
    ("                    powerBonus = AbilityUtils.calculateAmount(affectedCard, addP, stAb, true);\n", "                    powerBonus = chimeraAmount(affectedCard, addP, stAb, true);\n"),
    ("                    toughnessBonus = AbilityUtils.calculateAmount(affectedCard, addT, stAb, true);\n", "                    toughnessBonus = chimeraAmount(affectedCard, addT, stAb, true);\n"),
]:
    sub(C, a, b)
print(f"{NAME}: applied")
