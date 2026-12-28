package org.arcanachimera.forgehost;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Owner, Dec 28 ("audit for other display/information display issues"): what is true of a card or player beyond its
 * text reaches the table. A phased-out permanent stays visible but is no creature; goaded, detained, monstrous, a
 * chosen color, type, number and card name are all there; a secret choice is not; the player's unlimited hand is.
 */
public final class FactsProof {
    public static void main(String[] args) throws Exception {
        String assets = args.length > 0 ? args[0] : "../forge-gui/";
        LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        ArcanaForgeHost host = new ArcanaForgeHost(inbox::add);
        ArcanaForgeHost.initForge(assets, host);
        String library = String.join(";", java.util.Collections.nCopies(20, "Forest"));
        host.setStartBoardForTest(String.join("\n", "activeplayer=human", "activephase=MAIN1", "removesummoningsickness=true", "humanlife=20", "ailife=20",
                "humanbattlefield=Grizzly Bears;Coral Merfolk;Storm Crow;Runeclaw Bear;Hill Giant;Forest", "humanhand=Forest", "humanlibrary=" + library,
                "aibattlefield=Forest", "ailibrary=" + library));
        Map<String, Integer> forests = new LinkedHashMap<>(); forests.put("Forest", 60);
        new Thread(() -> { try { host.startGame(forests, forests); } catch (Exception e) { e.printStackTrace(); } }, "facts-start").start();
        List<String> failures = new ArrayList<>();
        boolean changed = false;
        long deadline = System.currentTimeMillis() + 90_000;
        while (System.currentTimeMillis() < deadline) {
            JSONObject m = inbox.poll(30, TimeUnit.SECONDS);
            if (m == null) { failures.add("nothing for 30 s"); break; }
            if (m.optString("type").equals("mulliganDecision")) { host.handle(new JSONObject().put("type", "keepHand")); continue; }
            if (!m.optString("type").equals("stateUpdate") || !m.optBoolean("interactive")) continue;
            JSONObject s = m.getJSONObject("state");
            if (changed) { check(s, failures); break; }
            Game game = host.gameForTest();
            Player you = game == null ? null : game.getRegisteredPlayers().get(0);
            if (you != null && find(you, "Storm Crow") != null) {
                Player other = game.getRegisteredPlayers().get(1);
                find(you, "Grizzly Bears").setPhasedOut(you);
                Card fish = find(you, "Coral Merfolk"); fish.setMonstrous(true); fish.addGoad(game.getNextTimestamp(), other);
                Card mage = find(you, "Storm Crow"); mage.setNamedCards(new ArrayList<>(List.of("Lightning Bolt"))); mage.setChosenColors(List.of("blue"));
                Card bear = find(you, "Runeclaw Bear"); bear.setChosenType("Goblin"); bear.setChosenNumber(7, false);
                Card giant = find(you, "Hill Giant"); giant.setSecretChosenType("Elf"); giant.setChosenNumber(3, true); // never shown
                you.setUnlimitedHandSize(true);
                changed = true;
            }
            JSONObject pass = OneTurnProof.find(m.getJSONArray("legalActions"), "PassPriority");
            if (changed) { JSONObject land = OneTurnProof.find(m.getJSONArray("legalActions"), "PlayLand"); if (land != null) pass = land; } // the next table, same turn
            if (pass != null) host.handle(new JSONObject().put("type", "submitAction").put("action", pass.getJSONObject("action")));
        }
        if (!changed) failures.add("the board never came");
        System.out.println(failures.isEmpty() ? "FACTS PASS" : "FACTS FAIL " + failures);
        System.exit(failures.isEmpty() ? 0 : 1);
    }

    private static Card find(Player p, String name) {
        for (Card c : p.getCardsIn(ZoneType.Battlefield, false)) if (c.getName().equals(name)) return c;
        return null;
    }

    private static void check(JSONObject s, List<String> failures) {
        JSONObject cards = s.getJSONObject("cards");
        Map<String, JSONObject> by = new LinkedHashMap<>();
        for (String k : cards.keySet()) { JSONObject c = cards.getJSONObject(k); if (c.getJSONObject("zone").optString("zoneType").equalsIgnoreCase("Battlefield")) by.put(c.optString("name"), c); }
        expect(by, "Grizzly Bears", "PHASED OUT", "Phased out", failures);
        if (by.containsKey("Grizzly Bears") && (by.get("Grizzly Bears").optString("typeLine").contains("Creature") || by.get("Grizzly Bears").getJSONArray("cardTypes").length() > 0)) failures.add("a phased-out creature still counts as one");
        expect(by, "Coral Merfolk", "GOADED", "Monstrous", failures);
        expect(by, "Storm Crow", "LIGHTNING BOLT", "Chosen color: Blue", failures);
        expect(by, "Runeclaw Bear", "GOBLIN", "Chosen number: 7", failures);
        JSONObject giant = by.get("Hill Giant");
        if (giant == null || giant.has("chimeraFacts") || giant.has("chimeraTags")) failures.add("Hill Giant shows a secret choice: " + (giant == null ? null : giant.opt("chimeraFacts")));
        String status = s.getJSONArray("players").getJSONObject(0).getJSONObject("chimeraStatus").toString();
        if (!status.contains("No maximum hand size")) failures.add("no unlimited hand: " + status);
        String other = s.getJSONArray("players").getJSONObject(1).getJSONObject("chimeraStatus").getJSONArray("designations").toString();
        if (!other.equals("[]")) failures.add("the other player shows " + other);
    }

    private static void expect(Map<String, JSONObject> by, String name, String tag, String line, List<String> failures) {
        JSONObject c = by.get(name);
        JSONArray tags = c == null ? null : c.optJSONArray("chimeraTags"), lines = c == null ? null : c.optJSONArray("chimeraFacts");
        System.out.println("FACTS " + name + ": " + tags + " " + lines);
        if (tags == null || !tags.toList().contains(tag)) failures.add(name + " has no " + tag + " tag: " + tags);
        if (lines == null || lines.toList().stream().noneMatch(x -> x.toString().startsWith(line))) failures.add(name + " doesn't say " + line + ": " + lines);
    }
}
