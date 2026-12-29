package org.arcanachimera.forgehost;

import forge.game.card.CardView;
import forge.gui.interfaces.IGuiGame;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Deterministic prompt regressions (Goose, PR #16, Nov 8). Each scenario plays through ArcanaForgeHost using only
 * Argentum-shaped messages, after Forge's own dev-mode GameState setup places an exact board. Both decks are all
 * Forest, so the AI has nothing to do. Exit 0 = every scenario passed.
 *
 *  A. Ghalta: cast Ghalta, put two creatures with enter triggers from hand onto the battlefield (the phone's
 *     Nov 8 00:19 stall path: Forge's `order` prompt for the simultaneous triggers), then require both creatures on the battlefield and a following playable state.
 *     Also calls the 8- and 9-argument `order` forms directly and checks the returned order and wrapper type.
 *  B. Combat damage: Prized Unicorn (all able creatures must block it) attacks into two Grizzly Bears. The player
 *     puts all 2 damage on the SECOND blocker; the second must die and the first must survive.
 *  N. Burgeoning (owner, Nov 11): "Use triggered ability?" answered YES · ALWAYS once; the AI's next land must
 *     trigger it again without asking, and both triggers must put a land from your hand onto the battlefield.
 *  Every scenario fails on a timeout, a "can't show yet" notice, or a missing follow-up state.
 */
public final class PromptScenarios {
    private static final String LIBRARY = String.join(";", java.util.Collections.nCopies(20, "Forest"));

    private static String forgeDir;

    public static void main(String[] args) throws Exception {
        forgeDir = args.length > 0 ? args[0] : "../forge-gui/";
        List<String> failures = new ArrayList<>();
        String only = args.length > 1 ? args[1] : ""; // optional: run only the scenarios starting with this
        for (String name : List.of("A-ghalta-order", "B-combat-damage", "C-mulligan", "D-trample-short", "E-stack", "F-mana-convoke", "G-you-lose", "H-end-step", "I-may-pay", "J-ayula-fight-0", "J-ayula-fight-1", "J-ayula-fight-2", "K-commander-dies", "L-illegal-block", "M-forced-block", "N-always-yes", "O-life-mana-ask", "O-life-mana-avoid", "O-life-log-damage", "P-always-no", "Q-log-speed", "R-sac-avoid", "R-sac-ask", "S-card-marks", "T-data-counters", "T-data-cancel", "U-dauthi-exile", "U-future-sight", "V-ghalta-walls", "W-two-part-prompts", "X-food-stack-costs", "Y-treasure-stack", "Z-phyrexian-commander", "Z-phyrexian-hand", "Z-phyrexian-mana", "Z-phyrexian-life", "Z-krrik-black", "Z-top-of-library", "Z-hand-revealed", "Z-peek-reveal", "Z-revealed-top", "Z-visibility", "Z-krrik-extort", "Z-replicate-one", "Z-replicate-two", "Z-replicate-none", "Z-offspring-short", "Z-offspring-paid", "Z-kicker-short", "Z-kicker-paid", "Z-tutor-text", "Z-transmuter-card", "Z-transmuter-token", "Z-transmuter-token-hand", "Z-targets-none", "Z-targets-some", "Z-hits-yours", "Z-undo-casts", "Z-filter-lands", "Z-filter-random", "Z-helper-price", "Z-added-abilities")) {
            if (!name.startsWith(only)) continue;
            String r;
            try { r = name.startsWith("A") ? ghalta() : name.startsWith("B") ? combatDamage() : name.startsWith("C") ? mulligan() : name.startsWith("D") ? trampleShort() : name.startsWith("E") ? stack() : name.startsWith("F") ? manaAndConvoke() : name.startsWith("G") ? youLose() : name.startsWith("H") ? endStep() : name.startsWith("I") ? mayPay() : name.startsWith("J") ? ayulaFight(name.charAt(name.length() - 1) - '0') : name.startsWith("K") ? commanderDies()
                    : name.startsWith("L") ? illegalBlock() : name.startsWith("N") ? alwaysYes()
                    : name.startsWith("P") ? alwaysNo() : name.startsWith("Q") ? logSpeed()
                    : name.equals("R-sac-avoid") ? sacManaAvoid() : name.equals("R-sac-ask") ? sacManaAsk()
                    : name.equals("S-card-marks") ? cardMarks()
                    : name.equals("T-data-counters") ? dataCounters(false) : name.equals("T-data-cancel") ? dataCounters(true)
                    : name.equals("Z-phyrexian-commander") ? lifePayment(true, "", 4, "K'rrik, Son of Yawgmoth", "Pay 6 life", 34)
                    : name.equals("Z-phyrexian-hand") ? lifePayment(false, "", 4, "K'rrik, Son of Yawgmoth", "Pay 6 life", 34)
                    : name.equals("Z-phyrexian-mana") ? lifePayment(false, "", 7, "K'rrik, Son of Yawgmoth", "Mana only", 40)
                    : name.equals("Z-phyrexian-life") ? lifePayment(false, "", 7, "K'rrik, Son of Yawgmoth", "Always as much life", 34)
                    : name.equals("Z-top-of-library") ? topOfLibrary() : name.equals("Z-hand-revealed") ? handRevealed() : name.equals("Z-peek-reveal") ? peekReveal() : name.equals("Z-revealed-top") ? revealedTop() : name.equals("Z-visibility") ? visibility() : name.equals("Z-krrik-extort") ? krrikExtort()
                    : name.equals("Z-replicate-one") ? extraCost("Hatchery Sliver", "", "Forest", 5, 2, 1)
                    : name.equals("Z-replicate-two") ? extraCost("Hatchery Sliver", "Hatchery Sliver;", "Forest", 7, 4, 2, 1)
                    : name.equals("Z-replicate-none") ? extraCost("Hatchery Sliver", "", "Forest", 3, 1)
                    : name.equals("Z-offspring-short") ? extraCost("Agate Instigator", "", "Mountain", 3, 1)
                    : name.equals("Z-offspring-paid") ? extraCost("Agate Instigator", "", "Mountain", 4, 2, -1)
                    : name.equals("Z-kicker-short") ? extraCost("Goblin Bushwhacker", "", "Mountain", 1, 1)
                    : name.equals("Z-kicker-paid") ? extraCost("Goblin Bushwhacker", "", "Mountain", 2, 1, -2)
                    : name.equals("Z-filter-lands") ? filterLands(FILTER_BOARDS) : name.equals("Z-filter-random") ? filterLands(randomFilterBoards()) : name.equals("Z-helper-price") ? helperPrice() : name.equals("Z-added-abilities") ? addedAbilities() : name.equals("Z-undo-casts") ? undoCasts() : name.equals("Z-hits-yours") ? hitsYours() : name.startsWith("Z-targets") ? legalTargets(name.endsWith("some")) : name.startsWith("Z-transmuter") ? transmuter(!name.equals("Z-transmuter-card"), name.endsWith("hand")) : name.equals("Z-tutor-text") ? tutorText() : name.equals("Z-krrik-black") ? lifePayment(false, "K'rrik, Son of Yawgmoth;", 1, "Vampire Nighthawk", "Pay 4 life", 36) : name.equals("Y-treasure-stack") ? treasureStack() : name.equals("X-food-stack-costs") ? foodStackCosts() : name.equals("W-two-part-prompts") ? twoPartPrompts() : name.equals("V-ghalta-walls") ? ghaltaWalls() : name.equals("U-dauthi-exile") ? dauthiExile() : name.equals("U-future-sight") ? futureSight()
                    : name.equals("O-life-mana-ask") ? lifeManaAsk() : name.equals("O-life-mana-avoid") ? lifeManaAvoid() : name.startsWith("O") ? lifeLogDamage() : forcedBlock(); }
            catch (Throwable t) { t.printStackTrace(); r = "FAIL: " + t; }
            System.out.println("SCENARIO " + name + " " + r);
            if (!r.startsWith("PASS")) failures.add(name);
        }
        System.out.println("SCENARIOS RESULT " + (failures.isEmpty() ? "PASS" : "FAIL " + failures));
        System.exit(failures.isEmpty() ? 0 : 1);
    }

    /** One game against an all-Forest AI, advanced to your first main phase. */
    private static final class Session {
        final LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        final ProtocolGuard protocol = new ProtocolGuard(); // Goose's contract guard (PR #17): checked on close
        final ArcanaForgeHost host = new ArcanaForgeHost(m -> { protocol.observe(m); inbox.add(m); });
        JSONObject last;
        final List<String> notices = new ArrayList<>();
        final List<String> errorCodes = new ArrayList<>(); // "CODE: message", for refused moves

        final List<Integer> mulliganOffers = new ArrayList<>();
        int bottomAsked = -1;
        boolean awaitingReoffer;
        String lastOfferHand;
        final List<String> leakedDuringMulligan = new ArrayList<>();

        Session(String board, String marker) throws Exception { this(board, marker, 0); }

        Session(String board, String marker, int mulligansWanted) throws Exception { this(board, marker, mulligansWanted, false); }

        Session(String board, String marker, int mulligansWanted, boolean commanderRules) throws Exception {
            protocol.trackQuestions(); // every action below goes through send(): a wiped question is a failure
            ArcanaForgeHost.initForge(forgeDir, host);
            host.setCommanderRulesForTest(commanderRules);
            host.setStartBoardForTest(board);
            Map<String, Integer> forests = new LinkedHashMap<>(); forests.put("Forest", 60);
            new Thread(() -> { try { host.startGame(forests, forests); } catch (Exception e) { e.printStackTrace(); } }, "scenario-start").start();
            while (true) {
                JSONObject m = next(60);
                if (m.optString("type").equals("mulliganDecision")) {
                    int count = m.optInt("mulliganCount");
                    mulliganOffers.add(count);
                    lastOfferHand = m.getJSONArray("hand").toList().toString();
                    awaitingReoffer = count < mulligansWanted;
                    host.handle(new JSONObject().put("type", count < mulligansWanted ? "mulligan" : "keepHand")); continue;
                }
                // Arcana hides the opening hand once a state arrives: nothing may come between a mulligan and the next offer
                if (awaitingReoffer && !m.optString("type").equals("mulliganDecision")) leakedDuringMulligan.add(m.optString("type"));
                if (m.optString("type").equals("chooseBottomCards")) {
                    bottomAsked = m.optInt("cardsToPutOnBottom");
                    JSONArray hand = m.getJSONArray("hand"), pick = new JSONArray();
                    // Arcana draws the bottom-card screen from the last offered hand: it must be the same cards
                    if (!hand.toList().toString().equals(lastOfferHand)) leakedDuringMulligan.add("chooseBottomCards for a hand that wasn't shown");
                    for (int i = 0; i < bottomAsked && i < hand.length(); i++) pick.put(hand.get(i));
                    host.handle(new JSONObject().put("type", "chooseBottomCards").put("cardIds", pick)); continue;
                }
                if (interactive(m) && hasCard(m, marker)) { pushBack = m; return; } // the scenario board is in place
                if (interactive(m) && m.optJSONObject("pendingDecision") == null) send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
            }
        }

        JSONObject pushBack;

        JSONObject next(int seconds) throws Exception {
            if (pushBack != null) { JSONObject m = pushBack; pushBack = null; return m; }
            while (true) {
                JSONObject m = inbox.poll(seconds, TimeUnit.SECONDS);
                if (m == null) throw new IllegalStateException("timed out after " + seconds + " s waiting for Forge (last state v" + (last == null ? "-" : last.optInt("stateVersion")) + ")");
                if (m.optString("type").equals("error")) {
                    notices.add(m.optString("message"));
                    errorCodes.add(m.optString("code") + ": " + m.optString("message"));
                    System.out.println("  notice: " + m.optString("message"));
                    if (m.optString("message").contains("can't show yet")) throw new IllegalStateException("unbridged prompt: " + m.optString("message"));
                    continue;
                }
                if (m.optString("type").equals("stateUpdate")) last = m;
                if (Boolean.getBoolean("ps.trace") && m.optJSONObject("pendingDecision") != null) System.out.println("  TRACE v" + m.optInt("stateVersion") + " pending " + m.getJSONObject("pendingDecision").optString("id") + " " + m.getJSONObject("pendingDecision").optString("type"));
                return m;
            }
        }

        void send(JSONObject action) throws Exception { protocol.playerActed(); host.handle(new JSONObject().put("type", "submitAction").put("action", action)); }

        /** Decisions already answered: the host re-sends an open decision, so a queued copy can arrive after the answer. */
        final java.util.Set<String> answered = new java.util.HashSet<>();

        boolean fresh(JSONObject d) { return d != null && !answered.contains(d.optString("id")); }

        void answer(JSONObject decision, JSONObject response) throws Exception {
            answered.add(decision.getString("id"));
            System.out.println("  decision " + decision.optString("id") + " " + decision.optString("type") + ": " + decision.optString("prompt") + " -> " + response);
            send(new JSONObject().put("type", "SubmitDecision").put("playerId", ArcanaForgeHost.HUMAN_ID)
                    .put("response", response.put("decisionId", decision.getString("id"))));
        }

        void close() {
            host.shutdown();
            if (!protocol.clean()) throw new IllegalStateException("ProtocolGuard: " + String.join("; ", protocol.failures()));
        }
    }

    private static boolean interactive(JSONObject m) { return m.optString("type").equals("stateUpdate") && m.optBoolean("interactive"); }

    private static List<String> battlefield(JSONObject state, String owner, String name) {
        List<String> ids = new ArrayList<>();
        JSONObject cards = state.getJSONObject("cards");
        for (String k : cards.keySet()) {
            JSONObject c = cards.getJSONObject(k);
            if (c.getJSONObject("zone").optString("zoneType").equals("Battlefield") && c.optString("controllerId").equals(owner)
                    && c.optString("name").equals(name)) ids.add(c.getString("id"));
        }
        return ids;
    }

    /** True if any visible card in the state has this name (hand, stack, battlefield, graveyard...). */
    private static boolean hasCard(JSONObject m, String name) {
        JSONObject cards = m.getJSONObject("state").getJSONObject("cards");
        for (String k : cards.keySet()) if (cards.getJSONObject(k).optString("name").equals(name)) return true;
        return false;
    }

    private static JSONObject castAction(JSONObject m, String name) {
        JSONArray legal = m.getJSONArray("legalActions");
        JSONObject cards = m.getJSONObject("state").getJSONObject("cards");
        for (int i = 0; i < legal.length(); i++) {
            JSONObject a = legal.getJSONObject(i);
            JSONObject c = cards.optJSONObject(a.getJSONObject("action").optString("cardId"));
            if (a.optString("actionType").equals("CastSpell") && a.optBoolean("isAffordable") && c != null && c.optString("name").equals(name)) return a.getJSONObject("action");
        }
        return null;
    }

    // ------------------------------------------------------------------ A. Ghalta / order

    private static String ghalta() throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                // Forge sets an unlisted life to -1 (puzzle rule), and clears unlisted zones: list both.
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Forest;Forest;Forest;Forest;Forest;Forest;Forest;Forest",
                // two creatures with "enters" triggers: entering together, Forge asks the player to order the triggers
                "humanhand=Ghalta, Stampede Tyrant;Elvish Visionary;Wall of Omens",
                "aibattlefield=", "aihand="), "Ghalta, Stampede Tyrant");
        try {
            boolean cast = false, ordered = false, selected = false;
            List<String> orderAnswer = null;
            int afterEntry = 0;
            while (true) {
                JSONObject m = s.next(90);
                if (!interactive(m) || !hasCard(m, "Ghalta, Stampede Tyrant")) continue; // wait for the new board
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue; // a re-sent copy of a decision already answered
                if (d != null) {
                    switch (d.optString("type")) {
                        case "SelectCardsDecision" -> { // which creatures to put onto the battlefield: all of them
                            selected = true;
                            s.answer(d, new JSONObject().put("type", "CardsSelectedResponse").put("selectedCards", d.getJSONArray("options")));
                        }
                        case "OrderObjectsDecision" -> { // put-onto-battlefield order: reversed, so the answer is not Forge's default
                            ordered = true;
                            JSONArray objs = d.getJSONArray("objects"), rev = new JSONArray();
                            orderAnswer = new ArrayList<>();
                            for (int i = objs.length() - 1; i >= 0; i--) { rev.put(objs.get(i)); orderAnswer.add(objs.getString(i)); }
                            s.answer(d, new JSONObject().put("type", "OrderedResponse").put("orderedObjects", rev));
                        }
                        case "YesNoDecision" -> s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", true));
                        default -> { return "FAIL: unexpected decision " + d.optString("type") + " (" + d.optString("prompt") + ")"; }
                    }
                    continue;
                }
                JSONObject state = m.getJSONObject("state");
                List<String> bears = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Elvish Visionary"), elves = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Wall of Omens");
                if (!cast) {
                    JSONObject a = castAction(m, "Ghalta, Stampede Tyrant");
                    if (a == null) return "FAIL: Ghalta was not castable with 8 Forests";
                    cast = true; s.send(a); continue;
                }
                if (!bears.isEmpty() && !elves.isEmpty()) {
                    // their enter triggers come next: allow a few states for Forge's order prompt before failing
                    if (!ordered) { if (++afterEntry < 4) continue; return "FAIL: creatures entered but Forge's order prompt was never shown (selected=" + selected + ")"; }
                    String shapes = orderShapes(s, bears.get(0), elves.get(0));
                    if (!shapes.startsWith("ok")) return "FAIL: " + shapes;
                    return "PASS: cast Ghalta, chose both creatures, answered the order prompt " + orderAnswer
                            + "; Elvish Visionary + Wall of Omens on the battlefield, play continued at state v" + m.optInt("stateVersion") + "; " + shapes;
                }
                s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID)); // let the stack resolve
                if (state.optInt("turnNumber") > 2) return "FAIL: turn passed without the creatures entering (selected=" + selected + ", ordered=" + ordered + ")";
            }
        } finally { s.close(); }
    }

    /** Calls Forge's 8- and 9-argument `order` forms directly; the answer reverses the list. */
    private static String orderShapes(Session s, String firstId, String secondId) throws Exception {
        IGuiGame gui = s.host.guiForTest();
        CardView a = s.host.viewForTest(firstId), b = s.host.viewForTest(secondId);
        if (a == null || b == null) return "order shape check: views missing";
        StringBuilder out = new StringBuilder("ok");
        for (int argc : new int[]{8, 9}) {
            AtomicReference<Object> result = new AtomicReference<>();
            Thread t = new Thread(() -> {
                try {
                    result.set(argc == 9
                            ? gui.order("Order test", "First", 0, 0, new ArrayList<>(List.of(a, b)), null, null, false, false)
                            : gui.order("Order test", "First", 0, 0, new ArrayList<>(List.of(a, b)), null, null, false));
                } catch (Throwable e) { result.set(e); }
            }, "order-shape-" + argc);
            t.start();
            while (true) {
                JSONObject m = s.next(30);
                JSONObject d = m.optJSONObject("pendingDecision");
                if (s.fresh(d) && d.optString("type").equals("OrderObjectsDecision")) {
                    JSONArray objs = d.getJSONArray("objects");
                    s.answer(d, new JSONObject().put("type", "OrderedResponse").put("orderedObjects", new JSONArray().put(objs.get(1)).put(objs.get(0))));
                    break;
                }
            }
            t.join(30_000);
            Object r = result.get();
            List<?> list = r instanceof IGuiGame.OrderResult<?> or ? or.ordered() : r instanceof List<?> l ? l : null;
            boolean rightType = argc == 9 ? r instanceof IGuiGame.OrderResult<?> : r instanceof List<?>;
            if (!rightType || list == null || list.size() != 2 || list.get(0) != b || list.get(1) != a)
                return argc + "-arg order returned " + r + " (expected the two cards reversed" + (argc == 9 ? " in an OrderResult" : "") + ")";
            out.append(", ").append(argc).append("-arg order ok");
        }
        // Replacement-effect shape (phone, Nov 8 08:46): non-card items, remMin 0, remMax size-1, empty dest.
        List<Object> items = s.host.playerViewsForTest();
        AtomicReference<Object> result = new AtomicReference<>();
        Thread t = new Thread(() -> {
            try { result.set(gui.order("Select order for replacement effects", "Apply first", 0, items.size() - 1, new ArrayList<>(items), new ArrayList<>(), null, false, true)); }
            catch (Throwable e) { result.set(e); }
        }, "order-shape-replacement");
        t.start();
        while (true) {
            JSONObject m = s.next(30);
            JSONObject d = m.optJSONObject("pendingDecision");
            if (s.fresh(d) && d.optString("type").equals("OrderObjectsDecision")) {
                JSONArray objs = d.getJSONArray("objects"), rev = new JSONArray();
                for (int i = objs.length() - 1; i >= 0; i--) rev.put(objs.get(i));
                s.answer(d, new JSONObject().put("type", "OrderedResponse").put("orderedObjects", rev));
                break;
            }
        }
        t.join(30_000);
        Object r = result.get();
        if (!(r instanceof IGuiGame.OrderResult<?> or) || or.ordered().size() != items.size() || or.ordered().get(0) != items.get(items.size() - 1))
            return "replacement-order shape returned " + r + " (expected all items reversed in an OrderResult)";
        out.append(", replacement-order shape ok");
        // Several non-card picks (e.g. "choose two colours") reach the player instead of Forge's first options.
        AtomicReference<Object> picks = new AtomicReference<>();
        Thread pickThread = new Thread(() -> {
            try { picks.set(gui.getChoices("Choose two colors", 2, 2, new ArrayList<>(List.of("White", "Blue", "Black")))); }
            catch (Throwable e) { picks.set(e); }
        }, "multi-pick");
        pickThread.start();
        while (true) {
            JSONObject m = s.next(30);
            JSONObject d = m.optJSONObject("pendingDecision");
            if (s.fresh(d) && d.optString("type").equals("SelectCardsDecision") && d.optInt("maxSelections") == 2) {
                s.answer(d, new JSONObject().put("type", "CardsSelectedResponse").put("selectedCards", new JSONArray().put("o2").put("o0")));
                break;
            }
        }
        pickThread.join(30_000);
        if (!List.of("Black", "White").equals(picks.get())) return "multi-pick returned " + picks.get() + " (expected [Black, White])";
        out.append(", multi-pick ok");
        // "Any number" (-1) picks, the opening-hand shape (phone, Nov 16: Leyline Axe showed "Choose -1–-1 card(s)" with
        // Confirm dead). Through `many` and through the raw `order` form: 0..all offered, and none is a legal answer.
        for (String shape : new String[]{"many", "order"}) {
            for (boolean none : new boolean[]{false, true}) {
                AtomicReference<Object> any = new AtomicReference<>();
                Thread anyThread = new Thread(() -> {
                    try {
                        any.set(shape.equals("many")
                                ? gui.many("Choose cards to activate from opening hand and their order", "Activate first", -1, new ArrayList<>(List.of(a, b)), null)
                                : gui.order("Choose cards to activate from opening hand and their order", "Activate first", -1, -1, new ArrayList<>(List.of(a, b)), null, null, false));
                    } catch (Throwable e) { any.set(e); }
                }, "any-number-" + shape);
                anyThread.start();
                while (true) {
                    JSONObject m = s.next(30);
                    JSONObject d = m.optJSONObject("pendingDecision");
                    if (s.fresh(d) && d.optString("type").equals("SelectCardsDecision")) {
                        if (d.optInt("minSelections", -9) != 0 || d.optInt("maxSelections", -9) != 2)
                            return "any-number " + shape + " offered " + d.optInt("minSelections", -9) + ".." + d.optInt("maxSelections", -9) + " (expected 0..2)";
                        JSONArray pick = new JSONArray();
                        if (!none) pick.put(d.getJSONArray("options").get(1));
                        s.answer(d, new JSONObject().put("type", "CardsSelectedResponse").put("selectedCards", pick));
                        break;
                    }
                }
                anyThread.join(30_000);
                if (!(any.get() instanceof List<?> got) || !got.equals(none ? List.of() : List.of(b)))
                    return "any-number " + shape + " returned " + any.get() + " (expected " + (none ? "nothing" : "the second card") + ")";
            }
        }
        out.append(", any-number picks ok");
        // Forge's option dialog is a real choice (Goose's PR #19), and a stray pass can't answer it.
        AtomicReference<Object> chosen = new AtomicReference<>();
        Thread dialog = new Thread(() -> {
            try { chosen.set(gui.showOptionDialog("Pick one", "Test", null, List.of("First", "Second", "Third"), 0)); }
            catch (Throwable e) { chosen.set(e); }
        }, "option-dialog");
        dialog.start();
        while (true) {
            JSONObject m = s.next(30);
            JSONObject d = m.optJSONObject("pendingDecision");
            if (s.fresh(d) && d.optString("type").equals("ChooseOptionDecision") && d.optString("prompt").equals("Pick one")) {
                int before = s.notices.size();
                s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
                // Owner list, Nov 10: Pass brings the open question back (no refusal), and can't answer it.
                JSONObject again = s.next(10);
                JSONObject ad = again.optJSONObject("pendingDecision");
                if (s.notices.size() != before) return "a stray pass during a question was refused instead of bringing it back";
                if (ad == null || !ad.optString("id").equals(d.optString("id"))) return "a stray pass during a question didn't bring the question back";
                s.answer(d, new JSONObject().put("type", "OptionChosenResponse").put("optionIndex", 2));
                break;
            }
        }
        dialog.join(30_000);
        if (!Integer.valueOf(2).equals(chosen.get())) return "option dialog returned " + chosen.get() + " (expected 2)";
        out.append(", option dialog ok, stray pass reopens the question");
        return out.toString();
    }

    // ------------------------------------------------------------------ C. London mulligan (phone, Nov 8 11:31)

    private static String mulligan() throws Exception {
        Session s = new Session(null, "Forest", 2); // mulligan twice: covers "mulligan again" and "keep, then bottom"
        try {
            JSONObject m = s.next(5);
            int hand = -1;
            for (Object o : m.getJSONObject("state").getJSONArray("players")) {
                JSONObject p = (JSONObject) o;
                if (p.optString("playerId").equals(ArcanaForgeHost.HUMAN_ID)) hand = p.optInt("handSize");
            }
            if (!s.leakedDuringMulligan.isEmpty()) return "FAIL: sent " + s.leakedDuringMulligan + " between the mulligan and the new hand (Arcana would hide the new hand)";
            if (!s.mulliganOffers.equals(List.of(0, 1, 2))) return "FAIL: mulligan offers " + s.mulliganOffers + " (expected [0, 1, 2]: each new hand shown before keep)";
            if (s.bottomAsked != 2) return "FAIL: asked to put " + s.bottomAsked + " card(s) on the bottom (expected 2, after keeping)";
            if (hand != 5 && hand != 6) return "FAIL: hand " + hand + " after two mulligans";
            return "PASS: mulliganed twice (offers " + s.mulliganOffers + ", each new hand shown first), kept, put 2 on the bottom, playing with " + hand + " cards at v" + m.optInt("stateVersion");
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ B. multi-block combat damage

    private static String combatDamage() throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                // Forge sets an unlisted life to -1 (puzzle rule), and clears unlisted zones: list both.
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Prized Unicorn",
                "humanhand=Llanowar Elves",
                "aibattlefield=Grizzly Bears;Grizzly Bears", "aihand="), "Prized Unicorn");
        try {
            boolean attacked = false;
            String first = null, second = null;
            while (true) {
                JSONObject m = s.next(90);
                if (!interactive(m) || !hasCard(m, "Prized Unicorn") && first == null) continue; // wait for the new board
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue; // a re-sent copy of a decision already answered
                if (d != null) {
                    switch (d.optString("type")) {
                        case "AssignDamageDecision" -> {
                            JSONArray t = d.getJSONArray("orderedTargets");
                            if (t.length() != 2) return "FAIL: expected 2 blockers, got " + t;
                            first = t.getString(0); second = t.getString(1);
                            s.answer(d, new JSONObject().put("type", "DamageAssignmentResponse")
                                    .put("assignments", new JSONObject().put(first, 0).put(second, d.getInt("availablePower"))));
                        }
                        case "OrderObjectsDecision" -> s.answer(d, new JSONObject().put("type", "OrderedResponse").put("orderedObjects", d.getJSONArray("objects")));
                        default -> { return "FAIL: unexpected decision " + d.optString("type") + " (" + d.optString("prompt") + ")"; }
                    }
                    continue;
                }
                JSONObject state = m.getJSONObject("state");
                JSONArray legal = m.getJSONArray("legalActions");
                JSONObject attack = null;
                for (int i = 0; i < legal.length(); i++) if (legal.getJSONObject(i).optString("actionType").equals("DeclareAttackers")) attack = legal.getJSONObject(i);
                if (attack != null && !attacked) {
                    List<String> unicorn = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Prized Unicorn");
                    if (unicorn.isEmpty()) return "FAIL: Prized Unicorn missing";
                    attacked = true;
                    s.send(new JSONObject(attack.getJSONObject("action").toString()).put("attackers", new JSONObject().put(unicorn.get(0), ArcanaForgeHost.AI_ID)));
                    continue;
                }
                if (first != null) {
                    List<String> bears = battlefield(state, ArcanaForgeHost.AI_ID, "Grizzly Bears");
                    if (bears.size() == 1 && bears.get(0).equals(first)) {
                        // Owner, Dec 19 (rules judge): the log says why the second Bears died, lethal damage (704.5g)
                        String why = judgeLine(state, "Grizzly Bears");
                        if (why == null || !why.contains("704.5g") || !why.contains("2 damage"))
                            return "FAIL: no lethal-damage reason for the dead Bears in the game log; judge lines: " + judgeLines(state);
                        // Forge's player messages (e.g. "this creature must be blocked") reach Arcana (phone, Nov 8 09:51)
                        String probe = "Forge message probe " + System.nanoTime();
                        s.host.guiForTest().message(probe);
                        try { while (!s.notices.contains(probe)) s.next(5); } catch (IllegalStateException timeout) { return "FAIL: Forge's message() didn't reach Arcana"; }
                        return "PASS: Forge messages shown; both Bears blocked; all damage put on the second blocker " + second + ", which died; the first (" + first
                                + ") survived; play continued at " + state.optString("currentStep") + " v" + m.optInt("stateVersion");
                    }
                    if (!state.optString("currentStep").contains("DAMAGE"))
                        return "FAIL: after the assignment the AI has Bears " + bears + " (expected only " + first + ")";
                }
                if (attacked && first == null && state.optString("currentStep").equals("POSTCOMBAT_MAIN"))
                    return "FAIL: combat ended without a damage assignment prompt (did both Bears block?)";
                s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
            }
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ D. trample short of lethal (phone, Nov 8 11:45)

    /**
     * A trampler (Prized Unicorn + Garruk's Uprising) with 2 power is blocked by two Grizzly Bears (lethal 2 each, 4 in
     * all). Damage may go to the player only after every blocker has lethal, so 1 to the player must be refused,
     * and 1 + 1 to the Bears must be accepted (the phone's split was refused forever).
     */
    private static String trampleShort() throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Prized Unicorn;Garruk's Uprising",
                "aibattlefield=Grizzly Bears;Grizzly Bears", "aihand="), "Prized Unicorn");
        try {
            boolean attacked = false, refusedPlayerDamage = false;
            int answers = 0;
            while (true) {
                JSONObject m = s.next(90);
                if (!interactive(m) || !hasCard(m, "Prized Unicorn")) continue;
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    if (!d.optString("type").equals("AssignDamageDecision")) return "FAIL: unexpected decision " + d.optString("type") + " (" + d.optString("prompt") + ")";
                    if (!d.optBoolean("hasTrample") || d.isNull("defenderId")) return "FAIL: expected a trample decision with the defending player, got " + d;
                    JSONArray t = d.getJSONArray("orderedTargets");
                    String a = t.getString(0), b = t.getString(1), player = d.getString("defenderId");
                    int before = s.notices.size();
                    JSONObject split = answers == 0 ? new JSONObject().put(a, 1).put(b, 0).put(player, 1) : new JSONObject().put(a, 1).put(b, 1).put(player, 0);
                    answers++;
                    s.answer(d, new JSONObject().put("type", "DamageAssignmentResponse").put("assignments", split));
                    if (answers == 1) { // must be refused with a reason, then asked again
                        // the refusal comes first, then the question again: keep that question for the loop
                        s.pushBack = s.next(10);
                        if (s.notices.size() == before) return "FAIL: the split with damage to the player was not refused";
                        if (!s.notices.get(s.notices.size() - 1).contains("lethal")) return "FAIL: wrong refusal: " + s.notices.get(s.notices.size() - 1);
                        refusedPlayerDamage = true;
                    }
                    continue;
                }
                JSONObject state = m.getJSONObject("state");
                JSONArray legal = m.getJSONArray("legalActions");
                JSONObject attack = null;
                for (int i = 0; i < legal.length(); i++) if (legal.getJSONObject(i).optString("actionType").equals("DeclareAttackers")) attack = legal.getJSONObject(i);
                if (attack != null && !attacked) {
                    attacked = true;
                    s.send(new JSONObject(attack.getJSONObject("action").toString()).put("attackers", new JSONObject().put(battlefield(state, ArcanaForgeHost.HUMAN_ID, "Prized Unicorn").get(0), ArcanaForgeHost.AI_ID)));
                    continue;
                }
                if (answers >= 2 && state.optString("currentStep").equals("POSTCOMBAT_MAIN")) {
                    int aiLife = -1;
                    for (Object o : state.getJSONArray("players")) { JSONObject p = (JSONObject) o; if (p.optString("playerId").equals(ArcanaForgeHost.AI_ID)) aiLife = p.optInt("life"); }
                    int bears = battlefield(state, ArcanaForgeHost.AI_ID, "Grizzly Bears").size();
                    if (!refusedPlayerDamage || bears != 2 || aiLife != 20) return "FAIL: refused=" + refusedPlayerDamage + ", Bears " + bears + ", AI life " + aiLife;
                    return "PASS: 1 to the player refused (blockers not lethal); 1 + 1 to the Bears accepted; both Bears alive, AI at 20, play continued";
                }
                if (attacked && answers == 0 && state.optString("currentStep").equals("POSTCOMBAT_MAIN")) return "FAIL: no damage assignment prompt";
                s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
            }
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ E. the stack (audit, Nov 8)

    /** Rules-judge lines ("⚖ ...") in the game log's details. */
    static List<String> judgeLines(JSONObject state) {
        List<String> out = new ArrayList<>();
        JSONArray log = state.optJSONArray("gameLog");
        for (int i = 0; log != null && i < log.length(); i++) {
            JSONArray d = log.getJSONObject(i).optJSONArray("details");
            for (int k = 0; d != null && k < d.length(); k++) if (d.optString(k).startsWith("⚖")) out.add(d.optString(k));
        }
        return out;
    }

    static String judgeLine(JSONObject state, String card) {
        for (String l : judgeLines(state)) if (l.startsWith("⚖ " + card + " ")) return l;
        return null;
    }

    private static int life(JSONObject state, String id) {
        for (Object o : state.getJSONArray("players")) { JSONObject p = (JSONObject) o; if (p.optString("playerId").equals(id)) return p.optInt("life"); }
        return -1;
    }

    /**
     * An activated ability on the stack is shown (Forge's stack zone has no card for it) with its source and target;
     * with "respond to my own spells" off, your own Shock resolves without a stop.
     */
    private static String stack() throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Prodigal Pyromancer;Mountain", "humanhand=Shock",
                "aibattlefield=", "aihand="), "Prodigal Pyromancer");
        try {
            s.host.respondToOwnStack = true; // part 1: stop on your own ability to see it
            boolean activated = false, seenOnStack = false, shocked = false;
            while (true) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    if (!d.optString("type").equals("ChooseTargetsDecision")) return "FAIL: unexpected decision " + d.optString("type");
                    s.answer(d, new JSONObject().put("type", "TargetsResponse").put("selectedTargets", new JSONObject().put("0", new JSONArray().put(ArcanaForgeHost.AI_ID))));
                    continue;
                }
                JSONObject state = m.getJSONObject("state");
                if (!activated) {
                    JSONArray legal = m.getJSONArray("legalActions");
                    for (int i = 0; i < legal.length(); i++) if (legal.getJSONObject(i).optString("actionType").equals("ActivateAbility")) {
                        activated = true; s.send(legal.getJSONObject(i).getJSONObject("action")); break;
                    }
                    if (!activated) return "FAIL: Prodigal Pyromancer's ability wasn't offered";
                    continue;
                }
                JSONArray stackIds = null;
                for (Object z : state.getJSONArray("zones")) { JSONObject zone = (JSONObject) z; if (zone.getJSONObject("zoneId").optString("zoneType").equals("Stack")) stackIds = zone.getJSONArray("cardIds"); }
                if (!seenOnStack) {
                    if (stackIds == null || stackIds.length() != 1) return "FAIL: expected the ability on the stack, stack " + stackIds;
                    JSONObject item = state.getJSONObject("cards").getJSONObject(stackIds.getString(0));
                    JSONArray t = item.optJSONArray("targets");
                    if (!item.optString("name").equals("Prodigal Pyromancer") || t == null || t.length() != 1 || !t.getJSONObject(0).optString("playerId").equals(ArcanaForgeHost.AI_ID))
                        return "FAIL: stack item " + item.optString("name") + " targets " + t;
                    seenOnStack = true;
                    s.host.respondToOwnStack = false; // part 2: your own spell resolves without a stop
                    s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
                    continue;
                }
                if (stackIds != null && stackIds.length() > 0) return "FAIL: stopped with your own item on the stack while 'respond to my own spells' is off";
                if (!shocked) {
                    if (life(state, ArcanaForgeHost.AI_ID) != 19) return "FAIL: AI life " + life(state, ArcanaForgeHost.AI_ID) + " after the ability (expected 19)";
                    JSONObject shock = castAction(m, "Shock");
                    if (shock == null) return "FAIL: Shock not castable";
                    shocked = true; s.send(shock); continue;
                }
                if (life(state, ArcanaForgeHost.AI_ID) == 17)
                    return "PASS: ability shown on the stack with its source and target (AI), resolved for 1; own Shock resolved without a stop (AI at 17)";
            }
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ F. choosing mana sources, Convoke (Nov 8)

    private static List<String> untapped(JSONObject state, String name) {
        List<String> out = new ArrayList<>();
        for (String id : battlefield(state, ArcanaForgeHost.HUMAN_ID, name))
            if (!state.getJSONObject("cards").getJSONObject(id).optBoolean("isTapped")) out.add(id);
        return out;
    }

    /**
     * Part 1: tap the Island for mana yourself, then cast Grizzly Bears ({1}{G}): the floating blue pays the {1},
     * so only one Forest is tapped. Part 2: Stoke the Flames ({2}{R}{R}, Convoke) at the AI, tapping both Bears for
     * the {2}: the Convoke choice reaches you, both Bears and both Mountains end tapped, the AI takes 4.
     */
    private static String manaAndConvoke() throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Forest;Forest;Island;Mountain;Mountain;Grizzly Bears", "humanhand=Grizzly Bears;Stoke the Flames",
                "aibattlefield=", "aihand="), "Island");
        try {
            int stage = 0; boolean convokeAsked = false;
            while (true) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    String t = d.optString("type");
                    if (t.equals("ChooseTargetsDecision")) {
                        s.answer(d, new JSONObject().put("type", "TargetsResponse").put("selectedTargets", new JSONObject().put("0", new JSONArray().put(ArcanaForgeHost.AI_ID))));
                    } else if (t.equals("SelectCardsDecision") && d.optString("prompt").contains("tap to help pay")) {
                        convokeAsked = true;
                        JSONArray opts = d.getJSONArray("options"), pick = new JSONArray();
                        for (int i = 0; i < opts.length(); i++) if (d.getJSONObject("cardInfo").getJSONObject(opts.getString(i)).optString("name").equals("Grizzly Bears")) pick.put(opts.getString(i));
                        s.answer(d, new JSONObject().put("type", "CardsSelectedResponse").put("selectedCards", pick));
                    } else return "FAIL: unexpected decision " + t + " (" + d.optString("prompt") + ")";
                    continue;
                }
                JSONObject state = m.getJSONObject("state");
                JSONArray legal = m.getJSONArray("legalActions");
                if (stage == 0) { // tap the Island yourself
                    String island = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Island").get(0);
                    JSONObject tap = null;
                    for (int i = 0; i < legal.length(); i++) { JSONObject a = legal.getJSONObject(i); if (a.optBoolean("isManaAbility") && a.getJSONObject("action").optString("sourceId").equals(island)) tap = a.getJSONObject("action"); }
                    if (tap == null) return "FAIL: the Island's mana ability wasn't offered";
                    stage = 1; s.send(tap); continue;
                }
                if (stage == 1) {
                    JSONObject pool = null;
                    for (Object o : state.getJSONArray("players")) { JSONObject p = (JSONObject) o; if (p.optString("playerId").equals(ArcanaForgeHost.HUMAN_ID)) pool = p.optJSONObject("manaPool"); }
                    if (pool == null || pool.optInt("blue") != 1) return "FAIL: floating mana not shown after tapping the Island: " + pool;
                    JSONObject bears = castAction(m, "Grizzly Bears");
                    if (bears == null) return "FAIL: Grizzly Bears not castable";
                    stage = 2; s.send(bears); continue;
                }
                if (stage == 2) {
                    if (battlefield(state, ArcanaForgeHost.HUMAN_ID, "Grizzly Bears").size() < 2) { s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID)); continue; }
                    if (untapped(state, "Forest").size() != 1) return "FAIL: expected one Forest left untapped (floating blue should pay {1}), untapped Forests " + untapped(state, "Forest").size();
                    JSONObject stoke = castAction(m, "Stoke the Flames");
                    if (stoke == null) return "FAIL: Stoke the Flames not castable (Convoke with 2 Mountains + 2 Bears)";
                    stage = 3; s.send(stoke); continue;
                }
                if (life(state, ArcanaForgeHost.AI_ID) == 16) {
                    if (!convokeAsked) return "FAIL: Convoke choice was never shown";
                    if (!untapped(state, "Grizzly Bears").isEmpty() || !untapped(state, "Mountain").isEmpty()) return "FAIL: expected both Bears and both Mountains tapped";
                    return "PASS: tapped the Island yourself (blue floating), Bears paid with it + one Forest; Stoke the Flames convoked with both Bears + 2 Mountains, AI at 16";
                }
                s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
            }
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ G. losing ends the game in Arcana (Nov 8)

    /** At 1 life you Shock yourself: Forge drops your seat, and Arcana must still get gameOver (it waited forever). */
    private static String youLose() throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=human", "activephase=MAIN1",
                "humanlife=1", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Mountain", "humanhand=Shock", "aibattlefield=", "aihand="), "Shock");
        try {
            boolean cast = false;
            long end = System.currentTimeMillis() + 60_000;
            while (System.currentTimeMillis() < end) {
                JSONObject m;
                try { m = s.next(5); } catch (IllegalStateException timeout) { continue; }
                if (m.optString("type").equals("gameOver"))
                    return cast ? "PASS: lost at 0 life; Arcana got gameOver (winner " + m.opt("winnerId") + ", " + m.optString("reason") + ")" : "FAIL: game over before casting";
                if (!m.optString("type").equals("stateUpdate") || !interactive(m)) continue;
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null && d.optString("type").equals("ChooseTargetsDecision")) {
                    s.answer(d, new JSONObject().put("type", "TargetsResponse").put("selectedTargets", new JSONObject().put("0", new JSONArray().put(ArcanaForgeHost.HUMAN_ID))));
                    continue;
                }
                if (!cast) { JSONObject shock = castAction(m, "Shock"); if (shock == null) return "FAIL: Shock not castable"; cast = true; s.send(shock); continue; }
                s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
            }
            return "FAIL: no gameOver after losing";
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ H. the AI's end step (Goose's PR #19 concern)

    /** On the AI's turn, with an instant you can cast, you get a stop at their end step and can cast it there. */
    private static String endStep() throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=ai", "activephase=MAIN2",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Mountain", "humanhand=Shock", "aibattlefield=", "aihand="), "Shock");
        try {
            JSONObject m = s.next(5);
            JSONObject st = m.getJSONObject("state");
            if (!st.optString("activePlayerId").equals(ArcanaForgeHost.AI_ID) || !st.optString("currentStep").equals("END"))
                return "FAIL: first stop was " + st.optString("activePlayerId") + " " + st.optString("currentStep") + " (expected the AI's END step)";
            JSONObject shock = castAction(m, "Shock");
            if (shock == null) return "FAIL: Shock not castable at the AI's end step";
            s.send(shock);
            while (true) {
                m = s.next(30);
                if (!interactive(m)) continue;
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null && d.optString("type").equals("ChooseTargetsDecision")) {
                    s.answer(d, new JSONObject().put("type", "TargetsResponse").put("selectedTargets", new JSONObject().put("0", new JSONArray().put(ArcanaForgeHost.AI_ID))));
                    continue;
                }
                if (life(m.getJSONObject("state"), ArcanaForgeHost.AI_ID) == 18) return "PASS: stopped at the AI's end step (Shock in hand), cast it there, AI at 18";
                s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
            }
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ I. "you may pay" on a trigger (phone, Nov 8 18:28)

    /**
     * Ultron attacks and connives: the discard prompt shows its count (it said "Discard %d card(s)"), then
     * "you may pay {1}" for a Robot is asked (it was auto-paid, or "Not enough mana" when it couldn't be).
     */
    private static String mayPay() throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Ultron, Unlimited;Island", "humanhand=Grizzly Bears", "aibattlefield=", "aihand="), "Ultron, Unlimited");
        try {
            boolean attacked = false, discardOk = false, payAsked = false;
            while (true) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    String type = d.optString("type"), prompt = d.optString("prompt");
                    if (type.equals("SelectCardsDecision")) {
                        if (prompt.contains("%d")) return "FAIL: prompt not filled in: " + prompt;
                        discardOk = true;
                        s.answer(d, new JSONObject().put("type", "CardsSelectedResponse").put("selectedCards", new JSONArray().put(d.getJSONArray("options").get(0))));
                    } else if (type.equals("YesNoDecision") && prompt.startsWith("Pay ")) {
                        payAsked = true;
                        s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", true));
                    } else if (type.equals("YesNoDecision")) {
                        s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", true));
                    } else return "FAIL: unexpected decision " + type + " (" + prompt + ")";
                    continue;
                }
                JSONObject state = m.getJSONObject("state");
                JSONArray legal = m.getJSONArray("legalActions");
                JSONObject attack = null;
                for (int i = 0; i < legal.length(); i++) if (legal.getJSONObject(i).optString("actionType").equals("DeclareAttackers")) attack = legal.getJSONObject(i);
                if (attack != null && !attacked) {
                    attacked = true;
                    s.send(new JSONObject(attack.getJSONObject("action").toString()).put("attackers", new JSONObject().put(battlefield(state, ArcanaForgeHost.HUMAN_ID, "Ultron, Unlimited").get(0), ArcanaForgeHost.AI_ID)));
                    continue;
                }
                List<String> robots = new ArrayList<>();
                for (String id : state.getJSONObject("cards").keySet()) { JSONObject c = state.getJSONObject("cards").getJSONObject(id); if (c.optString("name").contains("Robot") && c.optBoolean("isToken")) robots.add(id); }
                if (!robots.isEmpty()) {
                    if (!discardOk || !payAsked) return "FAIL: Robot made but discardShown=" + discardOk + ", payAsked=" + payAsked;
                    return "PASS: connive discard prompt filled in; \"pay {1}?\" asked and paid; Robot token created";
                }
                if (attacked && state.optString("currentStep").equals("POSTCOMBAT_MAIN")) return "FAIL: no Robot after attacking (discardShown=" + discardOk + ", payAsked=" + payAsked + ") notices " + s.notices;
                s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
            }
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ O. Mana that costs life (owner, Nov 17)

    private static void collectLife(JSONObject m, List<String> into) {
        JSONArray ev = m.optJSONArray("chimeraLifeEvents");
        if (ev == null) return;
        for (int i = 0; i < ev.length(); i++) {
            JSONObject e = ev.getJSONObject(i);
            String line = (e.optBoolean("isYou") ? "You" : e.optString("name")) + " " + e.optInt("from") + "->" + e.optInt("to") + ": " + e.optString("cause");
            System.out.println("  life: " + line);
            into.add(line);
        }
    }

    private static final String OGRE_BOARD = String.join("\n",
            "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
            "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
            "humanhand=Hill Giant", "aibattlefield=", "aihand=");

    /** Ogre + 1 Mountain, Hill Giant {3}{R}: asked first; "no" cancels and costs nothing; "yes" pays 9 life, logged per payment. */
    private static String lifeManaAsk() throws Exception {
        Session s = new Session(OGRE_BOARD + "\nhumanbattlefield=Treasonous Ogre;Mountain", "Treasonous Ogre");
        try {
            int asked = 0, casts = 0;
            List<String> lifeLog = new ArrayList<>();
            long deadline = System.currentTimeMillis() + 180_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (m.optString("type").equals("stateUpdate")) collectLife(m, lifeLog);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    String prompt = d.optString("prompt");
                    if (!d.optString("type").equals("YesNoDecision") || !prompt.contains("Treasonous Ogre")) return "FAIL: unexpected decision " + d.optString("type") + " (" + prompt + ")";
                    asked++;
                    if (life(state, ArcanaForgeHost.HUMAN_ID) != 20) return "FAIL: life already " + life(state, ArcanaForgeHost.HUMAN_ID) + " before answering";
                    s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", asked > 1)); // first no, then yes
                    continue;
                }
                if (!battlefield(state, ArcanaForgeHost.HUMAN_ID, "Hill Giant").isEmpty()) {
                    int now = life(state, ArcanaForgeHost.HUMAN_ID);
                    long ogreLines = lifeLog.stream().filter(l -> l.startsWith("You ") && l.contains("paid 3 life for mana from Treasonous Ogre")).count();
                    if (asked != 2) return "FAIL: asked " + asked + " times, expected 2";
                    if (now != 11) return "FAIL: life " + now + " after paying with life, expected 11";
                    if (ogreLines != 3) return "FAIL: " + ogreLines + " Ogre payments logged, expected 3: " + lifeLog;
                    return "PASS: asked before paying with life; \"no\" cancelled at 20 life; \"yes\" paid 9 life, each payment logged";
                }
                JSONObject cast = castAction(m, "Hill Giant");
                if (cast != null && casts < 3) {
                    if (casts == 1 && life(state, ArcanaForgeHost.HUMAN_ID) != 20) return "FAIL: \"no\" still cost life: " + life(state, ArcanaForgeHost.HUMAN_ID);
                    casts++;
                    s.send(cast);
                    continue;
                }
                return "FAIL: stuck (asked " + asked + ", casts " + casts + ", life " + life(state, ArcanaForgeHost.HUMAN_ID) + ") notices " + s.notices;
            }
            return "FAIL: timed out";
        } finally { s.close(); }
    }

    /** Ogre + 4 Mountains, Hill Giant: paid with the Mountains, no question, no life. */
    private static String lifeManaAvoid() throws Exception {
        Session s = new Session(OGRE_BOARD + "\nhumanbattlefield=Treasonous Ogre;Mountain;Mountain;Mountain;Mountain", "Treasonous Ogre");
        try {
            boolean cast = false;
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && s.fresh(d)) return "FAIL: asked " + d.optString("type") + " (" + d.optString("prompt") + ")";
                if (d != null) continue;
                if (!battlefield(state, ArcanaForgeHost.HUMAN_ID, "Hill Giant").isEmpty()) {
                    int now = life(state, ArcanaForgeHost.HUMAN_ID);
                    return now == 20 ? "PASS: paid with lands; Treasonous Ogre not used, still 20 life" : "FAIL: life " + now + ", expected 20";
                }
                JSONObject a = castAction(m, "Hill Giant");
                if (a != null && !cast) { cast = true; s.send(a); continue; }
                return "FAIL: stuck (cast " + cast + ") notices " + s.notices;
            }
            return "FAIL: timed out";
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ S. What is on a permanent (owner, Dec 5)

    /**
     * Grizzly Bears with two +1/+1 counters and Loxodon Warhammer attached: the table says so - counters, the
     * Warhammer among its attachments, granted trample and lifelink, 7/4 against a base of 2/2.
     */
    private static String cardMarks() throws Exception {
        Session s = new Session(OGRE_BOARD + "\nhumanbattlefield=Grizzly Bears|Id:501|Counters:P1P1=2;Loxodon Warhammer|AttachedTo:501", "Loxodon Warhammer");
        try {
            long deadline = System.currentTimeMillis() + 60_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!m.optString("type").equals("stateUpdate")) continue;
                JSONObject state = m.getJSONObject("state");
                List<String> bears = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Grizzly Bears");
                List<String> hammer = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Loxodon Warhammer");
                if (bears.isEmpty() || hammer.isEmpty()) continue;
                JSONObject b = state.getJSONObject("cards").getJSONObject(bears.get(0));
                String kw = b.optJSONArray("keywords") == null ? "" : b.getJSONArray("keywords").toString();
                String att = b.optJSONArray("attachments") == null ? "" : b.getJSONArray("attachments").toString();
                String why = "";
                if (b.optJSONObject("counters") == null || b.getJSONObject("counters").optInt("PLUS_ONE_PLUS_ONE") != 2) why += " counters " + b.opt("counters") + ";";
                if (!att.contains(hammer.get(0))) why += " attachments " + att + ";";
                if (!kw.contains("TRAMPLE") || !kw.contains("LIFELINK")) why += " keywords " + kw + ";";
                if (b.optInt("power") != 7 || b.optInt("toughness") != 4 || b.optInt("basePower") != 2 || b.optInt("baseToughness") != 2)
                    why += " stats " + b.opt("power") + "/" + b.opt("toughness") + " base " + b.opt("basePower") + "/" + b.opt("baseToughness") + ";";
                return why.isEmpty() ? "PASS: Grizzly Bears shows 2 +1/+1 counters, Loxodon Warhammer attached, trample and lifelink, 7/4 over base 2/2"
                        : "FAIL:" + why;
            }
            return "FAIL: timed out";
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ R. Mana that sacrifices (owner, Dec 5)

    /**
     * Phyrexian Tower + 3 Mountains + Grizzly Bears, Hill Giant {3}{R}: paid with the Mountains and the Tower's {C};
     * nothing sacrificed, no question (phone, Dec 5: auto-pay sacrificed Umbris, the target of the spell being paid for).
     */
    private static String sacManaAvoid() throws Exception {
        Session s = new Session(OGRE_BOARD + "\nhumanbattlefield=Phyrexian Tower;Mountain;Mountain;Mountain;Grizzly Bears", "Phyrexian Tower");
        try {
            boolean cast = false;
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && s.fresh(d)) return "FAIL: asked " + d.optString("type") + " (" + d.optString("prompt") + ")";
                if (d != null) continue;
                if (!battlefield(state, ArcanaForgeHost.HUMAN_ID, "Hill Giant").isEmpty()) {
                    boolean bears = !battlefield(state, ArcanaForgeHost.HUMAN_ID, "Grizzly Bears").isEmpty();
                    return bears ? "PASS: paid with the Mountains and Phyrexian Tower's {C}; Grizzly Bears not sacrificed"
                            : "FAIL: Grizzly Bears was sacrificed to pay for Hill Giant";
                }
                JSONObject a = castAction(m, "Hill Giant");
                if (a != null && !cast) { cast = true; s.send(a); continue; }
                return "FAIL: stuck (cast " + cast + ") notices " + s.notices;
            }
            return "FAIL: timed out";
        } finally { s.close(); }
    }

    private static int counters(JSONObject state, String id) {
        JSONObject c = state.getJSONObject("cards").optJSONObject(id);
        if (c == null || c.optJSONObject("counters") == null) return 0;
        int n = 0;
        for (String k : c.getJSONObject("counters").keySet()) n += c.getJSONObject("counters").optInt(k);
        return n;
    }

    private static int handSize(JSONObject state) {
        for (Object o : state.getJSONArray("players")) {
            JSONObject p = (JSONObject) o;
            if (p.optString("playerId").equals(ArcanaForgeHost.HUMAN_ID)) return p.optInt("handSize");
        }
        return -1;
    }

    /**
     * Owner, Dec 13 (the game stopped when Lieutenant Commander Data's "{1}, Remove three counters from among creatures
     * you control: Draw a card" was activated): Data with a +1/+1 counter, Grizzly Bears with a +1/+1 and a shield
     * counter. Asked one counter at a time (and which kind, for the Bears): three picks draw a card and remove all three;
     * cancelling after the first pick pays nothing, and the game goes on either way.
     */
    /** The label of a legal action that plays a card by this name (cast or land), or null. */
    private static JSONObject playOf(JSONObject m, String name) {
        JSONArray legal = m.getJSONArray("legalActions");
        for (int i = 0; i < legal.length(); i++) {
            JSONObject l = legal.getJSONObject(i), a = l.getJSONObject("action");
            String type = a.optString("type");
            if ((type.equals("CastSpell") || type.equals("PlayLand")) && l.optString("description").contains(name)) return a;
        }
        return null;
    }

    /**
     * Owner, Dec 14 ("It doesn't appear that I can use Dauthi Voidwalker's ability"): the card chosen from an opponent's
     * exile could not be cast, because only your own zones were offered. Sacrifice Dauthi, choose the opponent's exiled
     * Grizzly Bears (void counter), and it must be offered and cast for free onto your battlefield.
     */
    private static String dauthiExile() throws Exception {
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY, "humanhand=",
                "humanbattlefield=Dauthi Voidwalker", "aiexile=Grizzly Bears|Counters:VOID=1", "aibattlefield=", "aihand="), "Dauthi Voidwalker");
        try {
            boolean activated = false, cast = false;
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    JSONObject r = d.optString("type").equals("YesNoDecision") ? new JSONObject().put("type", "YesNoResponse").put("choice", true)
                            : d.optString("type").equals("SelectCardsDecision") && d.optJSONArray("options") != null && d.getJSONArray("options").length() > 0
                            ? new JSONObject().put("type", "CardsSelectedResponse").put("selectedCards", new JSONArray().put(d.getJSONArray("options").get(0)))
                            : d.optString("type").equals("OrderObjectsDecision") ? new JSONObject().put("type", "OrderedResponse").put("orderedObjects", d.getJSONArray("objects"))
                            : null;
                    if (r == null) return "FAIL: unexpected decision " + d.optString("type") + " (" + d.optString("prompt") + ")";
                    s.answer(d, r);
                    continue;
                }
                if (!activated) {
                    String dauthi = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Dauthi Voidwalker").get(0);
                    JSONArray legal = m.getJSONArray("legalActions");
                    for (int i = 0; i < legal.length(); i++) {
                        JSONObject a = legal.getJSONObject(i).getJSONObject("action");
                        if (a.optString("type").equals("ActivateAbility") && dauthi.equals(a.optString("sourceId"))) { activated = true; s.send(a); break; }
                    }
                    if (!activated) return "FAIL: Dauthi's ability wasn't offered";
                    continue;
                }
                if (m.getJSONArray("legalActions").length() == 0) continue;
                if (!cast) {
                    if (!battlefield(state, ArcanaForgeHost.HUMAN_ID, "Dauthi Voidwalker").isEmpty()) continue; // still resolving
                    JSONObject play = playOf(m, "Grizzly Bears");
                    if (play == null) return "FAIL: the opponent's exiled Grizzly Bears wasn't offered after Dauthi's ability: " + m.getJSONArray("legalActions");
                    cast = true; s.send(play);
                    continue;
                }
                if (battlefield(state, ArcanaForgeHost.HUMAN_ID, "Grizzly Bears").isEmpty()) continue;
                return "PASS: Dauthi chose the opponent's exiled Grizzly Bears; it was offered and cast for free onto your battlefield";
            }
            return "FAIL: timed out (activated " + activated + ", cast " + cast + ")";
        } finally { s.close(); }
    }

    /**
     * Owner, Dec 14 (Build 156 log, turn 16): an AI with Ghalta the Immovable attacked with Wall of Shards and Ghalta and
     * both dealt damage twice (first-strike step and regular step: 15 + 15), with the AI gaining the same amounts. Ghalta
     * gives no double strike: each must deal toughness damage once (Wall 8, Ghalta 7 = 15), and no life is gained.
     */
    private static String ghaltaWalls() throws Exception {
        Session s = new Session(String.join("\n", "activeplayer=ai", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=40", "ailife=40", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY, "humanhand=", "humanbattlefield=",
                "aibattlefield=Ghalta the Immovable;Wall of Shards", "aihand="), "Ghalta the Immovable");
        try {
            long deadline = System.currentTimeMillis() + 120_000;
            int lastHuman = 40, lastAi = 40;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) return "FAIL: unexpected decision " + d.optString("type");
                lastHuman = life(state, ArcanaForgeHost.HUMAN_ID); lastAi = life(state, ArcanaForgeHost.AI_ID);
                if (state.optString("activePlayerId").equals(ArcanaForgeHost.HUMAN_ID)) break;
                s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
            }
            int lost = 40 - lastHuman;
            return lost == 15 && lastAi == 40 ? "PASS: Wall of Shards 8 + Ghalta 7, dealt once (you 40 -> 25), AI gained nothing"
                    : lost == 0 ? "FAIL: the AI didn't attack (you " + lastHuman + ")" 
                    : "FAIL: you lost " + lost + " (want 15), AI life " + lastAi + " (want 40)";
        } finally { s.close(); }
    }

    /**
     * Owner, Dec 14 ("when there is a spell that has two actions it doesn't tell you what action is being taken when
     * asked for input"): Arc Trail asks for two targets; each question must say which part it is for.
     */
    private static String twoPartPrompts() throws Exception {
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY, "humanhand=Arc Trail",
                "humanbattlefield=Mountain;Mountain", "aibattlefield=Grizzly Bears", "aihand="), "Arc Trail");
        try {
            List<String> prompts = new ArrayList<>();
            boolean cast = false;
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    if (!d.optString("type").equals("ChooseTargetsDecision")) return "FAIL: unexpected decision " + d.optString("type");
                    prompts.add(d.optString("prompt"));
                    // first the AI player, then its Grizzly Bears
                    JSONArray legal = d.getJSONObject("legalTargets").getJSONArray("0");
                    String pick = legal.toList().contains(ArcanaForgeHost.AI_ID) && prompts.size() == 1 ? ArcanaForgeHost.AI_ID
                            : battlefield(m.getJSONObject("state"), ArcanaForgeHost.AI_ID, "Grizzly Bears").get(0);
                    s.answer(d, new JSONObject().put("type", "TargetsResponse").put("selectedTargets", new JSONObject().put("0", new JSONArray().put(pick))));
                    continue;
                }
                if (!cast) {
                    JSONObject a = castAction(m, "Arc Trail");
                    if (a == null) return "FAIL: Arc Trail wasn't castable";
                    cast = true; s.send(a); continue;
                }
                if (prompts.size() < 2) continue;
                boolean ok = prompts.get(0).contains("Part 1 of 2") && prompts.get(1).contains("Part 2 of 2");
                return (ok ? "PASS: " : "FAIL: ") + prompts;
            }
            return "FAIL: timed out " + prompts;
        } finally { s.close(); }
    }

    /**
     * Owner, Dec 15 ("Go": stack Food, Clue and other tokens with activated abilities). Taste of Death makes three
     * Foods (one stack); Feasting Troll King's "Sacrifice three Foods: return it" must be offered (the stack counts as
     * three) and work, leaving no Foods.
     */
    private static String foodStackCosts() throws Exception {
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY, "humanhand=Taste of Death",
                "humangraveyard=Feasting Troll King", "humanbattlefield=Swamp;Swamp;Swamp;Swamp;Swamp;Swamp", "aibattlefield=", "aihand="), "Taste of Death");
        try {
            int stage = 0;
            String stacked = "";
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    JSONObject r = d.optString("type").equals("YesNoDecision") ? new JSONObject().put("type", "YesNoResponse").put("choice", false)
                            : d.optString("type").equals("SelectCardsDecision") ? new JSONObject().put("type", "CardsSelectedResponse")
                                .put("selectedCards", new JSONArray(d.getJSONArray("options").toList().subList(0, Math.min(Math.max(1, d.optInt("minSelections", 1)), d.getJSONArray("options").length()))))
                            : null;
                    if (r == null) return "FAIL: unexpected decision " + d.optString("type") + " (" + d.optString("prompt") + ")";
                    s.answer(d, r);
                    continue;
                }
                if (m.getJSONArray("legalActions").length() == 0) continue;
                if (stage == 0) {
                    JSONObject a = castAction(m, "Taste of Death");
                    if (a == null) return "FAIL: Taste of Death wasn't castable";
                    stage = 1; s.send(a); continue;
                }
                List<String> foods = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Food");
                foods.addAll(battlefield(state, ArcanaForgeHost.HUMAN_ID, "Food Token"));
                if (stage == 1) {
                    if (foods.isEmpty()) continue;
                    stacked = "Foods shown as " + foods.size() + " card(s); stacks: " + forge.game.ChimeraStacks.NOT_STACKED + " made " + forge.game.ChimeraStacks.made + " joined " + forge.game.ChimeraStacks.joined;
                    JSONArray legal = m.getJSONArray("legalActions");
                    JSONObject troll = null;
                    for (int i = 0; i < legal.length(); i++) {
                        JSONObject l = legal.getJSONObject(i);
                        if (l.optString("description").contains("Feasting Troll King") || l.toString().contains("Return CARDNAME") || l.optString("description").contains("Return Feasting"))
                            troll = l.getJSONObject("action");
                    }
                    if (troll == null) return "FAIL: Feasting Troll King's \"sacrifice three Foods\" wasn't offered (" + stacked + "): " + legal;
                    stage = 2; s.send(troll); continue;
                }
                if (battlefield(state, ArcanaForgeHost.HUMAN_ID, "Feasting Troll King").isEmpty()) continue;
                if (!foods.isEmpty()) return "FAIL: Foods left after sacrificing three: " + foods;
                if (!stacked.startsWith("Foods shown as 1 ")) return "FAIL: the three Foods didn't stack (" + stacked + ")";
                return "PASS: three Foods made as a stack (" + stacked + "), the sacrifice-three cost was offered and paid";
            }
            return "FAIL: timed out at stage " + stage;
        } finally { s.close(); }
    }

    /**
     * Owner, Dec 17: "the extort triggers don't allow me to pay life when K'rrik is on the battlefield." Extort's {W/B}
     * may be paid as {B}, and K'rrik lets that {B} be paid with 2 life (K'rrik ruling, 2019-08-23). Grizzly Bears with
     * both Forests, so extort can only be paid with life: 20 - 2 + 1 (extort drains 1) = 19, the AI 20 - 1.
     */
    private static int stackSize(JSONObject state) {
        JSONArray zones = state.getJSONArray("zones");
        for (int i = 0; i < zones.length(); i++) {
            JSONObject z = zones.getJSONObject(i);
            if (z.getJSONObject("zoneId").optString("zoneType").equals("Stack")) return z.optInt("size", z.getJSONArray("cardIds").length());
        }
        return 0;
    }

    private static String krrikExtort() throws Exception {
        String spell = "Grizzly Bears";
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY, "humanhand=" + spell, "humancommand=",
                "humanbattlefield=K'rrik, Son of Yawgmoth;Syndic of Tithes;Forest;Forest", "aibattlefield=", "aihand="), spell, 0, false);
        try {
            boolean cast = false;
            List<String> asked = new ArrayList<>();
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    String type = d.optString("type");
                    JSONArray options = d.optJSONArray("options");
                    asked.add(type + ": " + d.optString("prompt") + (options == null ? "" : " " + options));
                    if (type.equals("YesNoDecision")) { s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", true)); continue; }
                    int index = -1;
                    if (type.equals("ChooseOptionDecision"))
                        for (int i = 0; i < options.length(); i++) if (options.getString(i).startsWith("Pay 2 life")) { index = i; break; }
                    if (index < 0) return "FAIL: unexpected decision; asked " + asked;
                    s.answer(d, new JSONObject().put("type", "OptionChosenResponse").put("optionIndex", index));
                    continue;
                }
                if (m.getJSONArray("legalActions").length() == 0) continue;
                if (!cast) {
                    JSONObject a = castAction(m, spell);
                    if (a == null) return "FAIL: " + spell + " wasn't offered";
                    cast = true; s.send(a); continue;
                }
                if (battlefield(state, ArcanaForgeHost.HUMAN_ID, spell).isEmpty() || stackSize(state) > 0) {
                    s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
                    continue;
                }
                int you = life(state, ArcanaForgeHost.HUMAN_ID), ai = life(state, ArcanaForgeHost.AI_ID);
                if (you != 19 || ai != 19) return "FAIL: life " + you + " / AI " + ai + " (expected 19 / 19); notices " + s.notices + "; asked " + asked;
                return "PASS: extort paid with 2 life under K'rrik (19 / 19); asked " + asked;
            }
            return "FAIL: timed out (cast=" + cast + "); asked " + asked;
        } finally { s.close(); }
    }

    /**
     * Owner, Dec 16: "Top of library effects do not work." Future Sight (play with the top card revealed; play it):
     * the top card must be in the state the app gets, shown in your library, and castable from there.
     */
    /**
     * Owner, Dec 20 ("how it works when a player plays with their hand revealed"): with Telepathy, every card in the AI's
     * hand reaches you (its zone stays marked not visible, so Arcana shows them under REVEALED, not as your hand); without
     * it, none do.
     */
    private static String handRevealed() throws Exception {
        java.util.List<String> aiHand = java.util.Arrays.asList("Lightning Bolt", "Grizzly Bears", "Counterspell");
        for (boolean telepathy : new boolean[]{true, false}) {
            Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "humanlife=20", "ailife=20",
                    "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY, "humanhand=Llanowar Elves",
                    "humanbattlefield=" + (telepathy ? "Telepathy;" : "") + "Forest", "aibattlefield=Island",
                    "aihand=" + String.join(";", aiHand)), "Llanowar Elves", 0, false);
            try {
                JSONObject m = s.next(60);
                while (!interactive(m)) m = s.next(60);
                JSONObject state = m.getJSONObject("state");
                java.util.List<String> seen = new ArrayList<>(), mine = new ArrayList<>();
                JSONObject aiZone = null;
                JSONArray zones = state.getJSONArray("zones");
                for (int i = 0; i < zones.length(); i++) {
                    JSONObject z = zones.getJSONObject(i), id = z.getJSONObject("zoneId");
                    if (!id.optString("zoneType").equals("Hand")) continue;
                    java.util.List<String> into = id.optString("ownerId").equals(ArcanaForgeHost.HUMAN_ID) ? mine : seen;
                    if (into == seen) aiZone = z;
                    JSONArray ids = z.getJSONArray("cardIds");
                    for (int k = 0; k < ids.length(); k++) into.add(state.getJSONObject("cards").getJSONObject(ids.getString(k)).optString("name"));
                }
                java.util.Collections.sort(seen);
                java.util.List<String> want = new ArrayList<>(aiHand); java.util.Collections.sort(want);
                if (!mine.equals(java.util.Collections.singletonList("Llanowar Elves"))) return "FAIL: your own hand changed: " + mine;
                if (aiZone == null || aiZone.optBoolean("isVisible") || aiZone.optInt("size") != aiHand.size())
                    return "FAIL: the AI's hand zone should stay hidden with its real size: " + aiZone;
                if (telepathy && !seen.equals(want)) return "FAIL: with Telepathy you should see the AI's hand " + want + ", got " + seen;
                if (!telepathy && !seen.isEmpty()) return "FAIL: without Telepathy the AI's hand leaked: " + seen;
                checkHandPrivacy(s.host, telepathy);
            } finally { s.close(); }
        }
        return "PASS: hidden, Telepathy, temporary single-card grant and revocation, stale view and injected leaks";
    }

    private static void checkHandPrivacy(ArcanaForgeHost host, boolean telepathy) throws Exception {
        forge.game.player.Player viewer = null, other = null;
        for (var p : host.gameForTest().getRegisteredPlayers()) {
            if (p.getController() instanceof forge.player.PlayerControllerHuman) viewer = p;
            else other = p;
        }
        if (viewer == null || other == null) throw new IllegalStateException("Missing hand test seats");
        String me = ArcanaForgeHost.HUMAN_ID;
        SoakTest.HandWatch watch = new SoakTest.HandWatch();
        host.handProbeForTest = watch;
        JSONObject state = host.stateForTest(viewer);
        String problem = watch.check(me, state);
        if (problem != null) throw new IllegalStateException(problem);
        if (telepathy) return;

        var hand = new ArrayList<>(other.getCardsIn(forge.game.zone.ZoneType.Hand));
        var first = hand.get(0);
        String one = "f" + first.getId(), hidden = "f" + hand.get(1).getId();
        // Simulate an update during a zone transition. Forge considers a zoneless view public.
        var view = first.getView();
        var saved = view.getZone();
        try {
            view.set(forge.trackable.TrackableProperty.Zone, null);
            if (!view.canBeShownTo(viewer.getView())) throw new IllegalStateException("Expected a public zoneless view");
            JSONObject stale = host.stateForTest(viewer);
            if (stale.getJSONObject("cards").has(one) || watch.check(me, stale) != null)
                throw new IllegalStateException("A zoneless view exposed a private hand card");
        } finally { view.set(forge.trackable.TrackableProperty.Zone, saved); }

        JSONObject partial;
        first.addMayLookTemp(viewer);
        try { partial = host.stateForTest(viewer); }
        finally { first.removeMayLookTemp(viewer); }
        JSONObject revoked = host.stateForTest(viewer);
        // Read the earlier update after revocation, as the soak bot can do.
        if (watch.check(me, partial) != null || !partial.getJSONObject("cards").has(one)
                || partial.getJSONObject("cards").has(hidden) || watch.check(me, revoked) != null
                || revoked.getJSONObject("cards").has(one)) throw new IllegalStateException("Incorrect temporary hand reveal");
        for (Object z : partial.getJSONArray("zones")) {
            JSONObject zone = (JSONObject) z, id = zone.getJSONObject("zoneId");
            if (!"Hand".equals(id.optString("zoneType")) || me.equals(id.optString("ownerId"))) continue;
            JSONArray ids = zone.getJSONArray("cardIds");
            if (ids.length() != 1 || !one.equals(ids.getString(0))) throw new IllegalStateException("Expected one visible card");
            zone.put("isVisible", true);
            if (watch.check(me, partial) == null) throw new IllegalStateException("Visible hand zone was accepted");
            zone.put("isVisible", false);
            ids.put(hidden);
            String leak = watch.check(me, partial);
            if (leak == null || !leak.contains("unauthorized")) throw new IllegalStateException("Extra hand ID was accepted");
            revoked.getJSONObject("cards").put(one, partial.getJSONObject("cards").getJSONObject(one));
            if (watch.check(me, revoked) == null) throw new IllegalStateException("Unlisted hand object was accepted");
            return;
        }
        throw new IllegalStateException("Missing opponent hand");
    }

    /**
     * Owner, Dec 20 (look at / reveal): Peek on the AI. Forge's reveal of the AI's hand was dropped; now it must reach
     * you as one chimeraRevealCards message with exactly the AI's hand, by name.
     */
    private static String peekReveal() throws Exception {
        java.util.List<String> aiHand = java.util.Arrays.asList("Counterspell", "Grizzly Bears", "Lightning Bolt");
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "humanlife=20", "ailife=20",
                "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY, "humanhand=Peek", "humanbattlefield=Island",
                "aibattlefield=", "aihand=" + String.join(";", aiHand)), "Peek", 0, false);
        try {
            boolean cast = false;
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (m.optString("type").equals("chimeraRevealCards")) {
                    java.util.List<String> names = new ArrayList<>();
                    JSONArray cards = m.getJSONArray("cards");
                    for (int i = 0; i < cards.length(); i++) names.add(cards.getJSONObject(i).optString("name"));
                    java.util.Collections.sort(names);
                    if (!names.equals(aiHand)) return "FAIL: Peek showed " + names + ", the AI's hand is " + aiHand + " (" + m.optString("title") + ")";
                    if (m.optString("title").isEmpty()) return "FAIL: the reveal has no title";
                    return "PASS: Peek showed the AI's hand (" + m.optString("title") + ": " + String.join(", ", names) + ")";
                }
                if (!interactive(m)) continue;
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    if (!d.optString("type").equals("ChooseTargetsDecision")) return "FAIL: unexpected decision " + d.optString("type") + ": " + d.optString("prompt");
                    s.answer(d, new JSONObject().put("type", "TargetsResponse").put("selectedTargets", new JSONObject().put("0", new JSONArray().put(ArcanaForgeHost.AI_ID))));
                    continue;
                }
                if (!cast) {
                    JSONObject a = castAction(m, "Peek");
                    if (a == null) continue;
                    cast = true; s.send(a); continue;
                }
                if (m.getJSONArray("legalActions").length() > 0) s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
            }
            return "FAIL: no reveal reached you (cast=" + cast + ", reveals " + s.host.revealsForTest + ", notices " + s.notices + ")";
        } finally { s.close(); }
    }

    /**
     * Owner, Dec 21 (look at the top card any time / play with it revealed): Courser of Kruphix on the AI's side reveals
     * the AI's top card to everyone, so it must reach you as the AI's library card at place 0, and nothing else of that
     * library. Without Courser, nothing of it.
     */
    private static String revealedTop() throws Exception {
        String top = "Grizzly Bears";
        for (boolean courser : new boolean[]{true, false}) {
            Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "humanlife=20", "ailife=20",
                    "humanlibrary=" + LIBRARY, "ailibrary=" + top + ";" + LIBRARY, "humanhand=Llanowar Elves",
                    "humanbattlefield=Forest", "aibattlefield=" + (courser ? "Courser of Kruphix;" : "") + "Forest", "aihand="),
                    "Llanowar Elves", 0, false);
            try {
                JSONObject m = s.next(60);
                while (!interactive(m)) m = s.next(60);
                JSONObject state = m.getJSONObject("state");
                JSONArray zones = state.getJSONArray("zones");
                java.util.List<String> seen = new ArrayList<>();
                for (int i = 0; i < zones.length(); i++) {
                    JSONObject z = zones.getJSONObject(i), id = z.getJSONObject("zoneId");
                    if (!id.optString("zoneType").equals("Library") || id.optString("ownerId").equals(ArcanaForgeHost.HUMAN_ID)) continue;
                    JSONArray ids = z.getJSONArray("cardIds"), at = z.optJSONArray("positions");
                    for (int k = 0; k < ids.length(); k++)
                        seen.add((at == null ? "?" : String.valueOf(at.optInt(k, -1))) + ":" + state.getJSONObject("cards").getJSONObject(ids.getString(k)).optString("name"));
                }
                if (courser && !seen.equals(java.util.Collections.singletonList("0:" + top)))
                    return "FAIL: with Courser of Kruphix you should see the AI's top card (0:" + top + "), got " + seen;
                if (!courser && !seen.isEmpty()) return "FAIL: without Courser the AI's library leaked: " + seen;
            } finally { s.close(); }
        }
        return "PASS: Courser of Kruphix showed the AI's top card at place 0, nothing else; without it nothing";
    }

    /**
     * Owner, Dec 21 (audit of what reaches the screen), what you may and may not see, as Forge rules it:
     * your own face-down creature shows its face; the AI's doesn't; your card exiled face down with no permission to
     * look doesn't either; each player's counters, Ring temptations and speed reach you.
     */
    private static String visibility() throws Exception {
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "humanlife=20", "ailife=20",
                "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY, "humanhand=Llanowar Elves",
                "humanbattlefield=Forest;Hill Giant|FaceDown", "aibattlefield=Forest;Grizzly Bears|FaceDown",
                "humanexile=Lightning Bolt|FaceDown", "humancounters=ENERGY=3,EXPERIENCE=1", "aicounters=POISON=4",
                "humannumringtemptedyou=2", "humanspeed=2", "aihand="), "Llanowar Elves", 0, false);
        try {
            JSONObject m = s.next(60);
            while (!interactive(m)) m = s.next(60);
            JSONObject state = m.getJSONObject("state"), cards = state.getJSONObject("cards");
            java.util.Map<String, java.util.List<String>> faceDown = new java.util.TreeMap<>();
            for (String id : cards.keySet()) {
                JSONObject c = cards.getJSONObject(id);
                if (!c.optBoolean("isFaceDown")) continue;
                String where = (c.optString("ownerId").equals(ArcanaForgeHost.HUMAN_ID) ? "you" : "ai") + "-" + c.optString("zoneType", c.optString("zone"));
                faceDown.computeIfAbsent(where, k -> new ArrayList<>()).add(c.optString("name"));
            }
            String seen = faceDown.toString();
            if (!seen.contains("Hill Giant")) return "FAIL: your own face-down creature should show its face: " + seen;
            if (seen.contains("Grizzly Bears")) return "FAIL: the AI's face-down creature leaked: " + seen;
            if (seen.contains("Lightning Bolt")) return "FAIL: your card exiled face down without permission showed its face: " + seen;
            JSONArray players = state.getJSONArray("players");
            String you = null, ai = null;
            for (int i = 0; i < players.length(); i++) {
                JSONObject p = players.getJSONObject(i);
                String status = String.valueOf(p.optJSONObject("chimeraStatus"));
                if (p.optString("playerId").equals(ArcanaForgeHost.HUMAN_ID)) you = status; else ai = status;
            }
            if (you == null || !you.contains("\"Energy\":3") || !you.contains("\"Experience\":1") || !you.contains("\"ringTempted\":2") || !you.contains("\"speed\":2"))
                return "FAIL: your counters, Ring and speed should reach you: " + you;
            if (ai == null || !ai.contains("\"Poison\":4")) return "FAIL: the AI's poison should reach you: " + ai;
            return "PASS: face-down cards as Forge rules (" + seen + "); counters you " + you + ", AI " + ai;
        } finally { s.close(); }
    }

    private static String topOfLibrary() throws Exception {
        String top = "Grizzly Bears";
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + top + ";" + LIBRARY, "ailibrary=" + LIBRARY, "humanhand=",
                "humanbattlefield=Future Sight;Forest;Forest", "aibattlefield=", "aihand="), top, 0, false);
        try {
            boolean cast = false;
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                if (m.optJSONObject("pendingDecision") != null) return "FAIL: unexpected decision " + m.getJSONObject("pendingDecision").optString("prompt");
                if (m.getJSONArray("legalActions").length() == 0) continue;
                if (!cast) {
                    JSONObject library = null;
                    JSONArray zones = state.getJSONArray("zones");
                    for (int i = 0; i < zones.length(); i++) {
                        JSONObject z = zones.getJSONObject(i), id = z.getJSONObject("zoneId");
                        if (id.optString("zoneType").equals("Library") && id.optString("ownerId").equals(ArcanaForgeHost.HUMAN_ID)) library = z;
                    }
                    JSONArray ids = library == null ? new JSONArray() : library.getJSONArray("cardIds");
                    JSONObject shown = ids.length() == 0 ? null : state.getJSONObject("cards").optJSONObject(ids.getString(0));
                    JSONArray at = library == null ? null : library.optJSONArray("positions");
                    if (ids.length() != 1 || shown == null || !shown.optString("name").equals(top) || at == null || at.optInt(0, -1) != 0)
                        return "FAIL: the revealed top card isn't in the state: library " + library;
                    JSONObject a = castAction(m, top);
                    if (a == null) return "FAIL: " + top + " on top of the library wasn't offered: " + m.getJSONArray("legalActions");
                    cast = true; s.send(a); continue;
                }
                if (battlefield(state, ArcanaForgeHost.HUMAN_ID, top).isEmpty()) {
                    if (!s.errorCodes.isEmpty()) return "FAIL: " + s.errorCodes;
                    s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
                    continue;
                }
                return "PASS: Future Sight showed " + top + " on top of the library and it was cast from there";
            }
            return "FAIL: timed out (cast=" + cast + ")";
        } finally { s.close(); }
    }

    /**
     * Owner, Dec 16: K'rrik, Son of Yawgmoth ({4}{B/P}{B/P}{B/P}) with four Swamps and 40 life wasn't castable from the
     * command zone; then "pay Phyrexian with life: some or all". Casts {@code spell}, answers the one "how much with life?"
     * question with the option starting {@code pick}, and expects {@code life} afterwards. {@code permanents}: already
     * on the battlefield (K'rrik for its "{B} may be paid with 2 life").
     */
    private static String lifePayment(boolean fromCommand, String permanents, int swamps, String spell, String pick, int life) throws Exception {
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=40", "ailife=40", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                fromCommand ? "humancommand=" + spell + "|IsCommander" : "humanhand=" + spell, fromCommand ? "humanhand=" : "humancommand=",
                "humanbattlefield=" + permanents + String.join(";", java.util.Collections.nCopies(swamps, "Swamp")), "aibattlefield=", "aihand="), spell, 0, fromCommand);
        try {
            boolean cast = false;
            List<String> asked = new ArrayList<>();
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    JSONArray options = d.optJSONArray("options");
                    asked.add(d.optString("prompt") + " " + options);
                    int index = -1;
                    if (d.optString("type").equals("ChooseOptionDecision"))
                        for (int i = 0; i < options.length(); i++) if (options.getString(i).startsWith(pick)) { index = i; break; }
                    if (index < 0) return "FAIL: unexpected decision " + d.optString("type") + " (" + d.optString("prompt") + " " + options + ")";
                    s.answer(d, new JSONObject().put("type", "OptionChosenResponse").put("optionIndex", index));
                    continue;
                }
                if (m.getJSONArray("legalActions").length() == 0) continue;
                if (!cast) {
                    JSONObject a = castAction(m, spell);
                    if (a == null) return "FAIL: " + spell + " wasn't offered: " + m.getJSONArray("legalActions");
                    cast = true; s.send(a); continue;
                }
                if (battlefield(state, ArcanaForgeHost.HUMAN_ID, spell).isEmpty()) {
                    if (!s.errorCodes.isEmpty()) return "FAIL: " + s.errorCodes + "; asked " + asked;
                    s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
                    continue;
                }
                int now = life(state, ArcanaForgeHost.HUMAN_ID);
                if (now != life || asked.size() != 1) return "FAIL: " + spell + " resolved with life " + now + " (expected " + life + "); asked " + asked;
                return "PASS: " + spell + " cast, picked '" + pick + "', life " + now + "; asked " + asked;
            }
            return "FAIL: timed out (cast=" + cast + ")";
        } finally { s.close(); }
    }

    /**
     * Owner, Dec 26 (Hatchery Sliver, "Not enough mana for that, so it was cancelled"): additional costs are offered only
     * as far as your lands can pay. expected: the largest number each question allows, in order (1 is chosen each time);
     * -1 a yes/no answered yes; -2 an optional cost picked from a list. Then the spell must resolve, with {@code onTable}
     * permanents whose name starts with the spell's on your battlefield (copies and offspring included).
     */
    private static String extraCost(String spell, String permanents, String land, int lands, int onTable, int... expected) throws Exception {
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY, "humanhand=" + spell,
                "humanbattlefield=" + permanents + String.join(";", java.util.Collections.nCopies(lands, land)), "aibattlefield=", "aihand="), spell);
        try {
            boolean cast = false;
            int at = 0, passes = 0;
            List<String> asked = new ArrayList<>();
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    String type = d.optString("type");
                    if (type.equals("OrderObjectsDecision")) { s.answer(d, new JSONObject().put("type", "OrderedResponse").put("orderedObjects", d.getJSONArray("objects"))); continue; }
                    asked.add(type + " " + d.optString("prompt") + " max " + d.opt("maxValue"));
                    if (at >= expected.length) return "FAIL: not expected: " + asked;
                    int want = expected[at++];
                    if (want == -1 && type.equals("YesNoDecision")) s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", true));
                    else if (want == -2) s.answer(d, OneTurnProof.answer(d.put("minSelections", 1)));
                    else if (want > 0 && type.equals("ChooseNumberDecision") && d.optInt("maxValue") == want) s.answer(d, new JSONObject().put("type", "NumberChosenResponse").put("number", 1));
                    else return "FAIL: expected " + want + ", asked " + asked;
                    continue;
                }
                if (m.getJSONArray("legalActions").length() == 0) continue;
                if (!cast) {
                    JSONObject a = castAction(m, spell);
                    if (a == null) return "FAIL: " + spell + " wasn't offered";
                    cast = true; s.send(a); continue;
                }
                for (String e : s.errorCodes) if (e.contains("Not enough mana")) return "FAIL: " + e + "; asked " + asked;
                java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
                int[] n = new int[2];
                forge.game.Game g = s.host.gameForTest();
                g.getAction().invoke(() -> { try {
                    for (forge.game.player.Player p : g.getPlayers()) if (!p.getController().isAI())
                        for (forge.game.card.Card c : p.getCardsIn(forge.game.zone.ZoneType.Battlefield)) if (c.getName().startsWith(spell)) n[0] += c.getChimeraStackCount();
                    n[1] = g.getStack().size();
                } finally { done.countDown(); } });
                done.await(30, TimeUnit.SECONDS);
                if (n[1] > 0 || n[0] < onTable && passes < 1) {
                    if (n[1] == 0) passes++;
                    s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
                    continue;
                }
                if (at != expected.length) return "FAIL: asked only " + asked;
                return n[0] == onTable ? "PASS: " + n[0] + " " + spell + "; asked " + asked : "FAIL: " + n[0] + " " + spell + ", expected " + onTable + "; asked " + asked;
            }
            return "FAIL: timed out; asked " + asked;
        } finally { s.close(); }
    }

    /** Owner, Dec 28 (Avatar's Wrath during "Pass to my turn"): which of an opponent's spells would hit your board untargeted. */
    private static String hitsYours() throws Exception {
        List<String> hits = List.of("Avatar's Wrath", "Wrath of God", "Evacuation", "Blasphemous Act", "Fleshbag Marauder", "Infest", "Cyclonic Rift", "Vandalblast", "Slice and Dice", "Plague Wind", "Bane of Progress");
        List<String> misses = List.of("Divination", "Overrun", "Tremor", "Gray Merchant of Asphodel", "Sol Ring", "Mind Rot");
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "humanlife=40", "ailife=40", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Serra Angel;Sol Ring", "humanhand=", "aibattlefield=Grizzly Bears", "aihand="), "Serra Angel");
        try {
            s.next(60);
            forge.game.Game game = s.host.gameForTest();
            forge.game.player.Player you = null, ai = null;
            for (forge.game.player.Player p : game.getPlayers()) if (p.getController() instanceof forge.player.PlayerControllerHuman) you = p; else ai = p;
            List<String> wrong = new ArrayList<>();
            List<String> names = new ArrayList<>(hits); names.addAll(misses);
            for (String n : names) {
                forge.game.card.Card c = forge.game.card.CardFactory.getCard(forge.model.FModel.getMagicDb().getCommonCards().getCard(n), ai, game);
                boolean any = false;
                List<forge.game.spellability.SpellAbility> all = new ArrayList<>(c.getSpellAbilities());
                for (forge.game.spellability.SpellAbility sa : new ArrayList<>(all)) { sa.setActivatingPlayer(ai); all.addAll(forge.game.GameActionUtil.getAlternativeCosts(sa, ai, false)); } // overload
                for (forge.game.trigger.Trigger t : c.getTriggers()) if (t.ensureAbility() != null) all.add(t.ensureAbility());
                for (forge.game.spellability.SpellAbility sa : all) { sa.setActivatingPlayer(ai); any |= ArcanaForgeHost.hitsYours(sa, you);
                    if (ArcanaForgeHost.hitsYours(sa, ai)) wrong.add(n + " counted against its own caster"); }
                if (any != hits.contains(n)) wrong.add(n + "=" + any);
            }
            return wrong.isEmpty() ? "PASS: " + names.size() + " cards" : "FAIL: " + wrong;
        } finally { s.close(); }
    }

    private static final String[][] FILTER_BOARDS = {   // your board, the card, can it be cast?, what else is in hand
            { "Plains;Skycloud Expanse", "Voice of Victory", "yes" },                                // the owner's turn 5
            { "Skycloud Expanse;Plains", "Voice of Victory", "yes" },                                // in the order the owner played them
            { "Forest;Skycloud Expanse", "Voice of Victory", "yes" },
            { "Skycloud Expanse", "Voice of Victory", "no" },
            { "Skycloud Expanse;Azorius Signet", "Voice of Victory", "no" },                         // neither can pay for the other
            { "Island;Azorius Signet", "Voice of Victory", "yes" },
            { "Plains;Plains;Skycloud Expanse;Azorius Signet", "Supreme Verdict", "yes" },           // {1}{W}{W}{U}: both filters
            { "Plains;Skycloud Expanse;Azorius Signet", "Supreme Verdict", "no" },                   // three mana
            { "Island;Island;Azorius Signet;Mystic Gate", "Supreme Verdict", "yes" },                // Signet, then the Gate for {W}{W}
            { "Forest;Forest;Skycloud Expanse", "Voice of Victory", "yes" },
            // the other cards in hand matter: with a blue one Forge kept the Expanse back and had nothing to run it with
            { "Skycloud Expanse;Plains", "Voice of Victory", "yes", "Master Transmuter" },
            { "Skycloud Expanse;Plains", "Voice of Victory", "yes", "Kappa Cannoneer;Cid, Timeless Artificer;Island" } };

    /** Boards where Forge alone found no way to pay and there is one (see ManaPriceAudit): each is really cast. */
    private static String[][] randomFilterBoards() throws Exception {
        if (System.getProperty("filterBoards") == null) return new String[0][];   // the proof script names the file
        List<String[]> out = new ArrayList<>();
        for (String line : java.nio.file.Files.readAllLines(java.nio.file.Path.of(System.getProperty("filterBoards")))) { String[] b = line.split("\t", -1); out.add(new String[] { b[0], b[1], "yes", b[2] }); }
        return out.toArray(new String[0][]);
    }

    /**
     * Owner, Dec 29 ("Voice of victory didn't highlight as playable"): lands and rocks that cost mana to use, priced and
     * then really paid with, from one tap on the card.
     */
    private static String filterLands(String[][] boards) throws Exception {
        List<String> wrong = new ArrayList<>();
        for (String[] b : boards) {
            Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true", "humanlife=40", "ailife=40",
                    "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY, "humanbattlefield=" + b[0], "humanhand=" + b[1] + (b.length > 3 && !b[3].isEmpty() ? ";" + b[3] : ""), "aibattlefield=", "aihand="), b[1]);
            try {
                boolean cast = false; String got = null;
                while (got == null) {
                    JSONObject m = s.next(60);
                    JSONObject d = m.optJSONObject("pendingDecision");
                    if (cast && d != null && s.fresh(d)) {
                        if (d.optString("prompt").contains("Pay with life?")) { s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", true)); continue; }
                        if (d.optString("type").equals("ChooseOptionDecision")) { s.answer(d, new JSONObject().put("type", "OptionChosenResponse").put("optionIndex", 0)); continue; }
                        got = "asked " + d.optString("prompt"); continue;
                    }
                    if (!interactive(m)) continue;
                    if (cast) {
                        // your own spell can resolve before the next state arrives, so: did it leave your hand?
                        java.util.function.Predicate<forge.game.zone.ZoneType> in = z -> s.host.gameForTest().getPlayers().stream().anyMatch(p -> p.getCardsIn(z).anyMatch(c -> c.getName().equals(b[1])));
                        if (s.host.gameForTest().getStack().size() > 0 || in.test(forge.game.zone.ZoneType.Battlefield) || in.test(forge.game.zone.ZoneType.Graveyard)) got = "yes";
                        else if (in.test(forge.game.zone.ZoneType.Hand)) got = "highlighted, but the cast was cancelled";
                        continue;
                    }
                    if (!hasCard(m, b[1])) continue;
                    JSONObject a = castAction(m, b[1]);
                    if (a == null) got = "no"; else { cast = true; s.send(a); }
                }
                if (got.equals("yes")) {   // resolved or waiting on the stack, with nothing left to pay
                    long until = System.nanoTime() + 5_000_000_000L;
                    while (s.host.gameForTest().getStack().size() > 0 && System.nanoTime() < until) Thread.sleep(50);
                }
                System.out.println("  " + b[1] + " with " + b[0] + (b.length > 3 ? ", holding " + b[3] : "") + ": " + got + ", tapped " + s.host.gameForTest().getCardsIn(forge.game.zone.ZoneType.Battlefield).stream().filter(c -> c.isTapped()).map(c -> c.getName()).toList()
                        + ", resolved " + s.host.gameForTest().getPlayers().stream().anyMatch(p -> p.getCardsIn(forge.game.zone.ZoneType.Battlefield).anyMatch(c -> c.getName().equals(b[1])) || p.getCardsIn(forge.game.zone.ZoneType.Graveyard).anyMatch(c -> c.getName().equals(b[1]))));
                if (!got.equals(b[2])) wrong.add(b[1] + " with " + b[0] + " should be " + b[2] + ", was " + got);
            } finally { s.close(); }
        }
        return wrong.isEmpty() ? "PASS: " + boards.length + " boards" : "FAIL: " + wrong;
    }

    /**
     * Owner, Dec 29 ("Kappa cannoneer pretty much always shows highlighted to be able to be cast but I don't have the
     * mana"): {5}{U} with improvise, and a convoke spell with colors, on boards that can and can't pay.
     */
    private static String helperPrice() throws Exception {
        String[][] boards = {   // your board, the AI's, the card, can it be cast?
                { "Island;Island;Sol Ring;Ornithopter", "", "Kappa Cannoneer", "no" },                       // 5 of 6: the ring is mana or a helper, not both
                { "Island;Island;Sol Ring;Ornithopter;Memnite", "", "Kappa Cannoneer", "yes" },
                { "Plains;Plains;Plains;Plains;Plains;Plains;Ornithopter", "", "Kappa Cannoneer", "no" },    // no blue
                { "Island;Ornithopter;Ornithopter;Ornithopter;Ornithopter;Memnite", "", "Kappa Cannoneer", "yes" },
                { "Island;Island", "Goblin Electromancer", "Kappa Cannoneer", "no" },                        // an opponent's cost reducer
                { "Island;Island;Island;Island;Etherium Sculptor", "", "Kappa Cannoneer", "yes" },           // yours: {1} less, and it helps
                { "Island;Island;Island;Etherium Sculptor", "", "Kappa Cannoneer", "no" },
                { "Raging Goblin;Raging Goblin;Memnite;Memnite", "", "Stoke the Flames", "yes" },
                { "Raging Goblin;Memnite;Memnite;Memnite", "", "Stoke the Flames", "no" },                   // one red source for {R}{R}
                { "Mountain;Raging Goblin;Memnite;Memnite", "", "Stoke the Flames", "yes" } };
        List<String> wrong = new ArrayList<>();
        for (String[] b : boards) {
            Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true", "humanlife=40", "ailife=40",
                    "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY, "humanbattlefield=" + b[0], "humanhand=" + b[2], "aibattlefield=" + b[1], "aihand="), b[2]);
            try {
                while (true) {
                    JSONObject m = s.next(60);
                    if (!interactive(m) || !hasCard(m, b[2])) continue;
                    String got = castAction(m, b[2]) == null ? "no" : "yes";
                    System.out.println("  " + b[2] + " with " + b[0] + (b[1].isEmpty() ? "" : " against " + b[1]) + ": " + got);
                    if (!got.equals(b[3])) wrong.add(b[2] + " with " + b[0] + " should be " + b[3]);
                    break;
                }
            } finally { s.close(); }
        }
        return wrong.isEmpty() ? "PASS: " + boards.length + " boards" : "FAIL: " + wrong;
    }

    /** Owner, Dec 28: a card's view lists what it has gained and from what, and never its own printed abilities as gained. */
    private static String addedAbilities() throws Exception {
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true", "humanlife=40", "ailife=40",
                "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Serra Angel;Llanowar Elves;Concordant Crossroads;Cryptolith Rite;Dionus, Elvish Archdruid;Forest", "humanhand=", "aibattlefield=", "aihand="), "Serra Angel");
        try {
            while (true) {
                JSONObject m = s.next(60);
                if (!interactive(m) || !hasCard(m, "Serra Angel")) continue;
                JSONObject cards = m.getJSONObject("state").getJSONObject("cards");
                java.util.Map<String, String> got = new java.util.TreeMap<>();
                for (String id : cards.keySet()) {
                    JSONObject c = cards.getJSONObject(id); JSONArray a = c.optJSONArray("chimeraAdded");
                    if (a != null) got.put(c.optString("name"), a.toString());
                }
                String angel = got.getOrDefault("Serra Angel", ""), elves = got.getOrDefault("Llanowar Elves", ""), forest = got.getOrDefault("Forest", "");
                System.out.println("  " + got);
                List<String> wrong = new ArrayList<>();
                if (!angel.contains("Haste") || !angel.contains("Concordant Crossroads")) wrong.add("no haste from Concordant Crossroads");
                if (!angel.contains("Add") || !angel.contains("Cryptolith Rite")) wrong.add("no mana ability from Cryptolith Rite");
                if (angel.contains("Flying") || angel.contains("Vigilance")) wrong.add("printed keywords listed as gained");
                if (!elves.contains("becomes tapped") || !elves.contains("Dionus")) wrong.add("no trigger from Dionus");
                if (!forest.isEmpty()) wrong.add("Forest gained " + forest);
                return wrong.isEmpty() ? "PASS: " + got.size() + " cards with gained abilities" : "FAIL: " + wrong + " " + got;
            }
        } finally { s.close(); }
    }

    /**
     * Owner, Dec 28 ("My undo says it works but it doesn't"): cast a creature with triggers watching, copy it, then take
     * both back, one undo each. The board, hand, lands and life must be as they were before each cast.
     */
    private static String undoCasts() throws Exception {
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=40", "ailife=40", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Soul Warden;Essence Warden;" + String.join(";", java.util.Collections.nCopies(6, "Tropical Island")),
                "humanhand=Runeclaw Bear;Cackling Counterpart", "aibattlefield=", "aihand="), "Soul Warden");
        try {
            List<String> before = new ArrayList<>(); int undone = 0; boolean asked = false; int waits = 0;
            while (true) {
                JSONObject m = s.next(60);
                if (!interactive(m) || !hasCard(m, "Soul Warden")) continue;
                JSONObject state = m.getJSONObject("state"), d = m.optJSONObject("pendingDecision");
                if (d != null) {
                    if (!s.fresh(d)) continue;
                    if (d.optString("type").equals("OrderObjectsDecision")) {
                        JSONArray ids = d.optJSONArray("objects") != null ? d.getJSONArray("objects") : d.optJSONArray("cards") != null ? d.getJSONArray("cards") : d.getJSONArray("options");
                        s.answer(d, new JSONObject().put("type", "OrderedResponse").put("orderedObjects", ids)); continue;
                    }
                    if (!d.optString("type").equals("ChooseTargetsDecision")) return "FAIL: unexpected " + d;
                    String bear = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Runeclaw Bear").get(0);
                    s.answer(d, new JSONObject().put("type", "TargetsResponse").put("selectedTargets", new JSONObject().put("0", new JSONArray().put(bear))));
                    continue;
                }
                String now = "bears " + battlefield(state, ArcanaForgeHost.HUMAN_ID, "Runeclaw Bear").size() + ", hand " + handSize(state)
                        + ", lands " + untapped(state, "Tropical Island").size() + ", life " + life(state, ArcanaForgeHost.HUMAN_ID);
                int stage = before.size();
                if (undone > 0 && asked) { // what the last undo gave back
                    asked = false;
                    String want = before.get(before.size() - undone);
                    if (!now.equals(want)) return "FAIL: undo " + undone + " gave " + now + ", not " + want + "; before each cast: " + before;
                    if (undone == 2) return "PASS: " + before + " and back, one undo each";
                }
                if (undone == 0 && stage < 2) {
                    JSONObject a = castAction(m, stage == 0 ? "Runeclaw Bear" : "Cackling Counterpart");
                    if (a == null) return "FAIL: can't cast number " + (stage + 1) + ": " + now;
                    before.add(now); s.send(a); continue;
                }
                if (undone == 0 && !now.startsWith("bears 2")) { if (++waits > 5) return "FAIL: no copy: " + now; continue; }
                if (!m.optBoolean("undoAvailable")) return "FAIL: undo not offered after " + undone + ": " + m.optString("chimeraUndoWhy");
                undone++; asked = true;
                s.host.handle(new JSONObject().put("type", "requestUndo"));
            }
        } finally { s.close(); }
    }

    /** Owner, Dec 28 ("it highlights cards that aren't playable"): castable only while a legal target exists. */
    private static String legalTargets(boolean targets) throws Exception {
        List<String> needs = List.of("Murder", "Pacifism", "Regrowth", "Rite of Replication", "Rabid Bite", "Dismember");
        // no target needed, a target that is always there, or a mode that still works: always castable
        List<String> always = List.of("Lightning Bolt", "Blaze", "Divination", "Izzet Charm", "Grizzly Bears");
        List<String> never = List.of("Negate"); // nothing on the stack
        List<String> hand = new ArrayList<>(needs); hand.addAll(always); hand.addAll(never);
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=" + String.join(";", java.util.Collections.nCopies(8, "City of Brass")) + (targets ? ";Runeclaw Bear" : ""),
                "humanhand=" + String.join(";", hand), "humangraveyard=" + (targets ? "Shock" : ""),
                "aibattlefield=" + (targets ? "Runeclaw Bear" : ""), "aihand="), "Divination");
        try {
            while (true) {
                JSONObject m = s.next(60);
                if (!interactive(m) || m.optJSONObject("pendingDecision") != null) continue;
                List<String> wrong = new ArrayList<>();
                for (String n : hand) {
                    boolean want = always.contains(n) || targets && needs.contains(n);
                    if ((castAction(m, n) != null) != want) wrong.add(n + (want ? " isn't castable" : " is offered"));
                    if (want) continue;
                    boolean says = false;
                    JSONArray legal = m.getJSONArray("legalActions"); JSONObject cards = m.getJSONObject("state").getJSONObject("cards");
                    for (int i = 0; i < legal.length(); i++) {
                        JSONObject c = cards.optJSONObject(legal.getJSONObject(i).getJSONObject("action").optString("cardId"));
                        if (c != null && c.optString("name").equals(n) && legal.getJSONObject(i).optString("chimeraWhyNot").contains("legal target")) says = true;
                    }
                    if (!says) wrong.add(n + " doesn't say why");
                }
                return wrong.isEmpty() ? "PASS: " + hand.size() + " cards, targets " + (targets ? "present" : "absent") : "FAIL: " + wrong;
            }
        } finally { s.close(); }
    }

    /**
     * Owner, Dec 28 (Master Transmuter: "the artifact disappeared and didn't allow me to play an artifact"): Ultron copies
     * Arcane Signet, then Master Transmuter returns the card or the token copy. A returned card must be offered from hand;
     * a returned token is gone by the rules, and the table must say so.
     */
    private static String transmuter(boolean returnToken, boolean otherInHand) throws Exception {
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=40", "ailife=40", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Ultron, Artificial Malevolence;Master Transmuter;" + String.join(";", java.util.Collections.nCopies(8, "Island")),
                "humanhand=Arcane Signet" + (otherInHand ? ";Darksteel Relic" : ""), "aibattlefield=", "aihand="), "Master Transmuter");
        try {
            boolean cast = false, activated = false, returned = false, offered = false; int after = 0;
            List<String> asked = new ArrayList<>();
            while (true) {
                JSONObject m = s.next(60);
                if (!interactive(m) || !hasCard(m, "Master Transmuter")) continue;
                JSONObject state = m.getJSONObject("state"), cards = state.getJSONObject("cards"), d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    asked.add(d.optString("prompt"));
                    if (d.optString("type").equals("YesNoDecision")) { s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", true)); continue; }
                    if (!d.optString("type").equals("SelectCardsDecision")) return "FAIL: unexpected " + d;
                    if (Boolean.getBoolean("ps.trace")) System.out.println("  PICK " + d);
                    JSONArray opts = d.getJSONArray("options"); String pick = null;
                    if (!returned) {
                        for (int i = 0; i < opts.length(); i++) {
                            JSONObject c = cards.optJSONObject(opts.getString(i));
                            if (c != null && c.optString("name").equals("Arcane Signet") && c.optBoolean("isToken") == returnToken) pick = opts.getString(i);
                        }
                        returned = true;
                    } else { offered = true; pick = opts.getString(0); }
                    if (pick == null) return "FAIL: the wanted Signet wasn't offered: " + d;
                    s.answer(d, new JSONObject().put("type", "CardsSelectedResponse").put("selectedCards", new JSONArray().put(pick)));
                    continue;
                }
                List<String> signets = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Arcane Signet");
                if (!cast) { JSONObject a = castAction(m, "Arcane Signet"); if (a == null) return "FAIL: Signet not castable"; cast = true; s.send(a); continue; }
                if (!activated && signets.size() == 2) {
                    JSONArray legal = m.getJSONArray("legalActions"); JSONObject use = null;
                    for (int i = 0; i < legal.length(); i++) {
                        JSONObject a = legal.getJSONObject(i), c = cards.optJSONObject(a.getJSONObject("action").optString("sourceId"));
                        if (c != null && c.optString("name").equals("Master Transmuter") && a.optBoolean("isAffordable")) use = a.getJSONObject("action");
                    }
                    if (use == null) return "FAIL: Master Transmuter not usable";
                    activated = true; s.send(use); continue;
                }
                if (returned && ++after >= 2) {
                    boolean want = !returnToken || otherInHand;
                    boolean told = s.notices.stream().anyMatch(n -> n.contains("Arcane Signet was a token"));
                    boolean empty = s.notices.stream().anyMatch(n -> n.startsWith("Master Transmuter: you have no card in hand"));
                    if (empty == want) return "FAIL: no-card note=" + empty + "; notices " + s.notices;
                    if (!asked.get(1).contains("A token won't reach your hand")) return "FAIL: the pick doesn't warn about tokens: " + asked;
                    String seen = "asked " + asked + "; Signets " + signets.size() + "; Relic " + battlefield(state, ArcanaForgeHost.HUMAN_ID, "Darksteel Relic").size() + "; notices " + s.notices;
                    if (offered != want) return "FAIL: hand choice offered=" + offered + ", expected " + want + "; " + seen;
                    if (signets.size() != (returnToken ? 1 : 3)) return "FAIL: wrong Signets left; " + seen;
                    if (told != returnToken) return "FAIL: told about the token=" + told + "; " + seen;
                    return "PASS: " + seen;
                }
                s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
                if (state.optInt("turnNumber") > 2) return "FAIL: turn passed; asked " + asked + " notices " + s.notices;
            }
        } finally { s.close(); }
    }

    /** Owner, Dec 26: "Part 1 of 2: ... searches their library for a card, reveals it, puts it , then shuffles." */
    private static String tutorText() throws Exception {
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY, "humanhand=Vampiric Tutor",
                "humanbattlefield=Swamp", "aibattlefield=", "aihand="), "Vampiric Tutor");
        try {
            boolean cast = false;
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null) {
                    String t = d.optString("prompt");
                    return t.contains("shuffles, then puts it on top of that library.") && !t.contains(" ,") ? "PASS: " + t : "FAIL: " + t;
                }
                if (m.getJSONArray("legalActions").length() == 0) continue;
                JSONObject a = castAction(m, "Vampiric Tutor");
                if (!cast && a == null) return "FAIL: Vampiric Tutor wasn't offered";
                if (!cast) { cast = true; s.send(a); }
                else s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
            }
            return "FAIL: timed out";
        } finally { s.close(); }
    }

    /**
     * Owner, Dec 15 (Treasures stack): Prosperous Pirates makes two Treasures, which must show as one card, and with
     * every land tapped Grizzly Bears ({1}{G}) must be offered as castable (both Treasures counted) and paid with them.
     */
    private static String treasureStack() throws Exception {
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY, "humanhand=Prosperous Pirates;Grizzly Bears",
                "humanbattlefield=Island;Island;Island;Island;Island", "aibattlefield=", "aihand="), "Prosperous Pirates");
        try {
            int stage = 0;
            String stacked = "";
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    JSONObject r = d.optString("type").equals("YesNoDecision") ? new JSONObject().put("type", "YesNoResponse").put("choice", true)
                            : d.optString("type").equals("SelectCardsDecision") ? new JSONObject().put("type", "CardsSelectedResponse")
                                .put("selectedCards", new JSONArray(d.getJSONArray("options").toList().subList(0, Math.min(Math.max(1, d.optInt("minSelections", 1)), d.getJSONArray("options").length()))))
                            : null;
                    if (r == null) return "FAIL: unexpected decision " + d.optString("type") + " (" + d.optString("prompt") + ")";
                    s.answer(d, r);
                    continue;
                }
                if (m.getJSONArray("legalActions").length() == 0) continue;
                List<String> treasures = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Treasure");
                treasures.addAll(battlefield(state, ArcanaForgeHost.HUMAN_ID, "Treasure Token"));
                if (stage == 0) {
                    JSONObject a = castAction(m, "Prosperous Pirates");
                    if (a == null) return "FAIL: Prosperous Pirates wasn't castable";
                    stage = 1; s.send(a); continue;
                }
                if (stage == 1) {
                    if (treasures.isEmpty() || battlefield(state, ArcanaForgeHost.HUMAN_ID, "Prosperous Pirates").isEmpty()) {
                        s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
                        continue;
                    }
                    stacked = "Treasures shown as " + treasures.size() + " card(s); stacks: " + forge.game.ChimeraStacks.NOT_STACKED + " made " + forge.game.ChimeraStacks.made + " joined " + forge.game.ChimeraStacks.joined + " unmade " + forge.game.ChimeraStacks.unmade;
                    JSONObject a = castAction(m, "Grizzly Bears");
                    if (a == null) return "FAIL: Grizzly Bears wasn't offered with two Treasures and tapped lands (" + stacked + "): " + m.getJSONArray("legalActions");
                    stage = 2; s.send(a); continue;
                }
                if (battlefield(state, ArcanaForgeHost.HUMAN_ID, "Grizzly Bears").isEmpty()) {
                    s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
                    continue;
                }
                if (!treasures.isEmpty()) return "FAIL: Treasures left after paying {1}{G}: " + treasures;
                if (!stacked.startsWith("Treasures shown as 1 ")) return "FAIL: the two Treasures didn't stack (" + stacked + ")";
                return "PASS: two Treasures made as a stack (" + stacked + "), Grizzly Bears offered and paid with both";
            }
            return "FAIL: timed out at stage " + stage;
        } finally { s.close(); }
    }

    /** Future Sight: the top card of your library is offered (a zone that was never looked at before Dec 14). */
    private static String futureSight() throws Exception {
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=Grizzly Bears;" + LIBRARY, "ailibrary=" + LIBRARY, "humanhand=",
                "humanbattlefield=Future Sight;Forest;Forest", "aibattlefield=", "aihand="), "Future Sight");
        try {
            boolean cast = false;
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) return "FAIL: unexpected decision " + d.optString("type") + " (" + d.optString("prompt") + ")";
                if (m.getJSONArray("legalActions").length() == 0) continue;
                if (!cast) {
                    JSONObject play = playOf(m, "Grizzly Bears");
                    if (play == null) return "FAIL: the top card (Grizzly Bears) wasn't offered with Future Sight: " + m.getJSONArray("legalActions");
                    cast = true; s.send(play);
                    continue;
                }
                if (battlefield(state, ArcanaForgeHost.HUMAN_ID, "Grizzly Bears").isEmpty()) continue;
                return "PASS: Future Sight's top card was offered and cast";
            }
            return "FAIL: timed out (cast " + cast + ")";
        } finally { s.close(); }
    }

    private static String dataCounters(boolean cancel) throws Exception {
        Session s = new Session(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY, "humanhand=",
                "humanbattlefield=Lieutenant Commander Data|Counters:P1P1=1;Grizzly Bears|Counters:P1P1=1,SHIELD=1;Island;Island",
                "aibattlefield=", "aihand="), "Lieutenant Commander Data");
        try {
            boolean activated = false;
            int picks = 0, kinds = 0, handBefore = -1;
            String data = null, bears = null;
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    if (d.optString("type").equals("SelectCardsDecision") && d.optString("prompt").startsWith("Remove a")) {
                        if (cancel && picks == 1) { s.answer(d, new JSONObject().put("type", "CancelDecisionResponse")); picks++; continue; }
                        JSONArray opts = d.getJSONArray("options");
                        // Data's one counter first, then the Bears' two
                        String pick = picks == 0 && opts.toList().contains(data) ? data : bears;
                        if (!opts.toList().contains(pick)) return "FAIL: pick " + picks + " offered " + opts + " (Data " + data + ", Bears " + bears + ")";
                        picks++;
                        s.answer(d, new JSONObject().put("type", "CardsSelectedResponse").put("selectedCards", new JSONArray().put(pick)));
                        continue;
                    }
                    // which kind of counter (the Bears have two)
                    kinds++;
                    JSONObject r = d.optString("type").equals("ChooseOptionDecision") ? new JSONObject().put("type", "OptionChosenResponse").put("optionIndex", 0)
                            : d.optString("type").equals("SelectCardsDecision") && d.optJSONArray("options") != null && d.getJSONArray("options").length() > 0
                            ? new JSONObject().put("type", "CardsSelectedResponse").put("selectedCards", new JSONArray().put(d.getJSONArray("options").get(0))) : null;
                    if (r == null) return "FAIL: unexpected decision " + d.optString("type") + " (" + d.optString("prompt") + ")";
                    s.answer(d, r);
                    continue;
                }
                if (data == null) {
                    data = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Lieutenant Commander Data").get(0);
                    bears = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Grizzly Bears").get(0);
                    handBefore = handSize(state);
                }
                if (!activated) {
                    JSONArray legal = m.getJSONArray("legalActions");
                    for (int i = 0; i < legal.length(); i++) {
                        JSONObject a = legal.getJSONObject(i).getJSONObject("action");
                        if (legal.getJSONObject(i).optString("actionType").equals("ActivateAbility") && data.equals(a.optString("sourceId"))
                                && !legal.getJSONObject(i).optString("description").contains("{T}")) { activated = true; s.send(a); break; }
                    }
                    if (!activated) return "FAIL: Data's ability wasn't offered";
                    continue;
                }
                if (m.getJSONArray("legalActions").length() == 0) continue;
                int left = counters(state, data) + counters(state, bears), drawn = handSize(state) - handBefore;
                if (cancel) return picks == 2 && left == 3 && drawn == 0 ? "PASS: cancelled after one pick; nothing paid, no card drawn, the game went on"
                        : "FAIL: after cancelling: " + left + " counters left (want 3), " + drawn + " drawn (want 0), picks " + picks;
                return picks == 3 && left == 0 && drawn == 1 ? "PASS: three counters removed one at a time (" + kinds + " counter-kind question(s)), a card drawn, the game went on"
                        : "FAIL: " + left + " counters left (want 0), " + drawn + " drawn (want 1), picks " + picks + ", kind questions " + kinds;
            }
            return "FAIL: timed out (activated " + activated + ", picks " + picks + ")";
        } finally { s.close(); }
    }

    /** Phyrexian Tower + 2 Mountains + Grizzly Bears, Hill Giant: only the sacrifice pays; asked first, "no" keeps the Bears. */
    private static String sacManaAsk() throws Exception {
        Session s = new Session(OGRE_BOARD + "\nhumanbattlefield=Phyrexian Tower;Mountain;Mountain;Grizzly Bears", "Phyrexian Tower");
        try {
            int asked = 0;
            boolean cast = false;
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    String prompt = d.optString("prompt");
                    if (!d.optString("type").equals("YesNoDecision") || !prompt.contains("Phyrexian Tower") || !prompt.contains("sacrifice"))
                        return "FAIL: unexpected decision " + d.optString("type") + " (" + prompt + ")";
                    if (battlefield(state, ArcanaForgeHost.HUMAN_ID, "Grizzly Bears").isEmpty()) return "FAIL: Bears gone before the question";
                    asked++;
                    s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", false));
                    continue;
                }
                if (asked == 1) {
                    if (battlefield(state, ArcanaForgeHost.HUMAN_ID, "Grizzly Bears").isEmpty()) return "FAIL: Bears sacrificed after answering no";
                    if (!battlefield(state, ArcanaForgeHost.HUMAN_ID, "Hill Giant").isEmpty()) return "FAIL: Hill Giant resolved after answering no";
                    return "PASS: asked before sacrificing for mana; \"no\" cancelled Hill Giant and kept Grizzly Bears";
                }
                JSONObject a = castAction(m, "Hill Giant");
                if (a != null && !cast) { cast = true; s.send(a); continue; }
                return "FAIL: stuck (cast " + cast + ", asked " + asked + ") notices " + s.notices;
            }
            return "FAIL: timed out";
        } finally { s.close(); }
    }

    /** Ancient Tomb + 2 Mountains, Hill Giant: 2 life lost, logged as damage from Ancient Tomb. */
    private static String lifeLogDamage() throws Exception {
        Session s = new Session(OGRE_BOARD + "\nhumanbattlefield=Ancient Tomb;Mountain;Mountain", "Ancient Tomb");
        try {
            boolean cast = false;
            List<String> lifeLog = new ArrayList<>();
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(60);
                if (m.optString("type").equals("stateUpdate")) collectLife(m, lifeLog);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && s.fresh(d)) return "FAIL: asked " + d.optString("type") + " (" + d.optString("prompt") + ")";
                if (d != null) continue;
                if (!battlefield(state, ArcanaForgeHost.HUMAN_ID, "Hill Giant").isEmpty()) {
                    if (!lifeLog.contains("You 20->18: 2 damage from Ancient Tomb")) return "FAIL: life log " + lifeLog;
                    return "PASS: \"You 20->18: 2 damage from Ancient Tomb\" logged";
                }
                JSONObject a = castAction(m, "Hill Giant");
                if (a != null && !cast) { cast = true; s.send(a); continue; }
                return "FAIL: stuck (cast " + cast + ") notices " + s.notices;
            }
            return "FAIL: timed out";
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ N. "Always yes" for an optional trigger

    private static String alwaysYes() throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=ai", "activephase=MAIN1",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Burgeoning", "humanhand=Forest;Forest;Forest", "aibattlefield=", "aihand=Forest;Forest"), "Burgeoning");
        try {
            int asked = 0, aiLands = -1, triggersSeen = 0;
            boolean offered = false;
            long deadline = System.currentTimeMillis() + 240_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(90);
                if (!m.optString("type").equals("stateUpdate")) continue;
                JSONObject state = m.getJSONObject("state");
                int now = battlefield(state, ArcanaForgeHost.AI_ID, "Forest").size();
                if (aiLands >= 0 && now > aiLands) triggersSeen += now - aiLands;
                aiLands = now;
                int yours = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Forest").size();
                if (triggersSeen >= 2 && yours >= 2) {
                    if (asked != 1) return "FAIL: asked " + asked + " times for " + triggersSeen + " opponent lands (always-yes ignored)";
                    if (!offered) return "FAIL: the trigger question did not offer ALWAYS";
                    return "PASS: asked once, answered YES · ALWAYS; the next opponent land triggered without asking; " + yours + " Forests put onto your battlefield";
                }
                if (!interactive(m)) continue;
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    String type = d.optString("type"), prompt = d.optString("prompt");
                    if (type.equals("YesNoDecision") && prompt.startsWith("Use triggered ability of Burgeoning")) {
                        asked++;
                        offered |= d.optBoolean("alwaysAvailable");
                        s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", true).put("always", true));
                    } else if (type.equals("SelectCardsDecision") || type.equals("ChooseCardsDecision")) {
                        JSONArray opts = d.optJSONArray("options");
                        s.answer(d, new JSONObject().put("type", "CardsSelectedResponse").put("selectedCards",
                                opts == null || opts.isEmpty() ? new JSONArray() : new JSONArray().put(opts.get(0))));
                    } else if (type.equals("YesNoDecision")) {
                        s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", false));
                    } else return "FAIL: unexpected decision " + type + " (" + prompt + ")";
                    continue;
                }
                s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
            }
            return "FAIL: timed out; asked " + asked + ", opponent lands seen " + triggersSeen;
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ P. NO · ALWAYS (owner, Dec 5)

    /** Burgeoning answered NO · ALWAYS once: the AI's next land triggers it again and it is declined without asking. */
    private static String alwaysNo() throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=ai", "activephase=MAIN1",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Burgeoning", "humanhand=Forest;Forest;Forest", "aibattlefield=", "aihand=Forest;Forest"), "Burgeoning");
        try {
            int asked = 0, aiLands = -1, triggersSeen = 0;
            boolean offered = false, listed = false;
            long deadline = System.currentTimeMillis() + 240_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = s.next(90);
                if (!m.optString("type").equals("stateUpdate")) continue;
                JSONObject state = m.getJSONObject("state");
                JSONArray always = state.optJSONArray("chimeraAlways");
                listed |= always != null && always.toString().contains("Burgeoning (always no)");
                int now = battlefield(state, ArcanaForgeHost.AI_ID, "Forest").size();
                if (aiLands >= 0 && now > aiLands) triggersSeen += now - aiLands;
                aiLands = now;
                int yours = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Forest").size();
                if (triggersSeen >= 2) {
                    if (asked != 1) return "FAIL: asked " + asked + " times for " + triggersSeen + " opponent lands (always-no ignored)";
                    if (!offered) return "FAIL: the trigger question did not offer ALWAYS";
                    if (yours != 0) return "FAIL: " + yours + " Forests were put onto your battlefield after NO · ALWAYS";
                    if (!listed) return "FAIL: the table never listed Burgeoning as always no";
                    return "PASS: asked once, answered NO · ALWAYS; the next opponent land was declined without asking; listed for Ask again";
                }
                if (!interactive(m)) continue;
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    String type = d.optString("type"), prompt = d.optString("prompt");
                    if (type.equals("YesNoDecision") && prompt.startsWith("Use triggered ability of Burgeoning")) {
                        asked++;
                        offered |= d.optBoolean("alwaysAvailable");
                        s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", false).put("always", true));
                    } else if (type.equals("YesNoDecision")) {
                        s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", false));
                    } else return "FAIL: unexpected decision " + type + " (" + prompt + ")";
                    continue;
                }
                s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
            }
            return "FAIL: timed out; asked " + asked + ", opponent lands seen " + triggersSeen;
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ Q. Game log speed (owner, Dec 5)

    /**
     * Phone, Dec 5 (turn 35, 20 attackers): each table took 6-9 s to build, most of it the whole game log's text clean-up
     * redone on every update. With 6,000 log lines, tables after the first must build the log in well under a second.
     */
    private static String logSpeed() throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=human", "activephase=MAIN1",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Grizzly Bears;Forest", "humanhand=Forest", "aibattlefield=", "aihand="), "Grizzly Bears");
        try {
            forge.game.Game game = s.host.gameForTest();
            forge.game.GameLogEntryType[] kinds = { forge.game.GameLogEntryType.STACK_ADD, forge.game.GameLogEntryType.MANA,
                    forge.game.GameLogEntryType.ZONE_CHANGE, forge.game.GameLogEntryType.PHASE, forge.game.GameLogEntryType.DAMAGE,
                    forge.game.GameLogEntryType.MANA, forge.game.GameLogEntryType.PHASE, forge.game.GameLogEntryType.STACK_RESOLVE };
            for (int i = 0; i < 6000; i++)
                game.getGameLog().add(kinds[i % kinds.length], "Dinosaur Token (" + (1000 + i) + ") deals 6 damage to Creature.nonToken+YouCtrl ([Grizzly Bears - Creature 2 / 2]) [Zone Changer: Forest (" + i + ")]");
            List<Long> logMs = new ArrayList<>(), buildMs = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                s.host.handle(new JSONObject().put("type", "requestResync"));
                long end = System.currentTimeMillis() + 60_000;
                while (System.currentTimeMillis() < end) {
                    JSONObject m = s.next(60);
                    JSONObject t = m.optJSONObject("engineTimingsMs");
                    if (t != null && t.has("log")) { logMs.add(t.getLong("log")); buildMs.add(t.getLong("build")); break; }
                }
            }
            System.out.println("  log ms per table " + logMs + ", build ms " + buildMs);
            if (logMs.size() < 6) return "FAIL: only " + logMs.size() + " timed tables";
            List<Long> later = new ArrayList<>(logMs.subList(1, logMs.size()));
            java.util.Collections.sort(later);
            long median = later.get(later.size() / 2);
            if (median > 400) return "FAIL: the game log still takes " + median + " ms a table (first " + logMs.get(0) + " ms)";
            return "PASS: 6,000 log lines: first table " + logMs.get(0) + " ms, later tables " + later + " ms";
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ J. Ayula's fight mode (phone, Nov 8 19:00)

    /** Bear Cub enters; choose Ayula's fight mode, Ayula as your Bear: the fight must happen (1 or 2 AI creatures). */
    private static String ayulaFight(int aiCreatures) throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Ayula, Queen Among Bears;Forest;Forest", "humanhand=Bear Cub",
                "aibattlefield=" + (aiCreatures == 0 ? "" : aiCreatures == 1 ? "Hill Giant" : "Hill Giant;Gray Ogre"), "aihand="), "Bear Cub");
        try {
            boolean cast = false; List<String> decisions = new ArrayList<>(); List<String> modes = new ArrayList<>();
            long end = System.currentTimeMillis() + 60_000;
            while (System.currentTimeMillis() < end) {
                JSONObject m = s.next(30);
                if (!interactive(m)) continue;
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                if (d != null) {
                    String type = d.optString("type");
                    decisions.add(type + ": " + d.optString("prompt"));
                    if (type.equals("ChooseOptionDecision")) {
                        JSONArray o = d.getJSONArray("options"); int pick = 0;
                        for (int i = 0; i < o.length(); i++) { modes.add(o.getString(i)); if (o.getString(i).toLowerCase().contains("fight")) pick = i; }
                        s.answer(d, new JSONObject().put("type", "OptionChosenResponse").put("optionIndex", pick));
                    } else if (type.equals("ChooseTargetsDecision")) {
                        JSONArray legal = d.getJSONObject("legalTargets").getJSONArray("0"); String chosen = null;
                        JSONObject cards = m.getJSONObject("state").getJSONObject("cards");
                        for (int i = 0; i < legal.length(); i++) { JSONObject c = cards.optJSONObject(legal.getString(i)); if (c != null && (c.optString("name").startsWith("Ayula") || c.optString("name").equals("Hill Giant"))) chosen = legal.getString(i); }
                        if (chosen == null) chosen = legal.getString(0);
                        decisions.add("  targets offered " + legal.length() + ", chose " + chosen);
                        s.answer(d, new JSONObject().put("type", "TargetsResponse").put("selectedTargets", new JSONObject().put("0", new JSONArray().put(chosen))));
                    } else s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", true));
                    continue;
                }
                JSONObject state = m.getJSONObject("state");
                if (!cast) { JSONObject cub = castAction(m, "Bear Cub"); if (cub == null) return "FAIL: Bear Cub not castable"; cast = true; s.send(cub); continue; }
                if (battlefield(state, ArcanaForgeHost.HUMAN_ID, "Bear Cub").size() == 1 && decisions.stream().anyMatch(x -> x.startsWith("ChooseTargets"))) {
                    boolean ayulaAlive = !battlefield(state, ArcanaForgeHost.HUMAN_ID, "Ayula, Queen Among Bears").isEmpty();
                    int giantDamage = -1;
                    for (String id : battlefield(state, ArcanaForgeHost.AI_ID, "Hill Giant")) giantDamage = state.getJSONObject("cards").getJSONObject(id).optInt("damage", 0);
                    String summary = "modes " + modes + "; " + decisions + "; Ayula alive=" + ayulaAlive + ", Hill Giant damage=" + giantDamage;
                    if (aiCreatures == 0) return "PASS (info, no AI creatures): " + summary; // what Forge offers and does with nothing to fight
                    // Ayula (2/2) fights Hill Giant (3/3): Ayula dies, the Giant has 2 damage
                    return !ayulaAlive && giantDamage == 2 ? "PASS: fight happened. " + summary : "FAIL: no fight. " + summary;
                }
                s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
            }
            return "FAIL: timed out; decisions " + decisions;
        } finally { s.close(); }
    }

    // ------------------------------------------------------------------ K. your commander dies (phone, Nov 8 19:10)

    /** Your commander (Ayula) is Shocked: you must be asked to move it to the command zone, and be able to recast it. */
    // ------------------------------------------------------------------ L/M. refused blocks (phone, Nov 9 11:27)

    /** Exercise the limits the phone sees, then block three identical attackers with one Wall. */
    private static void checkMultipleBlocks() throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=ai", "activephase=COMBAT_DECLARE_BLOCKERS", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Memnite;Two-Headed Giant of Foriys;Wall of Glare", "humanhand=",
                "aibattlefield=Grizzly Bears|Attacking;Grizzly Bears|Attacking;Grizzly Bears|Attacking", "aihand="), "Wall of Glare");
        try {
            JSONObject m = s.next(60), state = m.getJSONObject("state");
            JSONObject block = OneTurnProof.find(m.getJSONArray("legalActions"), "DeclareBlockers");
            if (block == null) throw new IllegalStateException("No block prompt for Wall of Glare");
            JSONObject caps = block.getJSONObject("blockerMaxBlockCounts");
            String[] names = {"Memnite", "Two-Headed Giant of Foriys", "Wall of Glare"};
            for (int i = 0; i < names.length; i++) {
                String id = battlefield(state, ArcanaForgeHost.HUMAN_ID, names[i]).get(0);
                if (caps.optInt(id) != i + 1) throw new IllegalStateException(names[i] + " block limit: " + caps);
            }
            List<String> attackers = battlefield(state, ArcanaForgeHost.AI_ID, "Grizzly Bears");
            if (attackers.size() != 3) throw new IllegalStateException("Expected three Bears");
            String wall = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Wall of Glare").get(0);
            s.send(new JSONObject(block.getJSONObject("action").toString())
                    .put("blockers", new JSONObject().put(wall, new JSONArray(attackers))));
            for (int i = 0; i < 20; i++) {
                m = s.next(30);
                if (!interactive(m)) continue;
                if (!s.errorCodes.isEmpty()) throw new IllegalStateException("Error during Wall combat: " + s.errorCodes);
                state = m.getJSONObject("state");
                if (battlefield(state, ArcanaForgeHost.HUMAN_ID, "Wall of Glare").isEmpty()
                        && life(state, ArcanaForgeHost.HUMAN_ID) == 20) {
                    System.out.println("  Block limits 1/2/3. Wall of Glare blocked three Bears, player took no damage.");
                    return;
                }
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null) {
                    if ("AssignDamageDecision".equals(d.optString("type")) && d.getInt("availablePower") == 0)
                        throw new IllegalStateException("Asked to divide zero damage");
                    if (s.fresh(d)) s.answer(d, OneTurnProof.answer(d));
                    continue;
                }
                JSONObject pass = OneTurnProof.find(m.getJSONArray("legalActions"), "PassPriority");
                if (pass == null) break;
                s.send(pass.getJSONObject("action"));
            }
            throw new IllegalStateException("Wall of Glare did not absorb all three attacks");
        } finally { s.close(); }
    }

    /**
     * Arcana unlocks its block screen after a refused block only for Argentum's INVALID_ACTION code; with any other code
     * the declare-blockers step had no way forward ("frozen waiting for the AI"). L: one blocker for a menace attacker
     * is refused (INVALID_ACTION, plain words), then two blockers are accepted. M: Prized Unicorn must be blocked by
     * every creature able to: no blockers is refused, then blocking is accepted.
     */
    private static String illegalBlock() throws Exception {
        checkMultipleBlocks();
        return refusedThenFixed("Boggart Brute", "Grizzly Bears;Grizzly Bears", true, "can't be blocked by just 1 creature");
    }

    private static String forcedBlock() throws Exception {
        return refusedThenFixed("Prized Unicorn", "Grizzly Bears", false, "must block");
    }

    private static String refusedThenFixed(String attackerName, String yourCreatures, boolean oneThenAll, String reason) throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=ai", "activephase=COMBAT_DECLARE_BLOCKERS", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=" + yourCreatures, "humanhand=",
                "aibattlefield=" + attackerName + "|Attacking", "aihand="), attackerName);
        try {
            int tries = 0;
            boolean refused = false;
            while (true) {
                JSONObject m = s.next(90);
                if (!interactive(m)) continue;
                JSONObject state = m.getJSONObject("state");
                JSONObject block = null;
                JSONArray legal = m.getJSONArray("legalActions");
                for (int i = 0; i < legal.length(); i++) if (legal.getJSONObject(i).optString("actionType").equals("DeclareBlockers")) block = legal.getJSONObject(i);
                if (block == null) {
                    if (!refused) return "FAIL: blockers step ended without the illegal declaration being refused (" + s.errorCodes + ")";
                    return "PASS: refused with " + s.errorCodes.stream().filter(e -> e.startsWith("INVALID_ACTION")).findFirst().orElse("?")
                            + "; the corrected declaration was accepted (" + state.optString("currentStep") + ")";
                }
                List<String> mine = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Grizzly Bears");
                List<String> attacker = battlefield(state, ArcanaForgeHost.AI_ID, attackerName);
                if (attacker.isEmpty() || mine.isEmpty()) return "FAIL: board missing (" + attacker + ", " + mine + ")";
                JSONObject blockers = new JSONObject();
                if (tries == 0) { // the illegal one
                    if (oneThenAll) blockers.put(mine.get(0), new JSONArray().put(attacker.get(0)));
                } else for (String b : mine) blockers.put(b, new JSONArray().put(attacker.get(0))); // the legal one
                if (tries == 1) {
                    String code = s.errorCodes.stream().filter(e -> e.contains(reason)).findFirst().orElse(null);
                    if (code == null) return "FAIL: no refusal mentioning '" + reason + "' (" + s.errorCodes + ")";
                    if (!code.startsWith("INVALID_ACTION")) return "FAIL: refusal sent as " + code + " (Arcana keeps its block screen locked unless INVALID_ACTION)";
                    refused = true;
                }
                if (tries++ > 2) return "FAIL: the corrected declaration was refused too (" + s.errorCodes + ")";
                s.send(new JSONObject(block.getJSONObject("action").toString()).put("blockers", blockers));
            }
        } finally { s.close(); }
    }

    private static String commanderDies() throws Exception {
        Session s = new Session(String.join("\n",
                "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true",
                "humanlife=20", "ailife=20", "humanlibrary=" + LIBRARY, "ailibrary=" + LIBRARY,
                "humanbattlefield=Ayula, Queen Among Bears|IsCommander;Mountain;Forest;Forest;Forest;Forest;Forest", "humanhand=Shock", "aibattlefield=", "aihand="), "Shock", 0, true);
        try {
            boolean cast = false; List<String> decisions = new ArrayList<>();
            long end = System.currentTimeMillis() + 60_000;
            while (System.currentTimeMillis() < end) {
                JSONObject m = s.next(30);
                if (!interactive(m)) continue;
                JSONObject d = m.optJSONObject("pendingDecision");
                if (d != null && !s.fresh(d)) continue;
                JSONObject state = m.getJSONObject("state");
                if (d != null) {
                    decisions.add(d.optString("type") + ": " + d.optString("prompt").replace("\n", " "));
                    if (d.optString("type").equals("ChooseTargetsDecision")) {
                        String ayula = battlefield(state, ArcanaForgeHost.HUMAN_ID, "Ayula, Queen Among Bears").get(0);
                        s.answer(d, new JSONObject().put("type", "TargetsResponse").put("selectedTargets", new JSONObject().put("0", new JSONArray().put(ayula))));
                    } else s.answer(d, new JSONObject().put("type", "YesNoResponse").put("choice", true));
                    continue;
                }
                if (!cast) { JSONObject shock = castAction(m, "Shock"); if (shock == null) return "FAIL: Shock not castable"; cast = true; s.send(shock); continue; }
                if (battlefield(state, ArcanaForgeHost.HUMAN_ID, "Ayula, Queen Among Bears").isEmpty()) {
                    String where = "nowhere";
                    for (Object z : state.getJSONArray("zones")) {
                        JSONObject zone = (JSONObject) z;
                        if (!zone.getJSONObject("zoneId").optString("ownerId").equals(ArcanaForgeHost.HUMAN_ID)) continue;
                        for (Object id : zone.getJSONArray("cardIds")) if (state.getJSONObject("cards").getJSONObject(String.valueOf(id)).optString("name").startsWith("Ayula")) where = zone.getJSONObject("zoneId").optString("zoneType");
                    }
                    JSONObject recast = castAction(m, "Ayula, Queen Among Bears");
                    String summary = "Ayula now in " + where + "; recast offered=" + (recast != null) + "; decisions " + decisions;
                    return where.equalsIgnoreCase("COMMAND") && recast != null ? "PASS: " + summary : "FAIL: " + summary;
                }
                s.send(new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID));
            }
            return "FAIL: timed out; decisions " + decisions;
        } finally { s.close(); }
    }
}
