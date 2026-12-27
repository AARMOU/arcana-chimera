#!/usr/bin/env python3
"""Large-board experiments for pinned Forge, after patch_forge_upstream_ai_speed.py.

* Simple battlefield counts use each token stack once. No count survives the query.
* A block assignment can prove the absence of forced blocks once, then omit the
  per-pair attacker walk. Individual block conditions and limits stay live.
* A combat scope can prove that a controller has no activated damage prevention.
  A single matching ability keeps every targeting and cost check live.
* Optional solo undo grouping keeps both ends of consecutive auto-passed +1
  triggers. It never combines rules events or passes priority for the player.

Counts and combat scans default on. Set CHIMERA_LAZY_COUNTS=0 for standard counts. Set CHIMERA_LAZY_COMBAT=0 to disable.
Grouped undo changes the available checkpoints and requires CHIMERA_GROUP_LIFE_UNDO=1.
JVM properties override the build defaults. See docs/LAZY_BOARD.md.
"""
import os
from pathlib import Path
import sys

UTIL = 'forge-game/src/main/java/forge/game/combat/CombatUtil.java'
AI = 'forge-ai/src/main/java/forge/ai/AiBlockController.java'
PATCHES = [
    ('forge-game/src/main/java/forge/game/ability/AbilityUtils.java',
     '    public static int xCount(Card c, final String s, final CardTraitBase ctb) {',
     '''    // Only counts where every copy must give the same answer as its stack leader.
    // Read the current type/controller every time. Never reuse the answer across layers.
    private static final boolean CHIMERA_LAZY_COUNTS =
            Boolean.getBoolean("chimera.lazyCounts");

    private static int stackCount(Game game, String valid, Player player, Card source, CardTraitBase trait) {
        if (!CHIMERA_LAZY_COUNTS || !forge.game.ChimeraStacks.enabled()) return -1;
        switch (valid) {
            case "Creature": case "Creature.YouCtrl": case "Creature.OppCtrl":
            case "Artifact": case "Artifact.YouCtrl": case "Artifact.OppCtrl":
            case "Permanent": case "Permanent.YouCtrl": case "Permanent.OppCtrl":
                break;
            default: return -1;
        }
        final CardCollectionView faces = forge.game.ChimeraStacks.leadersOnly(
                () -> game.getCardsIn(ZoneType.Battlefield));
        return forge.game.ChimeraStacks.counted(CardLists.getValidCards(faces, valid, player, source, trait));
    }

    public static int xCount(Card c, final String s, final CardTraitBase ctb) {'''),
    ('forge-game/src/main/java/forge/game/ability/AbilityUtils.java',
     '''                if (!usedLastState) {
                    cardsInZones = game.getCardsIn(zones);''',
     '''                if (!usedLastState) {
                    if (paidparts.length == 1 && lparts.length == 2 && lparts[0].equals("Valid")) {
                        final int count = stackCount(game, lparts[1], player, c, ctb);
                        if (count >= 0) return doXMath(count, expr, c, ctb);
                    }
                    cardsInZones = game.getCardsIn(zones);'''),
    ('forge-game/src/main/java/forge/game/ability/AbilityUtils.java',
     '            int num = CardLists.getValidCardCount(game.getCardsIn(ZoneType.Battlefield), restrictions, player, source, ctb);',
     '''            final int count = stackCount(game, restrictions, player, source, ctb);
            if (count >= 0) return doXMath(count, m, source, ctb);
            int num = CardLists.getValidCardCount(game.getCardsIn(ZoneType.Battlefield), restrictions, player, source, ctb);'''),
    ('forge-game/src/main/java/forge/game/undo/UndoManager.java',
     '    /** Game thread, right before {@code who} (a human, local or remote) is shown a priority prompt. */',
     '''    // The host has actually yielded one of our own mandatory life triggers. Only the
    // middle of a contiguous run may reuse a checkpoint. Keep both ends, all responses,
    // all rules checks and the full stack. A new owner, barrier or random draw cancels it.
    private record AutoLife(Entry anchor, forge.game.spellability.SpellAbilityStackInstance next,
                            int size, java.util.function.BooleanSupplier stillAutomatic) {}
    private AutoLife autoLife;
    public static final boolean CHIMERA_LIFE_UNDO = Boolean.getBoolean("chimera.groupLifeUndo");

    private static forge.game.trigger.Trigger simpleLife(
            forge.game.spellability.SpellAbilityStackInstance item, Player who) {
        if (item == null || item.getActivatingPlayer() != who
                || !(item.getSpellAbility() instanceof forge.game.trigger.WrappedAbility w)
                || w.getDecider() != null || w.getApi() != forge.game.ability.ApiType.GainLife
                || w.getTrigger() == null || w.getTrigger().getMode() != forge.game.trigger.TriggerType.ChangesZone)
            return null;
        final var a = w.getWrappedAbility();
        return !a.usesTargeting() && a.getSubAbility() == null && !a.hasParam("Defined")
                && "1".equals(a.getParam("LifeAmount")) && forge.game.trigger.TriggerBatching.combinable(w.getTrigger())
                ? w.getTrigger() : null;
    }

    public synchronized void chimeraAutoLifePass(Game game, Player who, java.util.function.BooleanSupplier automatic) {
        autoLife = null;
        if (mode != Mode.FREE || bigBoard || owner != who || stack.isEmpty() || requested || justRestored
                || !game.getPhaseHandler().isPlayerTurn(who) || game.getStack().size() < 3
                || !automatic.getAsBoolean()) return;
        for (final Player p : game.getPlayers()) if (p != who && !p.getController().isAI()) return;
        final var items = game.getStack().iterator();
        // Different sources can alternate, e.g. Innkeeper and Haliya. Each item must
        // independently be the same simple action for this player. All still resolve.
        if (simpleLife(items.next(), who) == null) return;
        final var next = items.next();
        if (simpleLife(next, who) != null && simpleLife(items.next(), who) != null)
            autoLife = new AutoLife(stack.peek(), next, game.getStack().size() - 1, automatic);
    }

    /** Game thread, right before {@code who} (a human, local or remote) is shown a priority prompt. */'''),
    ('forge-game/src/main/java/forge/game/undo/UndoManager.java',
     '        synchronized (this) {\n            requested = false;\n            if (resetRecorder)',
     '''        synchronized (this) {
            final AutoLife pass = requested ? null : autoLife;
            autoLife = null;
            requested = false;
            if (resetRecorder)'''),
    ('forge-game/src/main/java/forge/game/undo/UndoManager.java',
     '            final int cap = mode == Mode.SINGLE_STEP ? 2 : MAX;',
     '''            if (pass != null && mode == Mode.FREE && stack.peek() == pass.anchor()
                    && game.getStack().size() == pass.size() && game.getStack().peek() == pass.next()
                    && pass.stillAutomatic().getAsBoolean()) {
                debug("auto life: kept run anchor");
                return;
            }
            final int cap = mode == Mode.SINGLE_STEP ? 2 : MAX;'''),
    ('forge-game/src/main/java/forge/game/undo/UndoManager.java',
     '    public synchronized void barrier(String why) {\n',
     '    public synchronized void barrier(String why) {\n        autoLife = null;\n'),
    ('forge-game/src/main/java/forge/game/staticability/StaticAbilitySources.java',
     '    public static final class KeywordSources {\n        private List<Card> cards;',
     '''    public static final class KeywordSources {
        private List<Card> cards;
        // Same controller, stack view, timestamp and read-only decision as the keyword search.
        // Record only absence. One prevention ability keeps all original checks live.
        private boolean noPrevention;
        public boolean noPrevention() { return noPrevention; }
        public void noPreventionFound() { noPrevention = true; }'''),
    ('forge-ai/src/main/java/forge/ai/ComputerUtil.java',
     '''        final CardCollectionView l = controller.getCardsIn(ZoneType.Battlefield);
        for (final Card c : l) {
            for (final SpellAbility sa : c.getSpellAbilities()) {
                // if SA is from AF_Counter don't add to getPlayable
                if (!sa.isActivatedAbility() || sa.getApi() != ApiType.PreventDamage) {
                    continue;
                }''',
     '''        final forge.game.staticability.StaticAbilitySources.KeywordSources scan =
                CHIMERA_PREVENTION ? forge.game.staticability.StaticAbilitySources.keywordSources(controller) : null;
        final boolean knownEmpty = scan != null && scan.noPrevention();
        if (knownEmpty && !CHIMERA_CHECK_PREVENTION) return 0;
        boolean found = false;
        final CardCollectionView l = controller.getCardsIn(ZoneType.Battlefield);
        for (final Card c : l) {
            for (final SpellAbility sa : c.getSpellAbilities()) {
                if (!sa.isActivatedAbility() || sa.getApi() != ApiType.PreventDamage) {
                    continue;
                }
                if (knownEmpty) throw new AssertionError("Chimera missed a prevention source");
                found = true;'''),
    ('forge-ai/src/main/java/forge/ai/ComputerUtil.java',
     '''        return prevented;
    }

    /**
     * Is it OK to cast this for less than the Max Targets?''',
     '''        if (scan != null && !found) scan.noPreventionFound();
        return prevented;
    }

    private static final boolean CHIMERA_PREVENTION = Boolean.getBoolean("chimera.lazyPrevention");
    private static final boolean CHIMERA_CHECK_PREVENTION = Boolean.getBoolean("chimera.checkLazyBlocks")
            || forge.game.staticability.StaticAbilitySources.CHECK;

    /**
     * Is it OK to cast this for less than the Max Targets?'''),
    (UTIL,
     '    public static boolean canBlock(final Card attacker, final Card blocker, final Combat combat) {\n',
     '''    public static boolean canBlock(final Card attacker, final Card blocker, final Combat combat) {
        return canBlock(attacker, blocker, combat, null);
    }

    /** A single AI blocking plan. The plan changes blockers, never the attackers' keywords.
     * No legality result or list of currently assigned blockers is cached. */
    public static final class BlockSearch {
        private final Combat combat;
        private final Game game;
        private final long stamp;
        private Boolean noLures;
        private static final boolean AUDIT = Boolean.getBoolean("chimera.checkLazyBlocks")
                || forge.game.staticability.StaticAbilitySources.CHECK;

        public BlockSearch(final Combat combat) {
            this.combat = combat;
            game = combat.getAttackingPlayer().getGame();
            stamp = game.getTimestamp();
        }

        private boolean canSkip(final Combat current, final Card blocker) {
            if (combat != current || blocker.getGame() != game || game.getTimestamp() != stamp
                    || !blocker.getMustBlockCards().isEmpty()) return false;
            if (noLures == null) noLures = survey();
            if (AUDIT && noLures && mustBlockAnAttacker(blocker, combat, null)) {
                throw new AssertionError("Chimera missed a required block for " + blocker.getId());
            }
            return noLures;
        }

        private boolean survey() {
            // Superset of attackerLureSatisfied, including hidden keyword prefixes.
            for (final Card a : combat.getAttackers()) {
                if (a.hasStartOfKeyword("All creatures able to block CARDNAME do so.")
                        || a.hasStartOfKeyword("CARDNAME must be blocked if able.")
                        || a.hasStartOfKeyword("CARDNAME must be blocked by exactly one creature if able.")
                        || a.hasStartOfKeyword("CARDNAME must be blocked by two or more creatures if able.")
                        || a.hasStartOfKeyword("MustBeBlockedBy ")
                        || a.hasStartOfKeyword("MustBeBlockedByAll")) return false;
            }
            return true;
        }
    }

    public static boolean canBlock(final Card attacker, final Card blocker, final Combat combat, final BlockSearch search) {
'''),
    (UTIL,
     '                && !mustBeBlockedBy\n                && mustBlockAnAttacker(blocker, combat, null)) {',
     '                && !mustBeBlockedBy\n                && (search == null || !search.canSkip(combat, blocker))\n                && mustBlockAnAttacker(blocker, combat, null)) {'),
    (AI,
     '    private static List<Card> getPossibleBlockers(',
     '''    private CombatUtil.BlockSearch blockSearch;
    private List<Card> getPossibleBlockers('''),
    (AI,
     '            // if the blocker can block a creature with lure it can\'t block a creature without\n            if (CombatUtil.canBlock(attacker, blocker, combat)) {',
     '            // if the blocker can block a creature with lure it can\'t block a creature without\n            if (CombatUtil.canBlock(attacker, blocker, combat, blockSearch)) {'),
    (AI,
     '''        try {
            assignBlockersScoped(combat, possibleBlockers);
        } finally {
            forge.game.staticability.StaticAbilitySources.end(g);
        }''',
     '''        final CombatUtil.BlockSearch previous = blockSearch;
        try {
            blockSearch = combat != null && attackers.size() >= 8 && Boolean.getBoolean("chimera.lazyBlocks")
                    ? new CombatUtil.BlockSearch(combat) : null;
            assignBlockersScoped(combat, possibleBlockers);
        } finally {
            blockSearch = previous;
            forge.game.staticability.StaticAbilitySources.end(g);
        }''')
]


