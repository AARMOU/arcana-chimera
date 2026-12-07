#!/usr/bin/env python3
"""Forge engine changes for very large decks (owner, Dec 5: a 10,188-card Whtz deck took 6 minutes to start and then
ran Forge's process out of its 512 MB).

Measured on CI with a 10,000-card deck (BigDeckMemoryProbe): 554 MB in use, most of it Forge's undo history, which
copies every object of the game -- every card in every library included -- before each of your priority prompts, and
walks all of it again at the next one. Forge's AI rollouts (GameCopier) also rebuilt every library card from its
script for every simulated game.

1. Undo (GameMemento / UndoManager / GameAction): in a game whose libraries hold 300+ cards, a card sitting in a
   library is not copied or walked; the library's order still is. A card that leaves a library is recorded just
   before it moves (UndoManager.leavingLibrary), so taking back a tutor or a "put onto the battlefield" puts the
   card back exactly as it was. Normal-sized games are recorded exactly as before.
2. AI simulations (GameCopier): in a copied game, a library with more than 300 cards keeps its top 40 as real cards,
   then light hidden stand-ins (Forge's own hidden-card placeholder) up to 100 cards. The real game is untouched; this
   only changes what the AI's look-ahead copies (it sees a 100-card library there).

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
        sys.exit(f"patch_forge_big_decks: {path}: expected {count} match(es), found {n}:\n{old[:160]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


MEM = "forge-game/src/main/java/forge/game/undo/GameMemento.java"
UNDO = "forge-game/src/main/java/forge/game/undo/UndoManager.java"
ACTION = "forge-game/src/main/java/forge/game/GameAction.java"
COPIER = "forge-ai/src/main/java/forge/ai/simulation/GameCopier.java"

# --- 1. GameMemento: library cards of big games are opaque; late registration of a card leaving a library ---------
sub(MEM, "import java.lang.reflect.Array;", "import java.lang.reflect.Array;\nimport forge.game.Game;\nimport forge.game.card.Card;\nimport forge.game.player.Player;\nimport forge.game.zone.ZoneType;")

sub(MEM, """        private int gen;
        private GameMemento current;   // the memento being built (receives read problems)""",
    """        private int gen;
        /**
         * Chimera, Dec 6: cards (and their views) sitting in a library of a big game. They are not walked: a library
         * card does not change while it stays there, and one that leaves is registered first (adopt). The library
         * lists themselves are still recorded, so order and contents come back on undo.
         */
        private Set<Object> dormant;
        private boolean bigGame;           // sticky: once a game had big libraries, it stays in this mode
        private boolean adopting;          // adopt(): existing nodes are never re-snapshotted
        static final int BIG_LIBRARIES = 300;
        private GameMemento current;   // the memento being built (receives read problems)""")

sub(MEM, """        private GameMemento run(final Object root, final boolean chained) {
            final boolean hadRegistry = !registry.isEmpty();""",
    """        private void findDormant(final Object root, final boolean chained) {
            dormant = null;
            if (!chained || !(root instanceof Game g)) { return; }
            int total = 0;
            for (Player p : g.getPlayers()) { total += p.getZone(ZoneType.Library).size(); }
            if (total >= BIG_LIBRARIES) { bigGame = true; }
            if (!bigGame) { return; }
            final Set<Object> d = Collections.newSetFromMap(new IdentityHashMap<>(Math.max(16, total * 2)));
            for (Player p : g.getPlayers()) {
                for (Card c : p.getZone(ZoneType.Library).getCards()) { d.add(c); d.add(c.getView()); }
            }
            dormant = d;
        }

        /**
         * Chimera, Dec 6: {@code card} is about to leave a library of a big game. It was not recorded while it sat
         * there (and has not changed since), so its current state is its state at the newest checkpoint: register it
         * now, without a delta, and the next capture records how it changed. Objects already tracked are left alone.
         */
        public void adopt(final Object card) {
            if (last == null || registry.isEmpty() || registry.containsKey(card) || dormant == null) { return; }
            dormant.remove(card);
            if (card instanceof Card c) { dormant.remove(c.getView()); }
            current = last;
            adopting = true;
            wn = 0;
            try {
                enqueue(card);
                for (int wi = 0; wi < wn; wi++) {
                    final Node n = work[wi];
                    final Snap now = snapshot(n);
                    n.snap = now;
                    liveBytes += NODE_BYTES + now.bytes();
                }
            } catch (final RuntimeException | Error e) {
                reset();
                throw e;
            } finally {
                adopting = false;
                releaseScratch();
            }
        }

        private GameMemento run(final Object root, final boolean chained) {
            findDormant(root, chained);
            final boolean hadRegistry = !registry.isEmpty();""")

