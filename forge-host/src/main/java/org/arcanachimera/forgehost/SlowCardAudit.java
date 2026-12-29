package org.arcanachimera.forgehost;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardFactory;
import forge.game.player.Player;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;
import forge.model.FModel;
import org.json.JSONObject;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Owner, Dec 29 ("Is there a way to audit for other cards/scenarios that would cause slowdowns like this?"): puts copies of
 * every permanent card with a static, replacement effect, trigger or keyword on a wide board, on your side and then on the
 * AI's, and times what made the turn 43 game slow: one refresh of the continuous effects, one state check, one look through
 * each hand for a play, one combat plan by the AI. Each result is compared with the same board without the card.
 * Usage: SlowCardAudit forgeGuiDir out.tsv [part/parts]; -Dcopies=4 -Dnames="A;B" (only these) -Dprofile=true
 * -DfailOver=12 fails when anything but the refresh takes over 12 times as long as without the card (plus 15 ms)
 */
public final class SlowCardAudit {
    static final String[] MIX = { "Ornithopter", "Memnite", "Solemn Simulacrum", "Myr Retriever", "Steel Overseer", "Wurmcoil Engine", "Grizzly Bears", "Serra Angel", "Llanowar Elves",
            "Shivan Dragon", "Vampire Nighthawk", "Sol Ring", "Mind Stone", "Glorious Anthem", "Rhystic Study", "Prophetic Prism" };
    static final String[] HAND = { "Ishgard, the Holy See", "Murderous Rider", "Lightning Bolt", "Counterspell", "Shatterskull Smashing", "Sol Ring", "Grizzly Bears", "Boon Satyr" };
    static final String[] WHAT = { "refresh", "state", "yourLook", "aiLook", "plan" };

