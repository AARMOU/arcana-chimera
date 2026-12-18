#!/usr/bin/env python3
"""Give back memory the game no longer needs (Dec 14, owner's Build 156 game ran out of memory at turn 46 with about
300 permanents). Applied after patch_forge_static_passes.py. The game plays exactly the same; only what is kept changes.

1. A replacement effect's ability (kept by its card all game) kept a copy of the whole battlefield and the event's
   parameters from the last time it applied: released once it has run.
2. Undo kept its last picture of the game through every opponent turn (nothing is recorded there and the history is
   already cleared): released; the next snapshot on your turn starts fresh.
3. A copied card's view pointed at the card it was copied from, chaining every old board copy together: held weakly
   (only read to show a card's rules text, which Arcana doesn't use).
Measured: the same seeded 4-player Rocco game, step for step identical, ends at 280 MB live instead of 516 MB.

Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

NAME = "patch_forge_memory_release"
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
    ('forge-game/src/main/java/forge/game/card/CardView.java',
     "         * time), though it is only read when a screen shows the card (Arcana shows Oracle text and never reads it). It\n         * is now built when it is read, from the card as it is then: the same text a screen would have shown.\n         */\n        private transient volatile Card chimeraTextCard;\n        private transient volatile CardState chimeraTextState;\n\n        public String getAbilityText() {\n            final Card c = chimeraTextCard;\n            if (c != null) {\n                final CardState st = chimeraTextState;\n                chimeraTextCard = null;\n                chimeraTextState = null;\n                set(TrackableProperty.AbilityText, c.getAbilityText(st));\n            }\n            return get(TrackableProperty.AbilityText);\n        }\n        void updateAbilityText(Card c, CardState state) {\n            chimeraTextState = state;\n            chimeraTextCard = c;\n        }\n        /** The copy shows what its source shows (CardCopyService), built when read like the source's. */\n        void chimeraTextFrom(final CardStateView from) {\n            final Card c = from.chimeraTextCard;\n            if (c != null) {\n                chimeraTextState = from.chimeraTextState;\n                chimeraTextCard = c;",
     "         * time), though it is only read when a screen shows the card (Arcana shows Oracle text and never reads it). It\n         * is now built when it is read, from the card as it is then: the same text a screen would have shown.\n         */\n        // Chimera, Dec 14 (owner's Build 156 game ran out of memory): held weakly. A copy's view pointed at the card it\n        // was copied from, so every copy of the board kept the copy before it alive (thousands of old card copies on a\n        // token board). A card that is gone has no screen to show its text on.\n        private transient volatile java.lang.ref.WeakReference<Card> chimeraTextCard;\n        private transient volatile java.lang.ref.WeakReference<CardState> chimeraTextState;\n\n        public String getAbilityText() {\n            final java.lang.ref.WeakReference<Card> ref = chimeraTextCard;\n            if (ref != null) {\n                final Card c = ref.get();\n                final java.lang.ref.WeakReference<CardState> stRef = chimeraTextState;\n                final CardState st = stRef == null ? null : stRef.get();\n                chimeraTextCard = null;\n                chimeraTextState = null;\n                if (c != null && st != null) {\n                    set(TrackableProperty.AbilityText, c.getAbilityText(st));\n                }\n            }\n            return get(TrackableProperty.AbilityText);\n        }\n        void updateAbilityText(Card c, CardState state) {\n            chimeraTextState = new java.lang.ref.WeakReference<>(state);\n            chimeraTextCard = new java.lang.ref.WeakReference<>(c);\n        }\n        /** The copy shows what its source shows (CardCopyService), built when read like the source's. */\n        void chimeraTextFrom(final CardStateView from) {\n            final java.lang.ref.WeakReference<Card> c = from.chimeraTextCard;\n            if (c != null) {\n                chimeraTextState = from.chimeraTextState;\n                chimeraTextCard = c;"),
    ('forge-game/src/main/java/forge/game/replacement/ReplacementHandler.java',
     '            if (replacementEffect.getMode() != ReplacementType.DamageDone ||\n                (apiType == ApiType.ReplaceDamage || apiType == ApiType.ReplaceSplitDamage || apiType == ApiType.ReplaceEffect)) {\n                effectSA.setActivatingPlayer(host.getController());\n                player.getController().playSpellAbilityNoStack(effectSA, true);\n            } else {\n                // The SA if buffered, but replacement result should be set to Replaced\n                runParams.put(AbilityKey.ReplacementResult, ReplacementResult.Replaced);',
     '            if (replacementEffect.getMode() != ReplacementType.DamageDone ||\n                (apiType == ApiType.ReplaceDamage || apiType == ApiType.ReplaceSplitDamage || apiType == ApiType.ReplaceEffect)) {\n                effectSA.setActivatingPlayer(host.getController());\n                CHIMERA_RESOLVING_RE.merge(effectSA, 1, Integer::sum);\n                try {\n                    player.getController().playSpellAbilityNoStack(effectSA, true);\n                } finally {\n                    chimeraReleaseEffect(effectSA);\n                }\n            } else {\n                // The SA if buffered, but replacement result should be set to Replaced\n                runParams.put(AbilityKey.ReplacementResult, ReplacementResult.Replaced);'),
    ('forge-game/src/main/java/forge/game/replacement/ReplacementHandler.java',
     '        return ReplacementResult.Replaced;\n    }\n\n    private void getPossibleReplaceDamageList(PlayerCollection players, final boolean isCombat, final CardDamageTable damageMap, final SpellAbility cause) {\n        for (Map.Entry<GameEntity, Map<Card, Integer>> et : damageMap.columnMap().entrySet()) {\n            final GameEntity target = et.getKey();',
     '        return ReplacementResult.Replaced;\n    }\n\n    // Chimera, Dec 14 (owner\'s Build 156 game ran out of memory at 300 permanents): a replacement effect\'s ability is\n    // kept by its card for the whole game, and each time it applied it kept a copy of the whole battlefield as it was\n    // (its "last state", about 1,300 card copies on a token board) plus the event\'s parameters, until it next applied.\n    // Once the effect has run (and no other run of it is still going), nothing reads them again: let them go.\n    private static final Map<SpellAbility, Integer> CHIMERA_RESOLVING_RE = new java.util.IdentityHashMap<>();\n\n    private static void chimeraReleaseEffect(final SpellAbility effectSA) {\n        final Integer left = CHIMERA_RESOLVING_RE.merge(effectSA, -1, Integer::sum);\n        if (left != null && left > 0) {\n            return;\n        }\n        CHIMERA_RESOLVING_RE.remove(effectSA);\n        effectSA.clearLastState();\n        for (SpellAbility tail = effectSA; tail != null; tail = tail.getSubAbility()) {\n            tail.getReplacingObjects().remove(AbilityKey.OriginalParams);\n        }\n    }\n\n    private void getPossibleReplaceDamageList(PlayerCollection players, final boolean isCombat, final CardDamageTable damageMap, final SpellAbility cause) {\n        for (Map.Entry<GameEntity, Map<Card, Integer>> et : damageMap.columnMap().entrySet()) {\n            final GameEntity target = et.getKey();'),
    ('forge-game/src/main/java/forge/game/undo/UndoManager.java',
     '    }\n\n    /** Anything that reveals hidden info or makes the opponent act. */\n    public synchronized void barrier(String why) {\n        if (!stack.isEmpty()) { debug("barrier \'" + why + "\' cleared " + stack.size() + " steps"); }\n        stack.clear();',
     '    }\n\n    /** Anything that reveals hidden info or makes the opponent act. */\n    /**\n     * Chimera, Dec 14 (owner\'s Build 156 game ran out of memory at 300 permanents): on opponents\' turns nothing is\n     * recorded, but the recorder still held its last picture of the game (about 3,000 card objects on that board,\n     * many of them copies that had long left the game) through every AI turn. The history is already cleared there,\n     * so the picture is only a head start for the next one: let it go. The next snapshot, on this player\'s own turn,\n     * starts from scratch (a little slower once).\n     */\n    public synchronized void barrierReleasing(String why) {\n        barrier(why);\n        if (recorder.liveBytes() > 0) {\n            debug("baseline released: " + why);\n            recorder.reset();\n        }\n    }\n\n    public synchronized void barrier(String why) {\n        if (!stack.isEmpty()) { debug("barrier \'" + why + "\' cleared " + stack.size() + " steps"); }\n        stack.clear();'),
    ('forge-gui/src/main/java/forge/player/PlayerControllerHuman.java',
     '        undo.setMode(undoModeFromPrefs());      // the host\'s setting decides, for every player in the game\n        if (!isMacroActive()) {\n            if (UndoManager.OWN_TURN_ONLY && !getGame().getPhaseHandler().isPlayerTurn(player)) {\n                undo.barrier("Opponent\'s turn");\n            } else {\n                undo.checkpoint(getGame(), player);      // must come BEFORE the prompt is built\n            }',
     '        undo.setMode(undoModeFromPrefs());      // the host\'s setting decides, for every player in the game\n        if (!isMacroActive()) {\n            if (UndoManager.OWN_TURN_ONLY && !getGame().getPhaseHandler().isPlayerTurn(player)) {\n                undo.barrierReleasing("Opponent\'s turn");\n            } else {\n                undo.checkpoint(getGame(), player);      // must come BEFORE the prompt is built\n            }'),
]

NEW_FILES = {
}

for path, old, new in PATCHES:
    sub(path, old, new)
for path, body in NEW_FILES.items():
    target = forge / path
    if not target.exists() or target.read_text(encoding="utf-8") != body:
        target.write_text(body, encoding="utf-8")
print(f"{NAME}: {len(PATCHES)} changes, {len(NEW_FILES)} new file(s)")