sub(MEM, """        private void enqueue(Object v) {
            if (v == null || kindOf(v.getClass()) == Kind.LEAF) { return; }
            Node n = registry.get(v);
            if (n == null) {""",
    """        private void enqueue(Object v) {
            if (v == null || kindOf(v.getClass()) == Kind.LEAF) { return; }
            if (dormant != null && dormant.contains(v)) { return; }
            Node n = registry.get(v);
            if (n != null && adopting) { return; }
            if (n == null) {""")

# reset() must also forget the sticky mode's set (the flag itself survives: the game is still big)
sub(MEM, """            last = null;
            current = null;
            recording = false;
        }

        /** Captures the graph below {@code root} as the next memento of this recorder's history. */""",
    """            last = null;
            current = null;
            recording = false;
            dormant = null;
        }

        /** Captures the graph below {@code root} as the next memento of this recorder's history. */""")

# --- UndoManager: the hook GameAction calls -------------------------------------------------------------------
sub(UNDO, """    public synchronized int depth() { return Math.max(0, stack.size() - 1); }""",
    """    public synchronized int depth() { return Math.max(0, stack.size() - 1); }

    /**
     * Chimera, Dec 6. Game thread, just before {@code card} leaves a library (GameAction.changeZone). In a game with
     * big libraries, library cards are not recorded while they sit there; this records the card before it changes.
     */
    public void leavingLibrary(final Object card) {
        if (mode == Mode.OFF) { return; }
        try {
            recorder.adopt(card);
        } catch (final RuntimeException | OutOfMemoryError ex) {
            dropHistory("Undo snapshot failed: " + ex);
        }
    }""")

# --- GameAction: call it ----------------------------------------------------------------------------------------
sub(ACTION, """    private Card changeZone(final Zone zoneFrom, Zone zoneTo, final Card c, Integer position, SpellAbility cause, Map<AbilityKey, Object> params) {
""", """    private Card changeZone(final Zone zoneFrom, Zone zoneTo, final Card c, Integer position, SpellAbility cause, Map<AbilityKey, Object> params) {
        if (zoneFrom != null && zoneFrom.is(ZoneType.Library) && !game.isSimulationCopy()) {
            game.getUndoManager().leavingLibrary(c); // Chimera: big libraries are not walked by undo until a card leaves
        }
""")

# --- 2. GameCopier: deep library cards of huge libraries become hidden stand-ins in AI simulations -------------
sub(COPIER, """        for (ZoneType zone : ZONES) {
            for (Card card : origGame.getCardsIn(zone)) {
                addCard(newGame, zone, card, aiPlayer);
            }""", """        // Chimera, Dec 6: a 10,000-card library was rebuilt from its card scripts for every simulated game, and each
        // card added redid the library's whole view (profiled: 60% of the AI's time). A library of 300+ is copied as
        // its top 40 cards, then hidden stand-ins up to 100 cards; the rest is left out of the look-ahead (a card
        // that is still asked for gets a stand-in then, see find).
        deepLibrary = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        omittedLibrary = new java.util.IdentityHashMap<>();
        for (Player p : origGame.getPlayers()) {
            if (p.getZone(ZoneType.Library).size() <= HUGE_LIBRARY) { continue; }
            int i = 0;
            for (Card c : p.getZone(ZoneType.Library).getCards()) {
                if (i >= COPIED_AT_MOST) { omittedLibrary.put(c, p); }
                else if (i >= KEPT_ON_TOP) { deepLibrary.add(c); }
                i++;
            }
        }
        omittedInto = newGame;
        for (ZoneType zone : ZONES) {
            for (Card card : origGame.getCardsIn(zone)) {
                if (omittedLibrary.containsKey(card)) { continue; }
                addCard(newGame, zone, card, aiPlayer);
            }""")

sub(COPIER, """    private static final boolean PRUNE_HIDDEN_INFO = false;""",
    """    private static final boolean PRUNE_HIDDEN_INFO = false;
    private static final int HUGE_LIBRARY = 300, KEPT_ON_TOP = 40, COPIED_AT_MOST = 100;
    private java.util.Set<Card> deepLibrary = java.util.Collections.emptySet();
    private java.util.Map<Card, Player> omittedLibrary = java.util.Collections.emptyMap();
    private Game omittedInto;""")

