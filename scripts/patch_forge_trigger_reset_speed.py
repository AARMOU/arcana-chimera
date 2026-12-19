#!/usr/bin/env python3
"""Huge end steps with many triggers resolving: less work per trigger (owner, Dec 13). Applied after
patch_forge_stack_statics_named.py.

Owner's game (Rocco, token stacks): 262,422 permanents and Haliya's "+1 life" for each one, one point at a time, for
over five minutes; the busy notes were in TriggerHandler.resetActiveTriggers, which runs after every resolution.
- TriggerHandler: each state trigger searched the whole stack for itself (MagicStack.hasStateTrigger), and each trigger
  the list of those found so far. The stack doesn't change while they are looked at, so the state trigger ids on the
  stack are gathered once per look (only if a state trigger is there) and the ids found so far kept in a set.
  -Dchimera.checkStatics=true also searches the old way and stops the game on any difference.
- TriggerBatching.canResolveInBulk (patch_forge_trigger_batching.py): a combined "gain N life" resolved one event at a
  time whenever any card at the table triggered on damage. Life gained is seen only by life-gained triggers and
  gain-life replacements, life lost only by life-lost ones and life-reduced replacements; damage as before.

Fail-closed: every anchor must match exactly once.

Forge upgrade (Dec 19, owner: "I want the fixes and patches now"): anchors regenerated for upstream Forge d5ae75d13e; where Forge itself now fixes the same thing, Forge's fix is used and this keeps only what it adds.
"""
import sys
from pathlib import Path

