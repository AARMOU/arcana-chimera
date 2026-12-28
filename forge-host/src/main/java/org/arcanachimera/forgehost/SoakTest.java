package org.arcanachimera.forgehost;

import forge.util.MyRandom;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;
import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * SOAK TEST — random play through the real Arcana ↔ Forge bridge. See docs/TESTING.md.
 *
 * Plays whole games (2–4 seats, Arcana's bundled precons and AI Commander decks) with a bot that picks random
 * legal actions and gives random valid answers to every question, and fails on anything a player would hit:
 *   STALL       nothing from the bridge for 45 s while the game isn't over (thread stacks are printed)
 *   UNBRIDGED   a question the bridge can't show ("can't show yet")
 *   DEFAULTED   the bridge answered a question for the player (other than the play/draw choice)
 *   HOST_ERROR  "Forge host problem" (an exception inside the bridge)
 *   PROTOCOL    ProtocolGuard findings (malformed messages, a state mid-mulligan, 3 refusals in a row)
 *   NO_GAMEOVER the player lost but Arcana wasn't told
 *   RULES       Forge's rules aren't what the game needs: a Commander game without Forge's Commander variant; a
 *               player at 0 life, 10 poison or 21 commander damage who hasn't lost; your commander put in the
 *               graveyard or exile without the command-zone question (the Nov 8 Ayula bug: the bridge was fine,
 *               the rules were silently off, so only a rules check could see it)
 *   LOCKED      a refused block sent without INVALID_ACTION: Arcana's block screen would stay locked (Nov 9)
 *   RAW_TEXT    a prompt or choice with Forge's unfilled placeholders (%d, %s, %1$s) or untranslated keys (lblXxx)
 * A game that reaches the turn limit without ending is fine (counted, not failed).
 *
 * Every game has its own seed; a failure prints it, and `seed=<n> games=1` replays that game.
 *   MULTI       multiplayer (humans=2-4): a person sees someone else's hand, gets someone else's question or action,
 *               or isn't "you" in exactly their own seat; on even seeds with 3+ people one friend leaves on turn 4 and
 *               the game must go on (the AI plays their seat)
 * Usage: SoakTest <forge-gui dir> <arcana assets dir> [games=8] [seed=1] [turns=12] [players=2-4] [ai=OFF|LITE|MAX] [humans=1|2-4]
 */
public final class SoakTest {
    record Deck(String name, String commander, List<String> cards) { }

    /**
     * Rules-level checks: things the bridge can't report as an error because Forge never asked anything. Each one
     * is a player-visible rules mistake (a missing question, a player who should have lost).
     */
    static final class RulesWatch {
        private static final java.util.regex.Pattern RAW = java.util.regex.Pattern.compile("%[ds]|%\\d\\$|\\blbl[A-Z]");
        boolean variantChecked;
        boolean askedCommandZone;          // a command-zone question since your commander last left play
        final Set<String> declinedCommander = new HashSet<>(); // you said "leave it": staying put is right
        String lastPrompt = "";
        int lethalStates, unaskedStates;

        String me = ArcanaForgeHost.HUMAN_ID;

        String check(ArcanaForgeHost host, JSONObject m, JSONObject st, List<ArcanaForgeHost.Seat> seats) {
            if (!variantChecked && host.gameForTest() != null) {
                variantChecked = true;
                boolean commanderGame = seats.stream().allMatch(x -> x.commander() != null && !x.commander().isEmpty());
                if (commanderGame && !host.gameForTest().getRules().hasCommander())
                    return "FAIL RULES Commander game started without Forge's Commander variant (no command-zone return, no 21-damage loss)";
                // Dec 19: a game without commanders is a 60-card Standard game: no Commander rules, 20 life each
                if (!commanderGame) {
                    if (host.gameForTest().getRules().hasCommander()) return "FAIL RULES 60-card game started under Commander rules";
                    for (forge.game.player.Player p : host.gameForTest().getPlayers())
                        if (p.getStartingLife() != 20) return "FAIL RULES 60-card game: " + p.getName() + " started at " + p.getStartingLife() + " life";
                }
            }
            JSONObject d = m.optJSONObject("pendingDecision");
            if (d != null) {
                StringBuilder text = new StringBuilder(d.optString("prompt"));
                for (String k : new String[]{"options", "yesText", "noText"}) if (d.has(k)) text.append(' ').append(d.opt(k));
                java.util.regex.Matcher raw = RAW.matcher(text);
                if (raw.find()) return "FAIL RAW_TEXT \"" + raw.group() + "\" in " + d.optString("type") + ": " + text;
                if (d.optString("prompt").contains("command zone")) askedCommandZone = true;
                lastPrompt = d.optString("prompt");
            }
            JSONObject cards = st.getJSONObject("cards");
            boolean unasked = false;
            for (Object z : st.getJSONArray("zones")) {
                JSONObject zone = (JSONObject) z;
                JSONObject id = zone.getJSONObject("zoneId");
                if (!me.equals(id.optString("ownerId"))) continue;
                String type = id.optString("zoneType");
                for (Object cid : zone.getJSONArray("cardIds")) {
                    JSONObject c = cards.optJSONObject(String.valueOf(cid));
                    if (c == null || !c.optBoolean("isCommander")) continue;
                    if (type.equals("Battlefield") || type.equals("Command")) { askedCommandZone = false; declinedCommander.remove(String.valueOf(cid)); continue; }
                    if (!type.equals("Graveyard") && !type.equals("Exile") || declinedCommander.contains(String.valueOf(cid))) continue;
                    if (askedCommandZone) { declinedCommander.add(String.valueOf(cid)); continue; }
                    // a state can slip out between the move and Forge's question: fail only if it never comes
                    if (d == null && ++unaskedStates >= 3)
                        return "FAIL RULES your commander " + c.optString("name") + " went to the " + type + " without the command-zone question";
                    unasked = true;
                }
            }
            if (!unasked) unaskedStates = 0;
            // lethal but still playing: allow a moment (Forge checks state-based actions when a player would get priority)
            boolean lethal = false; String who = "";
            for (Object o : st.getJSONArray("players")) {
                JSONObject p = (JSONObject) o;
                if (p.optBoolean("hasLost")) continue;
                boolean dead = p.optInt("life", 1) <= 0 || p.optInt("poisonCounters") >= 10;
                JSONArray cd = p.optJSONArray("commanderDamage");
                if (cd != null) for (Object e : cd) if (((JSONObject) e).optInt("amount") >= 21) dead = true;
                if (dead) { lethal = true; who = p.optString("name") + " (life " + p.optInt("life") + ", poison " + p.optInt("poisonCounters") + ", commander damage " + cd + ")"; }
            }
            lethalStates = lethal && m.optBoolean("interactive") ? lethalStates + 1 : 0;
            if (lethalStates >= 3) return "FAIL RULES " + who + " should have lost but is still playing";
            return null;
        }
    }

    public static void main(String[] args) throws Exception {
        String forgeDir = args[0];
        Path assets = Path.of(args[1]);
        Map<String, String> opt = new LinkedHashMap<>(Map.of("games", "8", "seed", "1", "turns", "12", "players", "2-4", "ai", "OFF", "humans", "1"));
        for (int i = 2; i < args.length; i++) { String[] kv = args[i].split("=", 2); if (kv.length == 2) opt.put(kv[0], kv[1]); }
        int games = Integer.parseInt(opt.get("games")), turns = Integer.parseInt(opt.get("turns"));
        long seed0 = Long.parseLong(opt.get("seed"));
        String[] pr = opt.get("players").split("-");
        int minP = Integer.parseInt(pr[0]), maxP = Integer.parseInt(pr[pr.length - 1]);
        String[] hr = opt.get("humans").split("-");
        int minH = Integer.parseInt(hr[0]), maxH = Integer.parseInt(hr[hr.length - 1]);

        // Owner's games, Dec 12: decks=a.txt,b.txt,... plays exactly these decks in this seat order (file format: a
        // "COMMANDER <name>" line, then "N Card" lines); seat0=ai lets Forge's AI play the first deck too.
        List<Deck> fixed = opt.getOrDefault("decks", "").contains(".txt") ? loadDeckFiles(opt.get("decks")) : null;
        boolean aiSeat0 = "ai".equals(opt.get("seat0"));
        List<Deck> decks = fixed != null ? fixed : loadDecks(assets);
        System.out.println("SOAK decks loaded: " + decks.size() + "; games " + games + ", seeds " + seed0 + "–" + (seed0 + games - 1)
                + ", turn limit " + turns + ", players " + minP + "–" + maxP + ", people " + minH + "–" + maxH + ", AI " + opt.get("ai"));
        ArcanaForgeHost.lazyCards = false;

        List<String> failures = new ArrayList<>();
        int finished = 0, limited = 0;
        long totalDecisions = 0, totalActions = 0;
        for (int g = 0; g < games; g++) {
            long seed = seed0 + g;
            Random rng = new Random(seed);
            MyRandom.setRandom(new Random(seed)); // Forge's shuffles and AI choices
            int players = fixed != null ? fixed.size() : minP + (int) (seed % (maxP - minP + 1));
            List<Deck> pick = new ArrayList<>();
            List<Deck> pool = decks;   // dev: decks=<name part>|<name part> plays only those decks
            if (fixed == null && opt.containsKey("decks")) {
                pool = new ArrayList<>();
                for (Deck d : decks) for (String part : opt.get("decks").split("\\|")) if (d.name().contains(part)) { pool.add(d); break; }
            }
            for (int i = 0; i < players; i++) pick.add(fixed != null ? fixed.get(i) : pool.get(rng.nextInt(pool.size())));
            int humans = Math.min(players, minH + (int) ((seed / 3) % (maxH - minH + 1)));
            Game.engineSeeded = false;
            Game game = new Game(seed, rng, pick, turns, ArcanaForgeHost.AiStrength.valueOf(opt.get("ai")), forgeDir);
            game.humans = humans;
            game.aiSeat0 = aiSeat0;
            game.spamPass = Boolean.parseBoolean(opt.getOrDefault("spamPass", "false"));
            if (opt.containsKey("boost")) { String[] b = opt.get("boost").split(":"); game.boostTurn = Integer.parseInt(b[0]); game.boostCount = Integer.parseInt(b[1]); }
            String outcome;
            try { outcome = game.play(); }
            catch (Throwable t) { outcome = "FAIL HOST_ERROR " + t; t.printStackTrace(); }
            finally { game.writeSteps(); }
            totalDecisions += game.decisions; totalActions += game.actions;
            String decksLine = String.join(" vs ", pick.stream().map(Deck::name).toList());
            System.out.println("SOAK game seed=" + seed + " " + players + "p" + (humans > 1 ? " (" + humans + " people)" : "") + " [" + decksLine + "] -> " + outcome
                    + " (turn " + game.turn + ", " + game.actions + " actions, " + game.decisions + " answers, decisions " + game.decisionTypes
                    + ", live memory at the end " + game.liveMbAtEnd + " MB; plays seen: " + game.opponentCasts + " opponent spells, " + game.ownCasts + " yours, " + game.landsPlayed + " lands)");
            if (outcome.startsWith("FAIL")) failures.add("seed=" + seed + " " + outcome);
            else if (outcome.startsWith("GAME OVER")) finished++;
            else limited++;
        }
        System.out.println("SOAK summary: " + games + " games, " + finished + " finished, " + limited + " stopped at the turn limit, "
                + failures.size() + " failed; " + totalActions + " actions, " + totalDecisions + " answers");
        failures.forEach(f -> System.out.println("SOAK FAILED " + f));
        try {   // dev: what the stacks prototype did, when it is on the class path
            Class<?> k = Class.forName("forge.game.ChimeraStacks");
            System.out.println("SOAK STACKS joined " + k.getField("joined").get(null) + " made " + k.getField("made").get(null) + " unmade " + k.getField("unmade").get(null) + " restacked " + k.getField("restacked").get(null) + " unpacked " + k.getField("MATERIALIZED").get(null) + " diffs " + k.getField("DIFFS").get(null));
        } catch (Throwable ignored) { }
        System.out.println("SOAK DUDS " + Game.duds.values().stream().mapToInt(Integer::intValue).sum() + " of " + Game.tries.get() + " highlighted plays tried did nothing");
        System.out.println("SOAK RESULT " + (failures.isEmpty() ? "PASS" : "FAIL"));
        System.exit(failures.isEmpty() ? 0 : 1);
    }

    /** Check the received payload against the hand holder and Forge grants at serialization time.
     * Each array belongs to one snapshot. Keep no card names or references to games, and let
     * discarded or superseded updates release their permissions. Nothing goes on the wire. */
    static final class HandWatch implements ArcanaForgeHost.HandProbe {
        private record Grant(String seat, String owner, Set<String> allowed) {}
        private final Map<JSONArray, Grant> grants = Collections.synchronizedMap(new java.util.WeakHashMap<>());
        private final Set<String> reported = java.util.concurrent.ConcurrentHashMap.newKeySet();

        @Override public void capture(String seat, Player viewer, String ownerId, Player holder, JSONArray ids) {
            boolean shared = holder.sharesTeamWith(viewer) || holder.getControllingPlayer() == viewer;
            Set<String> allowed = new HashSet<>();
            for (Card c : holder.getCardsIn(ZoneType.Hand)) {
                if (shared || c.mayPlayerLook(viewer)) allowed.add("f" + c.getId());
                else if (c.getView().getController() != null && c.getView().canBeShownTo(viewer.getView())
                        && reported.add("stale"))
                    System.out.println("SOAK HAND rejected a public view of a private card, view zone=" + c.getView().getZone());
            }
            if (!allowed.isEmpty()) grants.put(ids, new Grant(seat, ownerId, allowed));
        }

        String check(String me, JSONObject state) {
            JSONObject cards = state.getJSONObject("cards");
            Set<String> listed = new HashSet<>();
            for (Object z : state.getJSONArray("zones")) {
                JSONObject zone = (JSONObject) z, id = zone.getJSONObject("zoneId");
                if (!"Hand".equals(id.optString("zoneType"))) continue;
                String owner = id.getString("ownerId");
                JSONArray ids = zone.getJSONArray("cardIds");
                boolean mine = owner.equals(me);
                if (!mine && !Boolean.FALSE.equals(zone.opt("isVisible"))) return "FAIL MULTI visible hand zone for " + owner;
                Grant grant = mine || ids.length() == 0 ? null : grants.get(ids);
                for (Object key : ids) {
                    String cid = (String) key;
                    if (!mine && (grant == null || !me.equals(grant.seat()) || !owner.equals(grant.owner()) || !grant.allowed().contains(cid)))
                        return "FAIL MULTI " + me + " received an unauthorized card from " + owner + "'s hand";
                    JSONObject card = cards.optJSONObject(cid);
                    if (card == null || !cid.equals(card.optString("id")) || !owner.equals(card.optString("ownerId")) || !listed.add(cid)
                            || !"Hand".equals(card.getJSONObject("zone").optString("zoneType")))
                        return "FAIL MULTI invalid hand entry for " + owner;
                }
                if (!mine && ids.length() > 0 && reported.add("granted"))
                    System.out.println("SOAK HAND checked authorized reveal for " + me + " from " + owner + " (" + ids.length() + " cards)");
            }
            // A card object alone also exposes its identity even if the zone omitted its ID.
            for (String cid : cards.keySet()) {
                JSONObject zone = cards.getJSONObject(cid).optJSONObject("zone");
                if (zone != null && "Hand".equals(zone.optString("zoneType")) && !listed.contains(cid))
                    return "FAIL MULTI unlisted hand card in state.cards";
            }
            return null;
        }
    }

    /** One game: the bot plays seat 0; Forge AIs play the rest. */
    static final class Game {
        final long seed; Random rng; final List<Deck> decks; final int turnLimit; final String forgeDir;
        final ArcanaForgeHost.AiStrength ai;
        final LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        final ProtocolGuard guard = new ProtocolGuard();
        HandWatch hands = new HandWatch();
        { guard.trackQuestions(); } // owner, Nov 12: a table that wipes an unanswered question is a failure
        final Set<String> answered = new HashSet<>();
        final Map<String, Integer> decisionTypes = new LinkedHashMap<>();
        int turn, actions, decisions, actionsThisStep, unboundedNumbers;
        /** Owner, Nov 29: plays reported in the updates' events (the played-card popup reads these). */
        int opponentCasts, ownCasts, landsPlayed;
        String badPlay;
        long liveMbAtEnd = -1;

        /** Memory still in use after a full garbage collection, in MB (the game is still running). */
        static long liveMb() {
            for (int i = 0; i < 3; i++) { System.gc(); try { Thread.sleep(100); } catch (InterruptedException ignored) { } }
            Runtime rt = Runtime.getRuntime();
            final String dump = System.getProperty("soak.heapDump");   // dev: what the memory at the end is
            if (dump != null) {
                try {
                    java.lang.management.ManagementFactory.newPlatformMXBeanProxy(java.lang.management.ManagementFactory.getPlatformMBeanServer(),
                            "com.sun.management:type=HotSpotDiagnostic", com.sun.management.HotSpotDiagnosticMXBean.class).dumpHeap(dump, true);
                } catch (Exception e) { System.out.println("SOAK heap dump failed: " + e); }
            }
            return (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        }
        String stepKey = "";
        boolean youLost;
        /** Multiplayer: how many seats are people (seat 0 is the host; the rest are Wi-Fi/internet guests). */
        int humans = 1;
        boolean aiSeat0, spamPass, aiSeat0Hooked;
        volatile boolean aiSeat0Done;
        /** boost=T:N (seat0=ai): on turn T each player's next N permanent cards from their library enter the battlefield. */
        int boostTurn = -1, boostCount;
        /** This bot's seat, and the bots for the guests' seats (host bot only). */
        String me = ArcanaForgeHost.HUMAN_ID;
        final List<Game> guests = new ArrayList<>();
        boolean gone, gameOverSeen;
        final RulesWatch rules = new RulesWatch();
        String lastError = "";
        /** Arcana's ArgentumBlockSubmissionGuard: after sending blockers, only INVALID_ACTION reopens the block screen. */
        boolean blockSent;
        int movesThisStep;
        long lostAt;

        Game(long seed, Random rng, List<Deck> decks, int turnLimit, ArcanaForgeHost.AiStrength ai, String forgeDir) {
            this.seed = seed; this.rng = rng; this.decks = decks; this.turnLimit = turnLimit; this.ai = ai; this.forgeDir = forgeDir;
        }

        void send(ArcanaForgeHost host, JSONObject message) { guard.playerActed(); host.handleFrom(me, message); }

        String play() throws Exception {
            ArcanaForgeHost host = new ArcanaForgeHost(m -> { guard.observe(m); inbox.add(m); });
            host.handProbeForTest = hands;
            host.aiStrength = ai;
            List<ArcanaForgeHost.Seat> seats = new ArrayList<>();
            for (int i = 0; i < decks.size(); i++) seats.add(new ArcanaForgeHost.Seat(i == 0 ? "Bot" : "AI " + i, decks.get(i).cards(), decks.get(i).commander()));
            host.prepare(seats, () -> forgeDir);
            // Multiplayer: people in seats 1..humans-1, each a bot with its own view (Arcana's setGuest)
            for (int i = 1; i < humans; i++) {
                Game g = new Game(seed * 31 + i, new Random(seed * 31 + i), decks, turnLimit, ai, forgeDir);
                g.me = i == 1 ? ArcanaForgeHost.AI_ID : ArcanaForgeHost.AI_ID + "-" + i;
                g.rules.me = g.me;
                g.hands = hands;
                guests.add(g);
                host.addGuest(g.me, new ArcanaForgeHost.Seat("Friend " + i, decks.get(i).cards(), decks.get(i).commander()),
                        m -> { g.guard.observe(m); g.inbox.add(m); });
            }
            List<Game> people = new ArrayList<>(); people.add(this); people.addAll(guests);
            // Even seeds with 3+ people: the last friend drops on turn 4 and the AI must take over their seat.
            Game leaver = guests.size() >= 2 && seed % 2 == 0 ? guests.get(guests.size() - 1) : null;
            host.handle(new JSONObject().put("type", "createQuickGameLobby"));
            // Owner, Dec 13 (turn 21: a pass from the app arrived while an update was being worked out, and the game
            // crashed): spamPass=true also passes priority every 20-120 ms from another thread, as a held "Pass to my turn" would
            final boolean[] spamming = { spamPass };
            if (spamPass) {
                Thread spam = new Thread(() -> {
                    while (spamming[0]) {
                        try { Thread.sleep(20 + (long) (Math.random() * 100)); host.handle(new JSONObject().put("type", "submitAction").put("action",
                                new JSONObject().put("type", "PassPriority").put("playerId", ArcanaForgeHost.HUMAN_ID))); }
                        catch (Exception e) { return; }
                    }
                }, "soak-spam-pass");
                spam.setDaemon(true);
                spam.start();
            }
            try {
                long deadline = System.currentTimeMillis() + Integer.getInteger("soak.gameMinutes", 15) * 60_000L;
                long lastMessage = System.currentTimeMillis();
                while (System.currentTimeMillis() < deadline) {
                    boolean any = false;
                    for (Game bot : people) {
                        if (bot.gone) continue;
                        JSONObject m = bot.inbox.poll(people.size() == 1 ? 1000 : 20, TimeUnit.MILLISECONDS);
                        if (m == null) continue;
                        any = true; lastMessage = System.currentTimeMillis();
                        String out = bot.onMessage(host, m, seats);
                        if (out != null) return bot == this ? out : out.startsWith("FAIL") ? out + " (seat " + bot.me + ")" : out;
                        if (bot == leaver && bot.turn >= 4) {
                            bot.gone = true;
                            host.guestLeft(bot.me);
                            System.out.println("SOAK seed=" + seed + " " + bot.me + " left on turn " + bot.turn);
                        }
                    }
                    if (aiSeat0Done) return watchAiGame(host);
                    if (!any && System.currentTimeMillis() - lastMessage > 45_000) {
                        for (Game bot : people) if (bot.youLost && !bot.gameOverSeen && !bot.gone)
                            return "FAIL NO_GAMEOVER " + bot.me + " lost at turn " + bot.turn + " but Arcana was never told";
                        return "FAIL STALL no message for 45 s at turn " + turn + " (step " + stepKey + ")\n" + stacks();
                    }
                }
                return "FAIL STALL game took over 15 minutes";
            } finally { spamming[0] = false; liveMbAtEnd = liveMb(); host.shutdown(); } // owner, Nov 21: memory a whole game keeps
        }

        /**
         * Dec 13 (owner: "How stable are the stacks?"): -Dsoak.fp=file writes the board at each step (stepPrint) and
         * Forge's game log (file.log), so the same seeded game with token stacks on and off can be compared
         * (scripts/stack_side_by_side.sh). Hooked as soon as the game exists, in both modes (bot or AI in seat 0).
         * The AI and the shuffles share one random sequence, so one extra trigger (stacks combine some) shifts every
         * later random choice: each step starts the sequence from its own seed.
         */
        final List<String> fps = java.util.Collections.synchronizedList(new ArrayList<>());
        volatile forge.game.Game fpGame;

        void hookSteps(ArcanaForgeHost host) {
            if (fpGame != null || host.gameForTest() == null) return;
            forge.game.Game g = host.gameForTest();
            fpGame = g;
            g.subscribeToEvents(new Object() {
                @com.google.common.eventbus.Subscribe
                public void cast(forge.game.event.GameEventSpellAbilityCast e) { casts++; }
            });
            if (boostTurn > 0 && !aiSeat0) g.subscribeToEvents(new Object() { // the bot's games (seat0=ai boosts in watchAiGame)
                @com.google.common.eventbus.Subscribe
                public void turn(forge.game.event.GameEventTurnBegan e) { if (e.turnNumber() == boostTurn) boost(g); }
            });
            if (System.getProperty("soak.fp") == null) return;
            g.subscribeToEvents(new Object() { // on Forge's own thread, as each step begins
                @com.google.common.eventbus.Subscribe
                public void step(forge.game.event.GameEventTurnPhase e) {
                    int t = g.getPhaseHandler().getTurn();
                    fps.add(stepPrint(g, t).replaceFirst("^turn " + t, "turn " + t + " " + e.phase()));
                    MyRandom.setRandom(new Random(seed * 1_000_003L + t * 1000L + e.phase().ordinal()));
                }
            });
        }

        void writeSteps() {
            String fpFile = System.getProperty("soak.fp");
            forge.game.Game g = fpGame;
            if (fpFile == null || g == null) return;
            try {
                if (g.isGameOver()) fps.add(stepPrint(g, -1));
                List<String> written;
                synchronized (fps) { written = new ArrayList<>(fps); }   // at the turn limit Forge's thread is still adding
                Files.write(Path.of(fpFile), written);
                // Forge's own game log, oldest first: where two runs part
                List<String> log = new ArrayList<>();
                try { for (forge.game.GameLogEntry e : g.getGameLog().getLogEntries(null)) log.add(0, e.type() + " " + e.message()); }
                catch (RuntimeException stillRunning) { log.add("(log unreadable: the game was still running)"); }
                Files.write(Path.of(fpFile + ".log"), log);
            } catch (Exception e) { System.out.println("SOAK fp not written: " + e); }
        }

        /**
         * seat0=ai: every seat is Forge's AI, so nobody is prompted and the table isn't sent; watch the game itself.
         * Prints each turn's time and board size, any step over 5 s, and fails on a Forge error or a step stuck 3 minutes.
         */
        String watchAiGame(ArcanaForgeHost host) throws Exception {
            forge.game.Game g = host.gameForTest();
            if (boostTurn > 0) g.subscribeToEvents(new Object() { // on Forge's own thread, as the turn begins
                @com.google.common.eventbus.Subscribe
                public void turn(forge.game.event.GameEventTurnBegan e) { if (e.turnNumber() == boostTurn) boost(g); }
            });
            String lastStep = ""; long stepStart = System.nanoTime(), turnStart = System.nanoTime(); int lastTurn = -1;
            Sampler sampler = new Sampler(); sampler.start();
            try { return watchAiGame(g, sampler, lastStep, stepStart, turnStart, lastTurn); }
            finally {
                sampler.on = false;
                tokenReport(g);
                System.out.print("SOAK hot paths over the whole game (" + sampler.allSamples + " samples):\n" + sampler.report("SOAK   ", true));
            }
        }

        String watchAiGame(forge.game.Game g, Sampler sampler, String lastStep, long stepStart, long turnStart, int lastTurn) throws Exception {
            double slowReport = Double.parseDouble(System.getProperty("soak.slowReport", "8"));
            long deadline = System.currentTimeMillis() + 40 * 60_000;
            while (System.currentTimeMillis() < deadline) {
                JSONObject m = inbox.poll(100, TimeUnit.MILLISECONDS);
                if (m != null && "error".equals(m.optString("type")) && m.optString("message").startsWith("Forge hit an error"))
                    return "FAIL FORGE_CRASH turn " + lastTurn + " " + lastStep + ": " + m.optString("message");
                if (g.isGameOver()) return "GAME OVER on turn " + g.getPhaseHandler().getTurn() + " winner "
                        + (g.getOutcome() == null || g.getOutcome().getWinningPlayer() == null ? "none" : g.getOutcome().getWinningPlayer().getPlayer().getName());
                var ph = g.getPhaseHandler();
                int t = ph.getTurn();
                String step = t + " " + ph.getPlayerTurn() + " " + ph.getPhase();
                int perms = 0; // zone sizes: walking the battlefield from this thread raced Forge changing it (side-by-side seed 15, 6,000+ permanents)
                for (forge.game.player.Player pl : g.getPlayers()) perms += pl.getZone(forge.game.zone.ZoneType.Battlefield).size();
                long now = System.nanoTime();
                if (!step.equals(lastStep)) {
                    double ss = (now - stepStart) / 1e9;
                    if (ss > 5 && !lastStep.isEmpty()) System.out.printf("SOAK slow step %s: %.1f s (%d permanents)%n", lastStep, ss, perms);
                    if (ss > slowReport && !lastStep.isEmpty()) System.out.print(sampler.report("SOAK   ", false));
                    sampler.reset();
                    if (t != lastTurn) {
                        if (lastTurn >= 0) System.out.printf("SOAK turn %d took %.1f s; now %d permanents, life %s%n", lastTurn, (now - turnStart) / 1e9, perms,
                                g.getPlayers().stream().map(p -> p.getName() + " " + p.getLife()).toList());
                        lastTurn = t; turn = t; turnStart = now;
                        if (t > turnLimit) return "TURN LIMIT " + turnLimit;
                    }
                    lastStep = step; stepKey = step; stepStart = now;
                } else if ((now - stepStart) / 1e9 > Integer.getInteger("soak.stepLimit", 180)) return "FAIL STALL step " + step + " over 3 minutes (" + perms + " permanents)\n" + stacks();
            }
            return "FAIL STALL game over 40 minutes";
        }

        /** Big boards sooner: the real decks' own permanents, from each library, onto the battlefield (on Forge's thread). */
        void boost(forge.game.Game g) {
            for (forge.game.player.Player p : g.getPlayers()) {
                int n = 0;
                for (forge.game.card.Card c : new ArrayList<>(p.getCardsIn(forge.game.zone.ZoneType.Library))) {
                    if (n >= boostCount) break;
                    if (!c.isPermanent() || c.isLand() || c.isAura() || c.isPlaneswalker() || c.isBattle()) continue;
                    g.getAction().moveTo(forge.game.zone.ZoneType.Battlefield, c, null, forge.game.ability.AbilityKey.newMap());
                    c.setSickness(false);
                    n++;
                }
            }
            System.out.println("SOAK boost on turn " + g.getPhaseHandler().getTurn() + ": " + g.getCardsIn(forge.game.zone.ZoneType.Battlefield).size() + " permanents");
        }

        /** One message to this bot's seat. A non-null result ends the game. */
        String onMessage(ArcanaForgeHost host, JSONObject m, List<ArcanaForgeHost.Seat> seats) throws Exception {
            String type = m.optString("type");
            hookSteps(host);
            // Dec 13 (side-by-side runs: 2 of 16 games waited for ever on turn 1): handing the seat over from here raced
            // Forge asking it for its first move, which nobody then answered. It's handed over on Forge's own thread as
            // turn 1 begins, before anything is asked; from here only if that was missed.
            if (aiSeat0 && !aiSeat0Hooked && host.gameForTest() != null) {
                aiSeat0Hooked = true;
                forge.game.Game g0 = host.gameForTest();
                g0.subscribeToEvents(new Object() {
                    @com.google.common.eventbus.Subscribe
                    public void turn(forge.game.event.GameEventTurnBegan e) {
                        if (!aiSeat0Done) { aiSeat0Done = true; host.aiPlaysHostSeatForTest(); }
                    }
                });
            }
            if (aiSeat0 && !aiSeat0Done && host.gameForTest() != null && host.gameForTest().getPhaseHandler().getTurn() >= 1) {
                aiSeat0Done = true;
                host.aiPlaysHostSeatForTest();
            }
            switch (type) {
                case "error" -> {
                    if (m.optString("message").startsWith("Sent again")) System.out.println("SOAK RESENT " + m.optString("message"));
                    if (m.optString("code").equals("WIFI_NOTE")) break;   // a line for the diagnostic report only
                    errorSinceAct = true;
                    String text = m.optString("message");
                    lastError = text;
                    if (blockSent && text.toLowerCase(java.util.Locale.ROOT).contains("block") && !m.optString("code").equals("INVALID_ACTION"))
                        return "FAIL LOCKED blockers refused with code " + m.optString("code") + " (Arcana's block screen stays locked): " + text;
                    if (text.contains("can't show yet")) return "FAIL UNBRIDGED " + text;
                    if (text.startsWith("Forge host problem")) return "FAIL HOST_ERROR " + text;
                    if (text.startsWith("Forge hit an error")) return "FAIL FORGE_CRASH " + text;
                }
                case "gameStarted" -> { // each person is "you" in exactly their own seat
                    int mine = 0; boolean right = false;
                    for (Object o : m.getJSONArray("players")) {
                        JSONObject p = (JSONObject) o;
                        if (p.optBoolean("isYou")) { mine++; right = p.optString("playerId").equals(me); }
                    }
                    if (mine != 1 || !right) return "FAIL MULTI gameStarted for " + me + " marks " + mine + " seat(s) as you: " + m;
                }
                case "gameOver" -> {
                    gameOverSeen = true;
                    if (me.equals(ArcanaForgeHost.HUMAN_ID) || !m.optString("reason").equals("ELIMINATED")) {
                        if (!me.equals(ArcanaForgeHost.HUMAN_ID)) return null; // a guest's end: the host bot decides the game
                        String extra = verdict(host);
                        return extra != null ? extra : "GAME OVER winner " + m.opt("winnerId") + " (" + m.optString("reason") + ")";
                    }
                }
                case "mulliganDecision" -> send(host, new JSONObject().put("type",
                        m.optInt("mulliganCount") < 2 && rng.nextInt(100) < 15 ? "mulligan" : "keepHand"));
                case "chooseBottomCards" -> {
                    JSONArray hand = m.getJSONArray("hand");
                    send(host, new JSONObject().put("type", "chooseBottomCards").put("cardIds", sample(hand, m.optInt("cardsToPutOnBottom"))));
                }
                case "stateUpdate" -> {
                    JSONObject st = m.getJSONObject("state");
                    turn = st.optInt("turnNumber");
                    String broken = rules.check(host, m, st, seats);
                    if (broken != null) return broken;
                    String leak = privacy(m, st);
                    if (leak != null) return leak;
                    JSONArray evs = m.optJSONArray("events");
                    if (evs != null) for (int i = 0; i < evs.length(); i++) {
                        JSONObject e = evs.optJSONObject(i);
                        if (e == null || !e.has("isYours")) { badPlay = "event without isYours: " + e; continue; }
                        switch (e.optString("type")) {
                            case "spellCast" -> {
                                if (e.optString("spellName").isEmpty() || !e.optString("spellId").startsWith("f")) badPlay = "spellCast without a card: " + e;
                                if (e.optBoolean("isYours")) ownCasts++; else opponentCasts++;
                            }
                            case "permanentEntered" -> landsPlayed++;
                            default -> { }
                        }
                    }
                    // Arcana's game log comes from state.gameLog (Nov 9: it was always empty)
                    if (turn >= 3 && st.optJSONArray("gameLog") != null && st.getJSONArray("gameLog").length() == 0)
                        return "FAIL LOG game log still empty on turn " + turn;
                    for (Object o : st.getJSONArray("players")) {
                        JSONObject p = (JSONObject) o;
                        if (p.optString("playerId").equals(me) && p.optBoolean("hasLost")) youLost = true;
                    }
                    if (turn > turnLimit && me.equals(ArcanaForgeHost.HUMAN_ID) && System.getenv("SOAK_DUMP_LOG") != null) {
                        // Owner, Dec 2 (detailed game log): SOAK_DUMP_LOG=1 prints the game log the app would show.
                        JSONArray log = st.optJSONArray("gameLog");
                        for (int i = 0; log != null && i < log.length(); i++) {
                            JSONObject l = log.getJSONObject(i);
                            System.out.println("LOG " + (l.has("isYours") ? (l.optBoolean("isYours") ? "[you] " : "[opp] ") : "      ") + l.optString("description"));
                            JSONArray d = l.optJSONArray("details"); // owner, Dec 19 (rules judge): the reasons under this line
                            for (int k = 0; d != null && k < d.length(); k++) if (d.optString(k).startsWith("⚖")) System.out.println("JUDGE   " + d.optString(k));
                        }
                    }
                    if (turn > turnLimit && me.equals(ArcanaForgeHost.HUMAN_ID)) {
                        String extra = verdict(host);
                        return extra != null ? extra : "TURN LIMIT";
                    }
                    if (m.optBoolean("interactive") && turn <= turnLimit) {
                        try { act(host, m, st); }
                        catch (IllegalStateException loop) {
                            if (!"LOOP".equals(loop.getMessage())) throw loop;
                            JSONArray legal = m.optJSONArray("legalActions");
                            List<String> kinds = new ArrayList<>();
                            if (legal != null) for (int i = 0; i < legal.length(); i++) kinds.add(legal.getJSONObject(i).optString("description"));
                            return "FAIL LOOP 100 moves in " + stepKey + " without progress; Forge input " + m.optString("forgeInput")
                                    + "; last error: " + lastError + "; offered " + kinds + "\n" + stacks();
                        }
                        catch (RuntimeException bot) { bot.printStackTrace(); return "FAIL BOT_ERROR (the soak bot, not the bridge) " + bot; }
                    }
                }
                default -> { }
            }
            return null;
        }

        /** Multiplayer: each seat sees only permitted cards, questions and actions. */
        String privacy(JSONObject m, JSONObject st) {
            if (!st.optString("viewingPlayerId").equals(me)) return "FAIL MULTI " + me + " got the table as seen by " + st.optString("viewingPlayerId");
            String handProblem = hands.check(me, st);
            if (handProblem != null) return handProblem;
            JSONObject d = m.optJSONObject("pendingDecision");
            if (d != null && !d.optString("playerId").equals(me)) return "FAIL MULTI " + me + " got " + d.optString("playerId") + "'s question: " + d.optString("prompt");
            JSONArray legal = m.optJSONArray("legalActions");
            if (legal != null) for (int i = 0; i < legal.length(); i++) {
                JSONObject a = legal.getJSONObject(i).optJSONObject("action");
                if (a != null && !a.optString("playerId", me).equals(me)) return "FAIL MULTI " + me + " was offered " + a.optString("playerId") + "'s action " + a;
            }
            return null;
        }

        /** Checks that apply at the end of any game. Null if clean. */
        String verdict(ArcanaForgeHost host) {
            if (spamPass) return null;   // spamPass checks only that the game never crashes (passes during questions are refused)
            List<String> defaulted = new ArrayList<>();
            for (String d : host.defaultedPrompts) if (!d.startsWith("play or draw") && !d.startsWith("coin toss") // both decided on purpose (owner, Nov 9)
                    && !d.startsWith("only possible answer: ")) defaulted.add(d); // not a choice, so not asked (owner, Dec 5)
            if (!defaulted.isEmpty()) return "FAIL DEFAULTED " + defaulted;
            if (!guard.clean()) return "FAIL PROTOCOL " + guard.failures();
            if (badPlay != null) return "FAIL PLAYS " + badPlay;
            // Every seat but this one is an AI or another person; over several turns someone casts a spell.
            if (me.equals(ArcanaForgeHost.HUMAN_ID) && turn >= 8 && opponentCasts == 0) return "FAIL PLAYS no opponent spell reported in " + turn + " turns";
            if (me.equals(ArcanaForgeHost.HUMAN_ID) && turn >= 8 && landsPlayed == 0) return "FAIL PLAYS no land play reported in " + turn + " turns";
            for (Game g : guests) if (!g.guard.clean()) return "FAIL PROTOCOL (seat " + g.me + ") " + g.guard.failures();
            return null;
        }

        /** Dev: the board as the rules see it: each player's life and battlefield by name (a stack counted whole). */
        static String fingerprint(JSONObject st) {
            JSONObject cards = st.optJSONObject("cards");
            StringBuilder b = new StringBuilder();
            JSONArray ps = st.optJSONArray("players");
            for (int i = 0; ps != null && i < ps.length(); i++) b.append(ps.getJSONObject(i).optInt("life")).append(',');
            JSONArray zs = st.optJSONArray("zones");
            for (int i = 0; zs != null && i < zs.length(); i++) {
                JSONObject z = zs.getJSONObject(i);
                if (!"BATTLEFIELD".equalsIgnoreCase(z.getJSONObject("zoneId").optString("zoneType")) && !"Battlefield".equals(z.getJSONObject("zoneId").optString("zoneType"))) continue;
                java.util.TreeMap<String, Integer> n = new java.util.TreeMap<>();
                JSONArray ids = z.optJSONArray("cardIds");
                for (int j = 0; ids != null && j < ids.length(); j++) {
                    JSONObject c = cards == null ? null : cards.optJSONObject(ids.optString(j));
                    if (c != null) n.merge(c.optString("name") + (c.optBoolean("tapped") || c.optBoolean("isTapped") ? "T" : ""), c.optInt("stackCount", 1), Integer::sum);
                }
                b.append('[').append(z.optInt("size")).append(n).append(']');
            }
            return b.toString();
        }

        /** Dev (-Dsoak.engine="Ocelot Pride;Anointed Procession;Plains*8"): put these on every player's battlefield once. */
        static volatile boolean engineSeeded;
        static void seedEngine(ArcanaForgeHost host) throws InterruptedException {
            final forge.game.Game game = host.gameForTest();
            final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            game.getAction().invoke(() -> { try {
                for (forge.game.player.Player p : game.getPlayers()) {
                    for (String item : System.getProperty("soak.engine").split(";")) {
                        String[] nm = item.trim().split("\\*");
                        int n = nm.length > 1 ? Integer.parseInt(nm[1]) : 1;
                        for (int i = 0; i < n; i++) StormProbe.put(game, p, nm[0].replace('_', ' '));
                    }
                    p.gainLife(1, null, null);
                }
                game.getAction().checkStateEffects(true);
            } finally { done.countDown(); } });
            done.await();
        }

        /**
         * Owner, Dec 28 ("it highlights cards that aren't playable"): a highlighted spell or ability the bot tried that
         * asked nothing and never reached the stack. Counted per game and printed as SOAK DUD lines.
         */
        static final java.util.Map<String, Integer> duds = new java.util.concurrent.ConcurrentSkipListMap<>();
        static final java.util.concurrent.atomic.AtomicInteger tries = new java.util.concurrent.atomic.AtomicInteger();
        volatile int casts;
        private int castsWhenTried;
        private String tried;

        private void checkTried(JSONObject d) {
            if (tried != null && d == null && casts == castsWhenTried) {
                duds.merge(tried, 1, Integer::sum);
                System.out.println("SOAK DUD seed=" + seed + " " + stepKey + " " + tried + (errorSinceAct ? " | " + lastError : ""));
            }
            tried = null;
            errorSinceAct = false;
        }

        private void noteTry(JSONArray legal, JSONObject chosen, JSONObject st) {
            String type = chosen.optString("type");
            if (!type.equals("CastSpell") && !type.equals("ActivateAbility")) return;
            for (int i = 0; i < legal.length(); i++) {
                JSONObject a = legal.getJSONObject(i);
                if (!chosen.similar(a.optJSONObject("action"))) continue;
                if (a.optBoolean("isManaAbility")) return;
                JSONObject c = st.getJSONObject("cards").optJSONObject(chosen.optString(type.equals("CastSpell") ? "cardId" : "sourceId"));
                tried = (c == null ? "?" : c.optString("name")) + ": " + a.optString("description");
                castsWhenTried = casts;
                errorSinceAct = false;
                tries.incrementAndGet();
                return;
            }
        }

        String lastActedSig; boolean errorSinceAct;   // dev, side-by-side runs
        void act(ArcanaForgeHost host, JSONObject m, JSONObject st) throws Exception {
            if (System.getProperty("soak.engine") != null && !engineSeeded && st.optInt("turnNumber") >= 2
                    && st.optString("currentStep").contains("MAIN") && host.gameForTest() != null) {
                engineSeeded = true;
                seedEngine(host);
            }
            JSONObject d = m.optJSONObject("pendingDecision");
            checkTried(d);
            if (d != null) {
                if (!answered.add(d.optString("id"))) return; // a re-sent copy
                decisions++;
                decisionTypes.merge(d.optString("type"), 1, Integer::sum);
                final Random was0 = rng;   // dev twin runs: an answer chosen from the question and the board, not history
                if (Boolean.getBoolean("soak.twin")) rng = new Random((d.optString("type") + d.optString("prompt") + d.optJSONArray("options")).replaceAll("\\d+", "#").hashCode() + fingerprint(st).hashCode());   // card ids differ between the runs
                JSONObject response;
                try { response = answer(d).put("decisionId", d.getString("id")); } finally { rng = was0; }
                if (Boolean.getBoolean("soak.trace")) System.out.println("SOAK DECISION " + d.optString("type") + " " + d.optString("prompt").replaceAll("\\d+", "#") + " " + String.valueOf(d.optJSONArray("options")).replaceAll("\\d+", "#") + " -> " + response.toString().replaceAll("\\d+", "#"));   // dev
                send(host, new JSONObject().put("type", "submitAction").put("action", new JSONObject().put("type", "SubmitDecision")
                        .put("playerId", me).put("response", response)));
                return;
            }
            JSONArray legal = m.optJSONArray("legalActions");
            if (legal == null || legal.length() == 0) return;
            String key = st.optInt("turnNumber") + "/" + st.optString("currentStep");
            if (!key.equals(stepKey)) { stepKey = key; actionsThisStep = 0; movesThisStep = 0; blockSent = false; }
            // the game isn't moving: every move is refused or changes nothing (a stuck input, not a slow AI)
            if (++movesThisStep > (Boolean.getBoolean("soak.twin") ? 20000 : Integer.getInteger("soak.maxMoves", 100))) throw new IllegalStateException("LOOP");   // twin: one pass per trigger; soak.maxMoves: big boards with many triggers (side-by-side)
            JSONObject chosen = null;
            // dev, side-by-side runs (-Dsoak.twin=true): act only with nothing on the stack (a game with combined
            // triggers has fewer priority stops mid-resolution), and choose from the board itself, not from how many
            // choices came before, so two runs that reach the same board make the same choice
            final boolean twin = Boolean.getBoolean("soak.twin");
            final Random was = rng;   // (rng is swapped for this choice only)
            if (twin) {
                int onStack = 0;
                JSONArray zsNow = st.optJSONArray("zones");
                for (int i = 0; zsNow != null && i < zsNow.length(); i++)
                    if ("Stack".equals(zsNow.getJSONObject(i).getJSONObject("zoneId").optString("zoneType"))) onStack = zsNow.getJSONObject(i).optInt("size");
                if (onStack > 0) {
                    for (int i = 0; i < legal.length(); i++) if (legal.getJSONObject(i).optString("actionType").equals("PassPriority")) chosen = legal.getJSONObject(i).getJSONObject("action");
                    if (chosen != null) { actions++; send(host, new JSONObject().put("type", "submitAction").put("action", chosen)); return; }
                }
                java.util.List<String> labels = new java.util.ArrayList<>();
                for (int i = 0; i < legal.length(); i++) labels.add(legal.getJSONObject(i).optString("label").replaceAll("\\d+", "#"));
                java.util.Collections.sort(labels);
                rng = new Random((key + fingerprint(st) + labels + actionsThisStep).hashCode());
            }
            try {
            for (int i = 0; i < legal.length(); i++) {
                JSONObject a = legal.getJSONObject(i);
                if (a.optString("actionType").equals("DeclareAttackers")) chosen = attack(a, st);
                if (a.optString("actionType").equals("DeclareBlockers")) chosen = block(a, st);
            }
            if (chosen == null) {
                List<JSONObject> options = new ArrayList<>();
                JSONObject pass = null;
                for (int i = 0; i < legal.length(); i++) {
                    JSONObject a = legal.getJSONObject(i);
                    if (a.optString("actionType").equals("PassPriority")) { pass = a.getJSONObject("action"); continue; }
                    if (!a.optBoolean("isAffordable", true)) continue;
                    if (a.optBoolean("isManaAbility") && rng.nextInt(100) >= 8) continue; // tap for mana only now and then
                    options.add(a.getJSONObject("action"));
                }
                // bounded per step, so a repeatable ability can't loop forever
                if (!options.isEmpty() && actionsThisStep < 6 && rng.nextInt(100) < 70) chosen = options.get(rng.nextInt(options.size()));
                else chosen = pass;
            }
            } finally {
                rng = was;
            }
            if (chosen == null) return;
            if (Boolean.getBoolean("soak.trace")) System.out.println("SOAK TRACE " + key + " " + fingerprint(st) + " -> " + chosen.optString("type") + " " + chosen.optString("abilityId").replaceAll("sa\\d+", "") );   // dev
            actionsThisStep++;
            actions++;
            if (chosen.optString("type").equals("DeclareBlockers")) blockSent = true;
            noteTry(legal, chosen, st);
            send(host, new JSONObject().put("type", "submitAction").put("action", chosen));
        }

        JSONObject attack(JSONObject a, JSONObject st) {
            JSONObject act = new JSONObject(a.getJSONObject("action").toString());
            JSONObject attackers = new JSONObject();
            JSONArray valid = a.optJSONArray("validAttackers");
            JSONObject byAttacker = a.optJSONObject("attackTargetsByAttacker");
            JSONArray anyTarget = a.optJSONArray("validAttackTargets");
            if (valid != null) for (int i = 0; i < valid.length(); i++) {
                if (rng.nextInt(100) >= 50) continue;
                String id = valid.getString(i);
                JSONArray targets = byAttacker != null && byAttacker.optJSONArray(id) != null ? byAttacker.getJSONArray(id) : anyTarget;
                if (targets != null && targets.length() > 0) attackers.put(id, targets.getString(rng.nextInt(targets.length())));
            }
            return act.put("attackers", attackers);
        }

        JSONObject block(JSONObject a, JSONObject st) {
            JSONObject act = new JSONObject(a.getJSONObject("action").toString());
            List<String> attacking = new ArrayList<>();
            JSONObject cards = st.getJSONObject("cards");
            for (String id : cards.keySet()) if (cards.getJSONObject(id).optBoolean("isAttacking")) attacking.add(id);
            JSONObject blockers = new JSONObject();
            JSONArray valid = a.optJSONArray("validBlockers");
            if (valid != null && !attacking.isEmpty()) for (int i = 0; i < valid.length(); i++)
                if (rng.nextInt(100) < 40) blockers.put(valid.getString(i), new JSONArray().put(attacking.get(rng.nextInt(attacking.size()))));
            return act.put("blockers", blockers);
        }

        /** A random but valid answer for every decision type the bridge sends. */
        JSONObject answer(JSONObject d) {
            String type = d.optString("type");
            switch (type) {
                case "YesNoDecision": return new JSONObject().put("type", "YesNoResponse").put("choice", rng.nextBoolean());
                case "ChooseOptionDecision": {
                    int n = d.getJSONArray("options").length();
                    return new JSONObject().put("type", "OptionChosenResponse").put("optionIndex", rng.nextInt(Math.max(1, n)));
                }
                case "ChooseNumberDecision": {
                    int min = d.optInt("minValue"), max = Math.max(min, d.optInt("maxValue", min));
                    long span = Math.min((long) max - min, 20); // Forge's "choose X" can be unbounded (Integer.MAX_VALUE)
                    if (max == Integer.MAX_VALUE) unboundedNumbers++;
                    return new JSONObject().put("type", "NumberChosenResponse").put("number", min + rng.nextInt((int) span + 1));
                }
                case "SelectCardsDecision": {
                    JSONArray opts = d.optJSONArray("options");
                    int n = opts == null ? 0 : opts.length();
                    int min = Math.min(d.optInt("minSelections"), n), max = Math.min(Math.max(min, d.optInt("maxSelections", min)), n);
                    return new JSONObject().put("type", "CardsSelectedResponse").put("selectedCards", sample(opts, min + rng.nextInt(max - min + 1)));
                }
                case "ChooseTargetsDecision": {
                    JSONObject sel = new JSONObject();
                    JSONArray reqs = d.optJSONArray("targetRequirements");
                    JSONObject legal = d.optJSONObject("legalTargets");
                    if (reqs != null) for (int i = 0; i < reqs.length(); i++) {
                        JSONObject r = reqs.getJSONObject(i);
                        String idx = String.valueOf(r.optInt("index"));
                        JSONArray opts = legal == null ? new JSONArray() : legal.optJSONArray(idx);
                        int n = opts == null ? 0 : opts.length();
                        int min = Math.min(r.optInt("minTargets", 1), n), max = Math.min(Math.max(min, r.optInt("maxTargets", 1)), n);
                        sel.put(idx, sample(opts, min + rng.nextInt(max - min + 1)));
                    }
                    return new JSONObject().put("type", "TargetsResponse").put("selectedTargets", sel);
                }
                case "OrderObjectsDecision": {
                    List<Object> objs = new ArrayList<>(d.getJSONArray("objects").toList());
                    Collections.shuffle(objs, rng);
                    return new JSONObject().put("type", "OrderedResponse").put("orderedObjects", new JSONArray(objs));
                }
                case "AssignDamageDecision": // Forge's own default split (lethal in order, rest to the player if trample)
                    return new JSONObject().put("type", "DamageAssignmentResponse").put("assignments", d.getJSONObject("defaultAssignments"));
                case "DistributeDecision": {
                    JSONArray targets = d.getJSONArray("targets");
                    int total = d.optInt("totalAmount"), minEach = d.optInt("minPerTarget");
                    JSONObject dist = new JSONObject();
                    for (int i = 0; i < targets.length(); i++) dist.put(targets.getString(i), minEach);
                    int left = total - minEach * targets.length();
                    while (left-- > 0) { String t = targets.getString(rng.nextInt(targets.length())); dist.put(t, dist.getInt(t) + 1); }
                    return new JSONObject().put("type", "DistributionResponse").put("distribution", dist);
                }
                default:
                    throw new IllegalStateException("soak bot has no answer for " + type + " — add one here");
            }
        }

        JSONArray sample(JSONArray from, int n) {
            List<Object> all = from == null ? new ArrayList<>() : new ArrayList<>(from.toList());
            Collections.shuffle(all, rng);
            return new JSONArray(all.subList(0, Math.max(0, Math.min(n, all.size()))));
        }
    }

    /**
     * Owner, Dec 13 (AI turns of 10–27 s at ~80 permanents): what Forge was busy with during a slow step. Every 200 ms it
     * looks at the running Forge threads and counts the innermost Forge methods (the hot path) and the AI decision that
     * led there. A step over -Dsoak.slowReport seconds (default 8) prints its top entries; the run ends with the totals.
     */
    static final class Sampler extends Thread {
        final Map<String, Integer> paths = new HashMap<>(), ai = new HashMap<>();
        final Map<String, Integer> allPaths = new HashMap<>(), allAi = new HashMap<>();
        final Map<String, Integer> asker = new HashMap<>(), allAsker = new HashMap<>();
        /** Plumbing between a caller and the work: skipped when naming who asked. */
        static final Set<String> GENERIC = Set.of("CardProperty", "CardStateProperty", "Card", "CardState", "GameObject", "CardPredicates",
                "FCollection", "CardCollection", "CardLists", "Iterables", "Visitor", "CardTraitBase", "PlayerCollection", "Zone", "PlayerZone",
                "Game", "ForgeScript", "StaticAbilityContinuous", "CardFactoryUtil", "CardUtil", "TrackableObject", "Expressions", "AbilityUtils");
        int samples, allSamples;
        volatile boolean on = true;
        static final int FRAMES = Integer.getInteger("soak.frames", 3);
        Sampler() { super("soak-sampler"); setDaemon(true); }
        @Override public void run() {
            while (on) {
                try { Thread.sleep(200); } catch (InterruptedException e) { return; }
                for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
                    if (e.getKey() == this || e.getKey().getState() != Thread.State.RUNNABLE) continue;
                    List<String> forgeFrames = new ArrayList<>();
                    String aiFrame = null, ask = null;
                    for (StackTraceElement f : e.getValue()) {
                        String c = f.getClassName();
                        if (!c.startsWith("forge.")) continue;
                        String m = c.substring(c.lastIndexOf('.') + 1) + "." + f.getMethodName();
                        if (forgeFrames.size() < FRAMES && (forgeFrames.isEmpty() || !forgeFrames.get(forgeFrames.size() - 1).equals(m))) forgeFrames.add(m);
                        String simple = c.substring(c.lastIndexOf('.') + 1);
                        if (ask == null && !forgeFrames.isEmpty() && !GENERIC.contains(simple) && !simple.contains("$") && !f.getMethodName().startsWith("lambda$")) ask = m;
                        if (aiFrame == null && c.startsWith("forge.ai.") && !c.startsWith("forge.ai.ComputerUtil")) aiFrame = m;
                    }
                    if (forgeFrames.isEmpty()) continue;
                    synchronized (this) {
                        String path = String.join(" < ", forgeFrames);
                        paths.merge(path, 1, Integer::sum); allPaths.merge(path, 1, Integer::sum);
                        String a = aiFrame == null ? "(not the AI: rules engine)" : aiFrame;
                        ai.merge(a, 1, Integer::sum); allAi.merge(a, 1, Integer::sum);
                        String k = (ask == null ? "(none)" : ask) + "  [" + forgeFrames.get(0) + "]";
                        asker.merge(k, 1, Integer::sum); allAsker.merge(k, 1, Integer::sum);
                        samples++; allSamples++;
                    }
                }
            }
        }
        synchronized void reset() { paths.clear(); ai.clear(); asker.clear(); samples = 0; }
        synchronized String report(String indent, boolean all) {
            Map<String, Integer> p = all ? allPaths : paths, a = all ? allAi : ai, q = all ? allAsker : asker;
            int n = all ? allSamples : samples;
            if (n == 0) return indent + "(no samples)\n";
            StringBuilder b = new StringBuilder();
            b.append(indent).append("AI decision:\n");
            a.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(5)
                    .forEach(x -> b.append(indent).append(String.format("  %3d%%  %s%n", 100 * x.getValue() / n, x.getKey())));
            b.append(indent).append("asked by  [busy in]:\n");
            q.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(all ? 12 : 6)
                    .forEach(x -> b.append(indent).append(String.format("  %3d%%  %s%n", 100 * x.getValue() / n, x.getKey())));
            b.append(indent).append("busy in:\n");
            p.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(all ? 12 : 6)
                    .forEach(x -> b.append(indent).append(String.format("  %3d%%  %s%n", 100 * x.getValue() / n, x.getKey())));
            return b.toString();
        }
    }

    /**
     * A game's state, for comparing the same seeded game with token stacks on and off: each player's life, poison and
     * zone sizes, and every permanent (name, controller, tapped, power/toughness, counters, token) counted, a stack's
     * copies included without making them (its face stands for them). -1: the end (winner).
     */
    static String stepPrint(forge.game.Game g, int turn) {
        StringBuilder b = new StringBuilder("turn ").append(turn);
        if (turn < 0) b.append(" winner ").append(g.getOutcome() == null || g.getOutcome().getWinningPlayer() == null ? "none" : g.getOutcome().getWinningPlayer().getPlayer().getName());
        List<forge.game.player.Player> ps = new ArrayList<>(g.getRegisteredPlayers());
        for (forge.game.player.Player p : ps)
            b.append(" | ").append(p.getName()).append(" life ").append(p.getLife()).append(" poison ").append(p.getPoisonCounters())
                    .append(" hand ").append(p.getZone(forge.game.zone.ZoneType.Hand).size()).append(" library ").append(p.getZone(forge.game.zone.ZoneType.Library).size())
                    .append(" graveyard ").append(p.getZone(forge.game.zone.ZoneType.Graveyard).size()).append(" exile ").append(p.getZone(forge.game.zone.ZoneType.Exile).size());
        java.util.TreeMap<String, Integer> board = new java.util.TreeMap<>();
        int stacked = 0;
        for (forge.game.card.Card c : leaders(g)) {
            stacked += stackCount(c) - 1;
            java.util.TreeMap<String, Integer> counters = new java.util.TreeMap<>();
            for (com.google.common.collect.Multiset.Entry<forge.game.card.CounterType> e : c.getCounters().entrySet()) counters.put(e.getElement().getName(), e.getCount());
            String key = c.getName() + (c.isToken() ? "*" : "") + " @" + ps.indexOf(c.getController()) + (c.isTapped() ? " T" : "")
                    + (c.isCreature() ? " " + c.getNetPower() + "/" + c.getNetToughness() : "") + (counters.isEmpty() ? "" : " " + counters);
            board.merge(key, stackCount(c), Integer::sum);
        }
        return b.append(" || stacked copies ").append(stacked).append(" || ").append(board).toString();
    }

    /** The battlefield as it is, a stack as its face (no copies made). */
    static List<forge.game.card.Card> leaders(forge.game.Game g) {
        return forge.game.ChimeraStacks.leadersOnly(() -> new ArrayList<>(g.getCardsIn(forge.game.zone.ZoneType.Battlefield)));
    }

    /** How many permanents this card stands for: a stack's face counts its copies. */
    static int stackCount(forge.game.card.Card c) {
        return c.getChimeraStackCount();
    }

    /** Owner, Dec 13 (Treasures showed as Dinosaurs): each kind of token on the battlefield and its picture. */
    static void tokenReport(forge.game.Game g) {
        Map<String, String> seen = new java.util.TreeMap<>();
        try {
            for (forge.game.card.Card c : g.getCardsIn(forge.game.zone.ZoneType.Battlefield))
                if (c.isToken()) seen.putIfAbsent(c.getName(), String.valueOf(ArcanaForgeHost.tokenPicture(c)).replace("null", "by name"));
        } catch (RuntimeException ignored) { }
        seen.forEach((k, v) -> System.out.println("SOAK token picture " + k + ": " + v));
    }

    /** Stacks of the threads that matter, for a stall report. */
    static String stacks() {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
            String name = e.getKey().getName();
            if (name.startsWith("Reference") || name.startsWith("Finalizer") || name.startsWith("Signal") || name.startsWith("Common-Cleaner")) continue;
            b.append("  thread ").append(name).append(" (").append(e.getKey().getState()).append(")\n");
            StackTraceElement[] st = e.getValue();
            for (int i = 0; i < Math.min(12, st.length); i++) b.append("      at ").append(st[i]).append('\n');
        }
        return b.toString();
    }

    /** Arcana's bundled decks: precons/*.txt ([COMMANDER] section) and argentum/commander-decks.json. */
    static List<Deck> loadDeckFiles(String paths) throws Exception {
        List<Deck> out = new ArrayList<>();
        for (String path : paths.split(",")) {
            String commander = null;
            List<String> cards = new ArrayList<>();
            for (String line : Files.readAllLines(Path.of(path.trim()))) {
                line = line.trim();
                if (line.startsWith("COMMANDER ")) { commander = line.substring(10).trim(); continue; }
                var m = java.util.regex.Pattern.compile("(\\d+)x?\\s+(.+)").matcher(line);
                if (m.matches()) for (int i = 0; i < Integer.parseInt(m.group(1)); i++) cards.add(m.group(2));
            }
            // Dec 19: a deck without a COMMANDER line is a 60-card deck ("1 @random:Modern": Forge builds one of that format)
            if (commander == null && cards.size() < 60 && ArcanaForgeHost.randomDeckFormat(cards) == null)
                throw new IllegalArgumentException(path + " has no COMMANDER line and is not a 60-card deck");
            out.add(new Deck(Path.of(path.trim()).getFileName().toString().replace(".txt", ""), commander, cards));
        }
        return out;
    }

    static List<Deck> loadDecks(Path assets) throws Exception {
        List<Deck> out = new ArrayList<>();
        try (var files = Files.list(assets.resolve("precons"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".txt")).sorted().toList()) {
                String commander = null, section = "";
                List<String> cards = new ArrayList<>();
                for (String line : Files.readAllLines(f)) {
                    line = line.trim();
                    if (line.startsWith("[")) { section = line; continue; }
                    var m = java.util.regex.Pattern.compile("(\\d+)x?\\s+(.+)").matcher(line);
                    if (!m.matches()) continue;
                    if (section.equals("[COMMANDER]") && commander == null) { commander = m.group(2); continue; }
                    for (int i = 0; i < Integer.parseInt(m.group(1)); i++) cards.add(m.group(2));
                }
                if (commander != null) out.add(new Deck(f.getFileName().toString().replace(".txt", ""), commander, cards));
            }
        }
        JSONArray ai = new JSONArray(Files.readString(assets.resolve("argentum/commander-decks.json")));
        for (int i = 0; i < ai.length(); i++) {
            JSONObject d = ai.getJSONObject(i);
            List<String> cards = new ArrayList<>();
            Object list = d.get("cards"); // {name: count} (or a plain list)
            if (list instanceof JSONObject counts) { for (String n : counts.keySet()) for (int k = 0; k < counts.optInt(n, 1); k++) cards.add(n); }
            else for (Object c : (JSONArray) list) cards.add(String.valueOf(c));
            out.add(new Deck(d.optString("name", d.optString("id")), d.getString("commander"), cards));
        }
        return out;
    }
}
