package org.arcanachimera.forgehost;

import forge.game.Game;
import forge.game.ability.AbilityKey;
import forge.game.card.Card;
import forge.game.keyword.KeywordInterface;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Owner, Dec 29 (a 311 s wait on turn 43 of the Sakashima and Rebbec game, 150 permanents): that board, rebuilt from the
 * diagnostics, with an AI opponent holding Final Fantasy Towns (lands with an adventure). Times one refresh of every
 * continuous effect, and one look through each hand for something to play, which every AI does after each trigger that
 * resolves. Prints a digest of the whole board and of the options found: a speed change must leave both alone.
 * Usage: ArtifactBoardProbe forgeGuiDir [maxMsPerLook]; -Dchimera.checkStatics=true checks the shortcuts as it goes.
 */
public final class ArtifactBoardProbe {
    static final String[] OURS = { "Ultron, Artificial Malevolence", "Iron Man, Bleeding Edge", "Rebbec, Architect of Ascension", "Mirror Box", "Ironheart, Clever Champion",
            "Cyberdrive Awakener", "The Seriema", "Unwinding Clock", "Data, Exploring Humanity", "Iron Spider, Stark Upgrade", "Mendicant Core, Guidelight" };
    static final String[] TOWNS = { "Ishgard, the Holy See", "Jidoor, Aristocratic Capital", "Midgar, City of Mako", "Lindblum, Industrial Regency", "Zanarkand, Ancient Metropolis",
            "Lightning Bolt", "Murderous Rider", "Counterspell" };

