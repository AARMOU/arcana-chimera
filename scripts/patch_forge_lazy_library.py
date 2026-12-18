#!/usr/bin/env python3
"""Forge: cards deep in a huge library are loaded only when the game needs them (owner, Dec 6: "Yes but make sure
you minimize risks as much as possible").

Measured on the phone (Dec 6, 47-turn game with a 10,188-card Whtz deck): Forge sat at 440-505 MB of its 512 MB;
the 10,000 fully built library cards alone take ~300 MB, and late-game waits were up to 40% memory clean-up.

How it works, and why it is safe:
- Only in a library section of 300+ cards (Match.preparePlayerZone), and only for plain single-faced cards whose
  rules can't do anything while they sit in a library (see dormantEligible: no split/DFC/variants, no */* or other
  characteristic-defining abilities, no Changeling/Devoid, no static that works outside the battlefield, no trigger or
  replacement effect that can be active in a library, no ability activated from a library). Everything else is built
  in full, exactly as before.
- Such a card is created with everything a library card shows: name, mana cost, colour, types, power/toughness,
  loyalty, text, set and picture. Its abilities, triggers, static and replacement effects, keywords and SVars are
  built the first time anything asks for them (CardState's accessors), which is the same code Forge runs when it
  creates a card (readCardFace + buildAbilities), on the same Card object. So a search for "a creature card with
  flying", a "cast the top card of your library" effect, an AI or rules check that reads a library card's abilities:
  each of these loads the cards it looks at, and gets exactly what it got before.
- A card leaving its library is always loaded first (GameAction.changeZone), before replacement effects or triggers
  look at it.
- The scans that visit every card in the game on every event (replacement effects, active triggers, continuous
  effects) skip unloaded cards: by the eligibility rule above they have nothing that can apply from a library.
- Anything else that touches all cards just loads them: slower and bigger again, never wrong. Forge prints one line
  with the caller when more than 500 library cards had to be loaded, so such a path can be found.

Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

forge = Path(sys.argv[1] if len(sys.argv) > 1 else "third_party/forge")


def sub(path, old, new, count=1):
    p = forge / path
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    n = s.count(old)
    if n != count:
        sys.exit(f"patch_forge_lazy_library: {path}: expected {count} match(es), found {n}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


def wake_after(path, signature, code="        card.chimeraWake(); // Chimera: load a lazily created library card first\n"):
    """Insert `code` as the first line of the method whose signature line (ending in '{') is given."""
    p = forge / path
    s = p.read_text(encoding="utf-8")
    line = signature + "\n"
    if line + code in s:
        return
    n = s.count(line)
    if n != 1:
        sys.exit(f"patch_forge_lazy_library: {path}: signature found {n} times: {signature}")
    p.write_text(s.replace(line, line + code), encoding="utf-8")


CARD = "forge-game/src/main/java/forge/game/card/Card.java"
STATE = "forge-game/src/main/java/forge/game/card/CardState.java"
FACTORY = "forge-game/src/main/java/forge/game/card/CardFactory.java"
MATCH = "forge-game/src/main/java/forge/game/Match.java"
ACTION = "forge-game/src/main/java/forge/game/GameAction.java"
REPL = "forge-game/src/main/java/forge/game/replacement/ReplacementHandler.java"
TRIG = "forge-game/src/main/java/forge/game/trigger/TriggerHandler.java"
CONT = "forge-game/src/main/java/forge/game/staticability/StaticAbilityContinuous.java"

# --- Card: the marker -------------------------------------------------------------------------------------------
sub(CARD, """    public static Card fromPaperCard(IPaperCard pc, Player owner) {""",
    """    /** Chimera, Dec 6: set while this library card's abilities are not built yet (see CardFactory.getDormantCard). */
    private volatile ICardFace chimeraDormantFace;
    public final boolean isChimeraDormant() {
        return chimeraDormantFace != null;
    }
    final void setChimeraDormantFace(final ICardFace face) {
        chimeraDormantFace = face;
    }
    /** Takes the face to build from, once; null when the card is already built. */
    final synchronized ICardFace takeChimeraDormantFace() {
        final ICardFace f = chimeraDormantFace;
        chimeraDormantFace = null;
        return f;
    }
    /** Swaps fields without view updates, so abilities are built in the same context as at creation (see wakeDormant). */
    final Zone chimeraSwapZone(final Zone z) {
        final Zone old = currentZone;
        currentZone = z;
        return old;
    }
    final Player chimeraSwapOwner(final Player p) {
        final Player old = owner;
        owner = p;
        return old;
    }
    final Player chimeraSwapController(final Player p) {
        final Player old = controller;
        controller = p;
        return old;
    }

    /** Builds this card's abilities now if they were left for later. */
    public final void chimeraWake() {
        if (chimeraDormantFace != null) {
            CardFactory.wakeDormant(this);
        }
    }

    public static Card fromPaperCard(IPaperCard pc, Player owner) {""")

# --- CardFactory: build without traits, and build the traits later ----------------------------------------------
sub(FACTORY, """        // Negative card Id's are for view purposes only
        if (c.getId() >= 0) {
""", """        // Negative card Id's are for view purposes only
        if (c.getId() >= 0 && !CHIMERA_SKIP_TRAITS.get()) {
            readFaceTraits(c, face, variantName);
        }
    }

    /** The part of readCardFace that builds a face's abilities, triggers, effects, keywords and SVars. */
    private static void readFaceTraits(final Card c, final ICardFace face, final String variantName) {
        {
""")

sub(FACTORY, """    public static Card getCard(final IPaperCard cp, final Player owner, final Game game) {""",
    """    // ---- Chimera, Dec 6: lazily built library cards (scripts/patch_forge_lazy_library.py) --------------------------
    private static final ThreadLocal<Boolean> CHIMERA_SKIP_TRAITS = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final java.util.concurrent.atomic.AtomicInteger CHIMERA_WAKES = new java.util.concurrent.atomic.AtomicInteger();
    private static volatile boolean chimeraBulkReported;

    /** How many lazily created library cards have been built since Forge started (for the proofs and the logs). */
    public static int chimeraWakes() {
        return CHIMERA_WAKES.get();
    }

    private static String chimeraParam(final String script, final String key) {
        final int i = script.indexOf(key + "$");
        if (i < 0) {
            return null;
        }
        final int end = script.indexOf('|', i);
        return script.substring(i + key.length() + 1, end < 0 ? script.length() : end).trim();
    }

    private static boolean chimeraZoneReachesLibrary(final String zones) {
        return zones.contains("Library") || zones.contains("All") || zones.contains("Any");
    }

    /**
     * A card may be created without its abilities only if nothing about it can matter while it sits in a library
     * except what is set up front (name, cost, colour, types, power/toughness, text): one plain face, printed
     * power/toughness, no characteristic-defining or outside-the-battlefield statics, no Changeling/Devoid, and no
     * trigger, replacement effect or activated ability that can be active in a library.
     */
    static boolean dormantEligible(final IPaperCard cp) {
        final CardRules rules = cp.getRules();
        if (rules == null || cp.isToken() || rules.getSplitType() != CardSplitType.None) {
            return false;
        }
        final ICardFace face = rules.getMainPart();
        if (face == null || face.hasFunctionalVariants() || rules.getOtherPart() != null) {
            return false;
        }
        if ((face.getPower() != null && face.getPower().contains("*"))
                || (face.getToughness() != null && face.getToughness().contains("*"))) {
            return false;
        }
        for (final String k : face.getKeywords()) {
            if (k.startsWith("Changeling") || k.startsWith("Devoid") || k.startsWith("MayEffectFromOpeningDeck")) {
                return false;
            }
        }
        for (final String s : face.getStaticAbilities()) {
            if (s.contains("EffectZone") || s.contains("CharacteristicDefining")) {
                return false;
            }
        }
        for (final String t : face.getTriggers()) {
            final String z = chimeraParam(t, "TriggerZones");
            if (z == null ? !t.contains("Card.Self") : chimeraZoneReachesLibrary(z)) {
                return false;
            }
        }
        for (final String r : face.getReplacements()) {
            final String z = chimeraParam(r, "ActiveZones");
            if (z == null ? !r.contains("Card.Self") : chimeraZoneReachesLibrary(z)) {
                return false;
            }
        }
        for (final String a : face.getAbilities()) {
            final String z = chimeraParam(a, "ActivationZone");
            if (z != null && chimeraZoneReachesLibrary(z)) {
                return false;
            }
        }
        return true;
    }

    /** As getCard, for a card that goes into a huge library: its abilities are built when first needed. */
    public static Card getDormantCard(final IPaperCard cp, final Player owner) {
        final Game game = owner.getGame();
        if (!dormantEligible(cp)) {
            return getCard(cp, owner, game);
        }
        final Card c;
        CHIMERA_SKIP_TRAITS.set(Boolean.TRUE);
        try {
            c = readCard(cp, game.nextCardId(), game);
        } finally {
            CHIMERA_SKIP_TRAITS.set(Boolean.FALSE);
        }
        if (c.hasAlternateState()) { // not expected for an eligible card; build it in full to be safe
            final Card full = getCard(cp, owner, game);
            return full;
        }
        c.setOwner(owner);
        c.setSetCode(cp.getEdition());
        c.setRarity(cp.getRarity());
        c.setImageKey(cp.getImageKey(false));
        c.setGamePieceType(c.getRules().getType().getGamePieceType());
        CardTranslation.buildOracleMapping(cp.getRules().getMainPart().getName(), cp.getRules().getMainPart().getOracleText(), null);
        c.updateStateForView();
        c.setChimeraDormantFace(cp.getRules().getMainPart());
        return c;
    }

    /** Builds a lazily created card's abilities: the same steps getCard runs, on the same card. */
    static void wakeDormant(final Card c) {
        synchronized (c) {
            final ICardFace face = c.takeChimeraDormantFace();
            if (face == null) {
                return;
            }
            final CardStateName was = c.getCurrentStateName();
            if (was != CardStateName.Original) {
                c.setState(CardStateName.Original, false);
            }
            // The same context getCard builds in: the face is read before the card has an owner, the abilities are
            // set up after; the card is in no zone yet (a modal spell's description, for one, looks at its zone).
            final forge.game.zone.Zone zone = c.chimeraSwapZone(null);
            final Player owner = c.chimeraSwapOwner(null), controller = c.chimeraSwapController(null);
            try {
                readFaceTraits(c, face, null);
                c.chimeraSwapOwner(owner);
                c.chimeraSwapController(controller);
                buildAbilities(c);
            } finally {
                c.chimeraSwapOwner(owner);
                c.chimeraSwapController(controller);
                c.chimeraSwapZone(zone);
            }
            if (was != CardStateName.Original && c.hasState(was)) {
                c.setState(was, false);
            }
        }
        final int n = CHIMERA_WAKES.incrementAndGet();
        if (n >= 500 && !chimeraBulkReported) {
            chimeraBulkReported = true;
            final StringBuilder b = new StringBuilder("Chimera: 500 library cards loaded so far; this one by:");
            for (final StackTraceElement e : new Throwable().getStackTrace()) {
                b.append("\\n    at ").append(e);
            }
            System.out.println(b);
        }
    }

    public static Card getCard(final IPaperCard cp, final Player owner, final Game game) {""")

# --- Match: huge library sections are created lazily ----------------------------------------------------------
sub(MATCH, """        PlayerZone library = player.getZone(zoneType);
        List<Card> newLibrary = new ArrayList<>();
        for (final Entry<PaperCard, Integer> stackOfCards : section) {
            final PaperCard cp = stackOfCards.getKey();
            for (int i = 0; i < stackOfCards.getValue(); i++) {
                final Card card = Card.fromPaperCard(cp, player);""", """        PlayerZone library = player.getZone(zoneType);
        List<Card> newLibrary = new ArrayList<>();
        // Chimera, Dec 6: a 300+ card library builds each card's abilities when first needed (CardFactory.getDormantCard)
        int sectionSize = 0;
        for (final Entry<PaperCard, Integer> stackOfCards : section) {
            sectionSize += stackOfCards.getValue();
        }
        final boolean lazy = zoneType == ZoneType.Library && sectionSize >= 300;
        for (final Entry<PaperCard, Integer> stackOfCards : section) {
            final PaperCard cp = stackOfCards.getKey();
            for (int i = 0; i < stackOfCards.getValue(); i++) {
                final Card card = lazy ? forge.game.card.CardFactory.getDormantCard(cp, player) : Card.fromPaperCard(cp, player);""")

# --- GameAction: a card leaving its library is built first ---------------------------------------------------
sub(ACTION, """        if (zoneFrom != null && zoneFrom.is(ZoneType.Library) && !game.isSimulationCopy()) {
            game.getUndoManager().leavingLibrary(c); // Chimera: big libraries are not walked by undo until a card leaves
        }""", """        if (zoneFrom != null && zoneFrom.is(ZoneType.Library)) {
            c.chimeraWake(); // Chimera: a lazily created library card gets its abilities before it moves
        }
        if (zoneFrom != null && zoneFrom.is(ZoneType.Library) && !game.isSimulationCopy()) {
            game.getUndoManager().leavingLibrary(c); // Chimera: big libraries are not walked by undo until a card leaves
        }""")

# --- Player: the opening-deck effects scan (MayEffectFromOpeningDeck keeps a card from being lazy) ------------
PLAYER = "forge-game/src/main/java/forge/game/player/Player.java"
sub(PLAYER, """        for (final Card c : List.copyOf(getCardsIn(ZoneType.Library))) { //Copy the list so ChangeZone effects don't trigger concurrent modification.
            for (KeywordInterface inst : c.getKeywords()) {""", """        for (final Card c : List.copyOf(getCardsIn(ZoneType.Library))) { //Copy the list so ChangeZone effects don't trigger concurrent modification.
            if (c.isChimeraDormant()) {
                continue; // Chimera: a lazily created card has no opening-deck effect (CardFactory.dormantEligible)
            }
            for (KeywordInterface inst : c.getKeywords()) {""")

# --- The every-event scans skip cards that have nothing to offer from a library -------------------------------
sub(ACTION, """        game.forEachCardInGame(c -> {
            // need to get Card from preList if able
            final Card co = preList.get(c);""", """        game.chimeraForEachAwakeCard(c -> {
            if (c.isChimeraDormant()) {
                return true; // Chimera: a lazily created library card has no static abilities that work there
            }
            // need to get Card from preList if able
            final Card co = preList.get(c);""")
sub(REPL, """        game.forEachCardInGame(crd -> {
            Card c = preList == null ? crd : preList.get(crd);""", """        game.chimeraForEachAwakeCard(crd -> {
            if (crd.isChimeraDormant()) {
                return true; // Chimera: a lazily created library card has no replacement effects that work there
            }
            Card c = preList == null ? crd : preList.get(crd);""")
sub(REPL, """        game.forEachCardInGame(new Visitor<Card>() {
            @Override
            public boolean visit(Card c) {
                for (final ReplacementEffect re : c.getReplacementEffects()) {""", """        game.chimeraForEachAwakeCard(new Visitor<Card>() {
            @Override
            public boolean visit(Card c) {
                if (c.isChimeraDormant()) {
                    return true; // Chimera: nothing that works from a library
                }
                for (final ReplacementEffect re : c.getReplacementEffects()) {""")
sub(TRIG, """        activeTriggers.clear();
        game.forEachCardInGame(c -> {""", """        activeTriggers.clear();
        game.chimeraForEachAwakeCard(c -> {
            if (c.isChimeraDormant()) {
                return true; // Chimera: a lazily created library card has no triggers that work there
            }""")

# --- CardState: every read of abilities, triggers, effects, keywords or SVars builds a lazy card first --------
for sig in [
    "    public final KeywordCollection getCachedKeywords() {",
    "    public final Collection<KeywordInterface> getCachedKeyword(final Keyword keyword) {",
    "    public final boolean hasKeyword(Keyword key) {",
    "    public final Collection<KeywordInterface> getIntrinsicKeywords() {",
    "    public final boolean hasIntrinsicKeyword(String k) {",
    "    public final boolean hasIntrinsicKeyword(Keyword k) {",
    "    public final FCollectionView<SpellAbility> getSpellAbilities() {",
    "    public final FCollectionView<SpellAbility> getManaAbilities() {",
    "    public final FCollectionView<SpellAbility> getNonManaAbilities() {",
    "    public final FCollectionView<Trigger> getTriggers() {",
    "    public final FCollectionView<StaticAbility> getStaticAbilities() {",
    "    public FCollectionView<ReplacementEffect> getReplacementEffects(boolean rulesHost) {",
    "    public final boolean hasReplacementEffect(final ReplacementEffect re) {",
    "    public final boolean hasReplacementEffect(final int id) {",
    "    public final ReplacementEffect getReplacementEffect(final int id) {",
    "    public final Map<String, String> getSVars() {",
    "    public final String getSVar(final String var) {",
    "    public final boolean hasSVar(final String var) {",
]:
    wake_after(STATE, sig)
wake_after(STATE, "    public final void copyFrom(final CardState source, final boolean lki, final CardTraitBase ctb) {",
           "        source.getCard().chimeraWake(); // Chimera: copying a lazily created library card copies all of it\n")
wake_after(STATE, "    public final void addAbilitiesFrom(final CardState source, final boolean lki) {",
           "        source.getCard().chimeraWake(); // Chimera: copying a lazily created library card copies all of it\n")

# --- The small one: a continuous effect on "the card itself" looked through every affected zone --------------
sub(CONT, """            if (zones.contains(ZoneType.Library) && onlyTopsOfLibraries(stAb.getParam("Affected"))) {""",
    """            if ("Card.Self".equals(stAb.getParam("Affected"))) {
                // Chimera, Dec 6 (Armor of Thorns): only the card itself can pass, so only it is looked at
                final forge.game.zone.Zone home = game.getZoneOf(hostCard);
                if (home != null && zones.contains(home.getZoneType())) {
                    affectedCards.add(hostCard);
                }
            } else if (zones.contains(ZoneType.Library) && onlyTopsOfLibraries(stAb.getParam("Affected"))) {""")

# --- FSnapshotTable: one shared empty snapshot (every Card holds ~33 of these tables, almost all empty) ---------
# Snapshots are immutable once published (writes copy: see put/remove/hashCopy), so all empty tables of a kind can
# share one empty snapshot. Measured Dec 6: 238,000 empty sorted snapshots and 139,000 empty Guava tables for a
# 10,000-card game. versionOf() still changes on every write and is the same only for equal (empty) content.
FST = "forge-core/src/main/java/forge/util/collect/FSnapshotTable.java"
sub(FST, """        static final Object[] NO_DATA = new Object[0];
""", """        static final Object[] NO_DATA = new Object[0];
        /** Chimera: the one empty sorted snapshot, shared by all empty tree tables. */
        static final SortedSnap EMPTY = new SortedSnap(NO_DATA, 0);
""")
sub(FST, """            if (n == 1) {
                return new SortedSnap<>(NO_DATA, 0);
            }""", """            if (n == 1) {
                return (SortedSnap<R, C, V>) EMPTY;
            }""")
sub(FST, """        return new FSnapshotTable<R, C, V>(true, new SortedSnap<R, C, V>(SortedSnap.NO_DATA, 0));""",
    """        return new FSnapshotTable<R, C, V>(true, (SortedSnap<R, C, V>) SortedSnap.EMPTY);""")
sub(FST, """        return new FSnapshotTable<R, C, V>(false, new HashSnap<R, C, V>(HashBasedTable.<R, C, V>create()));""",
    """        return new FSnapshotTable<R, C, V>(false, (HashSnap<R, C, V>) EMPTY_HASH);""")
sub(FST, """        snap = sorted ? new SortedSnap<R, C, V>(SortedSnap.NO_DATA, 0) : new HashSnap<R, C, V>(HashBasedTable.<R, C, V>create());""",
    """        snap = sorted ? (SortedSnap<R, C, V>) SortedSnap.EMPTY : (HashSnap<R, C, V>) EMPTY_HASH;""")
sub(FST, """        snap = w == 0 ? new SortedSnap<R, C, V>(SortedSnap.NO_DATA, 0) : new SortedSnap<R, C, V>(Arrays.copyOf(out, 3 * w), w);""",
    """        snap = w == 0 ? (SortedSnap<R, C, V>) SortedSnap.EMPTY : new SortedSnap<R, C, V>(Arrays.copyOf(out, 3 * w), w);""")
sub(FST, """    private FSnapshotTable(boolean sorted, Snap<R, C, V> initial) {""",
    """    /** Chimera: the one empty hash snapshot; its Guava table is never written (writes copy it first). */
    private static final HashSnap EMPTY_HASH = new HashSnap(HashBasedTable.create());

    private FSnapshotTable(boolean sorted, Snap<R, C, V> initial) {""")

# --- Owner, Dec 6 (Build 150, turn 25 took 234 s): the every-event scans still walked all 10,000 library cards -------
# They skipped each unloaded card, but the walk itself ran on every rules question: with ~75 Squirrel tokens the AI
# asks "can this tap?" thousands of times per decision, and each question walked the whole game. Measured on desktop
# with 60 tokens: one tap check 0.52 ms with the 10,000-card deck vs 0.04 ms with a 99-card deck; one state-based
# check 25 ms vs 6 ms. A library of 300+ cards now keeps the list of its loaded cards (in library order), rebuilt
# only when the library changes or a card is loaded, and the four scans above ("The every-event scans skip...")
# visit that list instead (Game.chimeraForEachAwakeCard). They skipped
# every unloaded card already, so they see exactly the same cards in the same order.
ZONE = "forge-game/src/main/java/forge/game/zone/Zone.java"
GAME = "forge-game/src/main/java/forge/game/Game.java"
sub(ZONE, """    protected void onChanged() {
    }
""", """    protected void onChanged() {
    }

    // Chimera: the loaded cards of a huge library, for the every-event scans (see chimeraAwakeCards)
    private int chimeraVersion;
    private List<Card> chimeraAwake;
    private int chimeraAwakeVersion = -1, chimeraAwakeWakes = -1, chimeraAwakeSize = -1;

    /**
     * Chimera: this zone's cards without the lazily created (unloaded) ones, in zone order. Small zones return their
     * own list. The cached list is never changed once built (a stale one is replaced), so a scan holding it is safe
     * even if the library changes during the scan.
     */
    public final List<Card> chimeraAwakeCards() {
        if (cardList.size() < 300) {
            return cardList;
        }
        final int wakes = CardFactory.chimeraWakes();
        List<Card> awake = chimeraAwake;
        if (awake == null || chimeraAwakeVersion != chimeraVersion || chimeraAwakeWakes != wakes || chimeraAwakeSize != cardList.size()) {
            final int version = chimeraVersion, size = cardList.size();
            awake = new ArrayList<>();
            for (int i = 0; i < cardList.size(); i++) {
                final Card c = cardList.get(i);
                if (!c.isChimeraDormant()) {
                    awake.add(c);
                }
            }
            chimeraAwake = awake;
            chimeraAwakeVersion = version;
            chimeraAwakeWakes = wakes;
            chimeraAwakeSize = size;
        }
        return awake;
    }
""")
sub(ZONE, """    public final void reorder(final Card c, final int index) {
        cardList.remove(c);""", """    public final void reorder(final Card c, final int index) {
        chimeraVersion++;
        cardList.remove(c);""")
sub(ZONE, """        if ((zoneType == ZoneType.Battlefield || !c.isToken() || c.getCurrentStateName() == CardStateName.PreparedSpell) || (zoneType == ZoneType.Stack && c.getCopiedPermanent() != null)) {
            if (index == null) {""", """        if ((zoneType == ZoneType.Battlefield || !c.isToken() || c.getCurrentStateName() == CardStateName.PreparedSpell) || (zoneType == ZoneType.Stack && c.getCopiedPermanent() != null)) {
            chimeraVersion++;
            if (index == null) {""")
sub(ZONE, """    public void remove(final Card c) {
        if (cardList.remove(c)) {""", """    public void remove(final Card c) {
        chimeraVersion++;
        if (cardList.remove(c)) {""")
sub(ZONE, """    public final void setCards(final Iterable<Card> cards) {
        cardList.clear();""", """    public final void setCards(final Iterable<Card> cards) {
        chimeraVersion++;
        cardList.clear();""")
sub(ZONE, """    public final void removeAllCards(boolean forcedWithoutEvents) {
        if (forcedWithoutEvents) {""", """    public final void removeAllCards(boolean forcedWithoutEvents) {
        chimeraVersion++;
        if (forcedWithoutEvents) {""")
sub(ZONE, """    public void shuffle() {
        Collections.shuffle(cardList, MyRandom.getRandom());""", """    public void shuffle() {
        chimeraVersion++;
        Collections.shuffle(cardList, MyRandom.getRandom());""")
sub(ZONE, """    protected void sort() {
        cardList.sort(COMPARATOR);""", """    protected void sort() {
        chimeraVersion++;
        cardList.sort(COMPARATOR);""")
sub(GAME, """    public void forEachCardInGame(Visitor<Card> visitor) {
        forEachCardInGame(visitor, false);
    }""", """    public void forEachCardInGame(Visitor<Card> visitor) {
        forEachCardInGame(visitor, false);
    }

    /**
     * Chimera: forEachCardInGame for a visitor that skips every lazily created (unloaded) library card: the same
     * cards in the same order, without walking a huge library's unloaded cards (Zone.chimeraAwakeCards).
     */
    public void chimeraForEachAwakeCard(Visitor<Card> visitor) {
        chimeraForEachAwakeCard(visitor, false);
    }
    public void chimeraForEachAwakeCard(Visitor<Card> visitor, boolean withSideboard) {
        for (final Player player : getPlayers()) {
            if (!visitor.visitAll(player.getZone(ZoneType.Graveyard).getCards())) {
                return;
            }
            if (!visitor.visitAll(player.getZone(ZoneType.Hand).getCards())) {
                return;
            }
            if (!visitor.visitAll(player.getZone(ZoneType.Library).chimeraAwakeCards())) {
                return;
            }
            if (!visitor.visitAll(player.getZone(ZoneType.Battlefield).getCards(false))) {
                return;
            }
            if (!visitor.visitAll(player.getZone(ZoneType.Exile).getCards())) {
                return;
            }
            if (!visitor.visitAll(player.getCardsIn(ZoneType.PART_OF_COMMAND_ZONE))) {
                return;
            }
            if (withSideboard && !visitor.visitAll(player.getZone(ZoneType.Sideboard).getCards())) {
                return;
            }
            if (!visitor.visitAll(player.getInboundTokens())) {
                return;
            }
        }
        visitor.visitAll(getStackZone().getCards());
    }""")

# --- Owner, Dec 6 ("the game was gone"): a library search loaded the whole 10,000-card library ---------------------
# Every library search asks each card for Panglacial Wurm's "you may cast CARDNAME while searching" keyword
# (ChangeZoneEffect.handleCastWhileSearching), and asking loaded the card: one Demonic Tutor loaded all ~9,500
# unloaded cards for good (+80 MB), and with a long game Forge hit its 512 MB ceiling. Searches for "a creature with
# flying" did the same to every creature they looked at. An unloaded card has exactly its printed keywords (nothing
# can have changed them: the scans that change cards skip it), so keyword questions - by wording, by start of wording
# or by keyword - are answered from the printed face. Anything changed on the card loads it as before.
sub(CARD, """    private void visitUnhiddenKeywords(CardState state, Visitor<KeywordInterface> visitor) {
        for (KeywordInterface kw : getUnhiddenKeywords(state)) {""", """    /** Chimera: the printed keywords of an unloaded library card nothing has changed, or null (then load it). */
    private List<KeywordInterface> chimeraPrintedKeywords(final CardState state) {
        final ICardFace face = chimeraDormantFace;
        if (face == null || state != currentState || !changedCardKeywordsByText.isEmpty()
                || !changedCardKeywordsByWord.isEmpty() || !changedCardKeywords.isEmpty()
                || hasRemoveIntrinsic() || !getCantHaveKeyword().isEmpty()) {
            return null;
        }
        final List<KeywordInterface> kws = new ArrayList<>();
        for (final String k : face.getKeywords()) {
            kws.add(Keyword.getInstance(k));
        }
        return kws;
    }

    private void visitUnhiddenKeywords(CardState state, Visitor<KeywordInterface> visitor) {
        final List<KeywordInterface> chimeraPrinted = chimeraPrintedKeywords(state);
        if (chimeraPrinted != null) {
            visitor.visitAll(chimeraPrinted);
            return;
        }
        for (KeywordInterface kw : getUnhiddenKeywords(state)) {""")
sub(CARD, """    public final boolean hasKeyword(Keyword key, CardState state) {
        return state.hasKeyword(key);
    }""", """    public final boolean hasKeyword(Keyword key, CardState state) {
        final List<KeywordInterface> chimeraPrinted = chimeraPrintedKeywords(state);
        if (chimeraPrinted != null) {   // Chimera: an unloaded library card, answered from its printed keywords
            for (final KeywordInterface kw : chimeraPrinted) {
                if (kw.getKeyword() == key) {
                    return true;
                }
            }
            return false;
        }
        return state.hasKeyword(key);
    }""")

# --- Owner, Dec 7 (Build 154): the game stuck when the AI playing the 10,000-card Whtz deck lost ---------------------
# CR 800.4a: when a player leaves a multiplayer game, everything they own leaves too. Forge did that card by card and,
# for each card, walked every card in the game to drop references to it (10,000 x 10,400 = 100 million steps), then
# made a full last-known copy of it - loading all ~9,500 unloaded library cards into a heap already near 512 MB.
# The table stopped right after Whtz reached 0 life (turn 43) and never moved again.
# - The reference clean-up walks only the cards that hold any reference (imprinted, encoded, remembered, attached):
#   every other card's removals did nothing, so the result is the same.
# - The leaving player's unloaded library cards leave in one step (one library update, not one per card: each
#   update rebuilt the view of the whole 10,000-card library). They have no abilities working and nothing attached;
#   what's skipped is their last-known copies and their place in the "cards left the game" trigger batch.
sub(CARD, """    public final void removeImprintedCard(final Card c) {""", """    /** Chimera: does this card hold any card reference that Game.onPlayerLost clears (imprinted, encoded, remembered, attached)? */
    public final boolean chimeraHoldsCards() {
        return (imprintedCards != null && !imprintedCards.isEmpty()) || (encodedCards != null && !encodedCards.isEmpty())
                || !rememberedObjects.isEmpty() || entityAttachedTo != null || !getAttachedCards().isEmpty();
    }

    public final void removeImprintedCard(final Card c) {""")
sub(GAME, """        CardCollectionView cards = this.getCardsInGame();
        boolean planarControllerLost = false;""", """        CardCollectionView cards = this.getCardsInGame();
        // Chimera (owner, Dec 7): only these cards hold references that the clean-up below removes
        final List<Card> chimeraHolders = new ArrayList<>();
        for (Card cc : cards) {
            if (cc.chimeraHoldsCards()) {
                chimeraHolders.add(cc);
            }
        }
        boolean planarControllerLost = false;""")
sub(GAME, """                    if (c.getEffectSource() != null && !c.isEmblem() && p.getZone(ZoneType.Command).contains(c)) {
                        c.getZone().remove(c);
                        // move effect to another player so they continue to work
                        getNextPlayerAfter(p).getZone(ZoneType.Command).add(c);
                    } else {
                        for (Card cc : cards) {""", """                    if (c.getEffectSource() != null && !c.isEmblem() && p.getZone(ZoneType.Command).contains(c)) {
                        c.getZone().remove(c);
                        // move effect to another player so they continue to work
                        getNextPlayerAfter(p).getZone(ZoneType.Command).add(c);
                    } else {
                        for (Card cc : chimeraHolders) {""")

# --- Owner, Dec 7: an AI playing the 10,000-card Whtz deck loaded its whole library before its first turn ----------
# The AI's deck plan (DeckPlan: combos, commander, archetype) reads every card the AI owns once, at its mulligan, and
# that loaded all ~9,500 unloaded cards (Forge started the game at 360 MB in the owner's log). A plan read from a
# 10,000-card pile means nothing anyway, so an AI with a library of 300+ cards plays without one, as with the
# profile setting "off".
DECKPLAN = "forge-ai/src/main/java/forge/ai/simulation/DeckPlan.java"
sub(DECKPLAN, """        if (s.isEmpty() || s.equals("off") || s.equals("false")) {
            return NONE;
        }
        final String key = s + "#" + deckKey(player);""", """        if (s.isEmpty() || s.equals("off") || s.equals("false")) {
            return NONE;
        }
        if (player.getZone(forge.game.zone.ZoneType.Library).size() >= 300) {
            return NONE; // Chimera: a huge (Rulebreaker) library: no plan, and its cards stay unloaded
        }
        final String key = s + "#" + deckKey(player);""")

# The AI's mulligan also counted the lands (and their colors) of its whole library, loading every land it asked
# about. A library of 300+ cards is now judged from an evenly spaced sample of about 200 cards, scaled up: the
# same proportions for the mulligan's heuristics, and only those ~200 cards load.
OPENING = "forge-ai/src/main/java/forge/ai/simulation/OpeningHand.java"
sub(OPENING, """            final CardCollectionView lib = ai.getCardsIn(ZoneType.Library);
            int l = 0;
            for (final Card c : lib) {
                if (isManaLand(c)) {
                    l++;
                    final byte colors = producedColors(c);
                    for (int i = 0; i < MagicColor.WUBRG.length; i++) {
                        if ((colors & MagicColor.WUBRG[i]) != 0) {
                            producers[i]++;
                        }
                    }
                }
            }
            size = lib.size();
            lands = l;""", """            final CardCollectionView lib = ai.getCardsIn(ZoneType.Library);
            // Chimera: a huge (Rulebreaker) library is judged from an evenly spaced sample, scaled to its size
            final int step = lib.size() >= 300 ? lib.size() / 200 : 1;
            int l = 0;
            int looked = 0;
            for (int k = 0; k < lib.size(); k += step) {
                final Card c = lib.get(k);
                looked++;
                if (isManaLand(c)) {
                    l++;
                    final byte colors = producedColors(c);
                    for (int i = 0; i < MagicColor.WUBRG.length; i++) {
                        if ((colors & MagicColor.WUBRG[i]) != 0) {
                            producers[i]++;
                        }
                    }
                }
            }
            size = lib.size();
            if (step > 1 && looked > 0) {
                l = (int) ((long) l * size / looked);
                for (int i = 0; i < producers.length; i++) {
                    producers[i] = (int) ((long) producers[i] * size / looked);
                }
            }
            lands = l;""")

sub(GAME, """        for (Card c : cards) {
            if (isMultiplayer) {
                // unattach all "Enchant Player"
                c.removeAttachedTo(p);""", """        // Chimera (owner, Dec 7): a huge library's unloaded cards leave the game at once, quietly (see the patch notes)
        final Set<Card> chimeraGone = new HashSet<>();
        if (isMultiplayer && p.getZone(ZoneType.Library).size() >= 300) {
            final Zone chimeraLib = p.getZone(ZoneType.Library);
            final List<Card> chimeraKeep = new ArrayList<>();
            for (Card c : chimeraLib.getCards()) {
                if (c.isChimeraDormant()) {
                    chimeraGone.add(c);
                } else {
                    chimeraKeep.add(c);
                }
            }
            if (!chimeraGone.isEmpty()) {
                for (Card cc : chimeraHolders) {
                    for (Card c : chimeraGone) {
                        cc.removeImprintedCard(c);
                        cc.removeEncodedCard(c);
                        cc.removeRemembered(c);
                        cc.removeAttachedTo(c);
                        cc.removeAttachedCard(c);
                    }
                }
                chimeraLib.setCards(chimeraKeep);
                for (Card c : chimeraGone) {
                    c.setZone(p.getZone(ZoneType.None));
                }
            }
        }
        for (Card c : cards) {
            if (chimeraGone.contains(c)) {
                continue;
            }
            if (isMultiplayer) {
                // unattach all "Enchant Player"
                c.removeAttachedTo(p);""")

# The AI's "is this a control deck" read (FlatMonteCarloPicker.controlFactor, on every Monte Carlo decision) asked every
# card it owns for its spells, loading the whole huge library. A library of 300+ cards counts as an evenly spaced
# sample of about 200 cards, each standing for its share: the same proportions.
FLATMC = "forge-ai/src/main/java/forge/ai/simulation/FlatMonteCarloPicker.java"
sub(FLATMC, """        int spells = 0;
        int reactive = 0;
        int counters = 0;
        int creatures = 0;
        for (final Card c : player.getAllCards()) {
            if (c.isLand() || c.isToken() || c.isImmutable()) {
                continue;
            }
            spells++;
            if (c.isCreature()) {
                creatures++;
            }
            final boolean counter = isCounterspell(c);
            if (counter) {
                counters++;
            }
            if (counter || isInstantSpeedSpell(c)) {
                reactive++;
            }
        }""", """        int spells = 0;
        int reactive = 0;
        int counters = 0;
        int creatures = 0;
        // Chimera: a huge (Rulebreaker) library counts as an evenly spaced sample, each sampled card for its share
        final forge.game.card.CardCollectionView chimeraLib = player.getCardsIn(forge.game.zone.ZoneType.Library);
        final int chimeraStep = chimeraLib.size() >= 300 ? chimeraLib.size() / 200 : 1;
        final List<Card> chimeraPool = new ArrayList<>();
        if (chimeraStep == 1) {
            for (final Card c : player.getAllCards()) {
                chimeraPool.add(c);
            }
        } else {
            for (final Card c : player.getAllCards()) {
                if (!c.isInZone(forge.game.zone.ZoneType.Library)) {
                    chimeraPool.add(c);
                }
            }
            for (int k = 0; k < chimeraLib.size(); k += chimeraStep) {
                chimeraPool.add(chimeraLib.get(k));
            }
        }
        for (final Card c : chimeraPool) {
            if (c.isLand() || c.isToken() || c.isImmutable()) {
                continue;
            }
            final int w = chimeraStep > 1 && c.isInZone(forge.game.zone.ZoneType.Library) ? chimeraStep : 1;
            spells += w;
            if (c.isCreature()) {
                creatures += w;
            }
            final boolean counter = isCounterspell(c);
            if (counter) {
                counters += w;
            }
            if (counter || isInstantSpeedSpell(c)) {
                reactive += w;
            }
        }""")

print("patch_forge_lazy_library: applied")
