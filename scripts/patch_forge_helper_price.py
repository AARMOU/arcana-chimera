#!/usr/bin/env python3
"""Owner, Dec 29 ("Kappa cannoneer pretty much always shows highlighted to be able to be cast but I don't have the mana").

Pricing a convoke, improvise or waterbend spell asks the player which cards help. Arcana's highlight can't ask, so it
counted loosely instead. This lets the host answer that question itself while it only checks a price (nothing is tapped);
the real cast still asks. See ArcanaForgeHost.payableWithHelpers. Fail-closed: the anchor must match exactly once.
"""
import sys
from pathlib import Path

NAME = "patch_forge_helper_price"
p = Path(sys.argv[1] if len(sys.argv) > 1 else "third_party/forge") / "forge-gui/src/main/java/forge/player/PlayerControllerHuman.java"
old = """                                                                     final CardCollectionView untappedCards, boolean artifacts, boolean creatures, Integer maxReduction) {
        final InputSelectCardsForConvokeOrImprovise inp ="""
new = """                                                                     final CardCollectionView untappedCards, boolean artifacts, boolean creatures, Integer maxReduction) {
        final ChimeraHelpers helpers = CHIMERA_HELPERS.get();
        if (helpers != null) {
            return helpers.choose(manaCost, untappedCards, artifacts, creatures, maxReduction);
        }
        final InputSelectCardsForConvokeOrImprovise inp ="""
s = p.read_text(encoding="utf-8")
if new not in s:
    head = "    @Override\n    public Map<Card, ManaCostShard> chooseCardsForConvokeOrImprovise("
    if s.count(old) != 1 or s.count(head) != 1:
        sys.exit(f"{NAME}: anchors: {s.count(old)}, {s.count(head)}")
    s = s.replace(old, new).replace(head, """    /** Chimera, Dec 29: answers "which cards help pay?" on this thread while a price is only being checked. */
    public interface ChimeraHelpers {
        Map<Card, ManaCostShard> choose(ManaCost cost, CardCollectionView untapped, boolean artifacts, boolean creatures, Integer most);
    }
    public static final ThreadLocal<ChimeraHelpers> CHIMERA_HELPERS = new ThreadLocal<>();

""" + head)
    p.write_text(s, encoding="utf-8")

# A mana rock tapped to improvise can't also make mana: the host names the cards that are already helping.
m = Path(sys.argv[1] if len(sys.argv) > 1 else "third_party/forge") / "forge-ai/src/main/java/forge/ai/ComputerUtilMana.java"
s = m.read_text(encoding="utf-8")
if "CHIMERA_NOT_SOURCES" not in s:
    a = """    public static CardCollection getAvailableManaSources(final Player ai, final boolean checkPlayable) {
        final java.util.Map<String, CardCollection> memo = PRICING.get();
"""
    if s.count(a) != 1:
        sys.exit(f"{NAME}: getAvailableManaSources not found once")
    s = s.replace(a, """    /** Chimera, Dec 29: cards that are helping to pay in another way while a price is checked on this thread. */
    public static final ThreadLocal<java.util.Collection<Card>> CHIMERA_NOT_SOURCES = new ThreadLocal<>();

    public static CardCollection getAvailableManaSources(final Player ai, final boolean checkPlayable) {
        final CardCollection sources = chimeraManaSources(ai, checkPlayable);
        final java.util.Collection<Card> busy = CHIMERA_NOT_SOURCES.get();
        if (busy != null) {
            sources.removeAll(busy);
        }
        return sources;
    }

    private static CardCollection chimeraManaSources(final Player ai, final boolean checkPlayable) {
        final java.util.Map<String, CardCollection> memo = PRICING.get();
""")
    m.write_text(s, encoding="utf-8")
print(f"{NAME}: ok")