    public static void main(String[] args) throws Exception {
        LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        ArcanaForgeHost host = new ArcanaForgeHost(inbox::offer);
        ArcanaForgeHost.initForge(args[0], host);
        Map<String, Integer> deck = new LinkedHashMap<>(); deck.put("Plains", 60);
        new Thread(() -> { try { host.startGame(deck, deck); } catch (Exception e) { e.printStackTrace(); } }, "probe-start").start();
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(5);
        while (System.nanoTime() < deadline) {
            JSONObject m = inbox.poll(5, TimeUnit.SECONDS);
            if (m == null) continue;
            if (m.optString("type").equals("mulliganDecision")) { host.handle(new JSONObject().put("type", "keepHand")); continue; }
            if (m.optString("type").equals("stateUpdate") && m.optBoolean("interactive")) break;
        }
        Game game = host.gameForTest();
        double[] look = { -1 }, plan = { -1 }; boolean[] ok = { true };
        CountDownLatch done = new CountDownLatch(1);
        game.getAction().invoke(() -> { try {
            Player you = null, ai = null;
            for (Player q : game.getPlayers()) if (q.getController().isAI()) ai = q; else you = q;
            int copies = Integer.getInteger("copies", 5);
            // placed directly: "when this enters" triggers and choices don't matter here
            for (int k = 0; k < copies; k++) for (String n : OURS) place(game, you, forge.game.card.CardFactory.getCard(forge.model.FModel.getMagicDb().getCommonCards().getCard(n), you, game));
            for (int k = 0; k < 10; k++) place(game, you, forge.game.card.CardFactory.getCard(forge.model.FModel.getMagicDb().getCommonCards().getCard("Island"), you, game));
            var tokens = forge.model.FModel.getMagicDb().getAllTokens();
            for (int k = 0; k < Integer.getInteger("constructs", 64); k++) place(game, you, forge.game.card.CardFactory.getCard(tokens.getToken("c_0_0_a_construct_total_artifacts"), you, game));
            for (int k = 0; k < 13; k++) place(game, ai, forge.game.card.CardFactory.getCard(tokens.getToken("c_0_4_a_wall_defender"), ai, game));
            for (int k = 0; k < Integer.getInteger("birds", 20); k++) place(game, ai, forge.game.card.CardFactory.getCard(tokens.getToken("b_2_2_bird_flying"), ai, game));
            for (int k = 0; k < 8; k++) place(game, ai, forge.game.card.CardFactory.getCard(forge.model.FModel.getMagicDb().getCommonCards().getCard("Forest"), ai, game));
            for (String n : TOWNS) StackStaticsAudit.put(game, ai, n, ZoneType.Hand);
            game.getAction().checkStaticAbilities(false);
            String before = board(game);
            System.out.println("BOARD " + game.getCardsIn(ZoneType.Battlefield).size() + " permanents, digest " + Integer.toHexString(before.hashCode()) + ", e.g. "
                    + game.getCardsIn(ZoneType.Battlefield).stream().filter(c -> c.getName().equals("Data, Exploring Humanity") || c.getName().equals("Construct Token")).map(c -> c.getName() + " " + c.getNetPower() + "/" + c.getNetToughness()).distinct().toList());
            StringBuilder options = new StringBuilder();
            for (Player p : new Player[] { you, ai }) { List<String> o = new ArrayList<>();
                for (SpellAbility sa : forge.ai.ComputerUtilAbility.getSpellAbilities(p.getCardsIn(ZoneType.Hand), p)) o.add(sa.toString());
                java.util.Collections.sort(o); options.append(o); }
            System.out.println("OPTIONS digest " + Integer.toHexString(options.toString().hashCode()) + " · " + options);
            Thread game1 = Thread.currentThread(); Map<String, Integer> where = new TreeMap<>(); boolean[] on = { true };
            Thread sampler = new Thread(() -> { while (on[0]) { try { Thread.sleep(5); } catch (InterruptedException e) { return; }
                StackTraceElement[] st = game1.getStackTrace(); java.util.Set<String> seen = new java.util.HashSet<>();
                for (StackTraceElement e : st) { String m = e.getClassName().replaceAll(".*\\.", "") + "." + e.getMethodName(); if (seen.add(m)) where.merge(m, 1, Integer::sum); } where.merge("*", 1, Integer::sum); } });
            sampler.setDaemon(true); sampler.start();
            int rounds = Integer.getInteger("rounds", 5);
            for (int r = 0; r < 3; r++) game.getAction().checkStaticAbilities(false); // warm
            long t = System.nanoTime(); for (int r = 0; r < rounds; r++) game.getAction().checkStaticAbilities(false);
            System.out.printf("TIME one refresh of the continuous effects: %.0f ms%n", (System.nanoTime() - t) / 1e6 / rounds);
            if (Boolean.getBoolean("refreshOnly")) on[0] = false;   // profile the refresh alone
            for (Player p : new Player[] { you, ai }) {
                t = System.nanoTime(); for (int r = 0; r < rounds; r++) forge.ai.ComputerUtilAbility.getSpellAbilities(p.getCardsIn(ZoneType.Hand), p);
                double ms = (System.nanoTime() - t) / 1e6 / rounds; if (p == ai) look[0] = ms;
                System.out.printf("TIME one look through %s hand: %.0f ms%n", p == ai ? "the AI's" : "your", ms);
            }
            // the AI plans how it would block your next attack before many of its choices
            t = System.nanoTime(); int left = 0; for (int r = 0; r < rounds; r++) left = forge.ai.ComputerUtil.predictNextCombatsRemainingLife(ai, true, true, 0, null, List.of(you));
            plan[0] = (System.nanoTime() - t) / 1e6 / rounds;
            System.out.printf("TIME one combat plan by the AI: %.0f ms (it would be left at %d)%n", plan[0], left);
            on[0] = false;
            int all = where.getOrDefault("*", 1);
            where.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(Integer.getInteger("top", 45)).forEach(e -> System.out.printf("  %3d%% %s%n", e.getValue() * 100 / all, e.getKey()));
            game.getAction().checkStaticAbilities(false);
            if (!board(game).equals(before)) { ok[0] = false; System.out.println("FAIL: looking for a play changed the board"); }
        } catch (Throwable t) { ok[0] = false; t.printStackTrace(System.out); } finally { done.countDown(); } });
        done.await(20, TimeUnit.MINUTES);
        double max = args.length > 1 ? Double.parseDouble(args[1]) : Double.MAX_VALUE;
        boolean pass = ok[0] && look[0] >= 0 && look[0] <= max && plan[0] >= 0 && plan[0] <= 40 * max;
        System.out.println("ARTIFACT BOARD RESULT " + (pass ? "PASS" : "FAIL"));
        System.exit(pass ? 0 : 1);
    }

    private static void place(Game game, Player p, Card c) {
        c.setGameTimestamp(game.getNextTimestamp());
        p.getZone(ZoneType.Battlefield).add(c);
        c.setSickness(false);
    }

    /** Everything a continuous effect can set, for every permanent. */
    private static String board(Game game) {
        StringBuilder out = new StringBuilder();
        for (Card c : game.getCardsIn(ZoneType.Battlefield)) {
            List<String> kw = new ArrayList<>();
            for (KeywordInterface k : c.getKeywords()) kw.add(k.getOriginal());
            java.util.Collections.sort(kw);
            out.append(c.getName()).append(' ').append(c.getNetPower()).append('/').append(c.getNetToughness()).append(' ').append(c.getType()).append(' ').append(kw).append('\n');
        }
        return out.toString();
    }
}
