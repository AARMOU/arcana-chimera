#!/usr/bin/env python3
"""Owner, Dec 29 (AI waits of 7 to 9 s with an ordinary board): half of them was one question, "is it worth giving all my
creatures +X/+X?" (Compy Swarm's and Ayula's kind of ability). For each creature Forge plans a whole attack, and each of
those works out, creature by creature, how the opponents' next attacks go when the ones so far don't block. That answer
depends only on which creatures are left to block, so while the AI is only thinking (deciding an attack, or judging one
such ability) it is kept. -Dchimera.checkStatics=true works out each one again and stops on a difference.

Fail-closed: every anchor must match exactly once.
Usage: patch_forge_same_thought.py FORGE_DIR
"""
import sys
from pathlib import Path

NAME = "patch_forge_same_thought"
root = Path(sys.argv[1] if len(sys.argv) > 1 else "third_party/forge")
AI = "forge-ai/src/main/java/forge/ai/"


def sub(path, old, new):
    p = root / path
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(old) != 1:
        sys.exit(f"{NAME}: {path}: expected 1 match, found {s.count(old)}:\n{old[:160]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


S = "forge-game/src/main/java/forge/game/staticability/StaticAbilitySources.java"
sub(S, "        int depth = 1;\n        Scope(final Game game) { this.game = game; }\n",
    "        int thinking; java.util.HashMap<List<Object>, Object> thoughts; java.util.IdentityHashMap<Card, Object> abilities;   // Dec 29, patch_forge_same_thought.py\n"
    "        int depth = 1;\n        Scope(final Game game) { this.game = game; }\n")
sub(S, "    /** Leave the scope for code that may change the game (an AI rollout); returns what {@link #resume} restores. */\n",
    """    /**
     * Chimera, Dec 29 (speed only): {@link #begin} for a stretch in which the AI only thinks: nothing in the game changes,
     * though copies of creatures ("what if it were 2/2 bigger") are made and thrown away. Pair with {@link #endThinking}.
     */
    public static void beginThinking(final Game game) {
        begin(game);
        final Scope s = SCOPE.get();
        if (s.game == game && s.thinking++ == 0) {
            s.thoughts = new java.util.HashMap<>();
        }
    }

    public static void endThinking(final Game game) {
        final Scope s = SCOPE.get();
        if (s != null && s.game == game && --s.thinking == 0) {
            s.thoughts = null;
            s.abilities = null;
        }
        end(game);
    }

    /**
     * {@link Card#getAllSpellAbilities}, which gathers the list anew each time, kept for the permanents in play while the
     * AI only thinks: a combat prediction reads every list for every pair of creatures ("could it gain first strike?").
     */
    @SuppressWarnings("unchecked")
    public static Iterable<forge.game.spellability.SpellAbility> allAbilities(final Card c) {
        final Scope s = SCOPE.get();
        if (s == null || s.thoughts == null || s.game != c.getGame()) {
            return c.getAllSpellAbilities();
        }
        if (s.abilities == null) {
            s.abilities = new java.util.IdentityHashMap<>();
            for (final Card in : s.game.getCardsIn(ZoneType.Battlefield)) {
                s.abilities.put(in, s);   // not asked for yet
            }
        }
        final Object had = s.abilities.get(c);
        if (had == null) {
            return c.getAllSpellAbilities();   // a copy made for a "what if"
        }
        if (had == s) {
            final Iterable<forge.game.spellability.SpellAbility> all = c.getAllSpellAbilities();
            s.abilities.put(c, all);
            return all;
        }
        if (CHECK && !com.google.common.collect.Iterables.elementsEqual((Iterable<forge.game.spellability.SpellAbility>) had, c.getAllSpellAbilities())) {
            throw new IllegalStateException("Chimera kept abilities went stale: " + c);
        }
        return (Iterable<forge.game.spellability.SpellAbility>) had;
    }

    /** The answer to a question about the game, worked out once in such a stretch ({@code about}: all it depends on). */
    @SuppressWarnings("unchecked")
    public static <T> T thought(final Game game, final List<Object> about, final java.util.function.Supplier<T> work) {
        final Scope s = SCOPE.get();
        if (s == null || s.game != game || s.thoughts == null) {
            return work.get();
        }
        final List<Object> key = new ArrayList<>(about);
        key.add(forge.game.ChimeraStacks.isLeadersOnly());
        key.add(combatNow(game));
        int tapped = 1;
        for (final Card c : game.getCardsIn(ZoneType.Battlefield)) {
            tapped = tapped * 31 + (c.isTapped() ? c.getId() : 0);
        }
        key.add(tapped);
        T had = (T) s.thoughts.get(key);
        if (had == null) {
            had = CHECK ? sameLuck(work) : work.get();
            if (s.thoughts != null) {
                s.thoughts.put(key, had);
            }
        } else if (CHECK && !had.equals(sameLuck(work))) {
            throw new IllegalStateException("Chimera kept thought went stale: " + about + ": " + had);
        }
        return had;
    }

    /** Checking only: a block can hang on a dice roll, so both answers get the same rolls. */
    private static <T> T sameLuck(final java.util.function.Supplier<T> work) {
        final java.util.Random before = forge.util.MyRandom.getRandom();
        forge.util.MyRandom.setRandom(new java.util.Random(29));
        try {
            return work.get();
        } finally {
            forge.util.MyRandom.setRandom(before);
        }
    }

    /** Leave the scope for code that may change the game (an AI rollout); returns what {@link #resume} restores. */
""")
sub(AI + "ComputerUtil.java",
    "            return chimeraNextCombatsRemainingLife(ai, serious, checkDiff, payment, excludedBlockers, opps);\n",
    """            final List<Object> about = new ArrayList<>();
            about.add(ai);
            about.add(serious);
            about.add(checkDiff);
            about.add(payment);
            about.add(new ArrayList<Object>(opps));
            for (final Card c : ai.getCreaturesInPlay()) {
                if (excludedBlockers == null || !excludedBlockers.contains(c)) {
                    about.add(c.getId());
                }
            }
            return forge.game.staticability.StaticAbilitySources.thought(ai.getGame(), about,
                    () -> chimeraNextCombatsRemainingLife(ai, serious, checkDiff, payment, excludedBlockers, opps));
""")
# the two predictions themselves and a block being decided only think as well
for old in ("        forge.game.staticability.StaticAbilitySources.begin(ai.getGame());   // Chimera, Dec 29, as above\n        try {\n            final List<Object> about",
            "        forge.game.staticability.StaticAbilitySources.begin(ai.getGame());\n        try {\n            return chimeraNextCombatsDanger("):
    sub(AI + "ComputerUtil.java", old, old.replace("begin(", "beginThinking("))
p = root / AI / "ComputerUtil.java"
s = p.read_text(encoding="utf-8")
end = "forge.game.staticability.StaticAbilitySources.end(ai.getGame());"
if end in s:
    if s.count(end) != 2:
        sys.exit(f"{NAME}: ComputerUtil.java: expected 2 scope ends")
    p.write_text(s.replace(end, end.replace(".end(", ".endThinking(")), encoding="utf-8")
C = root / AI / "ComputerUtilCombat.java"
s = C.read_text(encoding="utf-8")
if "StaticAbilitySources.allAbilities(" not in s:
    for old, times in (("(SpellAbility ability : blocker.getAllSpellAbilities())", 2), ("(SpellAbility ability : attacker.getAllSpellAbilities())", 2),
                       ("(SpellAbility ability : c.getAllSpellAbilities())", 1)):
        if s.count(old) != times:
            sys.exit(f"{NAME}: ComputerUtilCombat.java: expected {times} of {old}, found {s.count(old)}")
        who = old.split(" : ")[1].split(".")[0]
        s = s.replace(old, f"(SpellAbility ability : forge.game.staticability.StaticAbilitySources.allAbilities({who}))")
    C.write_text(s, encoding="utf-8")
A = AI + "AiAttackController.java"
sub(A, "        forge.game.staticability.StaticAbilitySources.begin(g);\n        try {\n            return declareAttackersScoped(combat);\n        } finally {\n            forge.game.staticability.StaticAbilitySources.end(g);\n",
    "        forge.game.staticability.StaticAbilitySources.beginThinking(g);\n        try {\n            return declareAttackersScoped(combat);\n        } finally {\n            forge.game.staticability.StaticAbilitySources.endThinking(g);\n")
sub(AI + "ability/PumpAllAi.java", """        boolean result = ai.getCreaturesInPlay().anyMatch(c -> c.isValid(valid, source.getController(), source, sa)
                && ComputerUtilCard.shouldPumpCard(ai, sa, c, defense, power, keywords));
""", """        boolean result;
        forge.game.staticability.StaticAbilitySources.beginThinking(game);   // Chimera, Dec 29 (speed only)
        try {
            result = ai.getCreaturesInPlay().anyMatch(c -> c.isValid(valid, source.getController(), source, sa)
                    && ComputerUtilCard.shouldPumpCard(ai, sa, c, defense, power, keywords));
        } finally {
            forge.game.staticability.StaticAbilitySources.endThinking(game);
        }
""")
sub(AI + "ability/PumpAiBase.java",
    "        list = CardLists.filter(list, c -> ComputerUtilCard.shouldPumpCard(ai, sa, c, defense, attack, keywords, immediately));\n",
    """        forge.game.staticability.StaticAbilitySources.beginThinking(ai.getGame());   // Chimera, Dec 29 (speed only)
        try {
            list = CardLists.filter(list, c -> ComputerUtilCard.shouldPumpCard(ai, sa, c, defense, attack, keywords, immediately));
        } finally {
            forge.game.staticability.StaticAbilitySources.endThinking(ai.getGame());
        }
""")
print(f"{NAME}: ok")
