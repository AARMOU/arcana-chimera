#!/usr/bin/env python3
"""Speed only, the same decisions: AI work that upstream Forge added after 2.0.16 (Forge upgrade, Dec 19). Applied last.

Found by profiling the proof's four-player board (250 Cats, three AIs with Carnage Tyrant, Dreadmaw and Etali) on the
upgraded Forge: the longest wait went from 2.3 s on 2.0.16 to 6.8 s.

1. AssaultCombatPlan.next (new in Forge: the AI looping Aggravated Assault for extra combats) worked out which
   defender the attack logic would pick, building a whole attack plan with a board evaluation per opponent, before it
   looked for the Assault-like ability that the plan needs. On a board without one (nearly every game) that was a
   fifth of the AI's time. The ability is now looked for first; the defender is worked out only when there is one.
   Both are plain questions about the board, so the order changes no answer.
2. ComputerUtilCombat.predictExtraPoisonWithDamage (asked for every attacker by Forge's danger checks, which the new
   AI asks far more often) walked every permanent its controller has for "deals combat damage: poison" triggers: with
   250 Cats attacking, 62,500 cards per estimate. It now walks only the permanents that have triggers (the same list
   the combat heuristics already reuse, StaticAbilitySources.holdersIn); a card without triggers adds nothing.

Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

NAME = "patch_forge_upstream_ai_speed"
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
    ("forge-ai/src/main/java/forge/ai/simulation/AssaultCombatPlan.java",
     """        final GameEntity defender = attackingDefender(ai);
        final SpellAbility engine = defender == null ? null : engine(ai);
        if (engine == null || RunawayLoop.exceeded(engine, LIMIT)""",
     """        // Chimera (speed, same answer): the cheap look for an Assault-like ability first; the defender (a whole attack
        // plan) only when there is one
        final SpellAbility engine = engine(ai);
        final GameEntity defender = engine == null ? null : attackingDefender(ai);
        if (engine == null || defender == null || RunawayLoop.exceeded(engine, LIMIT)"""),
    ("forge-ai/src/main/java/forge/ai/ComputerUtilCombat.java",
     """        if (damageAfterRepl > 0) {
            for (Card c : attacker.getController().getCardsIn(ZoneType.Battlefield)) {
                for (Trigger t : c.getTriggers()) {""",
     """        if (damageAfterRepl > 0) {
            // Chimera (speed, same sum): only permanents with triggers can add poison here
            for (Card c : forge.game.staticability.StaticAbilitySources.holdersIn(attacker.getGame(), ZoneType.Battlefield, true)) {
                if (!attacker.getController().equals(c.getController())) {
                    continue;
                }
                for (Trigger t : c.getTriggers()) {"""),
    # AI combat source reuse (Goose, Dec 23; owner: on by default). The existing combat scope owns the lists and clears
    # them on resume. Turn off with -Dchimera.aiKeywordSources=false. Audit with -Dchimera.checkStatics=true.
    ("forge-game/src/main/java/forge/game/staticability/StaticAbilitySources.java",
     '    private static final class Scope {\n',
     '''    private static final boolean AI_KEYWORD_SOURCES =
            !"false".equalsIgnoreCase(System.getProperty("chimera.aiKeywordSources"));

    /** One controller's completed search, valid only within the existing read-only combat scope. */
    public static final class KeywordSources {
        private List<Card> cards;

        public List<Card> cards() { return cards; }

        // A positive answer may have short-circuited. Only a full pass can publish a list.
        public void complete(final List<Card> found) {
            if (cards == null) cards = Collections.unmodifiableList(found);
        }
    }

    public static KeywordSources keywordSources(final Player controller) {
        if (!AI_KEYWORD_SOURCES) return null;
        final Scope s = SCOPE.get();
        if (s == null || s.game != controller.getGame()) return null;
        // Never substitute a leader-only list in a read that could unpack real tokens.
        final boolean stacks = forge.game.ChimeraStacks.enabled();
        if (stacks && !forge.game.ChimeraStacks.isLeadersOnly()) {
            s.keywords = null;
            return null;
        }
        final long stamp = s.game.getTimestamp();
        if (s.keywords == null || s.keywordStamp != stamp || s.keywordStacks != stacks) {
            s.keywords = new java.util.IdentityHashMap<>();
            s.keywordStamp = stamp;
            s.keywordStacks = stacks;
        }
        return s.keywords.computeIfAbsent(controller, ignored -> new KeywordSources());
    }

    private static final class Scope {
        java.util.IdentityHashMap<Player, KeywordSources> keywords;
        long keywordStamp;
        boolean keywordStacks;
'''),
    ("forge-game/src/main/java/forge/game/staticability/StaticAbilitySources.java",
     '            s.inZone.clear();\n            SCOPE.set(s);',
     '            s.inZone.clear();\n            s.keywords = null;\n            SCOPE.set(s);'),
    ("forge-ai/src/main/java/forge/ai/ComputerUtilCombat.java",
     '    \tfinal Player controller = combatant.getController();\n    \tfor (Card c : controller.getCardsIn(ZoneType.Battlefield)) {\n',
     '''        final Player controller = combatant.getController();
        final forge.game.staticability.StaticAbilitySources.KeywordSources scope =
                forge.game.staticability.StaticAbilitySources.keywordSources(controller);
        final List<Card> known = scope == null ? null : scope.cards();
        final List<Card> found = scope != null && known == null ? new java.util.ArrayList<>() : null;
        // In audit mode use the original traversal and compare the source prefix as it is read.
        // Target checks and payment predictions must never run twice just to validate a search.
        final boolean audit = known != null && forge.game.staticability.StaticAbilitySources.CHECK;
        final Iterable<Card> sources = known != null && !audit ? known : controller.getCardsIn(ZoneType.Battlefield);
        int checked = 0;
        for (Card c : sources) {
            boolean seen = false;
'''),
    ("forge-ai/src/main/java/forge/ai/ComputerUtilCombat.java",
     '\t            // keyword match first, canPayCost last\n',
     '''                // Record once per source, before matching the requested keyword or a specific target.
                // Keep every ability check below live, including self, combat status and available mana.
                if (!seen) {
                    if (found != null) found.add(c);
                    if (audit && (checked >= known.size() || known.get(checked++) != c)) {
                        throw new IllegalStateException("Chimera combat keyword source identity or order changed");
                    }
                    seen = true;
                }
                // keyword match first, canPayCost last
'''),
    ("forge-ai/src/main/java/forge/ai/ComputerUtilCombat.java",
     '\t            if (ComputerUtilCost.canPayCost(ability, controller, false)) {\n\t                return true;\n\t            }\n\t        }\n    \t}\n\n        return false;\n',
     '''                if (ComputerUtilCost.canPayCost(ability, controller, false)) {
                    return true;
                }
            }
        }
        if (audit && checked != known.size()) {
            throw new IllegalStateException("Chimera combat keyword source count changed");
        }
        if (found != null) scope.complete(found);
        return false;
'''),
]

for path, old, new in PATCHES:
    sub(path, old, new)
print(f"{NAME}: {len(PATCHES)} changes, 0 new file(s)")
