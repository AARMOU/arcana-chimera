#!/usr/bin/env python3
"""Owner, Dec 29 (AI waits up to 9 s, "most often in CardDb.addFromSetByName, CardEdition.getCardInSet"): Forge loads a
card the first time something asks for it, by going through every edition. Asked for by a name it isn't filed under in
that lookup (the back of a double-faced card, half of a split card), it stayed "not found", so every later question
went through every edition again: thousands of times while the AI tries plays ahead. A name is now loaded once; asking
again gives the same answer from what is loaded. Checked by CardLoadAudit.

Fail-closed: every anchor must match exactly once.
Usage: patch_forge_card_load_once.py FORGE_DIR
"""
import sys
from pathlib import Path

NAME = "patch_forge_card_load_once"
core = Path(sys.argv[1] if len(sys.argv) > 1 else "third_party/forge") / "forge-core/src/main/java/forge"


def sub(path, old, new):
    p = core / path
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(old) != 1:
        sys.exit(f"{NAME}: {path}: expected 1 match, found {s.count(old)}:\n{old[:160]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


sub("StaticData.java", "    private final Set<String> missingLazyCards = new HashSet<>();\n",
    "    private final Set<String> missingLazyCards = new HashSet<>();\n"
    "    /** Chimera, Dec 29: names already loaded on demand, with the set asked for; loading them again finds nothing new. */\n"
    "    private final Set<String> chimeraLoadedNames = new HashSet<>();\n")
sub("StaticData.java", "            missingLazyCards.clear();\n",
    "            missingLazyCards.clear();\n            chimeraLoadedNames.clear();\n")
sub("StaticData.java", """            if (missingLazyCards.contains(key)) {
                return false;
            }
            attemptToLoadCard(cardName, setCode);
""", """            if (missingLazyCards.contains(key) || !chimeraLoadedNames.add(key + "|" + setCode)) {
                return false;
            }
            attemptToLoadCard(cardName, setCode);
""")
sub("card/CardDb.java", "    public void loadCard(String cardName, String setCode, CardRules cr) {\n",
    "    /** Chimera, Dec 29: how often a card was loaded, each time by going through every edition (see CardLoadAudit). */\n"
    "    public static final java.util.concurrent.atomic.AtomicLong CHIMERA_LOADS = new java.util.concurrent.atomic.AtomicLong();\n\n"
    "    public void loadCard(String cardName, String setCode, CardRules cr) {\n        CHIMERA_LOADS.incrementAndGet();\n")

# A token that is a copy of a card has no printing of its own: every question about its rules (is it a split card, can it
# transform) searched both card lists by name again. The answer depends only on the name and set, so the card keeps it.
game = core.parents[4] / "forge-game/src/main/java/forge/game/card/Card.java"
s = game.read_text(encoding="utf-8")
if "chimeraFindPaperCard" not in s:
    old = """    public IPaperCard getPaperCard() {
        IPaperCard cp = paperCard;
        if (cp != null) {
            return cp;
        }

        final String name = getName();
        final String set = getSetCode();
"""
    if s.count(old) != 1:
        sys.exit(f"{NAME}: Card.getPaperCard not found once")
    s = s.replace(old, """    /** Chimera, Dec 29: the printing found for a card that has none of its own, for this name and set (see getPaperCard). */
    private static final class ChimeraFound {
        final String name, set;
        final IPaperCard paper;
        ChimeraFound(final String name, final String set, final IPaperCard paper) {
            this.name = name;
            this.set = set;
            this.paper = paper;
        }
    }
    private volatile ChimeraFound chimeraFound;

    public IPaperCard getPaperCard() {
        if (paperCard != null) {
            return paperCard;
        }
        final String name = getName();
        final String set = getSetCode();
        final ChimeraFound found = chimeraFound;
        if (found != null && java.util.Objects.equals(found.name, name) && java.util.Objects.equals(found.set, set)) {
            if (Boolean.getBoolean("chimera.checkStatics") && found.paper != chimeraFindPaperCard(name, set)) {
                throw new IllegalStateException("Chimera: kept printing differs for " + this);
            }
            return found.paper;
        }
        final IPaperCard paper = chimeraFindPaperCard(name, set);
        chimeraFound = new ChimeraFound(name, set, paper);
        return paper;
    }

    private IPaperCard chimeraFindPaperCard(final String name, final String set) {
        IPaperCard cp;
""")
    game.write_text(s, encoding="utf-8")
print(f"{NAME}: ok")