sub(COPIER, """            if (PRUNE_HIDDEN_INFO && aiPlayer != null && !c.getView().canBeShownTo(aiPlayer.getView())) {""",
    """            if (deepLibrary.contains(c)
                    || PRUNE_HIDDEN_INFO && aiPlayer != null && !c.getView().canBeShownTo(aiPlayer.getView())) {""")

sub(COPIER, """        T result = null;
        if (o instanceof Card) {
            result = (T) cardMap.get(o);
            if (result != null) {
                return result;""", """        T result = null;
        if (o instanceof Card) {
            result = (T) cardMap.get(o);
            if (result == null && omittedLibrary.containsKey(o) && omittedInto != null) {
                // Chimera: a card deep in a huge library that the look-ahead left out
                final Card stand = new Card(((Card) o).getId(), hidden_info_card, omittedInto);
                stand.setOwner(playerMap.get(omittedLibrary.get(o)));
                cardMap.put((Card) o, stand);
                result = (T) stand;
            }
            if (result != null) {
                return result;""")

# --- 3. The real game: per-event scans over a 10,000-card library (profiled Dec 6: 53% replacement-effect lookups,
#        35% continuous effects that look at libraries) ---------------------------------------------------------
STATE = "forge-game/src/main/java/forge/game/card/CardState.java"
CONT = "forge-game/src/main/java/forge/game/staticability/StaticAbilityContinuous.java"

# Every replacement check visits every card in the game, and re-validated each card's cached list (types, subtypes,
# counters) on every visit. A card sitting in a big library keeps the list it had while its traits are unchanged:
# counters can't be there, and types/subtypes don't change there.
sub(STATE, """            return buildReplacementEffects(rulesHost); // unknown table implementation: never cache
        }

        CardState left = null;
        CardState right = null;
        if (getStateName().equals(CardStateName.Original)) {
            if (getCard().hasState(CardStateName.LeftSplit))
                left = getCard().getState(CardStateName.LeftSplit);""", """            return buildReplacementEffects(rulesHost); // unknown table implementation: never cache
        }

        final forge.game.zone.Zone home = card.getZone();
        if (home != null && home.is(forge.game.zone.ZoneType.Library) && home.size() >= 300) {
            // Chimera, Dec 6: a card in a big library keeps its list while its traits and own effects are unchanged
            final ReplacementEffectsCache kept = rulesHost ? replacementCacheRules : replacementCacheNoRules;
            if (kept != null && kept.traits == traits && kept.traitsByText == traitsByText
                    && kept.keywords == cachedKeywords && kept.ownVersion == replacementEffectsStamp()) {
                return kept.value.isEmpty() ? kept.value : kept.value.shareCopy();
            }
        }

        CardState left = null;
        CardState right = null;
        if (getStateName().equals(CardStateName.Original)) {
            if (getCard().hasState(CardStateName.LeftSplit))
                left = getCard().getState(CardStateName.LeftSplit);""")

# A continuous effect that works on "the top card of a library" (Future Sight, Bolas's Citadel, Courser of Kruphix...)
# tested every card of every library on every state check. Only a library's top card can be its top card.
sub(CONT, """        } else if (stAb.hasParam("AffectedZone")) {
            affectedCards.addAll(game.getCardsIn(ZoneType.listValueOf(stAb.getParam("AffectedZone"))));
        } else {
            affectedCards.addAll(game.getCardsIn(ZoneType.Battlefield));
        }""", """        } else if (stAb.hasParam("AffectedZone")) {
            final List<ZoneType> zones = ZoneType.listValueOf(stAb.getParam("AffectedZone"));
            if (zones.contains(ZoneType.Library) && onlyTopsOfLibraries(stAb.getParam("Affected"))) {
                for (final Player p : game.getPlayers()) {
                    final CardCollectionView library = p.getCardsIn(ZoneType.Library);
                    if (!library.isEmpty()) {
                        affectedCards.add(library.get(0));
                    }
                }
            } else {
                affectedCards.addAll(game.getCardsIn(zones));
            }
        } else {
            affectedCards.addAll(game.getCardsIn(ZoneType.Battlefield));
        }""")
