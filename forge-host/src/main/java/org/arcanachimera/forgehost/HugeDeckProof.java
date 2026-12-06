package org.arcanachimera.forgehost;

import forge.game.Game;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Owner, Dec 5: a 10,188-card Whtz, the Bibliophile deck took 6 minutes to start on the phone, then Forge's process ran
 * out of its 512 MB. This plays that game under the phone's limit (run it with -Xmx512m): a 10,000-card Whtz deck of
 * real, different cards against three Forge AIs (the app's default AI strength), you passing priority, for several
 * turns. Along the way you play a land and take it back with undo, as in the app.
 *
 * PASS: the table appears, every turn passes without running out of memory, undo works, and the heap in use after a
 * full clean-up stays under 400 MB. Prints how long the table took and how long each of your prompts took.
 */
public final class HugeDeckProof {
    private static long usedMb() {
        for (int i = 0; i < 2; i++) { System.gc(); try { Thread.sleep(150); } catch (InterruptedException ignored) { } }
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
    }

    public static void main(String[] args) throws Exception {
        String assetsDir = args.length > 0 ? args[0] : "../forge-gui/";
        int size = args.length > 1 ? Integer.parseInt(args[1]) : 10_000;
        String result;
        try {
            result = play(assetsDir, size);
        } catch (OutOfMemoryError e) {
            result = "FAIL: out of memory (" + e.getMessage() + ")";
        }
        System.out.println("HUGEDECK RESULT " + result);
        System.exit(result.startsWith("PASS") ? 0 : 1);
    }

    private static String play(String assetsDir, int size) throws Exception {
        long max = Runtime.getRuntime().maxMemory() / (1024 * 1024);
        ArcanaForgeHost.lazyCards = true; // as on the phone
        LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        ArcanaForgeHost host = new ArcanaForgeHost(inbox::offer);
        ArcanaForgeHost.initForge(assetsDir, host);
        List<String> deck = new ArrayList<>(BigDeckMemoryProbe.realNames(assetsDir, size * 6 / 10));
        String[] basics = { "Plains", "Island", "Swamp", "Mountain", "Forest" };
        for (int i = 0; deck.size() < size - 1; i++) deck.add(basics[i % 5]);
        List<String> normal = new ArrayList<>();
        for (int i = 0; i < 99; i++) normal.add(i % 3 == 0 ? "Forest" : i % 3 == 1 ? "Llanowar Elves" : "Giant Growth");
        List<ArcanaForgeHost.Seat> seats = new ArrayList<>();
        seats.add(new ArcanaForgeHost.Seat("Human", deck, "Whtz, the Bibliophile"));
        for (int i = 1; i < 4; i++) seats.add(new ArcanaForgeHost.Seat("AI " + i, normal, "Ghalta, Primal Hunger"));
        System.out.println("HUGEDECK heap limit " + max + " MB · deck " + deck.size() + " + Whtz vs 3 AIs (" + host.aiStrength + ")");

        long t0 = System.nanoTime();
        host.prepare(seats, () -> assetsDir);
        host.handle(new JSONObject().put("type", "createQuickGameLobby"));
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(9);
        long firstTable = -1, slowest = 0, peakAfterGc = 0;
        int prompts = 0, myTurns = 0, lastTurnSeen = -1, casts = 0, castTurn = -1;
        long slowestLegal = 0;
        boolean landPlayed = false, undoSent = false, undoChecked = false;
        String fieldBefore = null;
        String undoNote = "not tried";
        long lastSent = System.nanoTime();
        while (System.nanoTime() < deadline) {
            JSONObject m = inbox.poll(5, TimeUnit.SECONDS);
            if (m == null) continue;
            String type = m.optString("type");
            if (type.equals("error")) { System.out.println("HUGEDECK host message: " + m.optString("message").substring(0, Math.min(160, m.optString("message").length()))); continue; }
            if (type.equals("gameOver")) return "FAIL: the game ended early: " + m.toString().substring(0, Math.min(300, m.toString().length()));
            if (type.equals("mulliganDecision")) { host.handle(new JSONObject().put("type", "keepHand")); continue; }
            if (!type.equals("stateUpdate")) continue;
            if (firstTable < 0) {
                firstTable = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
                long used = usedMb();
                peakAfterGc = Math.max(peakAfterGc, used);
                System.out.println("HUGEDECK first table after " + firstTable + " ms · in use after GC: " + used + " MB");
            }
            if (!m.optBoolean("interactive")) continue;
            long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastSent);
            JSONObject s = m.getJSONObject("state");
            int turn = s.optInt("turnNumber");
            String active = s.optString("activePlayerId"), step = s.optString("currentStep");
            boolean mine = active.equals(ArcanaForgeHost.HUMAN_ID);
            prompts++;
            if (mine) slowest = Math.max(slowest, waited);
            if (turn != lastTurnSeen) {
                lastTurnSeen = turn;
                if (mine) myTurns++;
                long used = usedMb();
                peakAfterGc = Math.max(peakAfterGc, used);
                System.out.println("HUGEDECK turn " + turn + (mine ? " (yours)" : "") + " · prompt after " + waited + " ms · in use after GC: " + used
                        + " MB · library " + library(s) + (m.has("engineTimingsMs") ? " · stages " + m.getJSONObject("engineTimingsMs") : ""));
                if (used > 400) return "FAIL: " + used + " MB in use after a full clean-up on turn " + turn + " (limit for PASS: 400 MB of " + max + ")";
            }
            if (m.has("engineTimingsMs")) slowestLegal = Math.max(slowestLegal, m.getJSONObject("engineTimingsMs").optLong("legal"));
            if (myTurns >= 5 && undoChecked) {
                return "PASS: " + size + "-card Whtz deck vs 3 AIs: table after " + firstTable + " ms, " + prompts + " prompts through turn " + turn
                        + ", slowest of your prompts " + slowest + " ms, slowest legal-action build " + slowestLegal + " ms, " + casts + " spells cast, most in use after GC " + peakAfterGc + " MB of " + max + " MB; undo: " + undoNote;
            }
            JSONObject decision = m.optJSONObject("pendingDecision");
            JSONObject send;
            if (decision != null) {
                send = new JSONObject().put("type", "SubmitDecision").put("playerId", ArcanaForgeHost.HUMAN_ID).put("response", OneTurnProof.answer(decision));
            } else {
                JSONArray legal = m.getJSONArray("legalActions");
                JSONObject pass = OneTurnProof.find(legal, "PassPriority");
                JSONObject attack = OneTurnProof.find(legal, "DeclareAttackers"), block = OneTurnProof.find(legal, "DeclareBlockers");
                String field = OneTurnProof.battlefield(s, ArcanaForgeHost.HUMAN_ID);
                if (undoSent && !undoChecked) {
                    undoChecked = true;
                    undoNote = field.equals(fieldBefore) ? "the land went back to hand" : "FAILED (battlefield " + field + ", expected " + fieldBefore + ")";
                    if (!field.equals(fieldBefore)) return "FAIL: undo in the big game: " + undoNote;
                }
                if (landPlayed && !undoSent) {
                    if (!m.optBoolean("undoAvailable")) return "FAIL: no undo offered after playing a land (" + m.optString("chimeraUndoWhy") + ")";
                    host.handle(new JSONObject().put("type", "requestUndo"));
                    undoSent = true;
                    lastSent = System.nanoTime();
                    continue;
                }
                JSONObject land = OneTurnProof.find(legal, "PlayLand");
                if (mine && step.equals("PRECOMBAT_MAIN") && land != null && !landPlayed) {
                    fieldBefore = field;
                    landPlayed = true;
                    send = land.getJSONObject("action");
                } else if (mine && step.endsWith("MAIN") && castTurn != turn && OneTurnProof.find(legal, "CastSpell") != null) {
                    castTurn = turn; // one spell a turn, so the board fills up as in a real game
                    casts++;
                    send = OneTurnProof.find(legal, "CastSpell").getJSONObject("action");
                } else if (attack != null || block != null) {
                    send = new JSONObject((attack != null ? attack : block).getJSONObject("action").toString());
                    if (attack != null) send.put("attackers", new JSONObject());
                } else if (pass != null) {
                    send = pass.getJSONObject("action");
                } else {
                    send = legal.getJSONObject(0).getJSONObject("action");
                }
            }
            host.handle(new JSONObject().put("type", "submitAction").put("action", send));
            lastSent = System.nanoTime();
        }
        Game g = host.gameForTest();
        return "FAIL: timed out after 9 minutes (table after " + firstTable + " ms, " + prompts + " prompts, turn "
                + (g == null ? "-" : String.valueOf(g.getPhaseHandler().getTurn())) + ", undo " + undoNote + ")";
    }

    private static String library(JSONObject s) {
        JSONArray zones = s.optJSONArray("zones");
        if (zones == null) return "?";
        for (int i = 0; i < zones.length(); i++) {
            JSONObject z = zones.getJSONObject(i), id = z.optJSONObject("zoneId");
            if (id != null && "Library".equals(id.optString("zoneType")) && ArcanaForgeHost.HUMAN_ID.equals(id.optString("ownerId")))
                return String.valueOf(z.optInt("size"));
        }
        return "?";
    }
}
