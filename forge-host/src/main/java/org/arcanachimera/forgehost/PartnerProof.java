package org.arcanachimera.forgehost;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Owner, Dec 27: decks with two commanders. A four-player game where every seat has a pair: you (Partner), a friend
 * ("Partner with"), and two AIs (Choose a Background; a Doctor and a companion).
 *
 * Checks: both commanders of every seat start in the command zone beside 98 other cards; every view of the table lists
 * both with their own tax; you cast each of yours from the command zone and only the one cast gets taxed; an AI casts
 * its own; 20 + 20 commander damage from a pair is not a loss and 21 from one of them is.
 */
public final class PartnerProof {
    private record Pair(String first, String second, String... lands) { }
    private static final List<Pair> PAIRS = List.of(
            new Pair("Rograkh, Son of Rohgahh", "Thrasios, Triton Hero", "Forest", "Island", "Mountain"),
            new Pair("Pir, Imaginative Rascal", "Toothy, Imaginary Friend", "Forest", "Island"),
            new Pair("Wilson, Refined Grizzly", "Raised by Giants", "Forest"),
            new Pair("The Tenth Doctor", "Rose Tyler", "Island", "Mountain", "Plains"));

    private record Incoming(String seat, JSONObject message) { }
    private static final List<String> failures = Collections.synchronizedList(new ArrayList<>());

    private static void check(boolean ok, String what) {
        System.out.println("PARTNER " + (ok ? "ok    " : "FAILED ") + what);
        if (!ok) failures.add(what);
    }

