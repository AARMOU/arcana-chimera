#!/usr/bin/env python3
"""Each token entering costs less (owner, Dec 12: "Cheaper"). Applied after patch_forge_stack_statics_speed.py.

Owner's Rocco end step (turn-41 board, four players): about 60 each of Treasures, Food and Clues, each paying for
several passes over every static ability in the game as it entered. Three changes, speed only; the game is the same:
- Replacement effects for a card entering: Forge first surveys every layer at once, then worked each layer out again
  from scratch (each time recomputing what the card would look like on the battlefield). Until the first layer that
  has one of the survey's effects runs, nothing changes, so earlier layers without any are skipped and that first
  layer uses the survey's own findings. -Dchimera.checkStatics=true also works each such layer out the old way and
  stops on any difference; EnterReplacementAudit runs that for every card in Forge with a replacement effect for
  moving (992), on both sides, with varied cards entering (1,843 reuses, all the same).
- A static-ability check made with last-known copies (what a card would look like entering, or as a spell on the
  stack) no longer builds the shown rules text of every card it touches: the normal check after it builds it again.
  Each card's keyword list is still updated as before.
- A card's shown rules text is built when something reads it (a screen showing the card), from the card as it is
  then, instead of every time anything changes. Arcana shows Oracle text and never reads it.
Same board, same result: the end step 19 s -> 11.7 s, the AI turns after it 11.7 s -> 6.9 s (no AI clock, so the
same decisions both times). Forge's tests with every check on: 1,883, only the known PerfPatchFollowUpTableTest.

Fail-closed: every anchor must match exactly once.

Forge upgrade (Dec 19, owner: "I want the fixes and patches now"): anchors regenerated for upstream Forge d5ae75d13e; where Forge itself now fixes the same thing, Forge's fix is used and this keeps only what it adds.
"""
import sys
from pathlib import Path

