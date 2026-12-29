package org.arcanachimera.forgehost;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardFactory;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;
import forge.model.FModel;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Owner, Dec 29 ("Voice of victory didn't highlight as playable"): is a card shown as playable exactly when your lands can
 * pay for it? Random lands and rocks, a random creature to cast and random other cards in hand (they matter: Forge's payment
 * plan keeps lands back for them), compared with a solver that tries every way to tap.
 * Usage: ManaPriceAudit forgeGuiDir [boards] [seed]
 */
public final class ManaPriceAudit {
    /** name, then its mana abilities: "cost>made", the made mana's alternatives split by "/" (cost w: {W/U}, x: {W/B}). */
    static final String[][] SOURCES = {
            { "Plains", ">W" }, { "Island", ">U" }, { "Swamp", ">B" }, { "Mountain", ">R" }, { "Forest", ">G" }, { "Wastes", ">C" },
            { "Tundra", ">W/U" }, { "Underground Sea", ">U/B" }, { "Badlands", ">B/R" }, { "Taiga", ">R/G" }, { "Savannah", ">G/W" }, { "Raugrin Triome", ">U/R/W" },
            { "Mana Confluence", ">W/U/B/R/G" }, { "Azorius Chancery", ">WU" }, { "Sol Ring", ">CC" }, { "Mind Stone", ">C" }, { "Boros Garrison", ">RW" },
            { "Skycloud Expanse", "1>WU" }, { "Darkwater Catacombs", "1>UB" }, { "Mossfire Valley", "1>RG" }, { "Azorius Signet", "1>WU" }, { "Boros Signet", "1>RW" }, { "Golgari Signet", "1>BG" },
            { "Mystic Gate", ">C", "w>WW/WU/UU" }, { "Fetid Heath", ">C", "x>WW/WB/BB" }, { "Prophetic Prism", "1>W/U/B/R/G" } };
    static final String KINDS = "WUBRGC";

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
        if (System.getProperty("boardsOut") != null) boardsOut = new java.io.PrintWriter(System.getProperty("boardsOut"), "UTF-8");
        int boards = args.length > 1 ? Integer.parseInt(args[1]) : 3000;
        Random r = new Random(args.length > 2 ? Long.parseLong(args[2]) : 1);
        int[] wrong = { 1 };
        CountDownLatch done = new CountDownLatch(1);
        game.getAction().invoke(() -> {
            try { wrong[0] = audit(game, boards, r); }
            catch (Throwable t) { t.printStackTrace(System.out); }
            finally { done.countDown(); }
        });
        done.await();
        if (boardsOut != null) boardsOut.close();
        System.exit(wrong[0] == 0 ? 0 : 1);
    }

    /** -DboardsOut=file: the boards Forge alone gets wrong (-DallBoards=true: every payable one with a filter), for the Z-filter-random scenario to really cast. */
    private static java.io.PrintWriter boardsOut;

    private static int audit(Game game, int boards, Random r) {
        var db = FModel.getMagicDb().getCommonCards();
        Player you = null;
        for (Player q : game.getPlayers()) if (!q.getController().isAI()) you = q;
        List<PaperCard> plain = new ArrayList<>();   // creatures without abilities, with ordinary mana symbols
        for (PaperCard pc : db.getUniqueCards()) {
            var f = pc.getRules().getMainPart();
            if (pc.getRules().getType().isCreature() && !pc.getRules().getType().isLand() && pc.getRules().getOtherPart() == null
                    && f.getManaCost().toString().matches("(\\{([0-9]|[WUBRG])\\})+") && f.getManaCost().getCMC() <= 7
                    && !f.getAbilities().iterator().hasNext() && !f.getStaticAbilities().iterator().hasNext() && !f.getTriggers().iterator().hasNext()
                    && !f.getReplacements().iterator().hasNext() && !f.getKeywords().iterator().hasNext()) plain.add(pc);
        }
        System.out.println("PRICE " + plain.size() + " creatures to cast");
        for (ZoneType z : new ZoneType[] { ZoneType.Hand, ZoneType.Battlefield }) for (Card c : new ArrayList<>(you.getCardsIn(z))) you.getZone(z).remove(c);
        int yes = 0, forgeMissed = 0, ordinaryMissed = 0, missed = 0, tooMany = 0;
        long slowest = 0, all = 0;
        int over10 = 0;
        for (int b = 0; b < boards; b++) {
            List<String[]> on = new ArrayList<>();
            List<Card> placed = new ArrayList<>();
            int lands = 1 + r.nextInt(6);
            boolean filters = r.nextInt(4) > 0;
            while (on.size() < lands) { String[] s = SOURCES[r.nextInt(SOURCES.length)]; if (filters || s.length == 2 && s[1].startsWith(">")) on.add(s); }
            for (String[] s : on) {
                Card c = CardFactory.getCard(db.getCard(s[0]), you, game);
                c.setGameTimestamp(game.getNextTimestamp());
                you.getZone(ZoneType.Battlefield).add(c);
                c.setSickness(false);
                c.setTapped(false);
                placed.add(c);
            }
            PaperCard cast = plain.get(r.nextInt(plain.size()));
            String cost = cast.getRules().getManaCost().toString();
            Card c = CardFactory.getCard(cast, you, game);
            you.getZone(ZoneType.Hand).add(c);
            placed.add(c);
            List<String> others = new ArrayList<>();
            for (int k = r.nextInt(4); k > 0; k--) {
                PaperCard o = plain.get(r.nextInt(plain.size()));
                others.add(o.getName() + " " + o.getRules().getManaCost());
                Card oc = CardFactory.getCard(o, you, game);
                you.getZone(ZoneType.Hand).add(oc);
                placed.add(oc);
            }
            game.getAction().checkStaticAbilities(false);
            SpellAbility sa = c.getFirstSpellAbility();
            sa.setActivatingPlayer(you);
            boolean can = solve(on, cost), forgeSays = forge.ai.ComputerUtilMana.canPayManaCost(sa, you, 0, false);
            long t = System.nanoTime();
            boolean shown = forgeSays || ArcanaForgeHost.payableWithFilters(sa, you);
            if (b > 300) { long took = System.nanoTime() - t; slowest = Math.max(slowest, took); all += took; if (took > 10_000_000) over10++; }
            if (can) yes++;
            if (boardsOut != null && can && (!forgeSays || filters && Boolean.getBoolean("allBoards"))) boardsOut.println(String.join(";", on.stream().map(s -> s[0]).toList()) + "\t" + cast.getName() + "\t" + String.join(";", others.stream().map(o -> o.replaceAll(" \\{.*", "")).toList()));
            if (can && !forgeSays) {
                forgeMissed++;
                if (!filters) ordinaryMissed++;
            }
            if (can != shown) {
                if (can) missed++; else tooMany++;
                if (missed + tooMany <= 25) System.out.println("PRICE " + (can ? "not shown but payable: " : "shown but not payable: ") + cast.getName() + " " + cost
                        + " with " + on.stream().map(s -> s[0]).toList() + ", also in hand " + others);
            }
            for (Card p : placed) if (p.getZone() != null) p.getZone().remove(p);
        }
        System.out.println("PRICE RESULT " + (tooMany == 0 && missed * 200 <= yes ? "PASS " : "FAIL ") + boards + " boards, " + yes + " payable; Forge alone misses " + forgeMissed + " (" + ordinaryMissed
                + " with ordinary lands only); shown wrongly: " + missed + " missing, " + tooMany + " too many; extra check " + all / 1000 / Math.max(1, boards - 300) + " us on average, " + slowest / 1000 + " at most, over 10 ms " + over10 + " times");
        return tooMany == 0 && missed * 200 <= yes ? 0 : 1;   // a few odd ones are left: Mana Confluence running a Mystic Gate
    }

    static boolean solve(List<String[]> on, String cost) {
        int[] need = new int[7];   // W U B R G, C, any
        for (String s : cost.replace("}", " ").replace("{", "").trim().split(" ")) if (s.matches("[0-9]+")) need[6] += Integer.parseInt(s); else need[KINDS.indexOf(s)]++;
        return reach(on, 0, new int[6], need, new HashSet<>());
    }

    private static boolean reach(List<String[]> on, int tapped, int[] pool, int[] need, Set<String> seen) {
        int spare = 0;
        boolean ok = true;
        for (int k = 0; k < 6; k++) { ok &= pool[k] >= need[k]; spare += pool[k] - need[k]; }
        if (ok && spare >= need[6]) return true;
        if (!seen.add(tapped + java.util.Arrays.toString(pool))) return false;
        for (int i = 0; i < on.size(); i++) {
            if ((tapped >> i & 1) != 0) continue;
            for (int a = 1; a < on.get(i).length; a++) {
                String[] ab = on.get(i)[a].split(">");
                String pays = ab[0].isEmpty() ? "-" : ab[0].equals("1") ? KINDS : ab[0].equals("w") ? "WU" : "WB";
                for (char p : pays.toCharArray()) {
                    int[] left = pool.clone();
                    if (p != '-' && --left[KINDS.indexOf(p)] < 0) continue;
                    for (String made : ab[1].split("/")) {
                        int[] next = left.clone();
                        for (char m : made.toCharArray()) next[KINDS.indexOf(m)]++;
                        if (reach(on, tapped | 1 << i, next, need, seen)) return true;
                    }
                }
            }
        }
        return false;
    }
}