NAME = "patch_forge_trigger_reset_speed"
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
    ('forge-game/src/main/java/forge/game/trigger/TriggerBatching.java',
     '            return false;\n        }\n        final boolean[] seen = new boolean[1];\n        game.chimeraForEachAwakeCard(c -> {\n            for (final Trigger t : c.getTriggers()) {\n                final String m = t.getMode().name();\n                if (m.startsWith("Life") || m.contains("Damage")) {\n                    seen[0] = true;\n                    return false;\n                }\n            }\n            for (final forge.game.replacement.ReplacementEffect re : c.getReplacementEffects()) {\n                final String m = re.getMode().name();\n                if (m.contains("Life") || m.contains("Damage")) {\n                    seen[0] = true;\n                    return false;\n',
     '            return false;\n        }\n        // Chimera, Dec 13 (owner\'s end step: 262,422 permanents, Haliya\'s +1 life one point at a time for minutes): a\n        // creature that triggers on combat damage, anywhere at the table, kept "gain 1 life" from resolving in bulk.\n        // Life gained is seen only by life-gained triggers and gain-life replacements, life lost only by life-lost\n        // ones; damage still by anything about life or damage.\n        final java.util.function.Predicate<String> trigSees = api.equals("GainLife") ? m -> m.equals("LifeGained")\n                : api.equals("LoseLife") ? m -> m.startsWith("LifeLost") : m -> m.startsWith("Life") || m.contains("Damage");\n        final java.util.function.Predicate<String> replSees = api.equals("GainLife") ? m -> m.equals("GainLife")\n                : api.equals("LoseLife") ? m -> m.equals("LifeReduced") : m -> m.contains("Life") || m.contains("Damage");\n        final boolean[] seen = new boolean[1];\n        game.chimeraForEachAwakeCard(c -> {\n            for (final Trigger t : c.getTriggers()) {\n                if (trigSees.test(t.getMode().name())) {\n                    seen[0] = true;\n                    return false;\n                }\n            }\n            for (final forge.game.replacement.ReplacementEffect re : c.getReplacementEffects()) {\n                if (replSees.test(re.getMode().name())) {\n                    seen[0] = true;\n                    return false;\n'),
    ('forge-game/src/main/java/forge/game/trigger/TriggerHandler.java',
     '        resetActiveTriggers(true, null);\n    }\n    public final void resetActiveTriggers(boolean collect, CardCollectionView lastStateBattlefield) {\n        if (collect) {\n            collectTriggerForWaiting();\n        }\n        synchronized (activeTriggersLock) {\n            activeTriggers.clear();\n            game.chimeraForEachAwakeCard(c -> {\n                if (c.isChimeraDormant()) {\n                    return true; // Chimera: a lazily created library card has no triggers that work there\n                }\n                for (final Trigger t : c.getTriggers()) {\n                    if (c.isInPlay() && lastStateBattlefield != null && !lastStateBattlefield.contains(c) && t.looksBackInTime()) {\n                        continue;\n                    }\n                    if (isTriggerActive(t)) {\n                        activeTriggers.add(t);\n                    }\n                }\n                return true;\n            });\n        }\n    }\n\n',
     "        resetActiveTriggers(true, null);\n    }\n    /**\n     * Chimera, Dec 13 (owner's end step: 262,422 permanents and over 100,000 of Haliya's triggers on the stack, over five\n     * minutes): after each resolution every card's triggers are looked at again, and each state trigger searched the\n     * whole stack for itself, and each trigger the list found so far. The stack doesn't change while they are looked at,\n     * so both are now worked out once per look (state trigger ids on the stack: only if a state trigger is there; ids\n     * found so far: a set). -Dchimera.checkStatics=true also searches the old way and fails on any difference.\n     */\n    private Set<Integer> chimeraStateIds, chimeraActiveIds;\n    private boolean chimeraLooking;\n\n    public final void resetActiveTriggers(boolean collect, CardCollectionView lastStateBattlefield) {\n        if (collect) {\n            collectTriggerForWaiting();\n        }\n        synchronized (activeTriggersLock) {\n            activeTriggers.clear();\n            final boolean wasLooking = chimeraLooking;\n            final Set<Integer> stateBefore = chimeraStateIds, activeBefore = chimeraActiveIds;\n            chimeraLooking = true;\n            chimeraStateIds = null;\n            chimeraActiveIds = new HashSet<>();\n            try {\n                chimeraResetActiveTriggers(lastStateBattlefield);\n            } finally {\n                chimeraLooking = wasLooking;\n                chimeraStateIds = stateBefore;\n                chimeraActiveIds = activeBefore;\n            }\n        }\n    }\n\n    private void chimeraResetActiveTriggers(final CardCollectionView lastStateBattlefield) {\n        game.chimeraForEachAwakeCard(c -> {\n            if (c.isChimeraDormant()) {\n                return true; // Chimera: a lazily created library card has no triggers that work there\n            }\n            for (final Trigger t : c.getTriggers()) {\n                if (c.isInPlay() && lastStateBattlefield != null && !lastStateBattlefield.contains(c) && t.looksBackInTime()) {\n                    continue;\n                }\n                if (isTriggerActive(t)) {\n                    activeTriggers.add(t);\n                    chimeraActiveIds.add(t.getId());\n                }\n            }\n            return true;\n        });\n    }\n\n"),
    ('forge-game/src/main/java/forge/game/trigger/TriggerHandler.java',
     "            return false; // Trigger removed by effect\n        }\n\n        if (TriggerType.Always.equals(regtrig.getMode()) && game.getStack().hasStateTrigger(regtrig.getId())) {\n            return false; // State triggers that are already on the stack\n            // don't trigger again.\n        }\n",
     "            return false; // Trigger removed by effect\n        }\n\n        if (TriggerType.Always.equals(regtrig.getMode()) && chimeraStateOnStack(regtrig.getId())) {\n            return false; // State triggers that are already on the stack\n            // don't trigger again.\n        }\n"),
    ('forge-game/src/main/java/forge/game/trigger/TriggerHandler.java',
     "        }\n\n        synchronized (activeTriggersLock) {\n            for (Trigger t : activeTriggers) {\n                // If an ID that matches this ID is already active, don't add it\n                if (regtrig.getId() == t.getId()) {\n                    return false;\n                }\n            }\n        }\n\n        return true;\n    }\n\n",
     '        }\n\n        if (chimeraLooking && chimeraActiveIds != null) {\n            final boolean found = chimeraActiveIds.contains(regtrig.getId());\n            if (forge.game.staticability.StaticAbilitySources.CHECK && found != chimeraActiveListHas(regtrig.getId())) {\n                throw new IllegalStateException("Chimera: active trigger ids differ for " + regtrig.getHostCard());\n            }\n            return !found;\n        }\n        // If an ID that matches this ID is already active, don\'t add it\n        return !chimeraActiveListHas(regtrig.getId());\n    }\n\n    private boolean chimeraActiveListHas(final int id) {\n        synchronized (activeTriggersLock) {\n            for (Trigger t : this.activeTriggers) {\n                if (id == t.getId()) {\n                    return true;\n                }\n            }\n        }\n        return false;\n    }\n\n    private boolean chimeraStateOnStack(final int id) {\n        if (!chimeraLooking) {\n            return game.getStack().hasStateTrigger(id);\n        }\n        if (chimeraStateIds == null) {\n            chimeraStateIds = game.getStack().chimeraStateTriggerIds();\n        }\n        final boolean found = chimeraStateIds.contains(id);\n        if (forge.game.staticability.StaticAbilitySources.CHECK && found != game.getStack().hasStateTrigger(id)) {\n            throw new IllegalStateException("Chimera: state trigger on the stack differs for trigger " + id);\n        }\n        return found;\n    }\n\n'),
    ('forge-game/src/main/java/forge/game/zone/MagicStack.java',
     '    }\n\n    public final boolean hasStateTrigger(final int triggerID) {\n        for (final SpellAbilityStackInstance sasi : stack) {\n',
     "    }\n\n    /**\n     * Chimera, Dec 13 (owner's end step: 262,422 permanents, Haliya's +1 life triggers resolving one by one, over five\n     * minutes): the ids of the state triggers on the stack, waiting to go on it, or being put on it, as\n     * {@link #hasStateTrigger} looks for them one at a time.\n     */\n    public final Set<Integer> chimeraStateTriggerIds() {\n        final Set<Integer> ids = new HashSet<>();\n        for (final SpellAbilityStackInstance sasi : stack) {\n            ids.add(sasi.getSpellAbility().getSourceTrigger());\n        }\n        for (final SpellAbility sa : simultaneousStackEntryList) {\n            ids.add(sa.getSourceTrigger());\n        }\n        for (final SpellAbility sa : activePlayerSAs) {\n            ids.add(sa.getSourceTrigger());\n        }\n        return ids;\n    }\n\n    public final boolean hasStateTrigger(final int triggerID) {\n        for (final SpellAbilityStackInstance sasi : stack) {\n"),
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