    public static void main(String[] args) throws Exception {
        LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        ArcanaForgeHost host = new ArcanaForgeHost(inbox::offer);
        ArcanaForgeHost.initForge(args[0], host);
        Map<String, Integer> deck = new LinkedHashMap<>(); deck.put("Plains", 60);
        new Thread(() -> { try { host.startGame(deck, deck); } catch (Exception e) { e.printStackTrace(); } }, "audit-start").start();
        while (true) {
            JSONObject m = inbox.poll(60, TimeUnit.SECONDS);
            if (m == null) throw new IllegalStateException("no game");
            if (m.optString("type").equals("mulliganDecision")) { host.handle(new JSONObject().put("type", "keepHand")); continue; }
            if (m.optString("type").equals("stateUpdate") && m.optBoolean("interactive")) break;
        }
        Game game = host.gameForTest();
        String[] part = (args.length > 2 ? args[2] : "0/1").split("/");
        String only = System.getProperty("names");
        int[] tooSlow = { 0 }; boolean[] finished = { false };
        CountDownLatch done = new CountDownLatch(1);
        game.getAction().invoke(() -> { try (PrintWriter out = new PrintWriter(args[1], "UTF-8")) {
            var db = FModel.getMagicDb().getCommonCards(); var tokens = FModel.getMagicDb().getAllTokens();
            Player you = null, ai = null;
            for (Player q : game.getPlayers()) if (q.getController().isAI()) ai = q; else you = q;
            for (Player p : new Player[] { you, ai }) {
                for (int k = 0; k < Integer.getInteger("mix", 1); k++) for (String n : MIX) add(p, CardFactory.getCard(db.getCard(n), p, game));
                for (int k = 0; k < Integer.getInteger("tokens", 5); k++) { add(p, CardFactory.getCard(db.getCard("Forest"), p, game)); add(p, CardFactory.getCard(tokens.getToken("c_1_1_a_thopter_flying"), p, game)); }
                for (String n : HAND) p.getZone(ZoneType.Hand).add(CardFactory.getCard(db.getCard(n), p, game));
            }
            game.getAction().checkStaticAbilities(false);
            Player y = you, a = ai;
            for (int i = 0; i < 120; i++) measure(game, y, a, true);   // warm up
            double[] base = new double[5]; java.util.Arrays.fill(base, 1e9);
            for (int i = 0; i < 15; i++) { double[] b = measure(game, y, a, true); for (int k = 0; k < 5; k++) base[k] = Math.min(base[k], b[k]); }
            System.out.printf("AUDIT base: refresh %.1f state %.1f yourLook %.1f aiLook %.1f plan %.1f ms, %d permanents%n", base[0], base[1], base[2], base[3], base[4], game.getCardsIn(ZoneType.Battlefield).size());
            int copies = Integer.getInteger("copies", 4), i = 0, n = 0, errors = 0; double limit = Double.parseDouble(System.getProperty("failOver", "1e9"));
            List<List<PaperCard>> pairs = new ArrayList<>();
            String pairNames = System.getProperty("pairs");   // a file of card names, one a line: every two of them together
            if (pairNames != null) {
                List<PaperCard> all = new ArrayList<>();
                for (String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of(pairNames))) if (db.getCard(l.trim()) != null) all.add(db.getCard(l.trim()));
                for (int p = 0; p < all.size(); p++) for (int q = p + 1; q < all.size(); q++) pairs.add(List.of(all.get(p), all.get(q)));
            } else for (PaperCard pc : db.getUniqueCards()) pairs.add(List.of(pc));
            for (List<PaperCard> cards : pairs) {
                PaperCard pc = cards.get(0); String name = String.join(" + ", cards.stream().map(PaperCard::getName).toList());
                var face = pc.getRules().getMainPart();
                if (only != null ? !java.util.Arrays.asList(only.split(";")).contains(pc.getName()) : !pc.getRules().getType().isPermanent()) continue;
                if (only == null && cards.size() == 1 && !face.getStaticAbilities().iterator().hasNext() && !face.getReplacements().iterator().hasNext()
                        && !face.getTriggers().iterator().hasNext() && !face.getKeywords().iterator().hasNext()) continue;
                if (i++ % Integer.parseInt(part[1]) != Integer.parseInt(part[0])) continue;
                for (Player side : new Player[] { y, a }) {
                    List<Card> placed = new ArrayList<>();
                    try {
                        for (PaperCard one : cards) for (int k = 0; k < copies; k++) { Card c = CardFactory.getCard(one, side, game); add(side, c); placed.add(c); }
                        game.getAction().checkStaticAbilities(false);
                        double[] t = measure(game, y, a, true);
                        boolean slow = false; for (int k = 0; k < 5; k++) slow |= t[k] > 3 * base[k] + 15;
                        if (slow) for (int r = 0; r < 3; r++) { double[] u = measure(game, y, a, true); for (int k = 0; k < 5; k++) t[k] = Math.min(t[k], u[k]); }   // rule out a hiccup
                        out.printf(java.util.Locale.ROOT, "%s\t%s\t%.1f\t%.1f\t%.1f\t%.1f\t%.1f%n", name, side == y ? "yours" : "ai", t[0], t[1], t[2], t[3], t[4]);
                        for (int k = 1; k < 5; k++) if (t[k] > limit * base[k] + 15) { tooSlow[0]++; System.out.printf("AUDIT TOO SLOW %s (%s): %s %.0f ms, %.1f without it%n", name, side == y ? "yours" : "ai", WHAT[k], t[k], base[k]); }
                        if (Boolean.getBoolean("profile")) profile(game, y, a, pc.getName() + " " + (side == y ? "yours" : "ai"));
                    } catch (Throwable e) { errors++; out.println(name + "\t" + (side == y ? "yours" : "ai") + "\tERROR " + String.valueOf(e).replace('\n', ' ')); }
                    for (Card c : placed) if (c.getZone() != null) c.getZone().remove(c);
                    game.getAction().checkStaticAbilities(false);
                }
                if (++n % 500 == 0) { out.flush(); System.out.println("AUDIT progress " + n); }
            }
            finished[0] = errors == 0 || only == null;
            System.out.println("AUDIT RESULT " + (finished[0] && tooSlow[0] == 0 ? "PASS " : "FAIL ") + n + " cards, " + errors + " errors, permanents left " + game.getCardsIn(ZoneType.Battlefield).size());
        } catch (Throwable t) { t.printStackTrace(System.out); } finally { done.countDown(); } });
        done.await();
        System.exit(finished[0] && tooSlow[0] == 0 ? 0 : 1);
    }

    static double[] measure(Game game, Player you, Player ai, boolean plan) {
        double[] t = new double[5]; long s = System.nanoTime(), e;
        game.getAction().checkStaticAbilities(false); e = System.nanoTime(); t[0] = (e - s) / 1e6; s = e;
        // the part of a state check that asks about every permanent, without letting it move cards
        for (Card c : game.getCardsIn(ZoneType.Battlefield)) { c.canBeDestroyed(); c.getNetToughness(); c.getLethalDamage(); c.ignoreLegendRule(); } e = System.nanoTime(); t[1] = (e - s) / 1e6; s = e;
        forge.ai.ComputerUtilAbility.getSpellAbilities(you.getCardsIn(ZoneType.Hand), you); e = System.nanoTime(); t[2] = (e - s) / 1e6; s = e;
        forge.ai.ComputerUtilAbility.getSpellAbilities(ai.getCardsIn(ZoneType.Hand), ai); e = System.nanoTime(); t[3] = (e - s) / 1e6; s = e;
        if (plan) forge.ai.ComputerUtil.predictNextCombatsRemainingLife(ai, true, true, 0, null, List.of(you)); t[4] = (System.nanoTime() - s) / 1e6;
        return t;
    }

    static void profile(Game game, Player you, Player ai, String name) throws Exception {
        Thread me = Thread.currentThread(); Map<String, Integer> where = new java.util.HashMap<>(); boolean[] on = { true };
        Thread s = new Thread(() -> { while (on[0]) { try { Thread.sleep(4); } catch (InterruptedException e) { return; }
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (StackTraceElement e : me.getStackTrace()) { String m = e.getClassName().replaceAll(".*\\.", "") + "." + e.getMethodName(); if (e.getClassName().startsWith("forge.") && seen.add(m)) where.merge(m, 1, Integer::sum); }
            where.merge("*", 1, Integer::sum); } });
        s.start(); long end = System.nanoTime() + 2_000_000_000L; while (System.nanoTime() < end) measure(game, you, ai, true); on[0] = false; s.join();
        int all = where.getOrDefault("*", 1); StringBuilder b = new StringBuilder("PROFILE " + name + ":");
        where.entrySet().stream().sorted((p, q) -> q.getValue() - p.getValue()).limit(45).forEach(e -> b.append("\n   ").append(e.getValue() * 100 / all).append("% ").append(e.getKey()));
        System.out.println(b);
    }

    private static void add(Player p, Card c) {
        c.setGameTimestamp(p.getGame().getNextTimestamp());
        p.getZone(ZoneType.Battlefield).add(c);
        c.setSickness(false);
    }
}