def enabled(name, default='0'):
    value = os.environ.get(name, default)
    if value not in ('0', '1'):
        raise ValueError(f'{name} must be 0 or 1')
    return value == '1'


def apply(root):
    texts = {path: (root / path).read_text(encoding='utf-8') for path, _, _ in PATCHES}
    settings = {"chimera.lazyCounts": enabled("CHIMERA_LAZY_COUNTS", "1"),
                "chimera.lazyBlocks": enabled("CHIMERA_LAZY_COMBAT", "1"),
                "chimera.lazyPrevention": enabled("CHIMERA_LAZY_COMBAT", "1"),
                "chimera.groupLifeUndo": enabled("CHIMERA_GROUP_LIFE_UNDO")}
    # Normalize only our own switches on a previously patched checkout.
    def on(key):
        return f'Boolean.parseBoolean(System.getProperty("{key}", "true"))'
    def off(key):
        return f'Boolean.getBoolean("{key}")'
    for path, text in texts.items():
        for key in settings:
            text = text.replace(on(key), off(key))
        texts[path] = text
    for path, old, new in PATCHES:
        if texts[path].count(new) == 1:
            continue
        if texts[path].count(old) != 1:
            raise ValueError(f'{path}: expected one match for {old[:80]!r}')
        texts[path] = texts[path].replace(old, new)
    for key, default in settings.items():
        if sum(t.count(off(key)) for t in texts.values()) != 1:
            raise ValueError(f'Unexpected number of switch definitions for {key}')
        if default:
            for path in texts:
                texts[path] = texts[path].replace(off(key), on(key))
    for path, text in texts.items():
        (root / path).write_text(text, encoding='utf-8')


if __name__ == '__main__':
    apply(Path(sys.argv[1] if len(sys.argv) > 1 else 'third_party/forge'))
