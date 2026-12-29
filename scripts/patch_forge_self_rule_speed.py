#!/usr/bin/env python3
"""AI combat plans against a board full of protection (owner, Dec 29). Applied after patch_forge_board_look_speed.py.

Owner's game: Rebbec, Architect of Ascension gives each artifact protection from each mana value among your artifacts, so
about 100 artifacts each carried a "can't be blocked by" and a "prevent damage to this" rule for every mana value and
every copy of Rebbec. An AI plans how it would block before attacks and many other choices, and each "can this block
that?" and "how much damage would this deal?" tested every one of those rules on the wrong card: 47 s and 105 s on the
owner's phone, 101 s for one plan on that board rebuilt (ArtifactBoardProbe). Speed only; every answer is the same:

- A rule whose filter is exactly "Card.Self", "Creature.Self" or "Permanent.Self" never matches another card, so that is
  answered by comparing the two cards instead of testing the filter.
- While an AI decides (StaticAbilitySources' scope; nothing in the game changes), the cards whose "can't be blocked by"
  or "prevent damage" rules are all about themselves are noted once, and skipped when another card is asked about.
- The AI's whole prediction of the next combats runs in that scope, not only its assignment of blockers.
- Within one blocking plan, "can this creature block that attacker?" is worked out once per pair instead of in each of the
  plan's phases. Not for a rule that has a condition or mentions blocking when the plan is for the real combat, as
  assigning blocks could change its answer.
- Limits on how many can block are read from the cards that have such a rule.
- Damage effects test whom the damage hits before what deals it (both must match, neither changes anything).

-Dchimera.checkStatics=true works out every shortcut the slow way too and stops on any difference.
Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

NAME = "patch_forge_self_rule_speed"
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


sub(G + "CardTraitBase.java",
    """        boolean result = hasParam("Invert" + param);
        if (hasParam(param) && !matchesValid(o, getParam(param).split(","), srcCard)) {
""",
    """        // Chimera, Dec 29 (speed only): see patch_forge_self_rule_speed.py
        if (o instanceof Card asked && srcCard != null && asked != srcCard && chimeraSelfOnly(param) && !asked.equals(srcCard)) {
            if (forge.game.staticability.StaticAbilitySources.CHECK && matchesValid(o, getParam(param).split(","), srcCard)) {
                throw new IllegalStateException("Chimera self rule: " + this + " matches " + asked);
            }
            return hasParam("Invert" + param);
        }
        boolean result = hasParam("Invert" + param);
        if (hasParam(param) && !matchesValid(o, getParam(param).split(","), srcCard)) {
""")
sub(G + "CardTraitBase.java",
    "    public boolean matchesValidParam(String param, final Object o) {\n",
    """    /** This filter can only ever match the card the rule is on. */
    public final boolean chimeraSelfOnly(final String param) {
        final String valid = getParam(param);
        return valid != null && valid.length() <= 14
                && ("Card.Self".equals(valid) || "Creature.Self".equals(valid) || "Permanent.Self".equals(valid));
    }

    public boolean matchesValidParam(String param, final Object o) {
""")

S = G + "staticability/StaticAbilitySources.java"
sub(S, "        List<Card> holders, replacementHolders;\n",
    "        List<Card> holders, replacementHolders;\n        List<Card> blockRules; java.util.Set<Card> selfPreventers;   // Dec 29, patch_forge_self_rule_speed.py\n")
sub(S, "            s.holders = s.replacementHolders = null;\n", "            s.holders = s.replacementHolders = null;\n            s.blockRules = null; s.selfPreventers = null;\n")
sub(S, "    /** Start reusing static sources for this game on this thread (nestable; pair with {@link #end}). */\n",
    """    /**
     * Chimera, Dec 29 (speed only): the cards with a "can't be blocked by" rule that could be about another card than the
     * one it is on ({@link #cardsWithMode} for CantBlockBy, less those whose every such rule names only itself as the
     * attacker; the caller looks at the attacker's own rules anyway). Outside a scope: every source, as before.
     */
    public static Iterable<Card> blockRules(final Game game) {
        final List<Card> all = cardsWithMode(game, StaticAbilityMode.CantBlockBy);
        final Scope s = SCOPE.get();
        if (all == null || s == null) {
            return sources(game, StaticAbilityMode.CantBlockBy);
        }
        if (s.blockRules == null) {
            s.blockRules = new ArrayList<>();
            for (final Card ca : all) {
                for (final StaticAbility stAb : ca.getStaticAbilities()) {
                    if (stAb.checkMode(StaticAbilityMode.CantBlockBy) && !stAb.chimeraSelfOnly("ValidAttacker")) {
                        s.blockRules.add(ca);
                        break;
                    }
                }
            }
        }
        return s.blockRules;
    }

    /** In a scope, the cards whose damage prevention rules are all about damage to themselves; null outside one. */
    public static java.util.Set<Card> selfPreventers(final Game game) {
        final Scope s = SCOPE.get();
        if (s == null || s.game != game) {
            return null;
        }
        if (s.selfPreventers == null) {
            s.selfPreventers = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (final Card ca : replacementHolders(game)) {
                boolean own = true;
                for (final forge.game.replacement.ReplacementEffect re : ca.getReplacementEffects()) {
                    if (re.getMode().equals(forge.game.replacement.ReplacementType.DamageDone) && !re.chimeraSelfOnly("ValidTarget")) {
                        own = false;
                        break;
                    }
                }
                if (own) {
                    s.selfPreventers.add(ca);
                }
            }
        }
        return s.selfPreventers;
    }

    /** Start reusing static sources for this game on this thread (nestable; pair with {@link #end}). */
""")

B = G + "staticability/StaticAbilityCantAttackBlock.java"
sub(B, """    public static boolean cantBlockBy(final Card attacker, final Card blocker) {
        // add attacker and blocker first in case of LKI
""", """    public static boolean cantBlockBy(final Card attacker, final Card blocker) {
        final boolean found = chimeraCantBlockBy(attacker, blocker, StaticAbilitySources.blockRules(attacker.getGame()));
        if (StaticAbilitySources.CHECK && found != chimeraCantBlockBy(attacker, blocker,
                StaticAbilitySources.sources(attacker.getGame(), StaticAbilityMode.CantBlockBy))) {
            throw new IllegalStateException("Chimera block rules: " + blocker + " blocking " + attacker + ": not " + found);
        }
        return found;
    }
    private static boolean chimeraCantBlockBy(final Card attacker, final Card blocker, final Iterable<Card> chimeraSources) {
        // add attacker and blocker first in case of LKI
""")
sub(B, "        list.addAll(StaticAbilitySources.sources(attacker.getGame(), StaticAbilityMode.CantBlockBy));   // Chimera: reused while the AI decides combat\n",
    "        list.addAll(chimeraSources);   // Chimera: reused while the AI decides combat\n")

E = G + "GameEntity.java"
sub(E, """        for (final Card ca : forge.game.staticability.StaticAbilitySources.replacementHolders(getGame())) {
            for (final ReplacementEffect re : ca.getReplacementEffects()) {
                if (!re.getMode().equals(ReplacementType.DamageDone) ||
""", """        final java.util.Set<Card> chimeraOwnOnly = forge.game.staticability.StaticAbilitySources.selfPreventers(getGame());
        for (final Card ca : forge.game.staticability.StaticAbilitySources.replacementHolders(getGame())) {
            if (chimeraOwnOnly != null && chimeraOwnOnly.contains(ca) && !ca.equals(this)) {
                continue;   // Chimera, Dec 29 (speed only): its rules are about damage to itself
            }
            for (final ReplacementEffect re : ca.getReplacementEffects()) {
                if (!re.getMode().equals(ReplacementType.DamageDone) ||
""")

sub(G + "replacement/ReplaceDamage.java",
    """        if (!matchesValidParam("ValidSource", runParams.get(AbilityKey.DamageSource))) {
            return false;
        }
        if (!matchesValidParam("ValidTarget", runParams.get(AbilityKey.Affected))) {
            return false;
        }
""", """        // Chimera, Dec 29 (speed only): the damaged one first, as protection's rules are about damage to one card
        if (!matchesValidParam("ValidTarget", runParams.get(AbilityKey.Affected))) {
            return false;
        }
        if (!matchesValidParam("ValidSource", runParams.get(AbilityKey.DamageSource))) {
            return false;
        }
""")

U = "forge-ai/src/main/java/forge/ai/ComputerUtil.java"
sub(U, """    public static int predictNextCombatsDanger(Player ai, final List<Player> opps) {
        if (ai.cantLose()) {
""", """    public static int predictNextCombatsDanger(Player ai, final List<Player> opps) {
        // Chimera, Dec 29 (speed only): a prediction changes nothing, so its sources are gathered once
        forge.game.staticability.StaticAbilitySources.begin(ai.getGame());
        try {
            return chimeraNextCombatsDanger(ai, opps);
        } finally {
            forge.game.staticability.StaticAbilitySources.end(ai.getGame());
        }
    }
    private static int chimeraNextCombatsDanger(Player ai, final List<Player> opps) {
        if (ai.cantLose()) {
""")
sub(U, """    public static int predictNextCombatsRemainingLife(Player ai, boolean serious, boolean checkDiff, int payment, final CardCollection excludedBlockers, final List<Player> opps) {
        // life won't change
""", """    public static int predictNextCombatsRemainingLife(Player ai, boolean serious, boolean checkDiff, int payment, final CardCollection excludedBlockers, final List<Player> opps) {
        forge.game.staticability.StaticAbilitySources.begin(ai.getGame());   // Chimera, Dec 29, as above
        try {
            return chimeraNextCombatsRemainingLife(ai, serious, checkDiff, payment, excludedBlockers, opps);
        } finally {
            forge.game.staticability.StaticAbilitySources.end(ai.getGame());
        }
    }
    private static int chimeraNextCombatsRemainingLife(Player ai, boolean serious, boolean checkDiff, int payment, final CardCollection excludedBlockers, final List<Player> opps) {
        // life won't change
""")

C = G + "combat/CombatUtil.java"
sub(C, """        private Boolean noLures;
        private static final boolean AUDIT""", """        private Boolean noLures;
        // Chimera, Dec 29 (speed only): attacker -> blocker (null: "can't be blocked") -> StaticAbilityCantAttackBlock.cantBlockBy
        private final java.util.IdentityHashMap<Card, java.util.IdentityHashMap<Card, Boolean>> cantBlockBy = new java.util.IdentityHashMap<>();
        private final java.util.IdentityHashMap<Card, Boolean> steady = new java.util.IdentityHashMap<>();

        /** Could assigning blockers in the real combat change whether this attacker can be blocked by something? */
        private boolean steady(final Card attacker) {
            if (game.getCombat() != combat) {
                return true;   // a prediction: nothing the rules look at changes
            }
            for (final StaticAbility st : attacker.getStaticAbilities()) {
                if (!steadyRule(st)) return false;
            }
            for (final Card ca : forge.game.staticability.StaticAbilitySources.blockRules(game)) {
                for (final StaticAbility st : ca.getStaticAbilities()) {
                    if (!steadyRule(st)) return false;
                }
            }
            return true;
        }

        private static boolean steadyRule(final StaticAbility st) {
            if (!st.checkMode(forge.game.staticability.StaticAbilityMode.CantBlockBy)) return true;
            for (final java.util.Map.Entry<String, String> e : st.getMapParams().entrySet()) {
                switch (e.getKey()) {
                case "Mode": case "Description": case "Secondary": case "EffectZone":
                    break;
                case "ValidAttacker": case "ValidBlocker": case "ValidDefender":
                    if (e.getValue().toLowerCase(java.util.Locale.ROOT).contains("block")) return false;
                    break;
                default:
                    return false;
                }
            }
            return true;
        }

        private boolean cantBlockBy(final Card attacker, final Card blocker) {
            if (attacker.getGame() != game || game.getTimestamp() != stamp || !steady.computeIfAbsent(attacker, this::steady)) {
                return StaticAbilityCantAttackBlock.cantBlockBy(attacker, blocker);
            }
            final java.util.IdentityHashMap<Card, Boolean> known = cantBlockBy.computeIfAbsent(attacker, a -> new java.util.IdentityHashMap<>());
            final Boolean had = known.get(blocker);
            if (had != null && !AUDIT) {
                return had;
            }
            final boolean now = StaticAbilityCantAttackBlock.cantBlockBy(attacker, blocker);
            if (had != null && had != now) {
                throw new AssertionError("Chimera block plan: " + blocker + " blocking " + attacker + " changed to " + now);
            }
            known.put(blocker, now);
            return now;
        }
        private static final boolean AUDIT""")
sub(C, """        if (!canBeBlocked(attacker, combat, blocker.getController())) {
            return false;
        }
        if (combat != null && combat.isBlocking(blocker, attacker)) {""", """        if (!canBeBlocked(attacker, combat, blocker.getController(), search)) {
            return false;
        }
        if (combat != null && combat.isBlocking(blocker, attacker)) {""")
sub(C, """        return canBlock(attacker, blocker);
    }

    // can the blocker block the attacker?
""", """        if (search != null) {
            return blocker.isCreature() && canBlock(blocker, false) && !search.cantBlockBy(attacker, blocker);
        }
        return canBlock(attacker, blocker);
    }

    // can the blocker block the attacker?
""")
sub(C, """    public static boolean canBeBlocked(final Card attacker, final Combat combat, Player defendingPlayer) {
""", """    public static boolean canBeBlocked(final Card attacker, final Combat combat, Player defendingPlayer) {
        return canBeBlocked(attacker, combat, defendingPlayer, null);
    }
    private static boolean canBeBlocked(final Card attacker, final Combat combat, Player defendingPlayer, final BlockSearch search) {
""")
sub(C, """        if (StaticAbilityCantAttackBlock.cantBlockBy(attacker, null)) {
            return false;
        }

        return true;
    }

    /**
     * canBlockAtLeastOne.
""", """        if (search != null ? search.cantBlockBy(attacker, null) : StaticAbilityCantAttackBlock.cantBlockBy(attacker, null)) {
            return false;
        }

        return true;
    }

    /**
     * canBlockAtLeastOne.
""")
sub(B, """        for (final Card ca : StaticAbilitySources.holders(game)) {
            for (final StaticAbility stAb : ca.getStaticAbilities()) {
                if (!stAb.checkConditions(StaticAbilityMode.MinMaxBlocker)) {
""", """        for (final Card ca : StaticAbilitySources.sources(game, StaticAbilityMode.MinMaxBlocker)) {
            for (final StaticAbility stAb : ca.getStaticAbilities()) {
                if (!stAb.checkConditions(StaticAbilityMode.MinMaxBlocker)) {
""")
sub(G + "staticability/StaticAbilityBlockRestrict.java", """        for (final Card ca : forge.game.staticability.StaticAbilitySources.holders(game)) {
            for (final StaticAbility stAb : ca.getStaticAbilities()) {
                if (!stAb.checkConditions(StaticAbilityMode.BlockRestrict)) {
""", """        for (final Card ca : forge.game.staticability.StaticAbilitySources.sources(game, StaticAbilityMode.BlockRestrict)) {
            for (final StaticAbility stAb : ca.getStaticAbilities()) {
                if (!stAb.checkConditions(StaticAbilityMode.BlockRestrict)) {
""")
print(f"{NAME}: applied")
