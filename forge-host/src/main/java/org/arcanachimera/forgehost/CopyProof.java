package org.arcanachimera.forgehost;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.zone.ZoneType;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Owner, Dec 28: "when making a copy of another card, there is nothing to signify which is the copy", and commanders
 * always by their real name. A real game full of different copiers, led by Sakashima: in every table sent, each copy on
 * the battlefield must be tagged as one (a card that became a copy with its own name), each original must not be, and
 * Sakashima keeps that name for the player and for commander damage while it is a copy.
 */
public final class CopyProof {
    private static final String FIRST = "Sakashima of a Thousand Faces", SECOND = "Esior, Wardwing Familiar", ORIGINAL = "Coral Merfolk";
    /** Creature, artifact and land copiers, token copies and a spell copier. */
    private static final List<String> COPIERS = List.of("Clone", "Phantasmal Image", "Sculpting Steel", "Vesuva", "Cackling Counterpart", "Quasiduplicate", "Twincast");

    public static void main(String[] args) throws Exception {
        String assets = args.length > 0 ? args[0] : "../forge-gui/";
        forge.util.MyRandom.setRandom(new java.util.Random(Long.getLong("proof.seed", 3L)));
        LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        ArcanaForgeHost host = new ArcanaForgeHost(inbox::add);
        host.aiStrength = ArcanaForgeHost.AiStrength.OFF;
        host.respondToOwnStack = true; // Twincast answers a spell of your own
        List<String> mine = new ArrayList<>(), theirs = new ArrayList<>();
        for (int i = 0; i < 40; i++) mine.add("Island");
        for (int i = 0; i < 12; i++) mine.add(ORIGINAL);
        for (int i = 0; i < 4; i++) mine.add("Sol Ring");
        for (int i = 0; mine.size() < 98; i++) mine.add(COPIERS.get(i % COPIERS.size()));
        for (int i = 0; i < 99; i++) theirs.add("Wastes");
        host.prepare(List.of(new ArcanaForgeHost.Seat("Player 1", mine, FIRST, SECOND), new ArcanaForgeHost.Seat("Player 2", theirs, "Ghalta, Primal Hunger")), () -> assets);
        host.handle(new JSONObject().put("type", "createQuickGameLobby"));

        List<String> failures = new ArrayList<>();
        TreeMap<String, Integer> seen = new TreeMap<>();
        Set<String> stackCopies = new TreeSet<>();
        boolean commanderCopied = false;
        int tables = 0, turn = 0;
        long deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(6);
        String lastMove = "", lastPrompt = "";
        int sameAsked = 0;
        while (System.currentTimeMillis() < deadline && turn <= 60 && failures.size() < 5) {
            JSONObject m = inbox.poll(30, TimeUnit.SECONDS);
            if (m == null) { failures.add("nothing for 30 s after " + lastMove); break; }
            String type = m.optString("type");
            if (type.equals("gameOver")) { System.out.println("COPY game over: " + m.toString().substring(0, Math.min(300, m.toString().length()))); break; }
            if (type.equals("error")) System.out.println("COPY notice " + m.optString("message"));
            if (type.equals("mulliganDecision")) { host.handle(new JSONObject().put("type", "keepHand")); continue; }
            if (!type.equals("stateUpdate")) continue;
            JSONObject s = m.getJSONObject("state"), cards = s.getJSONObject("cards");
            turn = s.optInt("turnNumber");
            if (turn < 1) continue;
            tables++;
            for (String k : cards.keySet()) {
                JSONObject c = cards.getJSONObject(k);
                String zone = c.getJSONObject("zone").optString("zoneType"), copy = c.optString("chimeraCopy"), own = c.optString("chimeraOwnName"), name = c.optString("name");
                if (zone.equalsIgnoreCase("Stack") && c.optString("castProvenanceLabel").contains("copy")) stackCopies.add(name);
                if (!zone.equalsIgnoreCase("Battlefield")) {
                    if (!copy.isEmpty() && !zone.equalsIgnoreCase("Stack")) failures.add(name + " in " + zone + " is tagged " + copy);
                    continue;
                }
                if (c.optBoolean("isToken")) { if (!copy.equals("token")) failures.add("token " + name + " isn't tagged as a copy"); else seen.merge("token copy of " + name, 1, Integer::sum); }
                else if (copy.equals("clone")) {
                    if (own.isEmpty() && !name.equals(FIRST) && !COPIERS.contains(name)) failures.add("a copy of " + name + " without its own name");
                    seen.merge((own.isEmpty() ? name : own) + " as " + name, 1, Integer::sum);
                    if (own.equals(FIRST)) commanderCopied = true;
                } else if (!own.isEmpty()) failures.add(own + " shows as " + name + " but isn't tagged");
            }
            JSONArray names = s.getJSONArray("players").getJSONObject(0).getJSONArray("chimeraCommanderNames");
            if (!names.toList().containsAll(List.of(FIRST, SECOND)) || names.length() != 2) failures.add("commanders named " + names);
            Game game = host.gameForTest();
            if (game != null && game.getRegisteredPlayers().get(1).getLife() < 1000) game.getRegisteredPlayers().get(1).setLife(5000, null); // a long game
            if (m.optBoolean("interactive") && game != null) { // the engine is waiting: its board is the one just sent
                long real = 0, tagged = 0;
                for (Card c : game.getCardsIn(ZoneType.Battlefield)) if (c.getPaperCard() != null && !c.isToken() && !c.getPaperCard().getName().equals(c.getName())) real++;
                for (String k : cards.keySet()) if (cards.getJSONObject(k).has("chimeraOwnName") && cards.getJSONObject(k).getJSONObject("zone").optString("zoneType").equalsIgnoreCase("Battlefield")) tagged++;
                if (real != tagged) failures.add("turn " + turn + ": " + real + " cards under another name, " + tagged + " tagged");
            }
            if (!m.optBoolean("interactive")) continue;
            JSONObject d = m.optJSONObject("pendingDecision");
            JSONObject action;
            if (d != null && d.optString("type").equals("YesNoDecision") && d.optString("prompt").equals(lastPrompt) && ++sameAsked >= 3)
                action = new JSONObject().put("type", "SubmitDecision").put("playerId", ArcanaForgeHost.HUMAN_ID)
                        .put("response", OneTurnProof.answer(d).put("choice", false));
            else if (d != null) action = new JSONObject().put("type", "SubmitDecision").put("playerId", ArcanaForgeHost.HUMAN_ID).put("response", OneTurnProof.answer(d));
            else {
                JSONArray legal = m.getJSONArray("legalActions");
                JSONObject pick = OneTurnProof.find(legal, "DeclareAttackers") != null ? OneTurnProof.find(legal, "DeclareAttackers") : OneTurnProof.find(legal, "DeclareBlockers");
                boolean main = s.optString("activePlayerId").equals(ArcanaForgeHost.HUMAN_ID) && s.optString("currentStep").equals("PRECOMBAT_MAIN");
                boolean own = false; // Twincast only with a spell of yours to copy
                for (String k : cards.keySet()) if (cards.getJSONObject(k).getJSONObject("zone").optString("zoneType").equalsIgnoreCase("Stack")
                        && Set.of("Cackling Counterpart", "Quasiduplicate").contains(cards.getJSONObject(k).optString("name"))) own = true;
                boolean merfolk = false;
                for (String k : cards.keySet()) if (cards.getJSONObject(k).optString("name").equals(ORIGINAL) && cards.getJSONObject(k).getJSONObject("zone").optString("zoneType").equalsIgnoreCase("Battlefield")) merfolk = true;
                if (pick == null && main && OneTurnProof.player(s, ArcanaForgeHost.HUMAN_ID).optInt("landsPlayedThisTurn") == 0) pick = OneTurnProof.find(legal, "PlayLand");
                // hold everything else back for a token spell and Twincast together, once there is mana for both
                boolean twin = false, tokens = false; int islands = 0;
                for (String k : cards.keySet()) {
                    JSONObject c = cards.getJSONObject(k); String z = c.getJSONObject("zone").optString("zoneType"), n = c.optString("name");
                    if (z.equalsIgnoreCase("Hand")) { twin |= n.equals("Twincast"); tokens |= n.equals("Cackling Counterpart") || n.equals("Quasiduplicate"); }
                    if (z.equalsIgnoreCase("Battlefield") && c.optString("typeLine").contains("Island")) islands++;
                }
                boolean save = stackCopies.isEmpty() && commanderCopied && twin && tokens && islands >= 5;
                for (int i = 0; i < legal.length() && pick == null && main; i++) {
                    JSONObject a = legal.getJSONObject(i);
                    if (!a.optString("actionType").equals("CastSpell") || !a.optBoolean("isAffordable", true)) continue;
                    JSONObject c = cards.optJSONObject(a.getJSONObject("action").optString("cardId"));
                    String n = c == null ? "" : c.optString("name");
                    if (save && !own ? n.equals("Cackling Counterpart") || n.equals("Quasiduplicate") : own ? n.equals("Twincast") : !n.equals("Twincast") && (merfolk || n.equals(ORIGINAL) || n.equals("Sol Ring"))) pick = a;
                }
                if (pick == null) pick = OneTurnProof.find(legal, "PassPriority");
                if (pick == null) continue;
                action = pick.getJSONObject("action");
                if (pick.optString("actionType").equals("CastSpell")) {
                    JSONObject c = cards.optJSONObject(action.optString("cardId"));
                    if (c != null && Set.of("Twincast", "Quasiduplicate", "Cackling Counterpart").contains(c.optString("name"))) System.out.println("COPY cast " + c.optString("name") + " on turn " + turn);
                }
            }
            if (d != null && d.optString("type").equals("YesNoDecision")) { if (!d.optString("prompt").equals(lastPrompt)) sameAsked = 0; lastPrompt = d.optString("prompt"); }
            else if (d == null) { lastPrompt = ""; sameAsked = 0; }
            lastMove = action + " answering " + d;
            host.handle(new JSONObject().put("type", "submitAction").put("action", action));
            if (commanderCopied && !stackCopies.isEmpty() && kinds(seen) >= 6) break;
        }
        System.out.println("COPY " + tables + " tables by turn " + turn + "; copies seen " + seen + "; spell copies " + stackCopies);
        if (!commanderCopied) failures.add("Sakashima was never a copy");
        if (stackCopies.isEmpty()) failures.add("no copied spell was seen");
        if (kinds(seen) < 4) failures.add("too few kinds of copier");
        System.out.println(failures.isEmpty() ? "COPY PASS" : "COPY FAIL " + failures);
        System.exit(failures.isEmpty() ? 0 : 1);
    }

    private static long kinds(TreeMap<String, Integer> seen) { return seen.keySet().stream().map(k -> k.startsWith("token") ? "token" : k.substring(0, k.indexOf(" as "))).distinct().count(); }
}