    private static List<String> library(Pair p) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < 98; i++) out.add(p.lands()[i % p.lands().length]);
        return out;
    }

    public static void main(String[] args) throws Exception {
        String assets = args.length > 0 ? args[0] : "../forge-gui/";
        int maxTurn = args.length > 1 ? Integer.parseInt(args[1]) : 32;
        forge.util.MyRandom.setRandom(new java.util.Random(Long.getLong("proof.seed", 1L)));
        LinkedBlockingQueue<Incoming> inbox = new LinkedBlockingQueue<>();
        ArcanaForgeHost host = new ArcanaForgeHost(m -> inbox.add(new Incoming(ArcanaForgeHost.HUMAN_ID, m)));
        host.aiStrength = ArcanaForgeHost.AiStrength.OFF;
        String friend = ArcanaForgeHost.AI_ID;
        List<ArcanaForgeHost.Seat> seats = new ArrayList<>();
        for (int i = 0; i < 4; i++) seats.add(seat(i == 0 ? "You" : "AI " + i, PAIRS.get(i)));
        host.prepare(seats, () -> assets);
        host.addGuest(friend, seat("Friend", PAIRS.get(1)), m -> inbox.add(new Incoming(friend, m)));
        host.handle(new JSONObject().put("type", "createQuickGameLobby"));

        boolean started = false, taxSeen = false;
        Set<String> castByYou = new HashSet<>();
        Map<String, Set<String>> seenInPlay = new TreeMap<>();
        Set<String> viewsChecked = new HashSet<>();
        int turn = 0;
        long deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(9);
        while (System.currentTimeMillis() < deadline && turn <= maxTurn) {
            Incoming in = inbox.poll(30, TimeUnit.SECONDS);
            if (in == null) { failures.add("nothing happened for 30 seconds on turn " + turn); break; }
            JSONObject m = in.message();
            String type = m.optString("type");
            if (type.equals("error") && m.optString("code").equals("WIFI_NOTE")) continue; // a diagnostic line
            if (type.equals("error")) { check(false, "host error: " + m.optString("message")); if (m.optString("message").startsWith("Forge could not")) break; continue; }
            if (type.equals("gameOver")) { System.out.println("PARTNER game over on turn " + turn); break; }
            if (type.equals("mulliganDecision")) { host.handleFrom(in.seat(), new JSONObject().put("type", "keepHand")); continue; }
            if (!type.equals("stateUpdate")) continue;
            Game game = host.gameForTest();
            JSONObject s = m.getJSONObject("state");
            turn = s.optInt("turnNumber");
            if (!started && turn >= 1) {
                started = true;
                int i = 0;
                for (Player p : game.getRegisteredPlayers()) {
                    Pair want = PAIRS.get(i++);
                    List<String> names = p.getCommanders().stream().map(Card::getName).sorted().toList();
                    check(names.equals(java.util.stream.Stream.of(want.first(), want.second()).sorted().toList()), p.getName() + " leads with " + names);
                    check(p.getCommanders().stream().allMatch(Card::isCommander), p.getName() + ": both are commanders to the rules");
                }
            }
            if (viewsChecked.add(in.seat())) {
                JSONArray players = s.getJSONArray("players");
                for (int i = 0; i < players.length(); i++) {
                    JSONObject p = players.getJSONObject(i);
                    JSONArray ids = p.getJSONArray("chimeraCommanders");
                    int flagged = 0;
                    for (int k = 0; k < ids.length(); k++)
                        if (s.getJSONObject("cards").optJSONObject(ids.getString(k)) != null && s.getJSONObject("cards").getJSONObject(ids.getString(k)).optBoolean("isCommander")) flagged++;
                    check(ids.length() == 2 && flagged == 2 && p.getJSONObject("commanderTax").length() == 2,
                            in.seat() + " sees both commanders of " + p.optString("name"));
                    int cards = p.optInt("handSize") + p.optInt("librarySize") + p.optInt("graveyardSize") + p.optInt("exileSize") + inPlay(s, p.optString("playerId"));
                    check(cards == 98, p.optString("name") + " has 98 cards beside them (" + cards + ")");
                }
            }
            for (Player p : game.getRegisteredPlayers()) for (Card c : p.getCommanders()) {
                Card now = game.getCardState(c, null);
                if (now != null && now.isInZone(ZoneType.Battlefield)) seenInPlay.computeIfAbsent(p.getName(), k -> new HashSet<>()).add(c.getName());
            }
            JSONObject me = OneTurnProof.player(s, ArcanaForgeHost.HUMAN_ID);
            if (castByYou.size() == 1 && castByYou.contains(PAIRS.get(0).first()) && !taxSeen && in.seat().equals(ArcanaForgeHost.HUMAN_ID)) {
                Map<String, Integer> tax = tax(s, me);
                if (tax.getOrDefault(PAIRS.get(0).first(), 0) > 0) {
                    taxSeen = true;
                    check(tax.get(PAIRS.get(0).first()) == 2 && tax.get(PAIRS.get(0).second()) == 0, "tax is counted per commander: " + tax);
                }
            }
            if (!m.optBoolean("interactive")) continue;
            JSONObject decision = m.optJSONObject("pendingDecision");
            if (decision != null) {
                host.handleFrom(in.seat(), new JSONObject().put("type", "submitAction").put("action", new JSONObject().put("type", "SubmitDecision")
                        .put("playerId", in.seat()).put("response", OneTurnProof.answer(decision))));
                continue;
            }
            JSONArray legal = m.getJSONArray("legalActions");
            JSONObject choice = OneTurnProof.find(legal, "PassPriority");
            JSONObject combat = OneTurnProof.find(legal, "DeclareAttackers") != null ? OneTurnProof.find(legal, "DeclareAttackers") : OneTurnProof.find(legal, "DeclareBlockers");
            if (combat != null) choice = combat;
            else if (s.optString("activePlayerId").equals(in.seat()) && s.optString("currentStep").equals("PRECOMBAT_MAIN")) {
                JSONObject land = OneTurnProof.find(legal, "PlayLand");
                JSONObject spell = null;
                for (int i = 0; i < legal.length() && spell == null; i++) {
                    JSONObject a = legal.getJSONObject(i);
                    if (a.optString("actionType").equals("CastSpell") && a.optBoolean("isAffordable", true)) spell = a;
                }
                if (land != null && OneTurnProof.player(s, in.seat()).optInt("landsPlayedThisTurn") == 0) choice = land;
                else if (spell != null) {
                    choice = spell;
                    JSONObject c = s.getJSONObject("cards").optJSONObject(spell.getJSONObject("action").optString("cardId"));
                    if (in.seat().equals(ArcanaForgeHost.HUMAN_ID) && c != null) { castByYou.add(c.optString("name")); System.out.println("PARTNER you cast " + c.optString("name") + " on turn " + turn); }
                }
            }
            if (choice != null) host.handleFrom(in.seat(), new JSONObject().put("type", "submitAction").put("action", choice.getJSONObject("action")));
            if (taxSeen && done(seenInPlay)) break;
        }
        check(started, "the game started");
        check(viewsChecked.size() == 2, "you and your friend both got the table");
        check(taxSeen, "the first commander's tax was seen before the second was cast");
        System.out.println("PARTNER commanders seen on the battlefield by turn " + turn + ": " + seenInPlay);
        check(done(seenInPlay), "every seat, AIs included, cast both of its commanders");

        Game game = host.gameForTest();
        if (game != null) {
            Player you = game.getRegisteredPlayers().get(0), ai = game.getRegisteredPlayers().get(2);
            Card a = ai.getCommanders().get(0), b = ai.getCommanders().get(1);
            you.setLife(40, null);
            you.addCommanderDamage(a, 20 - you.getCommanderDamage(a)); you.addCommanderDamage(b, 20 - you.getCommanderDamage(b));
            check(!you.checkLoseCondition(), "20 + 20 commander damage from a pair is not a loss");
            you.addCommanderDamage(b, 1);
            check(you.checkLoseCondition(), "21 from one of the pair is a loss");
        }
        System.out.println(failures.isEmpty() ? "PARTNER PASS" : "PARTNER FAIL " + failures);
        System.exit(failures.isEmpty() ? 0 : 1);
    }

    private static boolean done(Map<String, Set<String>> seen) { return seen.size() == 4 && seen.values().stream().allMatch(x -> x.size() == 2); }

    private static ArcanaForgeHost.Seat seat(String name, Pair p) { return new ArcanaForgeHost.Seat(name, library(p), p.first(), p.second()); }

    /** The seat's own non-commander cards on the battlefield (all lands here). */
    private static int inPlay(JSONObject s, String owner) {
        int n = 0;
        JSONObject cards = s.getJSONObject("cards");
        for (String k : cards.keySet()) {
            JSONObject c = cards.getJSONObject(k);
            if (c.getJSONObject("zone").optString("zoneType").equalsIgnoreCase("Battlefield") && c.optString("controllerId").equals(owner)
                    && !c.optBoolean("isCommander") && !c.optBoolean("isToken")) n++;
        }
        return n;
    }

    private static Map<String, Integer> tax(JSONObject s, JSONObject player) {
        Map<String, Integer> out = new TreeMap<>();
        JSONObject tax = player.getJSONObject("commanderTax");
        for (String id : tax.keySet()) {
            JSONObject c = s.getJSONObject("cards").optJSONObject(id);
            if (c != null) out.put(c.optString("name"), tax.getInt(id));
        }
        return out;
    }
}