NAME = "patch_forge_token_entry_speed"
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
    ('forge-game/src/main/java/forge/game/GameAction.java',
     '        forge.game.staticability.StaticAbilitySources.begin(game);\n        try {\n            affectedKeywords.forEach(Card::updateKeywords);\n        } finally {\n            forge.game.staticability.StaticAbilitySources.end(game);\n',
     "        forge.game.staticability.StaticAbilitySources.begin(game);\n        try {\n            if (preList.isEmpty()) {\n                affectedKeywords.forEach(Card::updateKeywords);\n            } else {\n                // Chimera, Dec 12 (owner's Rocco end step, speed only): a check with last-known copies (what a card would\n                // look like entering, or as a spell on the stack) is followed by a normal check that recomputes the shown\n                // text of every card whose keywords changed, so building that text here (half of each token's entering\n                // time) only made text that was replaced right away. The cards' keyword lists are still updated.\n                for (final Card c : affectedKeywords) {\n                    c.updateKeywordsCache(c.getCurrentState());\n                }\n            }\n        } finally {\n            forge.game.staticability.StaticAbilitySources.end(game);\n"),
    ('forge-game/src/main/java/forge/game/card/CardCopyService.java',
     'import forge.game.player.Player;\nimport forge.game.spellability.SpellAbility;\nimport forge.trackable.TrackableProperty;\nimport io.sentry.Breadcrumb;\nimport io.sentry.Sentry;\n',
     'import forge.game.player.Player;\nimport forge.game.spellability.SpellAbility;\nimport io.sentry.Breadcrumb;\nimport io.sentry.Sentry;\n'),
    ('forge-game/src/main/java/forge/game/card/CardCopyService.java',
     "    // game to produce it is the single largest cost of making one. It takes its source's text instead.\n    private static void copyAbilityText(final CardView from, final CardView to) {\n        to.getCurrentState().set(TrackableProperty.AbilityText, from.getCurrentState().getAbilityText());\n        if (from.hasAlternateState() && to.hasAlternateState()) {\n            to.getAlternateState().set(TrackableProperty.AbilityText, from.getAlternateState().getAbilityText());\n        }\n    }\n",
     "    // game to produce it is the single largest cost of making one. It takes its source's text instead.\n    private static void copyAbilityText(final CardView from, final CardView to) {\n        to.getCurrentState().chimeraTextFrom(from.getCurrentState());   // Chimera: built when read (CardView)\n        if (from.hasAlternateState() && to.hasAlternateState()) {\n            to.getAlternateState().chimeraTextFrom(from.getAlternateState());\n        }\n    }\n"),
    ('forge-game/src/main/java/forge/game/card/CardView.java',
     '        }\n\n        public String getAbilityText() {\n            return get(TrackableProperty.AbilityText);\n        }\n        void updateAbilityText(Card c, CardState state) {\n            set(TrackableProperty.AbilityText, c.getAbilityText(state));\n        }\n        void updateKeywords(Card c, CardState state) {\n',
     "        }\n\n        /*\n         * Chimera, Dec 12 (owner's Rocco end step, speed only): a card's shown rules text was rebuilt for every card a\n         * static touches whenever anything changed (each token entering rebuilt it for every permanent, a third of its\n         * time), though it is only read when a screen shows the card (Arcana shows Oracle text and never reads it). It\n         * is now built when it is read, from the card as it is then: the same text a screen would have shown.\n         */\n        private transient volatile Card chimeraTextCard;\n        private transient volatile CardState chimeraTextState;\n\n        public String getAbilityText() {\n            final Card c = chimeraTextCard;\n            if (c != null) {\n                final CardState st = chimeraTextState;\n                chimeraTextCard = null;\n                chimeraTextState = null;\n                set(TrackableProperty.AbilityText, c.getAbilityText(st));\n            }\n            return get(TrackableProperty.AbilityText);\n        }\n        void updateAbilityText(Card c, CardState state) {\n            chimeraTextState = state;\n            chimeraTextCard = c;\n        }\n        /** The copy shows what its source shows (CardCopyService), built when read like the source's. */\n        void chimeraTextFrom(final CardStateView from) {\n            final Card c = from.chimeraTextCard;\n            if (c != null) {\n                chimeraTextState = from.chimeraTextState;\n                chimeraTextCard = c;\n            } else {\n                chimeraTextCard = null;\n                set(TrackableProperty.AbilityText, from.get(TrackableProperty.AbilityText));\n            }\n        }\n        void updateKeywords(Card c, CardState state) {\n"),
    ('forge-game/src/main/java/forge/game/replacement/ReplacementHandler.java',
     '    }\n\n    public boolean cantHappenCheck(final ReplacementType event, final Map<AbilityKey, Object> runParams) {\n        return !getReplacementList(event, runParams, ReplacementLayer.CantHappen).isEmpty();\n',
     "    }\n\n    private static final java.util.concurrent.atomic.AtomicLong CHIMERA_SURVEY_REUSES = new java.util.concurrent.atomic.AtomicLong();\n    /** How many times a layer used the survey's effects (EnterReplacementAudit). */\n    public static long chimeraSurveyReuses() {\n        return CHIMERA_SURVEY_REUSES.get();\n    }\n\n    private static boolean chimeraSameReplacers(final List<ReplacementEffect> a, final List<ReplacementEffect> b) {\n        if (a.size() != b.size()) {\n            return false;\n        }\n        for (int i = 0; i < a.size(); i++) {\n            final ReplacementEffect x = a.get(i), y = b.get(i);\n            if (x != y && (x.getHostCard().getId() != y.getHostCard().getId() || !String.valueOf(x).equals(String.valueOf(y))\n                    || x.getLayer() != y.getLayer() || x.getMode() != y.getMode())) {\n                return false;\n            }\n        }\n        return true;\n    }\n\n    public boolean cantHappenCheck(final ReplacementType event, final Map<AbilityKey, Object> runParams) {\n        return !getReplacementList(event, runParams, ReplacementLayer.CantHappen).isEmpty();\n"),
    ('forge-game/src/main/java/forge/game/replacement/ReplacementHandler.java',
     '            }\n            final boolean hadReplacers = known != null && !known.isEmpty();\n            ReplacementResult res = run(event, runParams, layer, decider, known);\n            if (res != ReplacementResult.NotReplaced) {\n',
     '            }\n            final boolean hadReplacers = known != null && !known.isEmpty();\n            if (hadReplacers) {\n                // Chimera (Forge upgrade, Dec 19): Forge\'s own per-layer reuse replaces Chimera\'s Dec 12 one; still\n                // counted for EnterReplacementAudit, and -Dchimera.checkStatics=true recomputes the layer and compares\n                CHIMERA_SURVEY_REUSES.incrementAndGet();\n                if (forge.game.staticability.StaticAbilitySources.CHECK) {\n                    final List<ReplacementEffect> fresh = getReplacementList(event, runParams, layer);\n                    if (!chimeraSameReplacers(known, fresh)) {\n                        throw new IllegalStateException("Chimera replacement survey check: layer " + layer + " found " + fresh + " but the survey had " + known);\n                    }\n                }\n            }\n            ReplacementResult res = run(event, runParams, layer, decider, known);\n            if (res != ReplacementResult.NotReplaced) {\n'),
]

NEW_FILES = {
}

for path, old, new in PATCHES:
    sub(path, old, new)
for path, text in NEW_FILES.items():
    target = forge / path
    target.parent.mkdir(parents=True, exist_ok=True)
    if not target.exists() or target.read_text(encoding="utf-8") != text:
        target.write_text(text, encoding="utf-8")
print(f"{NAME}: {len(PATCHES)} changes, {len(NEW_FILES)} new file(s)")
