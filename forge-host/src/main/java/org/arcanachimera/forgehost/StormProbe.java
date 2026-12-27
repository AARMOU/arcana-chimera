package org.arcanachimera.forgehost;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Owner, Dec 9 (Build 154 diagnostics): the game froze in the owner's end step after ordering triggers with several
 * Ocelot Pride copies, Anointed Procession and Panharmonicon out (city's blessing, life gained this turn). This puts
 * that board on the human's side, passes into the end step, answers every prompt, and times how long Forge takes to
 * hand the game back. Prints a fingerprint of the resulting board so a faster Forge can be checked for the same result.
 * Args: forge-gui folder, Ocelot Prides, tokens that entered this turn, minutes.
 * -Dstorm.ai=true: the AI seat gets the same board instead (AI decides everything), and the human just passes.
 * The too-large warning (StormGuard): -Dstorm.choice / -Dstorm.choice2 answer the first / later ones with back, continue,
 * quiet (continue without further warnings; the default) or call.
 */
public final class StormProbe {
    public static void main(String[] args) throws Exception {
        forge.util.MyRandom.setRandom(new java.util.Random(Long.getLong("proof.seed", 1L)));
        int ocelots = Integer.parseInt(args[1]), entered = Integer.parseInt(args[2]);
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(Integer.parseInt(args[3]));
        boolean aiSide = Boolean.getBoolean("storm.ai");
        LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        ArcanaForgeHost host = new ArcanaForgeHost(inbox::offer);
        host.aiStrength = ArcanaForgeHost.AiStrength.valueOf(System.getProperty("chimera.ai", "MAX"));
        ArcanaForgeHost.initForge(args[0], host);
        Map<String, Integer> you = new LinkedHashMap<>(); you.put("Plains", 60);
        Map<String, Integer> ai = new LinkedHashMap<>(); ai.put("Plains", 60);
        new Thread(() -> { try { host.startGame(you, ai, Integer.getInteger("storm.ais", 1)); } catch (Exception e) { e.printStackTrace(); } }, "storm-start").start();
        if (Integer.getInteger("storm.census", 0) > 0) census(host, Integer.getInteger("storm.census"));   // dev: who holds the cards
        if (System.getProperty("storm.sample") != null) sampler(System.getProperty("storm.sample"));   // dev: where the game thread spends time
        boolean seeded = false;
        long sent = 0, worst = 0, sinceSeed = 0;
        int seedTurn = -1, prompts = 0, notes = 0, warnings = 0;
        String end = "time limit";
        while (System.nanoTime() < deadline) {
            JSONObject m = inbox.poll(5, TimeUnit.SECONDS);
            if (m == null) continue;
            String type = m.optString("type");
            if (type.equals("gameOver")) { end = "game over: " + m; break; }
            if (type.equals("error")) {
                notes++; System.out.println("STORM " + m.optString("code") + ": " + m.optString("message"));
                // storm.crash: the host must end the game at once, saying what failed
                if (m.optString("code").equals("FORGE_HOST")) { end = "forge error: " + m.optString("message"); break; }
                continue;
            }
            if (type.equals("mulliganDecision")) { host.handle(new JSONObject().put("type", "keepHand")); continue; }
            if (!type.equals("stateUpdate") || !m.optBoolean("interactive")) continue;
            long waited = sent == 0 ? 0 : TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - sent);
            JSONObject s = m.getJSONObject("state");
            int turn = s.optInt("turnNumber");
            boolean mine = s.optString("activePlayerId").equals(ArcanaForgeHost.HUMAN_ID);
            if (seeded) {
                sinceSeed += waited; worst = Math.max(worst, waited);
                System.out.println("STORM turn " + turn + " " + s.optString("currentStep") + " · waited " + waited + " ms"
                        + (m.has("engineTimingsMs") ? " · stages " + m.getJSONObject("engineTimingsMs") : ""));
                boolean done = aiSide || Boolean.getBoolean("storm.fullRound") ? (mine && turn > seedTurn + 1) : (!mine || turn > seedTurn);   // dev: fullRound = also the AI's turn
                if (done) { end = "storm resolved"; break; }
            }
            if (!seeded && turn >= 3 && s.optString("currentStep").contains("MAIN") && (aiSide ? !mine : mine)) {
                seeded = true; seedTurn = turn;
                seed(host.gameForTest(), aiSide ? ArcanaForgeHost.AI_ID : ArcanaForgeHost.HUMAN_ID, ocelots, entered);
                if (Boolean.getBoolean("storm.crash")) { // owner, Dec 12: an error inside Forge's game loop, on its own thread
                    host.gameForTest().getAction().invoke(() -> { throw new IllegalStateException("StormProbe test crash"); });
                }
            }
            JSONObject decision = m.optJSONObject("pendingDecision"), send;
            if (decision != null && decision.optBoolean("chimeraStormWarning")) {
                warnings++;
                String want = warnings == 1 ? System.getProperty("storm.choice", "quiet") : System.getProperty("storm.choice2", "quiet");
                JSONArray opts = decision.getJSONArray("options");
                int pick = -1;
                for (int i = 0; i < opts.length(); i++) {
                    String o = opts.getString(i).toLowerCase(java.util.Locale.ROOT);
                    if (want.equals("back") && o.startsWith("go back") || want.equals("call") && o.startsWith("call")
                            || want.equals("continue") && o.contains("continue anyway:") || want.equals("quiet") && o.contains("don't warn")) pick = i;
                }
                System.out.println("STORM WARNING " + warnings + ": " + decision.optString("prompt") + " " + opts + " -> " + want + " (" + pick + ")");
                host.handle(new JSONObject().put("type", "submitAction").put("action", new JSONObject().put("type", "SubmitDecision")
                        .put("playerId", ArcanaForgeHost.HUMAN_ID).put("response", new JSONObject().put("decisionId", decision.optString("id")).put("type", "OptionChosenResponse").put("optionIndex", pick))));
                sent = System.nanoTime();
                continue;
            }
            if (decision != null) {
                prompts++;
                send = new JSONObject().put("type", "SubmitDecision").put("playerId", ArcanaForgeHost.HUMAN_ID).put("response", OneTurnProof.answer(decision));
            } else {
                JSONArray legal = m.getJSONArray("legalActions");
                JSONObject attack = OneTurnProof.find(legal, "DeclareAttackers"), block = OneTurnProof.find(legal, "DeclareBlockers");
                JSONObject pass = OneTurnProof.find(legal, "PassPriority");
                if (attack != null || block != null) {
                    send = new JSONObject((attack != null ? attack : block).getJSONObject("action").toString());
                    if (attack != null) send.put("attackers", Boolean.getBoolean("storm.attack") ? everyone(attack) : new JSONObject());
                } else if (pass != null) send = pass.getJSONObject("action");
                else send = legal.getJSONObject(0).getJSONObject("action");
            }
            host.handle(new JSONObject().put("type", "submitAction").put("action", send));
            sent = System.nanoTime();
        }
        Game g = host.gameForTest();
        CountDownLatch latch = new CountDownLatch(1);
        String[] fp = new String[1];
        if (g != null) g.getAction().invoke(() -> { try { fp[0] = fingerprint(g); } finally { latch.countDown(); } });
        latch.await(60, TimeUnit.SECONDS);
        System.gc(); Thread.sleep(300); System.gc();
        Runtime rt = Runtime.getRuntime();
        System.out.println("STORM HEAP " + (rt.totalMemory() - rt.freeMemory()) / 1048576 + " MB after GC");
        if (System.getProperty("storm.hist") != null) {
            Object h = java.lang.management.ManagementFactory.getPlatformMBeanServer().invoke(
                    new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram",
                    new Object[] { new String[0] }, new String[] { String[].class.getName() });
            java.nio.file.Files.writeString(java.nio.file.Path.of(System.getProperty("storm.hist")), String.valueOf(h));
        }
        System.out.println("STORM RESULT " + end + " · after seed " + sinceSeed + " ms · longest wait " + worst + " ms · prompts " + prompts);
        System.out.println("STORM BOARD " + fp[0]);
        try {   // dev: what the stacks prototype did, when it is on the class path
            Class<?> k = Class.forName("forge.game.ChimeraStacks");
            System.out.println("STACKS joined " + k.getField("joined").get(null) + " made " + k.getField("made").get(null) + " unmade " + k.getField("unmade").get(null) + " combined " + Class.forName("forge.game.trigger.TriggerBatching").getField("combined").get(null));
            ((Map<?, ?>) k.getField("MATERIALIZED").get(null)).forEach((x, y) -> System.out.println("STACKS unpacked " + y + "x by " + x));
            System.out.println("STACKS summary " + k.getMethod("summary", Game.class).invoke(null, g));
            ((Map<?, ?>) k.getField("NOT_PLAIN").get(null)).forEach((x, y) -> System.out.println("STACKS not plain " + y + "x: " + x));
            try { System.out.println("STACKS restack skipped " + k.getField("RESTACK_SKIPPED").get(null) + " restacked " + k.getField("restacked").get(null)); } catch (ReflectiveOperationException e) { }
        } catch (Throwable ignored) { }
        // what the proof expects (forge_host_proof.sh): the board, how many warnings, how the game ended
        List<String> fails = new ArrayList<>();
        String wantBoard = System.getProperty("storm.expect"), wantEnd = System.getProperty("storm.expectEnd");
        Integer wantWarnings = Integer.getInteger("storm.expectWarnings");
        if (wantBoard != null && (fp[0] == null || !fp[0].contains(wantBoard))) fails.add("board without " + wantBoard);
        if (wantBoard != null && !end.equals("storm resolved")) fails.add("the storm did not resolve (" + end + ")");
        if (wantWarnings != null && warnings != wantWarnings) fails.add(warnings + " warning(s), expected " + wantWarnings);
        if (wantEnd != null && !end.contains(wantEnd)) fails.add("ended '" + end.substring(0, Math.min(200, end.length())) + "', expected " + wantEnd);
        System.out.println("STORM CHECK " + (fails.isEmpty() ? "PASS" : "FAIL: " + String.join("; ", fails)));
        System.exit(fails.isEmpty() ? 0 : 1);
    }

    /** Dev only: when the battlefield passes n permanents, count every Card object reachable from the game by the path that reaches it first. */
    static void census(ArcanaForgeHost host, int n) {
        Thread t = new Thread(() -> {
            try {
                while (true) {
                    Thread.sleep(200);
                    Game g = host.gameForTest();
                    if (g == null) continue;
                    int bf = 0;
                    for (Player p : g.getPlayers()) bf += p.getZone(ZoneType.Battlefield).size();
                    if (bf < n) continue;
                    java.util.IdentityHashMap<Object, String> seen = new java.util.IdentityHashMap<>();
                    java.util.ArrayDeque<Object> q = new java.util.ArrayDeque<>();
                    for (Player p : g.getPlayers()) for (ZoneType z : ZoneType.values()) {
                        forge.game.zone.Zone zz = p.getZone(z);
                        if (zz == null) continue;
                        for (Card c : zz.getCards(false)) if (!seen.containsKey(c)) { seen.put(c, "zone " + z); q.add(c); }
                    }
                    int live = q.size();
                    while (!q.isEmpty()) { Object c = q.poll(); seen.put(c, seen.get(c)); }   // live cards: not walked, so what they hold is not counted
                    seen.put(g, "Game"); q.add(g);
                    Map<String, Integer> cards = new java.util.TreeMap<>();
                    Map<String, Long> strings = new java.util.TreeMap<>();
                    int cardCount = 0;
                    while (!q.isEmpty()) {
                        Object o = q.poll();
                        String path = seen.get(o);
                        Class<?> k = o.getClass();
                        java.util.List<Object[]> kids = new java.util.ArrayList<>();
                        if (k.isArray()) {
                            if (!k.getComponentType().isPrimitive()) for (Object x : (Object[]) o) if (x != null) kids.add(new Object[] { x, null });
                        } else for (Class<?> c = k; c != null && c != Object.class; c = c.getSuperclass())
                            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                                if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                                try { f.setAccessible(true); Object v = f.get(o); if (v != null) kids.add(new Object[] { v, c.getSimpleName() + "." + f.getName() }); } catch (Throwable e) { }
                            }
                        for (Object[] kv : kids) {
                            Object v = kv[0];
                            if (seen.containsKey(v) || v instanceof Class || v instanceof Thread || v instanceof ClassLoader) continue;
                            String np = kv[1] == null ? path : path.split(" > ").length < 4 ? path + " > " + kv[1] : path;
                            seen.put(v, np);
                            if (v instanceof Card) { cardCount++; cards.merge(np, 1, Integer::sum); }
                            if (v instanceof String str) { strings.merge(np, (long) str.length(), Long::sum); continue; }
                            q.add(v);
                        }
                    }
                    System.out.println("STORM CENSUS at " + bf + " permanents: " + live + " cards in zones, " + cardCount + " other Card objects reachable");
                    cards.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(25)
                            .forEach(e -> System.out.println("STORM CENSUS cards " + e.getValue() + " " + e.getKey()));
                    strings.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue())).limit(15)
                            .forEach(e -> System.out.println("STORM CENSUS chars " + e.getValue() + " " + e.getKey()));
                    return;
                }
            } catch (Throwable e) { System.out.println("STORM CENSUS failed " + e); }
        }, "storm-census");
        t.setDaemon(true);
        t.start();
    }

    /** Dev only: every 5 ms, the game thread's whole stack, written as one line per sample (outermost first). */
    static void sampler(String file) {
        Thread t = new Thread(() -> {
            try (java.io.PrintWriter w = new java.io.PrintWriter(new java.io.FileWriter(file))) {
                while (true) {
                    Thread.sleep(5);
                    for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
                        if (!e.getKey().getName().startsWith("Game-") || e.getKey().getState() != Thread.State.RUNNABLE) continue;
                        StackTraceElement[] st = e.getValue();
                        StringBuilder b = new StringBuilder();
                        for (int i = st.length - 1; i >= 0; i--) {
                            String c = st[i].getClassName();
                            b.append(c.substring(c.lastIndexOf('.') + 1)).append('.').append(st[i].getMethodName()).append(';');
                        }
                        w.println(b);
                    }
                    w.flush();
                }
            } catch (Exception ignored) { }
        }, "storm-sampler");
        t.setDaemon(true);
        t.start();
    }

    /** storm.attack: every creature that can attack does (owner, Dec 26: 17 Slivers, 66 s), all at the first opponent it may. */
    private static JSONObject everyone(JSONObject attack) throws Exception {
        JSONObject out = new JSONObject();
        JSONArray who = attack.getJSONArray("validAttackers");
        for (int i = 0; i < who.length(); i++) out.put(who.getString(i), attack.getJSONObject("attackTargetsByAttacker").getJSONArray(who.getString(i)).getString(0));
        System.out.println("STORM attacks with " + out.length());
        return out;
    }

    static void seed(Game game, String who, int ocelots, int entered) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        game.getAction().invoke(() -> { try {
            Player p = null;
            for (Player q : game.getPlayers()) if ((who.equals(ArcanaForgeHost.HUMAN_ID)) == !q.getController().isAI()) p = q;
            for (int i = 0; i < ocelots; i++) put(game, p, "Ocelot Pride");
            put(game, p, "Anointed Procession");
            put(game, p, "Panharmonicon");
            if (Integer.getInteger("storm.aiLife") != null) for (Player o : game.getPlayers()) if (o != p) o.setLife(Integer.getInteger("storm.aiLife"), null);   // dev
            for (String extra : System.getProperty("storm.extra", "").split(";")) if (!extra.isBlank()) { String[] nm = extra.trim().split("\\*"); for (int k = 0; k < (nm.length > 1 ? Integer.parseInt(nm[1]) : 1); k++) put(game, p, nm[0]); }   // dev: "Name" or "Name*N"
            for (int i = 0; i < 8; i++) put(game, p, "Plains");
            for (Player o : game.getPlayers()) if (o != p)   // cards for the other side, "Name*N;..." (an AI army that might attack)
                for (String x : System.getProperty("storm.aiExtra", "").split(";")) if (!x.isBlank()) {
                    String[] nm = x.trim().split("\\*");
                    for (int k = 0; k < (nm.length > 1 ? Integer.parseInt(nm[1]) : 1); k++) put(game, o, nm[0]);
                }
            // storm.tokens: tokens already in play, "script*N;..." (owner, Dec 11: a Rocco board of Treasures and Food)
            for (String x : System.getProperty("storm.tokens", "").split(";")) if (!x.isBlank()) {
                String[] nm = x.trim().split("\\*");
                forge.item.PaperToken pt = forge.model.FModel.getMagicDb().getAllTokens().getToken(nm[0]);
                for (int k = 0; k < (nm.length > 1 ? Integer.parseInt(nm[1]) : 1); k++) {
                    Card t = forge.game.card.CardFactory.getCard(pt, p, game);
                    t.setGameTimestamp(game.getNextTimestamp());
                    game.getAction().moveTo(ZoneType.Battlefield, t, null, forge.game.ability.AbilityKey.newMap());
                    t.setSickness(false);
                }
            }
            forge.item.PaperToken cat = forge.model.FModel.getMagicDb().getAllTokens().getToken("w_1_1_cat");
            for (int i = 0; i < entered; i++) {
                Card t = forge.game.card.CardFactory.getCard(cat, p, game);
                t.setGameTimestamp(game.getNextTimestamp());
                game.getAction().moveTo(ZoneType.Battlefield, t, null, forge.game.ability.AbilityKey.newMap());
            }
            if (Boolean.getBoolean("storm.undoOff")) {
                forge.model.FModel.getPreferences().setPref(forge.localinstance.properties.ForgePreferences.FPref.UI_UNDO_MODE, "Off");
                game.getUndoManager().setMode(forge.game.undo.UndoManager.Mode.OFF);
            }
            p.gainLife(1, null, null);
            game.getAction().checkStateEffects(true);
            System.out.println("STORM seeded " + p.getName() + ": " + ocelots + " Ocelot Pride, " + entered + " tokens entered this turn, blessing " + p.hasBlessing());
        } finally { done.countDown(); } });
        done.await();
    }

    static void put(Game game, Player p, String name) {
        Card c = forge.game.card.CardFactory.getCard(forge.model.FModel.getMagicDb().getCommonCards().getCard(name), p, game);
        game.getAction().moveTo(ZoneType.Battlefield, c, null, forge.game.ability.AbilityKey.newMap());
        c.setSickness(false);
    }

    /** Per player: life, and battlefield counts by name/token/tapped; the same game must give the same line. */
    static String fingerprint(Game game) {
        StringBuilder b = new StringBuilder();
        for (Player p : game.getRegisteredPlayers()) {
            Map<String, Integer> n = new java.util.TreeMap<>();
            for (Card c : p.getCardsIn(ZoneType.Battlefield)) n.merge(c.getName() + (c.isToken() ? "*" : "") + (c.isTapped() ? "T" : ""), c.getChimeraStackCount(), Integer::sum);   // a stack counts every token in it
            b.append(p.getName()).append(" life ").append(p.getLife()).append(" ").append(n).append(" permanents ").append(p.getZone(ZoneType.Battlefield).size()).append(" gy ").append(p.getCardsIn(ZoneType.Graveyard).size()).append(" | ");
        }
        return b.toString();
    }
}
