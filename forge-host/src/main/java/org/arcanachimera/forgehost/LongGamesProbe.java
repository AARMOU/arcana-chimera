package org.arcanachimera.forgehost;

import forge.game.Game;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Owner, Dec 6 (a Build 148 game stalled at 511 of 512 MB on turn 24 of the third long game in a row): several long
 * four-player games of ordinary 100-card decks, one after another in one Forge process, as the phone plays them (512 MB,
 * the phone's AI search, undo on, a new game started the way the app starts one). Reports the memory in use after a
 * full clean-up during each game and after each game ends, so memory that stays behind from game to game shows up.
 *
 * Fails if more than the newest finished game is still in memory after a game. Args: assets dir, number of games (default 3), last turn of a game (default 40).
 */
public final class LongGamesProbe {
    private static long usedMb() {
        for (int i = 0; i < 3; i++) { System.gc(); try { Thread.sleep(200); } catch (InterruptedException ignored) { } }
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
    }

    public static void main(String[] args) throws Exception {
        String assetsDir = args.length > 0 ? args[0] : "../forge-gui/";
        int games = args.length > 1 ? Integer.parseInt(args[1]) : 3, lastTurn = args.length > 2 ? Integer.parseInt(args[2]) : 40;
        String tag0 = "LONGGAMES" + (Boolean.getBoolean("chimera.keepReplays") ? " [replays kept]" : "");
        String tag = tag0;
        ArcanaForgeHost.lazyCards = true;
        List<String> names = new ArrayList<>(BigDeckMemoryProbe.realNames(assetsDir, 4000));
        Random rnd = new Random(6);
        String[] commanders = { "Sheoldred, the Apocalypse", "Animar, Soul of Elements", "Pantlaza, Sun-Favored", "Ghalta, Primal Hunger" };
        String[] basics = { "Swamp", "Forest", "Plains", "Mountain" };
        long before = -1;
        StringBuilder summary = new StringBuilder();
        boolean same = Boolean.getBoolean("chimera.sameDecks");
        if (same) tag += " [same decks]";
        List<java.lang.ref.WeakReference<Game>> finished = new ArrayList<>();
        boolean leaked = false;
        for (int g = 1; g <= games; g++) {
            if (!same || g == 1) Collections.shuffle(names, rnd);
            List<ArcanaForgeHost.Seat> seats = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                List<String> deck = new ArrayList<>(names.subList(i * 62, i * 62 + 62));
                while (deck.size() < 99) deck.add(basics[i]);
                seats.add(new ArcanaForgeHost.Seat(i == 0 ? "Human" : "AI " + i, deck, commanders[i]));
            }
            LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
            ArcanaForgeHost host = new ArcanaForgeHost(inbox::offer);
            if (g == 1) { ArcanaForgeHost.initForge(assetsDir, host); before = usedMb(); System.out.println(tag + " Forge loaded · in use after GC: " + before + " MB"); }
            long t0 = System.nanoTime();
            host.prepare(seats, () -> assetsDir);
            host.handle(new JSONObject().put("type", "createQuickGameLobby"));
            String end = play(host, inbox, tag + " game " + g, lastTurn);
            finished.add(new java.lang.ref.WeakReference<>(host.gameForTest()));
            host.shutdown();
            host = null;
            Thread.sleep(3000);
            long after = usedMb();
            int alive = 0;
            for (java.lang.ref.WeakReference<Game> w : finished) if (w.get() != null) alive++;
            System.out.println(tag + " game " + g + ": finished games still in memory: " + alive + " of " + finished.size());
            if (alive > 1) leaked = true; // the host keeps the newest finished game until the next one starts
            if (Boolean.getBoolean("chimera.leakPath") && finished.get(0).get() != null && g >= 2) {
                System.out.println(tag + " what still reaches game 1:\n    " + LeakPath.find(finished.get(0).get(), 30_000_000));
            }
            long minutes = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - t0);
            System.out.println(tag + " game " + g + " " + end + " in " + minutes + " s · after the game, in use after GC: " + after + " MB");
            summary.append(g == 1 ? "" : ", ").append(after).append(" MB");
        }
        System.out.println(tag + " RESULT " + (leaked ? "FAIL: finished games stay in memory" : "PASS") + " · Forge alone " + before + " MB; after each game: " + summary);
        System.exit(leaked ? 1 : 0);
    }

    private static String play(ArcanaForgeHost host, LinkedBlockingQueue<JSONObject> inbox, String tag, int lastTurn) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(10);
        int lastTurnSeen = -1, castTurn = -1;
        long peak = 0;
        while (System.nanoTime() < deadline) {
            JSONObject m = inbox.poll(5, TimeUnit.SECONDS);
            if (m == null) continue;
            String type = m.optString("type");
            if (type.equals("gameOver")) return "ended on turn " + lastTurnSeen + " (peak after GC " + peak + " MB)";
            if (type.equals("mulliganDecision")) { host.handle(new JSONObject().put("type", "keepHand")); continue; }
            if (!type.equals("stateUpdate") || !m.optBoolean("interactive")) continue;
            JSONObject s = m.getJSONObject("state");
            int turn = s.optInt("turnNumber");
            boolean mine = s.optString("activePlayerId").equals(ArcanaForgeHost.HUMAN_ID);
            if (turn != lastTurnSeen) {
                lastTurnSeen = turn;
                if (turn % 10 == 0 || turn == 1) {
                    long used = usedMb();
                    peak = Math.max(peak, used);
                    System.out.println(tag + " turn " + turn + " · in use after GC: " + used + " MB"
                            + (m.has("engineTimingsMs") ? " · stages " + m.getJSONObject("engineTimingsMs") : ""));
                }
                if (turn > lastTurn) return "stopped at turn " + turn + " (peak after GC " + peak + " MB)";
            }
            JSONObject decision = m.optJSONObject("pendingDecision");
            JSONObject send;
            if (decision != null) {
                send = new JSONObject().put("type", "SubmitDecision").put("playerId", ArcanaForgeHost.HUMAN_ID).put("response", OneTurnProof.answer(decision));
            } else {
                JSONArray legal = m.getJSONArray("legalActions");
                JSONObject land = OneTurnProof.find(legal, "PlayLand"), cast = OneTurnProof.find(legal, "CastSpell");
                JSONObject attack = OneTurnProof.find(legal, "DeclareAttackers"), block = OneTurnProof.find(legal, "DeclareBlockers");
                JSONObject pass = OneTurnProof.find(legal, "PassPriority");
                if (mine && land != null) send = land.getJSONObject("action");
                else if (mine && cast != null && castTurn != turn) { castTurn = turn; send = cast.getJSONObject("action"); }
                else if (attack != null || block != null) {
                    send = new JSONObject((attack != null ? attack : block).getJSONObject("action").toString());
                    if (attack != null) send.put("attackers", new JSONObject());
                } else if (pass != null) send = pass.getJSONObject("action");
                else send = legal.getJSONObject(0).getJSONObject("action");
            }
            host.handle(new JSONObject().put("type", "submitAction").put("action", send));
        }
        Game g = host.gameForTest();
        return "timed out at turn " + (g == null ? "-" : String.valueOf(g.getPhaseHandler().getTurn())) + " (peak after GC " + peak + " MB)";
    }
}
