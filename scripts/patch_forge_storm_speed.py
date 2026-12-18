#!/usr/bin/env python3
"""Forge engine speed-ups for token and trigger storms; the game plays exactly as before (owner, Dec 9).

Build 154 froze for 46 minutes in the owner's end step: several Ocelot Pride copies with the city's blessing and
Anointed Procession out make, by the rules, 3x the tokens per trigger (2 -> 12 -> 42 -> 132 -> 402 -> 1,212 ->
3,642 -> 10,932). StormProbe puts that board on the table: at the phone's 512 MB, 3,642 tokens ran Forge out of
memory and its game thread died; 1,212 took 11 s on a desktop CPU.

1. ReplacementHandler.run: one pass over every card for all five replacement layers first; if it finds nothing (the
   usual case), no layer would have, so the five per-layer passes are skipped. For a permanent entering the
   battlefield each pass recomputed every static ability twice ("what would it look like there", CR 614.12), so a
   token cost ten whole-game static checks; now two.
2. Devotion: the cards' devotion modifiers are gathered once per static check, not once per player.
3. Cleanup (CR 514.2): "damage isn't removed" abilities are gathered once per cleanup, not once per permanent.
4. Card.getHiddenStaticAbilities: no new list for the (almost every) card that has none.
5. Undo: no snapshots while 500+ permanents are on the battlefield (each one walked the whole game: seconds and
   ~45 KB per token at every prompt). Undo says "Too many permanents to record (500+)" and comes back by itself.
   The AI's take-back safety net skips its snapshot there too and uses its existing no-snapshot fallback.

1-4 only change how often the same checks run, never their order or their answers; Forge's rules tests
(GameSimulationTest, ReplacementHandlerTest, forge.game.*, gamesimulationtests) pass unchanged, and StormProbe
gives the same board before and after. Result at 512 MB: 1,212 tokens 11 s -> 5 s; 3,642 tokens: out of memory
-> finishes (32 s on a desktop CPU).

Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

forge = Path(sys.argv[1] if len(sys.argv) > 1 else "third_party/forge")


def sub(path, old, new, count=1):
    p = forge / path
    s = p.read_text(encoding="utf-8")
    if new in s:
        return  # already applied
    n = s.count(old)
    if n != count:
        sys.exit(f"patch_forge_storm_speed: {path}: expected {count} match(es), found {n}:\n{old[:160]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


PATCHES = [
    ('forge-game/src/main/java/forge/game/GameAction.java',
     '                // dependent on or independent of one or more other effects that have not yet been applied.\n            }\n            staticAbilities.addAll(toAdd);\n            for (Player p : game.getPlayers()) {\n                p.afterStaticAbilityLayer(layer);\n            }\n        }\n',
     '                // dependent on or independent of one or more other effects that have not yet been applied.\n            }\n            staticAbilities.addAll(toAdd);\n            final List<StaticAbility> devotionSources = layer == StaticAbilityLayer.TEXT\n                    ? forge.game.staticability.StaticAbilityDevotion.devotionSources(game) : null;\n            for (Player p : game.getPlayers()) {\n                p.afterStaticAbilityLayer(layer, devotionSources);\n            }\n        }\n'),
    ('forge-game/src/main/java/forge/game/card/Card.java',
     '    }\n\n    public final FCollectionView<StaticAbility> getHiddenStaticAbilities() {\n        FCollection<StaticAbility> result = new FCollection<>();\n        if (this.isInPlay() && this.isSuspected()) {\n            result.add(suspectedStatic);',
     '    }\n\n    public final FCollectionView<StaticAbility> getHiddenStaticAbilities() {\n        // Chimera (speed): most cards have neither; this runs for every card on every static ability check\n        if (this.counterTypeKeywordStatic.isEmpty() && !(this.isInPlay() && this.isSuspected())) {\n            return FCollection.getEmpty();\n        }\n        FCollection<StaticAbility> result = new FCollection<>();\n        if (this.isInPlay() && this.isSuspected()) {\n            result.add(suspectedStatic);'),
    ('forge-game/src/main/java/forge/game/phase/PhaseHandler.java',
     '                    }\n\n                    // CR 514.2\n                    for (final Card c : game.getCardsIncludePhasingIn(ZoneType.Battlefield)) {\n                        if (!StaticAbilityNoCleanupDamage.damageNotRemoved(c)) {\n                            c.setDamage(0);\n                        }\n                        c.setHasBeenDealtDeathtouchDamage(false);',
     '                    }\n\n                    // CR 514.2\n                    final java.util.List<forge.game.staticability.StaticAbility> noCleanup =\n                            forge.game.staticability.StaticAbilitySources.withMode(game, forge.game.staticability.StaticAbilityMode.NoCleanupDamage);\n                    for (final Card c : game.getCardsIncludePhasingIn(ZoneType.Battlefield)) {\n                        if (!StaticAbilityNoCleanupDamage.damageNotRemoved(c, noCleanup)) {\n                            c.setDamage(0);\n                        }\n                        c.setHasBeenDealtDeathtouchDamage(false);'),
    ('forge-game/src/main/java/forge/game/player/Player.java',
     '        devotionMod = StaticAbilityDevotion.getDevotionMod(this);\n    }\n\n    public void triggerElementalBend(TriggerType type) {\n        elementalBendThisTurn.add(type);\n',
     '        devotionMod = StaticAbilityDevotion.getDevotionMod(this);\n    }\n\n    /** Chimera (speed): the same, with the devotion sources gathered once for all players. */\n    public void afterStaticAbilityLayer(StaticAbilityLayer layer, java.util.List<forge.game.staticability.StaticAbility> devotionSources) {\n        if (layer != StaticAbilityLayer.TEXT) {\n            return;\n        }\n        devotionMod = StaticAbilityDevotion.getDevotionMod(this, devotionSources);\n    }\n\n    public void triggerElementalBend(TriggerType type) {\n        elementalBendThisTurn.add(type);\n'),
    ('forge-game/src/main/java/forge/game/replacement/ReplacementHandler.java',
     '            decider = ((Card) affected).getController();\n        }\n\n        // try out all layer\n        for (ReplacementLayer layer : ReplacementLayer.values()) {\n            ReplacementResult res = run(event, runParams, layer, decider);',
     '            decider = ((Card) affected).getController();\n        }\n\n        // Chimera (speed, same result): one pass over every card for all layers first. Each layer below finds the\n        // effects of the survey that belong to it, so when the survey finds none, every layer would have found none\n        // and nothing would have changed. For a creature entering the battlefield that saves four of the five\n        // "what would it look like there" static recomputations, which dominated token storms.\n        // A replacement-caused ETB keeps the old path (it reuses the cause\'s own choice list per layer).\n        if (runParams.get(AbilityKey.ReplacementEffect) == null\n                && getReplacementList(event, runParams, null).isEmpty()) {\n            return ReplacementResult.NotReplaced;\n        }\n\n        // try out all layer\n        for (ReplacementLayer layer : ReplacementLayer.values()) {\n            ReplacementResult res = run(event, runParams, layer, decider);'),
    ('forge-game/src/main/java/forge/game/staticability/StaticAbilityDevotion.java',
     '\npublic class StaticAbilityDevotion {\n\n    public static int getDevotionMod(final Player player) {\n        int i = 0;\n        final Game game = player.getGame();',
     '\npublic class StaticAbilityDevotion {\n\n    /**\n     * Chimera (speed): the static abilities that could be devotion modifiers, gathered once per static ability check\n     * for all players (it used to walk every card once per player). Same cards, same order as getDevotionMod.\n     */\n    public static java.util.List<StaticAbility> devotionSources(final Game game) {\n        return StaticAbilitySources.withMode(game, StaticAbilityMode.Devotion);\n    }\n\n    public static int getDevotionMod(final Player player, final java.util.List<StaticAbility> sources) {\n        int i = 0;\n        for (final StaticAbility stAb : sources) {\n            if (!stAb.checkConditions(StaticAbilityMode.Devotion)) {\n                continue;\n            }\n            if (!stAb.matchesValidParam("ValidPlayer", player)) {\n                continue;\n            }\n            i += Integer.parseInt(stAb.getParamOrDefault("Value", "1"));\n        }\n        return i;\n    }\n\n    public static int getDevotionMod(final Player player) {\n        int i = 0;\n        final Game game = player.getGame();'),
    ('forge-game/src/main/java/forge/game/staticability/StaticAbilityNoCleanupDamage.java',
     '        return false;\n    }\n\n    static public boolean damageNotRemovedApplies(StaticAbility stAb, Card card) {\n        if (!stAb.matchesValidParam("ValidCard", card)) {\n            return false;',
     '        return false;\n    }\n\n    /** Chimera (speed): the same check against sources gathered once for the whole cleanup step. */\n    static public boolean damageNotRemoved(Card card, java.util.List<StaticAbility> sources) {\n        for (final StaticAbility stAb : sources) {\n            if (!stAb.checkConditions(StaticAbilityMode.NoCleanupDamage)) {\n                continue;\n            }\n            if (damageNotRemovedApplies(stAb, card)) {\n                return true;\n            }\n        }\n        return false;\n    }\n\n    static public boolean damageNotRemovedApplies(StaticAbility stAb, Card card) {\n        if (!stAb.matchesValidParam("ValidCard", card)) {\n            return false;'),
    ('forge-game/src/main/java/forge/game/undo/UndoManager.java',
     "    public static final int UNDOS_PER_PHASE = 2;\n    /** OFF: nothing is recorded (no cost). SINGLE_STEP: one undo, then act again. FREE: chain back until a barrier. */\n    public enum Mode { OFF, SINGLE_STEP, FREE }\n    public static final boolean OWN_TURN_ONLY = true; // Chimera: no snapshots on the opponents' turns (owner, Dec 6)\n    private record Entry(GameMemento memento, int logSize) {}\n",
     '    public static final int UNDOS_PER_PHASE = 2;\n    /** OFF: nothing is recorded (no cost). SINGLE_STEP: one undo, then act again. FREE: chain back until a barrier. */\n    public enum Mode { OFF, SINGLE_STEP, FREE }\n    /** Chimera, Dec 9: no snapshots while this many permanents are on the battlefield (see checkpoint). */\n    public static final int BIG_BOARD = Integer.getInteger("chimera.undoBigBoard", 500);\n    public static final boolean OWN_TURN_ONLY = true; // Chimera: no snapshots on the opponents\' turns (owner, Dec 6)\n    private record Entry(GameMemento memento, int logSize) {}\n'),
    ('forge-game/src/main/java/forge/game/undo/UndoManager.java',
     '            if (stack.isEmpty()) { recorder.detach(); }\n        }\n\n        if (!heapAllows(false)) {\n            // Discard reverse history first but preserve the current baseline. Recheck with the\n            // cheaper baseline-only estimate; if it fits, refresh the baseline now so the next',
     '            if (stack.isEmpty()) { recorder.detach(); }\n        }\n\n        // Chimera, Dec 9 (owner\'s Ocelot Pride + Anointed Procession end step): a snapshot walks every object in the\n        // game, so with hundreds of tokens each prompt cost seconds and tens of MB on the phone. Undo pauses while the\n        // battlefield is that big and comes back on its own once it is smaller. The game itself is not affected.\n        if (game.getCardsIn(forge.game.zone.ZoneType.Battlefield).size() >= BIG_BOARD) {\n            final String why = "Too many permanents to record (" + BIG_BOARD + "+)";\n            if (!stack.isEmpty() || recorder.liveBytes() > 0) { dropHistory(why); }\n            else { synchronized (this) { barrierReason = why; } }\n            return;\n        }\n        if (!heapAllows(false)) {\n            // Discard reverse history first but preserve the current baseline. Recheck with the\n            // cheaper baseline-only estimate; if it fits, refresh the baseline now so the next'),
    ('forge-game/src/main/java/forge/game/undo/UndoManager.java',
     '        if (mode() == Mode.OFF) {\n            return null;\n        }\n        if (!heapAllows(true)) {\n            dropHistory("Low memory");   // the human history is the big freeable chunk\n            return null;',
     '        if (mode() == Mode.OFF) {\n            return null;\n        }\n        if (game.getCardsIn(forge.game.zone.ZoneType.Battlefield).size() >= BIG_BOARD) {\n            return null;   // Chimera, Dec 9: as in checkpoint; the caller\'s no-snapshot fallback applies\n        }\n        if (!heapAllows(true)) {\n            dropHistory("Low memory");   // the human history is the big freeable chunk\n            return null;'),
]

NEW_FILES = {
    'forge-game/src/main/java/forge/game/staticability/StaticAbilitySources.java': "package forge.game.staticability;\n\nimport forge.game.Game;\nimport forge.game.card.Card;\nimport forge.game.player.Player;\nimport forge.game.zone.ZoneType;\n\nimport java.util.ArrayList;\nimport java.util.Collections;\nimport java.util.List;\n\n/**\n * Chimera, Dec 9 (speed only): the static abilities of one mode on the cards in the static ability source zones, in\n * the order {@code game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)} lists those cards, without building that\n * collection. Callers that used to walk every card for every player (devotion) or for every card (cleanup damage)\n * gather the few candidates once and still check each one's conditions exactly where they did before.\n */\npublic final class StaticAbilitySources {\n    private StaticAbilitySources() { }\n\n    public static List<StaticAbility> withMode(final Game game, final StaticAbilityMode mode) {\n        List<StaticAbility> out = null;\n        for (final ZoneType z : ZoneType.values()) {\n            if (!ZoneType.STATIC_ABILITIES_SOURCE_ZONES.contains(z)) {\n                continue;\n            }\n            if (z == ZoneType.Stack) {\n                out = collect(game.getStackZone().getCards(), mode, out);\n            } else {\n                for (final Player p : game.getPlayers()) {\n                    out = collect(p.getCardsIn(z), mode, out);\n                }\n            }\n        }\n        return out == null ? Collections.emptyList() : out;\n    }\n\n    private static List<StaticAbility> collect(final Iterable<Card> cards, final StaticAbilityMode mode, List<StaticAbility> out) {\n        for (final Card ca : cards) {\n            for (final StaticAbility stAb : ca.getStaticAbilities()) {\n                if (stAb.checkMode(mode)) {\n                    if (out == null) {\n                        out = new ArrayList<>();\n                    }\n                    out.add(stAb);\n                }\n            }\n        }\n        return out;\n    }\n}\n",
}

for path, old, new in PATCHES:
    sub(path, old, new)
for path, body in NEW_FILES.items():
    target = forge / path
    if not target.exists() or target.read_text(encoding="utf-8") != body:
        target.write_text(body, encoding="utf-8")
print(f"patch_forge_storm_speed: {len(PATCHES)} changes, {len(NEW_FILES)} new file(s)")
