package org.arcanachimera.forgehost;

import forge.game.Game;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Owner, Dec 6 (Build 150 candidate): a 10,000-card Whtz game against Animar, Hazel Squirrels and Ayula Bears had AI
 * turns of 66 s and 234 s once Hazel's Squirrel tokens filled the board. This plays that table (the app's own decks),
 * times every wait for the AIs, counts the permanents, and samples what Forge's game thread is doing while it takes
 * long. Args: assets dir, commander-decks.json, last turn, minutes.
 */
public final class TokenBoardProbe {
    static final Map<String, Integer> SAMPLES = new HashMap<>();
    static volatile boolean sampling;
    static int samples;
    static final int SEED = Integer.getInteger("chimera.seedTokens", 0), SEED_TURN = Integer.getInteger("chimera.seedTurn", 12);
    static boolean seeded;
    static final int BENCH = Integer.getInteger("chimera.bench", 20);

    /** Puts the table into the shape of the owner's game: Hazel out with a wide Squirrel board, the others with some tokens. */
    static void seed(Game game) throws InterruptedException {
        for (int quiet = 0; quiet < 10; ) {   // the game thread must be parked waiting for the human first
            Thread.sleep(100);
            boolean busy = false;
            for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet())
                if (e.getKey().getName().startsWith("Game") && e.getKey().getState() == Thread.State.RUNNABLE) busy = true;
            quiet = busy ? 0 : quiet + 1;
        }
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        game.getAction().invoke(() -> { try {
            forge.token.TokenDb tokens = forge.model.FModel.getMagicDb().getAllTokens();
            for (forge.game.player.Player p : game.getPlayers()) {
                String name = p.getName();
                if (name.contains("Hazel")) {
                    boolean out = false;
                    for (forge.game.card.Card c : p.getCardsIn(forge.game.zone.ZoneType.Battlefield)) out |= c.getName().equals("Hazel of the Rootbloom");
                    if (!out) {
                        forge.game.card.Card h = forge.game.card.CardFactory.getCard(forge.model.FModel.getMagicDb().getCommonCards().getCard("Hazel of the Rootbloom"), p, game);
                        game.getAction().moveTo(forge.game.zone.ZoneType.Battlefield, h, null, forge.game.ability.AbilityKey.newMap());
                        h.setSickness(false);
                    }
                    add(game, p, tokens.getToken("g_1_1_squirrel"), SEED);
                } else if (name.contains("Ayula")) add(game, p, tokens.getToken("g_2_2_bear"), SEED / 4);
                else if (name.contains("Animar")) add(game, p, tokens.getToken("g_1_1_squirrel"), SEED / 6);
                else {
                    add(game, p, tokens.getToken("w_4_4_angel_flying"), 2);
                    if (Boolean.getBoolean("chimera.tutor")) {
                        for (int i = 0; i < 3; i++) {
                            forge.game.card.Card c = forge.game.card.CardFactory.getCard(forge.model.FModel.getMagicDb().getCommonCards().getCard("Demonic Tutor"), p, game);
                            game.getAction().moveTo(forge.game.zone.ZoneType.Hand, c, null, forge.game.ability.AbilityKey.newMap());
                        }
                        for (int i = 0; i < 6; i++) {
                            forge.game.card.Card c = forge.game.card.CardFactory.getCard(forge.model.FModel.getMagicDb().getCommonCards().getCard("Swamp"), p, game);
                            game.getAction().moveTo(forge.game.zone.ZoneType.Battlefield, c, null, forge.game.ability.AbilityKey.newMap());
                        }
                    }
                }
            }
            System.out.println("TOKENS seeded " + SEED + " Squirrels for Hazel");
            if (Boolean.getBoolean("chimera.aiWhtz")) {
                for (forge.game.player.Player p : game.getPlayers()) {
                    if (!p.getName().contains("AI Whtz")) continue;
                    System.gc(); Runtime r = Runtime.getRuntime();
                    long before = (r.totalMemory() - r.freeMemory()) >> 20; int wakes = forge.game.card.CardFactory.chimeraWakes();
                    long t0 = System.nanoTime();
                    p.loseConditionMet(forge.game.player.GameLossReason.LifeReachedZero, null);
                    game.getAction().checkStateEffects(true);
                    long ms = (System.nanoTime() - t0) / 1_000_000;
                    System.gc(); long after = (r.totalMemory() - r.freeMemory()) >> 20;
                    System.out.println("TOKENS whtz left the game in " + ms + " ms · cards loaded " + (forge.game.card.CardFactory.chimeraWakes() - wakes) + " · heap " + before + " -> " + after + " MB · players left " + game.getPlayers().size() + " · lost " + p.hasLost());
                }
            }
            for (forge.game.player.Player p : game.getPlayers()) {
                int dormant = 0, awake = 0, withRe = 0, withStatic = 0;
                for (forge.game.card.Card c : p.getCardsIn(forge.game.zone.ZoneType.Library)) {
                    if (c.isChimeraDormant()) { dormant++; continue; }
                    awake++;
                    if (!c.getReplacementEffects().isEmpty()) withRe++;
                    if (!c.getStaticAbilities().isEmpty()) withStatic++;
                }
                if (p.getName().contains("Hazel")) {
                    forge.game.card.Card t = null;
                    for (forge.game.card.Card c : p.getCardsIn(forge.game.zone.ZoneType.Battlefield)) if (c.isToken()) t = c;
                    long t0 = System.nanoTime();
                    for (int i = 0; i < 300; i++) t.canTap();
                    long t1 = System.nanoTime();
                    for (int i = 0; i < BENCH; i++) game.getAction().checkStateEffects(true);
                    long t2 = System.nanoTime();
                    System.out.println(String.format("TOKENS bench: one tap check %.2f ms, one state-based check %.1f ms", (t1 - t0) / 300e6, (t2 - t1) / (BENCH * 1e6)));
                }
                for (forge.game.card.Card c : p.getCardsIn(forge.game.zone.ZoneType.Library)) {
                    if (!c.isChimeraDormant()) continue;
                    StringBuilder why = new StringBuilder("TOKENS dormant check " + c.getName() + ":");
                    for (String f : new String[] { "changedCardKeywordsByText", "changedCardKeywordsByWord", "changedCardKeywords" }) {
                        try { java.lang.reflect.Field fl = forge.game.card.Card.class.getDeclaredField(f); fl.setAccessible(true); Object v = fl.get(c);
                            why.append(" ").append(f).append("=").append(v.getClass().getMethod("isEmpty").invoke(v)); } catch (Exception e) { why.append(" ").append(f).append("?").append(e); }
                    }
                    why.append(" land=").append(c.getCurrentState().getLandTraitChanges().isEmpty()).append(" cant=").append(c.getCantHaveKeyword().isEmpty()).append(" stillDormant=").append(c.isChimeraDormant());
                    System.out.println(why);
                    break;
                }
                System.out.println("TOKENS library " + p.getName() + ": dormant " + dormant + ", awake " + awake + " (" + withRe + " with replacement effects, " + withStatic + " with statics)");
            }
        } finally { done.countDown(); } });
        done.await();
    }

    static void add(Game game, forge.game.player.Player p, forge.item.PaperToken t, int n) {
        for (int i = 0; i < n; i++) {
            forge.game.card.Card token = forge.game.card.CardFactory.getCard(t, p, game);
            token.setGameTimestamp(game.getNextTimestamp());
            game.getAction().moveTo(forge.game.zone.ZoneType.Battlefield, token, null, forge.game.ability.AbilityKey.newMap());
            token.setSickness(false);
        }
    }

    public static void main(String[] args) throws Exception {
        String assetsDir = args[0];
        JSONArray decks = new JSONArray(Files.readString(Path.of(args[1])));
        int lastTurn = Integer.parseInt(args[2]);
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(Integer.parseInt(args[3]));
        ArcanaForgeHost.lazyCards = true;
        List<ArcanaForgeHost.Seat> seats = new ArrayList<>();
        int size = Integer.getInteger("chimera.whtzSize", 9999);
        List<String> whtz = new ArrayList<>(BigDeckMemoryProbe.realNames(assetsDir, Math.min(6000, size * 6 / 10)));
        String[] basics = { "Plains", "Island", "Swamp", "Mountain", "Forest" };
        for (int i = 0; whtz.size() < size; i++) whtz.add(basics[i % 5]);
        seats.add(new ArcanaForgeHost.Seat("Human", whtz, "Whtz, the Bibliophile"));
        if (Boolean.getBoolean("chimera.aiWhtz")) {   // owner, Dec 7: an AI seat plays the 10,000-card Whtz deck
            seats.set(0, new ArcanaForgeHost.Seat("Human", new ArrayList<>(BigDeckMemoryProbe.realNames(assetsDir, 60).subList(0, 60)) {{ while (size() < 99) add("Plains"); }}, "Whtz, the Bibliophile"));
            seats.add(new ArcanaForgeHost.Seat("AI Whtz", whtz, "Whtz, the Bibliophile"));
        }
        for (String want : Boolean.getBoolean("chimera.aiWhtz") ? new String[] { "Animar (EDHREC average)", "Hazel Squirrels" } : new String[] { "Animar (EDHREC average)", "Hazel Squirrels", "Ayula Bears" }) {
            for (int i = 0; i < decks.length(); i++) {
                JSONObject d = decks.getJSONObject(i);
                if (!d.getString("name").equals(want)) continue;
                List<String> deck = new ArrayList<>();
                JSONObject cards = d.getJSONObject("cards");
                for (String k : cards.keySet()) if (!k.equals(d.getString("commander"))) for (int n = 0; n < cards.getInt(k); n++) deck.add(k);
                seats.add(new ArcanaForgeHost.Seat("AI " + d.getString("commander"), deck, d.getString("commander")));
            }
        }
        LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        ArcanaForgeHost host = new ArcanaForgeHost(inbox::offer);
        host.aiStrength = ArcanaForgeHost.AiStrength.valueOf(System.getProperty("chimera.ai", "LITE"));
        ArcanaForgeHost.initForge(assetsDir, host);
        host.prepare(seats, () -> assetsDir);
        host.handle(new JSONObject().put("type", "createQuickGameLobby"));
        Thread sampler = new Thread(TokenBoardProbe::sample, "probe-sampler");
        sampler.setDaemon(true);
        sampler.start();
        long lastSent = System.nanoTime();
        int castTurn = -1, lastTurnSeen = -1;
        long worst = 0, afterSeed = 0; int turnsAfterSeed = 0;
        String end = "time limit";
        while (System.nanoTime() < deadline) {
            JSONObject m = inbox.poll(5, TimeUnit.SECONDS);
            if (m == null) continue;
            String type = m.optString("type");
            if (type.equals("gameOver")) { end = "game over"; break; }
            if (type.equals("mulliganDecision")) { host.handle(new JSONObject().put("type", "keepHand")); continue; }
            if (!type.equals("stateUpdate") || !m.optBoolean("interactive")) continue;
            sampling = false;
            long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastSent);
            worst = Math.max(worst, waited);
            JSONObject s = m.getJSONObject("state");
            int turn = s.optInt("turnNumber");
            if (seeded) { afterSeed += waited; if (turn != lastTurnSeen) turnsAfterSeed++; }
            if (turn != lastTurnSeen && Boolean.getBoolean("chimera.memTrace")) {
                System.gc(); Thread.sleep(200); System.gc();
                Runtime r = Runtime.getRuntime();
                Game gg = host.gameForTest();
                if (Boolean.getBoolean("chimera.undoOff") && gg != null && gg.getUndoManager().mode() != forge.game.undo.UndoManager.Mode.OFF) gg.getUndoManager().setMode(forge.game.undo.UndoManager.Mode.OFF);
                String extra = "";
                if (gg != null) {
                    try {
                        java.lang.reflect.Field f = forge.game.undo.UndoManager.class.getDeclaredField("recorder"); f.setAccessible(true);
                        forge.game.undo.GameMemento.Recorder rec = (forge.game.undo.GameMemento.Recorder) f.get(gg.getUndoManager());
                        extra = " · undo registry ~" + rec.liveBytes() / 1048576 + " MB · log entries " + gg.getGameLog().size();
                    } catch (Exception e) { extra = " · " + e; }
                }
                if (turn == 8 || turn == 34) {
                    try {
                        Object h = java.lang.management.ManagementFactory.getPlatformMBeanServer().invoke(
                                new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram",
                                new Object[] { new String[0] }, new String[] { String[].class.getName() });
                        Files.writeString(Path.of("/tmp/tbp/hist" + turn + ".txt"), String.valueOf(h));
                    } catch (Exception e) { System.out.println("TOKENS hist failed " + e); }
                }
                System.out.println("TOKENS mem turn " + turn + ": " + (r.totalMemory() - r.freeMemory()) / 1048576 + " MB after GC, cards loaded " + forge.game.card.CardFactory.chimeraWakes() + extra);
            }
            if (waited > 3000 || turn != lastTurnSeen) {
                System.out.println("TOKENS turn " + turn + " " + s.optString("currentStep") + " · waited " + waited + " ms · permanents " + permanents(s)
                        + (m.has("engineTimingsMs") ? " · gc " + m.getJSONObject("engineTimingsMs").optLong("gcMs") + " ms" : ""));
            }
            lastTurnSeen = turn;
            if (turn > lastTurn) { end = "turn " + turn; break; }
            boolean mine = s.optString("activePlayerId").equals(ArcanaForgeHost.HUMAN_ID);
            if (mine && !seeded && turn >= SEED_TURN && SEED > 0) { seeded = true; seed(host.gameForTest()); Thread.sleep(2000); }
            JSONObject decision = m.optJSONObject("pendingDecision"), send;
            if (decision != null) {
                send = new JSONObject().put("type", "SubmitDecision").put("playerId", ArcanaForgeHost.HUMAN_ID).put("response", OneTurnProof.answer(decision));
            } else {
                JSONArray legal = m.getJSONArray("legalActions");
                JSONObject land = OneTurnProof.find(legal, "PlayLand"), cast = OneTurnProof.find(legal, "CastSpell");
                JSONObject attack = OneTurnProof.find(legal, "DeclareAttackers"), block = OneTurnProof.find(legal, "DeclareBlockers");
                JSONObject pass = OneTurnProof.find(legal, "PassPriority");
                JSONObject tutor = null;
                for (int i = 0; i < legal.length(); i++) if (legal.getJSONObject(i).toString().contains("Demonic Tutor")) tutor = legal.getJSONObject(i);
                if (mine && tutor != null && Boolean.getBoolean("chimera.tutor")) {
                    System.gc(); Thread.sleep(200); System.gc();
                    Runtime r = Runtime.getRuntime();
                    System.out.println("TOKENS before tutor: " + (r.totalMemory() - r.freeMemory()) / 1048576 + " MB after GC, cards loaded " + forge.game.card.CardFactory.chimeraWakes());
                    send = tutor.getJSONObject("action");
                } else if (mine && land != null) send = land.getJSONObject("action");
                else if (mine && cast != null && castTurn != turn) { castTurn = turn; send = cast.getJSONObject("action"); }
                else if (attack != null || block != null) {
                    send = new JSONObject((attack != null ? attack : block).getJSONObject("action").toString());
                    if (attack != null) send.put("attackers", new JSONObject());
                } else if (pass != null) send = pass.getJSONObject("action");
                else send = legal.getJSONObject(0).getJSONObject("action");
            }
            host.handle(new JSONObject().put("type", "submitAction").put("action", send));
            lastSent = System.nanoTime();
            sampling = true;
        }
        sampling = false;
        System.out.println("TOKENS RESULT " + end + " · longest wait " + worst + " ms · game thread samples " + samples);
        List<Map.Entry<String, Integer>> top = new ArrayList<>(SAMPLES.entrySet());
        top.sort((a, b) -> b.getValue() - a.getValue());
        for (int i = 0; i < Math.min(60, top.size()); i++)
            System.out.println(String.format("TOKENS incl %5.1f%%  %s", 100.0 * top.get(i).getValue() / Math.max(1, samples), top.get(i).getKey()));
        System.exit(0);
    }

    private static String permanents(JSONObject s) {
        Map<String, Integer> per = new java.util.TreeMap<>();
        int tokens = 0;
        JSONObject cards = s.getJSONObject("cards");
        for (String k : cards.keySet()) {
            JSONObject c = cards.getJSONObject(k);
            if (!c.getJSONObject("zone").optString("zoneType").equals("Battlefield")) continue;
            per.merge(c.optString("controllerId"), 1, Integer::sum);
            if (c.optBoolean("isToken")) tokens++;
        }
        return per.values() + " (" + tokens + " tokens)";
    }

    /** Every 100 ms while an AI is thinking: which Forge methods are on the game thread's stack (counted once each). */
    private static void sample() {
        while (true) {
            try { Thread.sleep(100); } catch (InterruptedException e) { return; }
            if (!sampling) continue;
            for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
                if (!e.getKey().getName().startsWith("Game")) continue;
                if (e.getValue().length == 0 || e.getKey().getState() == Thread.State.WAITING) continue;
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (StackTraceElement f : e.getValue()) {
                    String n = f.getClassName() + "." + f.getMethodName();
                    if ((n.startsWith("forge.") || n.startsWith("org.arcanachimera")) && seen.add(n)) SAMPLES.merge(n, 1, Integer::sum);
                }
                samples++;
            }
        }
    }
}
