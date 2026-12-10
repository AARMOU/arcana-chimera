package org.arcanachimera.forgehost;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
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
        ArcanaForgeHost host = new ArcanaForgeHost(m -> {
            String ms = System.getProperty("storm.big") == null ? "" : m.toString();
            if (ms.length() > 200_000) {   // dev: what makes a message big
                try {
                    JSONObject o = m;
                    StringBuilder sb = new StringBuilder("STORM BIG " + ms.length() + " " + o.optString("type") + ":");
                    sizes(o, "", sb, 0);
                    System.out.println(sb);
                } catch (Exception e) { System.out.println("STORM BIG " + ms.length()); }
            }
            inbox.offer(m);
        });
        host.aiStrength = ArcanaForgeHost.AiStrength.valueOf(System.getProperty("chimera.ai", "MAX"));
        ArcanaForgeHost.initForge(args[0], host);
        Map<String, Integer> you = new LinkedHashMap<>(); you.put("Plains", 60);
        Map<String, Integer> ai = new LinkedHashMap<>(); ai.put("Plains", 60);
        new Thread(() -> { try { host.startGame(you, ai); } catch (Exception e) { e.printStackTrace(); } }, "storm-start").start();
        boolean seeded = false;
        long sent = 0, worst = 0, sinceSeed = 0;
        int seedTurn = -1, prompts = 0, notes = 0, warnings = 0;
        String end = "time limit";
        while (System.nanoTime() < deadline) {
            JSONObject m = inbox.poll(5, TimeUnit.SECONDS);
            if (m == null) continue;
            String type = m.optString("type");
            if (type.equals("gameOver")) { end = "game over: " + m; break; }
            if (type.equals("error")) { notes++; System.out.println("STORM " + m.optString("code") + ": " + m.optString("message")); continue; }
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
                boolean done = aiSide ? (mine && turn > seedTurn + 1) : (!mine || turn > seedTurn);
                if (done) { end = "storm resolved"; break; }
            }
            if (!seeded && turn >= 3 && s.optString("currentStep").contains("MAIN") && (aiSide ? !mine : mine)) {
                seeded = true; seedTurn = turn;
                seed(host.gameForTest(), aiSide ? ArcanaForgeHost.AI_ID : ArcanaForgeHost.HUMAN_ID, ocelots, entered);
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
                    if (attack != null) send.put("attackers", new JSONObject());
                } else if (pass != null) send = pass.getJSONObject("action");
                else send = legal.getJSONObject(0).getJSONObject("action");
            }
            host.handle(new JSONObject().put("type", "submitAction").put("action", send));
            sent = System.nanoTime();
        }
        Game g = host.gameForTest();
        CountDownLatch latch = new CountDownLatch(1);
        String[] fp = new String[1];
        if (g != null && System.getProperty("storm.whoHolds") != null && forge.game.ChimeraStacks.LAST_ABSORBED != null) {
            Object target = forge.game.ChimeraStacks.LAST_ABSORBED.get();
            System.out.println("STACKS holders of an absorbed token: " + (target == null ? "none (collected)" : pathsTo(new Object[] { g, host }, target, 6)));
        }
        if (g != null) g.getAction().invoke(() -> { try { fp[0] = fingerprint(g); } finally { latch.countDown(); } });
        latch.await(60, TimeUnit.SECONDS);
        if (forge.game.ChimeraStacks.enabled()) {
            if (g != null) {
                java.util.Map<String, Integer> ls = new java.util.TreeMap<>();
                for (forge.game.player.Player p : g.getPlayers())
                    for (forge.game.card.Card c : forge.game.ChimeraStacks.leadersOnly(() -> p.getCardsIn(forge.game.zone.ZoneType.Battlefield)))
                        ls.merge(c.getName() + (c.getChimeraStackCount() > 1 ? " stack" : ""), 1, Integer::sum);
                System.out.println("STACKS battlefield as kept: " + ls);
            }
            System.out.println("STACKS joined " + forge.game.ChimeraStacks.joined + " (never made " + forge.game.ChimeraStacks.unmade + ") · made back into cards " + forge.game.ChimeraStacks.made);
            forge.game.ChimeraStacks.MATERIALIZED.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(15)
                    .forEach(e -> System.out.println("STACKS unpacked " + e.getValue() + "x by " + e.getKey()));
            forge.game.ChimeraStacks.DIFFS.forEach((k, v) -> System.out.println("STACKS copy differs " + v + "x: " + k));
            forge.game.ChimeraStacks.NOT_PLAIN.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(10)
                    .forEach(e -> System.out.println("STACKS not plain " + e.getValue() + "x: " + e.getKey()));
        }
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

    /** Dev only: breadth-first over fields from the roots; up to max distinct paths that reach target. */
    static String pathsTo(Object[] roots, Object target, int max) {
        java.util.IdentityHashMap<Object, Object[]> seen = new java.util.IdentityHashMap<>();   // obj -> {parent, label}
        java.util.ArrayDeque<Object> q = new java.util.ArrayDeque<>();
        for (Object r : roots) { seen.put(r, new Object[] { null, r.getClass().getSimpleName() }); q.add(r); }
        StringBuilder out = new StringBuilder();
        java.util.Set<String> found = new java.util.LinkedHashSet<>();
        while (!q.isEmpty() && found.size() < max) {
            Object o = q.poll();
            Class<?> k = o.getClass();
            java.util.List<Object[]> kids = new java.util.ArrayList<>();
            if (k.isArray()) {
                if (!k.getComponentType().isPrimitive()) { Object[] a = (Object[]) o; for (int i = 0; i < a.length; i++) if (a[i] != null) kids.add(new Object[] { a[i], "[]" }); }
            } else {
                for (Class<?> c = k; c != null && c != Object.class; c = c.getSuperclass()) {
                    for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                        if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                        try { f.setAccessible(true); Object v = f.get(o); if (v != null) kids.add(new Object[] { v, c.getSimpleName() + "." + f.getName() }); }
                        catch (Throwable e) { /* module-closed */ }
                    }
                }
            }
            for (Object[] kv : kids) {
                Object v = kv[0];
                if (v == target) {
                    StringBuilder path = new StringBuilder(String.valueOf(kv[1]));
                    for (Object p = o; p != null; p = seen.get(p)[0]) path.insert(0, seen.get(p)[1] + " > ");
                    found.add(path.toString().replaceAll("( > \\[\\])+", "[]"));
                    continue;
                }
                if (v instanceof String || v instanceof Number || v instanceof Class || v instanceof Thread || seen.containsKey(v)) continue;
                seen.put(v, new Object[] { o, kv[1] });
                q.add(v);
            }
        }
        for (String f : found) out.append("\n   ").append(f);
        return out.length() == 0 ? "no path from the game" : out.toString();
    }

    static void sizes(Object o, String path, StringBuilder sb, int depth) {
        if (o instanceof JSONObject j) {
            for (String k : j.keySet()) {
                Object v = j.get(k); int n = String.valueOf(v).length();
                if (n > 50_000) { sb.append(' ').append(path).append(k).append('=').append(n); if (depth < 3) sizes(v, path + k + ".", sb, depth + 1); }
            }
        } else if (o instanceof JSONArray a && a.length() > 0) {
            sb.append(" [").append(a.length()).append(" items, first: ").append(String.valueOf(a.get(0)), 0, Math.min(150, String.valueOf(a.get(0)).length())).append(']');
        }
    }

    static void seed(Game game, String who, int ocelots, int entered) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        game.getAction().invoke(() -> { try {
            Player p = null;
            for (Player q : game.getPlayers()) if ((who.equals(ArcanaForgeHost.HUMAN_ID)) == !q.getController().isAI()) p = q;
            for (int i = 0; i < ocelots; i++) put(game, p, "Ocelot Pride");
            put(game, p, "Anointed Procession");
            put(game, p, "Panharmonicon");
            for (int i = 0; i < 8; i++) put(game, p, "Plains");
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
            // every stacked copy counted, without making the copies (a stack's copies are its leader's twins)
            for (Card c : forge.game.ChimeraStacks.leadersOnly(() -> p.getCardsIn(ZoneType.Battlefield)))
                n.merge(c.getName() + (c.isToken() ? "*" : "") + (c.isTapped() ? "T" : ""), c.getChimeraStackCount(), Integer::sum);
            b.append(p.getName()).append(" life ").append(p.getLife()).append(" ").append(n).append(" gy ").append(p.getCardsIn(ZoneType.Graveyard).size()).append(" | ");
        }
        return b.toString();
    }
}
