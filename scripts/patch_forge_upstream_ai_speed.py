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
]

for path, old, new in PATCHES:
    sub(path, old, new)
print(f"{NAME}: {len(PATCHES)} changes, 0 new file(s)")
