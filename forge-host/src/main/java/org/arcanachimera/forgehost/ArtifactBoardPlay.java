package org.arcanachimera.forgehost;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardFactory;
import forge.game.player.Player;
import forge.game.zone.ZoneType;
import forge.model.FModel;
import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Owner, Dec 29: whole turns on the artifact board of ArtifactBoardProbe, against the app's Hazel and Wandering Minstrel
 * decks: an artifact is cast each turn (every Ultron triggers), everything attacks, and each wait for Forge is timed. The
 * bot's choices don't depend on time, so two builds play the same game until an AI's own time limit decides something.
 * Usage: ArtifactBoardPlay forgeGuiDir commander-decks.json turns minutes; -Dcopies=3 -Dconstructs=40 -Dchimera.ai=MAX
 * -Ddecks=regex (AI decks by name) -DlandsOnly=true (an ordinary board: 15 lands each, nothing else)
 */
public final class ArtifactBoardPlay {
    private static volatile boolean waiting;
    private static final Map<String, Integer> WHERE = new TreeMap<>();
    private static int samples;

    public static void main(String[] args) throws Exception {
        JSONArray decks = new JSONArray(Files.readString(Path.of(args[1])));
        int turns = Integer.parseInt(args[2]);
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(Integer.parseInt(args[3]));
        ArcanaForgeHost.lazyCards = true;
        List<ArcanaForgeHost.Seat> seats = new ArrayList<>();
        List<String> mine = new ArrayList<>();
        String[] artifacts = { "Ornithopter", "Memnite", "Sol Ring", "Mind Stone", "Darksteel Relic", "Bone Saw", "Wayfarer's Bauble", "Arcane Signet", "Hedron Archive", "Thran Dynamo" };
        for (int i = 0; mine.size() < 99; i++) mine.add(i % 3 == 0 ? "Island" : artifacts[i % artifacts.length]);
        seats.add(new ArcanaForgeHost.Seat("Human", mine, "Rebbec, Architect of Ascension"));
        for (int i = 0; i < decks.length(); i++) {
            JSONObject d = decks.getJSONObject(i);
            if (!d.getString("name").matches(System.getProperty("decks", ".*(Hazel|Minstrel).*"))) continue;
            List<String> deck = new ArrayList<>();
            JSONObject cards = d.getJSONObject("cards");
            for (String k : new java.util.TreeSet<>(cards.keySet())) if (!k.equals(d.getString("commander"))) for (int n = 0; n < cards.getInt(k); n++) deck.add(k);
            seats.add(new ArcanaForgeHost.Seat("AI " + d.getString("commander"), deck, d.getString("commander")));
        }
        forge.util.MyRandom.setRandom(new java.util.Random(Long.getLong("seed", 29)));
        LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        ArcanaForgeHost host = new ArcanaForgeHost(inbox::offer);
        host.aiStrength = ArcanaForgeHost.AiStrength.valueOf(System.getProperty("chimera.ai", "MAX"));
        ArcanaForgeHost.initForge(args[0], host);
        host.prepare(seats, () -> args[0]);
        host.handle(new JSONObject().put("type", "createQuickGameLobby"));
        Thread sampler = new Thread(ArtifactBoardPlay::sample, "play-sampler"); sampler.setDaemon(true); sampler.start();
        boolean seeded = false; long sent = System.nanoTime(), total = 0, worst = 0; int waits = 0, over3 = 0, last = 0, castTurn = -1;
        String end = "time limit";
        while (System.nanoTime() < deadline) {
            JSONObject m = inbox.poll(5, TimeUnit.SECONDS);
            if (m == null) continue;
            String type = m.optString("type");
            if (type.equals("gameOver")) { end = "game over"; break; }
            if (type.equals("mulliganDecision")) { host.handle(new JSONObject().put("type", "keepHand")); continue; }
            if (!type.equals("stateUpdate") || !m.optBoolean("interactive")) continue;
            waiting = false;
            long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - sent);
            JSONObject s = m.getJSONObject("state");
            int turn = s.optInt("turnNumber");
            boolean my = s.optString("activePlayerId").equals(ArcanaForgeHost.HUMAN_ID);
            if (seeded) {
                keep(ms);
                waits++; total += ms; worst = Math.max(worst, ms); if (ms > 3000) over3++;
                if (ms > 1000) System.out.println("PLAY turn " + turn + (my ? " (yours) " : " (AI) ") + s.optString("currentStep") + " · waited " + ms + " ms · "
                        + host.gameForTest().getCardsIn(ZoneType.Battlefield).size() + " permanents · legal " + m.optJSONObject("engineTimingsMs"));
            }
            if (!seeded && my) { seeded = true; last = turn + turns; seed(host.gameForTest()); }
            if (seeded && turn >= last) { end = "turn " + turn; break; }
            JSONObject decision = m.optJSONObject("pendingDecision"), send;
            if (decision != null) send = new JSONObject().put("type", "SubmitDecision").put("playerId", ArcanaForgeHost.HUMAN_ID).put("response", OneTurnProof.answer(decision));
            else {
                JSONArray legal = m.getJSONArray("legalActions");
                JSONObject cast = OneTurnProof.find(legal, "CastSpell"), attack = OneTurnProof.find(legal, "DeclareAttackers"),
                        block = OneTurnProof.find(legal, "DeclareBlockers"), pass = OneTurnProof.find(legal, "PassPriority");
                if (my && cast != null && castTurn != turn) { castTurn = turn; send = cast.getJSONObject("action"); }
                else if (attack != null) {
                    send = new JSONObject(attack.getJSONObject("action").toString());
                    JSONObject to = new JSONObject();
                    JSONArray valid = attack.getJSONArray("validAttackers");
                    for (int i = 0; i < valid.length(); i++) to.put(valid.getString(i), attack.getJSONObject("attackTargetsByAttacker").getJSONArray(valid.getString(i)).getString(0));
                    send.put("attackers", to);
                } else if (block != null) send = new JSONObject(block.getJSONObject("action").toString());
                else send = (pass != null ? pass : legal.getJSONObject(0)).getJSONObject("action");
            }
            sent = System.nanoTime(); waiting = seeded;
            host.handle(new JSONObject().put("type", "submitAction").put("action", send));
        }
        waiting = false;
        System.out.println("PLAY RESULT " + end + " · " + waits + " waits · " + total / 1000 + " s in all · longest " + worst + " ms · " + over3 + " over 3 s");
        WHERE.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(Integer.getInteger("top", 90))
                .forEach(e -> System.out.printf("  %3d%% %s%n", e.getValue() * 100 / Math.max(1, samples), e.getKey()));
        System.exit(seeded ? 0 : 1);
    }

    private static void seed(Game game) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        game.getAction().invoke(() -> { try {
            var db = FModel.getMagicDb().getCommonCards(); var tokens = FModel.getMagicDb().getAllTokens();
            for (Player p : game.getPlayers()) {
                boolean ai = p.getController().isAI();
                if (Boolean.getBoolean("landsOnly")) p.setLife(400, null);
                else if (!ai) {
                    for (int k = 0; k < Integer.getInteger("copies", 3); k++) for (String n : ArtifactBoardProbe.OURS) place(game, p, CardFactory.getCard(db.getCard(n), p, game));
                    for (int k = 0; k < Integer.getInteger("constructs", 40); k++) place(game, p, CardFactory.getCard(tokens.getToken("c_0_0_a_construct_total_artifacts"), p, game));
                } else {
                    p.setLife(400, null);
                    for (int k = 0; k < 15; k++) place(game, p, CardFactory.getCard(tokens.getToken("b_2_2_bird_flying"), p, game));
                    for (int k = 0; k < 6; k++) place(game, p, CardFactory.getCard(tokens.getToken("c_0_4_a_wall_defender"), p, game));
                }
                for (String land : new String[] { "Plains", "Island", "Swamp", "Mountain", "Forest" }) for (int k = 0; k < 3; k++) place(game, p, CardFactory.getCard(db.getCard(land), p, game));
            }
            game.getAction().checkStateEffects(true);
        } catch (Throwable t) { t.printStackTrace(System.out); } finally { done.countDown(); } });
        done.await();
    }

    private static void place(Game game, Player p, Card c) {
        c.setGameTimestamp(game.getNextTimestamp());
        p.getZone(ZoneType.Battlefield).add(c);
        c.setSickness(false);
        game.getTriggerHandler().registerActiveTrigger(c, false);
    }

    /** -DonlyOver=3000: the time split counts only waits at least this long. */
    private static final int ONLY_OVER = Integer.getInteger("onlyOver", 0);
    private static final Map<String, Integer> THIS_WAIT = new TreeMap<>();
    private static int thisSamples;

    private static synchronized void keep(long ms) {
        if (ms >= ONLY_OVER) { samples += thisSamples; THIS_WAIT.forEach((k, v) -> WHERE.merge(k, v, Integer::sum)); }
        if (ONLY_OVER > 0 && ms >= ONLY_OVER) THIS_WAIT.entrySet().stream().filter(e -> e.getKey().matches("(AiController|AiPlayDecision|PlayerControllerAi|PhaseHandler|ComputerUtil|AiAttackController|AiBlockController|FlatMonteCarloPicker|MagicStack|GameAction|UndoManager|TriggerHandler)\\..*"))
                .sorted((a, b) -> b.getValue() - a.getValue()).limit(28).forEach(e -> System.out.println("   LONG " + ms + " ms: " + e.getValue() * 100 / Math.max(1, thisSamples) + "% " + e.getKey()));
        THIS_WAIT.clear(); thisSamples = 0;
    }

    private static void sample() {
        while (true) {
            try { Thread.sleep(50); } catch (InterruptedException e) { return; }
            if (!waiting) continue;
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet())
                if (e.getKey().getName().startsWith("Game")) for (StackTraceElement f : e.getValue())
                    if (f.getClassName().startsWith("forge.")) seen.add(f.getClassName().replaceAll(".*\\.", "").replaceAll("Lambda/.*", "Lambda") + "." + f.getMethodName());
            synchronized (ArtifactBoardPlay.class) { thisSamples++; for (String m : seen) THIS_WAIT.merge(m, 1, Integer::sum); }
        }
    }
}