sub(CONT, """    public static CardCollectionView getAffectedCards(final StaticAbility stAb, final CardCollectionView preList) {""",
    """    /**
     * Chimera, Dec 6: true when every alternative of an Affected$ list requires "TopLibrary" (exactly that property:
     * the top card of its owner's library). Such a card can only be the top card of a library.
     */
    static boolean onlyTopsOfLibraries(final String affected) {
        if (affected == null || affected.isEmpty()) {
            return false;
        }
        for (final String alternative : affected.split(",")) {
            final int dot = alternative.indexOf('.');
            boolean top = false;
            if (dot >= 0) {
                for (final String property : alternative.substring(dot + 1).split("[+]")) {
                    if (property.trim().equals("TopLibrary")) {
                        top = true;
                    }
                }
            }
            if (!top) {
                return false;
            }
        }
        return true;
    }

    public static CardCollectionView getAffectedCards(final StaticAbility stAb, final CardCollectionView preList) {""")

# Every reset of active triggers asks every card for its triggers, and that list was rebuilt each time. A card in a
# big library keeps the list it had while its own triggers, traits and keywords are unchanged.
sub(STATE, """    public final FCollectionView<Trigger> getTriggers() {
        FCollection<Trigger> result = new FCollection<>(triggers);""", """    private FCollection<Trigger> libraryTriggers, libraryTriggersFrom;
    private Object libraryTriggersTraits, libraryTriggersTraitsByText;
    private KeywordCollection libraryTriggersKeywords;
    private int libraryTriggersVersion = -1;

    public final FCollectionView<Trigger> getTriggers() {
        // Chimera, Dec 6: cached for a card sitting in a big library (see getReplacementEffects)
        final forge.game.zone.Zone home = card.getZone();
        Object traitsNow = null, traitsByTextNow = null;
        if (home != null && home.is(forge.game.zone.ZoneType.Library) && home.size() >= 300) {
            traitsNow = FSnapshotTable.versionOf(card.getChangedCardTraits());
            traitsByTextNow = FSnapshotTable.versionOf(card.getChangedCardTraitsByText());
            if (traitsNow != null && traitsByTextNow != null && libraryTriggers != null
                    && libraryTriggersFrom == triggers && libraryTriggersVersion == triggers.version()
                    && libraryTriggersTraits == traitsNow && libraryTriggersTraitsByText == traitsByTextNow
                    && libraryTriggersKeywords == cachedKeywords) {
                return libraryTriggers.isEmpty() ? libraryTriggers : libraryTriggers.shareCopy();
            }
        }
        final FCollection<Trigger> result = getTriggersBuilt();
        if (traitsNow != null && traitsByTextNow != null) {
            libraryTriggers = result;
            libraryTriggersFrom = triggers;
            libraryTriggersVersion = triggers.version();
            libraryTriggersTraits = traitsNow;
            libraryTriggersTraitsByText = traitsByTextNow;
            libraryTriggersKeywords = cachedKeywords;
            return result.shareCopy();
        }
        return result;
    }

    private FCollection<Trigger> getTriggersBuilt() {
        FCollection<Trigger> result = new FCollection<>(triggers);""")

# Which continuous effects still look through whole libraries (printed once per card, for the logs)
sub(CONT, """            } else {
                affectedCards.addAll(game.getCardsIn(zones));
            }""", """            } else {
                if (zones.contains(ZoneType.Library) && LIBRARY_SCANNERS.add(hostCard.getName())) {
                    System.out.println("Chimera: " + hostCard.getName() + " has a continuous effect on library cards ("
                            + stAb.getParam("Affected") + ")");
                }
                affectedCards.addAll(game.getCardsIn(zones));
            }""")
sub(CONT, """    static boolean onlyTopsOfLibraries(final String affected) {""", """    private static final Set<String> LIBRARY_SCANNERS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    static boolean onlyTopsOfLibraries(final String affected) {""")

# --- Owner, Dec 6 ("Ok go"): no undo snapshots on the opponents' turns ------------------------------------------------
# Forge saved a snapshot of the whole game at every stop where you had priority, including every stop of every AI
# turn (the app passes most of them for you). With a token-heavy board that was about a quarter of Forge's time.
# And almost all of them were thrown away: anything random since your last stop (a shuffle, the AI's own search)
# clears the history. Forge's own switch for this: on an opponent's turn the history ends there ("Opponent's
# turn"), and your own turn starts a fresh one at its first stop, so undo works through your turn as before. What
# goes: taking back something you did during an AI's turn.
sub(UNDO, """    public static final boolean OWN_TURN_ONLY = false;""",
    """    public static final boolean OWN_TURN_ONLY = true; // Chimera: no snapshots on the opponents' turns (owner, Dec 6)""")

print("patch_forge_big_decks: applied")
