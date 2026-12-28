#!/usr/bin/env python3
"""Owner, Dec 28 (pauses of 11 and 14.8 s on an AI's turn; speed only, the same game): every event asks every card whether
it replaces that event, and the AI's look-ahead makes huge numbers of events. In a profile of a four-AI game about a
fifth of the time went into re-checking that a card's cached answer still holds. The check now costs less:

- Zone.size() looked up a per-thread setting for every card to count token stacks: only where there is a stack.
- "Is it a Saga / Adventure / Omen" went through the creature-type rules (word case, the list of every creature type).
  None of the three is a creature type, so only the card's own subtypes can say yes.
- Card.hasRemoveIntrinsic() walked the card's type changes on every call: remembered until they change (the table's own
  version). -Dchimera.checkStatics=true also works it out the old way and fails on any difference.

Fail-closed: every anchor must match exactly once. Usage: patch_forge_replacement_speed.py FORGE_DIR
"""
import sys
from pathlib import Path

NAME = "patch_forge_replacement_speed"
G = "forge-game/src/main/java/forge/game/"
CARD, STATE, ZONE, TYPE = G + "card/Card.java", G + "card/CardState.java", G + "zone/Zone.java", "forge-core/src/main/java/forge/card/CardType.java"
PATCHES = [
    (ZONE, """        return cardList.size() + (forge.game.ChimeraStacks.isLeadersOnly() ? 0 : chimeraStackExtras);
""", """        final int extras = chimeraStackExtras; // Chimera, Dec 28: the per-thread scope matters only where a stack is
        return extras == 0 ? cardList.size() : cardList.size() + (forge.game.ChimeraStacks.isLeadersOnly() ? 0 : extras);
"""),
    (TYPE, """    public boolean isSaga() {
        return hasSubtype("Saga");
    }
""", """    public boolean isSaga() {
        return hasPlainSubtype("Saga");
    }

    /** Chimera, Dec 28: hasSubtype for a subtype that is not a creature type (no changeling or "all creature types" rule). */
    public boolean hasPlainSubtype(final String subtype) {
        return subtypes.contains(subtype);
    }
"""),
    (STATE, """            if (type.hasSubtype("Adventure")) flags |= 16;
            if (type.hasSubtype("Omen")) flags |= 32;
""", """            if (type.hasPlainSubtype("Adventure")) flags |= 16;
            if (type.hasPlainSubtype("Omen")) flags |= 32;
"""),
    (CARD, """    public boolean hasRemoveIntrinsic() {
        if (changedCardTypes.isEmpty()) {
            return false;
        }
""", """    /** Chimera, Dec 28: the answer for one version of changedCardTypes, published together. */
    private record ChimeraRemoveIntrinsic(Object version, boolean value) { }
    private static final boolean CHIMERA_CHECK_REMOVE = Boolean.getBoolean("chimera.checkStatics");
    private ChimeraRemoveIntrinsic chimeraRemoveIntrinsic;

    public boolean hasRemoveIntrinsic() {
        if (changedCardTypes.isEmpty()) {
            return false;
        }
        final Object version = FSnapshotTable.versionOf(changedCardTypes);
        final ChimeraRemoveIntrinsic known = chimeraRemoveIntrinsic;
        if (version != null && known != null && known.version == version) {
            if (CHIMERA_CHECK_REMOVE && known.value != chimeraHasRemoveIntrinsic()) {
                throw new IllegalStateException("Chimera remove-intrinsic answer is stale for " + this);
            }
            return known.value;
        }
        final boolean value = chimeraHasRemoveIntrinsic();
        if (version != null) {
            chimeraRemoveIntrinsic = new ChimeraRemoveIntrinsic(version, value);
        }
        return value;
    }

    private boolean chimeraHasRemoveIntrinsic() {
"""),
]


def apply(root):
    texts = {p: (root / p).read_text(encoding="utf-8") for p in {x[0] for x in PATCHES}}
    for path, old, new in PATCHES:
        if texts[path].count(new) == 1:
            continue  # already applied
        if texts[path].count(old) != 1:
            sys.exit(f"{NAME}: {path}: expected 1 match, found {texts[path].count(old)}:\n{old[:160]}")
        texts[path] = texts[path].replace(old, new)
    for path, text in texts.items():
        (root / path).write_text(text, encoding="utf-8")
    print(f"{NAME}: {len(PATCHES)} changes")


if __name__ == "__main__":
    apply(Path(sys.argv[1] if len(sys.argv) > 1 else "third_party/forge"))
