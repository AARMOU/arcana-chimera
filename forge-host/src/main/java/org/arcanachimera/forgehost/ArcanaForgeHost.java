package org.arcanachimera.forgehost;

import forge.deck.Deck;
import forge.game.Game;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.card.Card;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.gamemodes.match.DrawOfferCoordinator;
import forge.gamemodes.match.HostedMatch;
import forge.gamemodes.match.input.Input;
import forge.gamemodes.match.input.InputPassPriority;
import forge.gamemodes.match.input.InputPayMana;
import forge.gui.GuiBase;
import forge.gui.interfaces.IGuiBase;
import forge.gui.interfaces.IGuiGame;
import forge.item.PaperCard;
import forge.model.FModel;
import forge.player.GamePlayerUtil;
import forge.player.PlayerControllerHuman;
import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Forge as Arcana's rules engine and AI, speaking the same game-message contract as Arcana's
 * {@code LocalArgentumHost}: the UI sends {@code submitAction}/{@code keepHand}/... and receives
 * Argentum-shaped {@code stateUpdate} messages. Forge runs unchanged; this class is the only bridge.
 *
 * <p>Forge's whole GUI is one dynamic proxy: display calls are ignored, and Forge's questions to the
 * player are answered (milestone 1: a logged default; milestone 2: Argentum pending decisions).
 * The human's moves go into Forge through its own {@link PlayerControllerHuman}.
 */
public final class ArcanaForgeHost {
    public static final String HUMAN_ID = "offline-you";
    public static final String AI_ID = "offline-ai";

    private final Consumer<JSONObject> sink;
    /** Forge's "UI thread": one per app process, shared by every game (Forge itself loads once per process). */
    private static final ExecutorService edt = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "forge-edt"); t.setDaemon(true); return t; });
    /** The game Forge's GUI hooks currently talk to. */
    private static volatile ArcanaForgeHost current;
    private final ScheduledExecutorService emitter = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "forge-emit"));
    private static volatile Thread edtThread;
    private final java.util.concurrent.atomic.AtomicLong emitDueAt = new java.util.concurrent.atomic.AtomicLong(Long.MAX_VALUE);

    /**
     * How hard Forge's AI searches (its Monte Carlo playouts on copies of the game), from Arcana's AI difficulty.
     * Forge picks this from GuiBase.isMobile(), which this host can't set (it would also turn off lazy card loading),
     * so without this the AI would ask for desktop strength on a phone.
     */
    public enum AiStrength { OFF, LITE, MAX }
    public volatile AiStrength aiStrength = AiStrength.LITE;
    private volatile Game aiTuned;
    private volatile long lastPlayerActionAt;
    private volatile long gcMsAtAction = -1;
    /**
     * Owner, Nov 9 ("is there any way to speed this up?"): the longest any one AI decision may think, in seconds.
     * Forge's default is 5; 3 cuts the slowest waits (attack planning, big boards) and rarely changes the choice.
     */
    public static volatile int aiTimeoutSeconds = 3;

    /** Total garbage-collection time so far, in ms (Android's runtime stat, else the JVM's), or -1 if unknown. */
    private static long gcMs() {
        try {
            Object v = Class.forName("android.os.Debug").getMethod("getRuntimeStat", String.class).invoke(null, "art.gc.gc-time");
            if (v != null && !String.valueOf(v).isEmpty()) return Long.parseLong(String.valueOf(v));
        } catch (Throwable ignored) { }
        try {
            Object beans = Class.forName("java.lang.management.ManagementFactory").getMethod("getGarbageCollectorMXBeans").invoke(null);
            long total = 0;
            for (Object b : (java.util.List<?>) beans) total += (Long) b.getClass().getMethod("getCollectionTime").invoke(b);
            return total;
        } catch (Throwable ignored) { }
        return -1;
    }
    private volatile String lastBuild = "";
    private final Map<String, SpellAbility> offered = new ConcurrentHashMap<>();
    private volatile HostedMatch match;
    private volatile boolean gameOverSent;
    private volatile boolean lossWatchStarted;

    /**
     * Phone, Nov 13 13:00: eliminated on turn 33, the app heard nothing for 42 s while the AIs played on to turn 38.
     * The "you lost" message below was only sent the next time Forge called this person's screen, and Forge stops
     * calling it once they are out. Look once a second instead, until this person's game is over.
     */
    private void watchForLoss() {
        if (left || gameOverSent) return;
        try {
            Game game = match == null ? null : match.getGame();
            PlayerControllerHuman you = humanController();
            if (game != null && you != null && (game.isGameOver() || you.getPlayer().hasLost())) scheduleIn(0);
            else if (game != null && you != null) watchBusy(game, you);
        } catch (Throwable ignored) { } // the game moved while being read: look again next second
        emitter.schedule(this::watchForLoss, 1, TimeUnit.SECONDS);
    }

    /**
     * Owner, Dec 9 (Build 154): after ordering end-step triggers with several Ocelot Prides and Anointed Procession out,
     * the table sat still for 46 minutes. Forge was making thousands of tokens (correctly, by the rules) until its
     * memory ran out, and nothing said so. While Forge works without asking this person anything, a note every 15 s
     * says it is still working and how big the board is; if its game thread is gone, or its memory stays full for
     * 30 s, the game is reported as stopped (and the next game starts in a fresh Forge process).
     */
    private long busySince, busyNoted, memoryFullSince;
    private boolean stopReported;
    private void watchBusy(Game game, PlayerControllerHuman you) {
        long now = System.currentTimeMillis();
        Input open = you.getInputQueue().getActualInput(you);
        // Forge shows its "lockUI" input while its own thread works: that is not a question for this person
        boolean asking = pending != null || inMulligan || (open != null && !(open instanceof forge.gamemodes.match.input.InputLockUI));
        if (asking) checkShown(you, now);
        else { unshownSince = 0; }
        if (asking || stopReported) { reportSlowWait(now); busySince = 0; busyNoted = 0; busyShown = 0; busyFullShown = false; memoryFullSince = 0; return; }
        if (busySince == 0) { busySince = now; waitSamples.clear(); waitSteps.clear(); waitedForPerson = 0; sampleWait(game); return; }
        long busy = now - busySince;
        if (busy < 10_000) return;
        Runtime rt = Runtime.getRuntime();
        long used = rt.totalMemory() - rt.freeMemory(), max = rt.maxMemory();
        boolean full = used > max / 100 * 97;
        memoryFullSince = full ? (memoryFullSince == 0 ? now : memoryFullSince) : 0;
        int permanents = 0;   // zone sizes: every card, without reading the cards themselves
        for (Player p : game.getPlayers()) permanents += p.getZone(ZoneType.Battlefield).size();
        boolean threadAlive = false;
        StackTraceElement[] gameStack = null;
        for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) { // Forge's game thread pool ("Game AI Eval" is not it)
            // Owner, Dec 12: after a crash the pool's other, idle "Game-" threads live on for a minute, so "a Game-
            // thread is alive" said "still working" for 55 s. The game loop is alive only where a thread is in the game.
            if (!e.getKey().getName().startsWith("Game-") || !e.getKey().isAlive()) continue;
            boolean inGame = false;
            for (StackTraceElement f : e.getValue()) if (f.getClassName().startsWith("forge.game.")) { inGame = true; break; }
            if (!inGame) continue;
            threadAlive = true;
            if (gameStack == null || e.getValue().length > gameStack.length) gameStack = e.getValue();
        }
        if (!threadAlive && game.isGameOver()) return;
        String board = String.format(java.util.Locale.US, "%,d permanents on the battlefield", permanents);
        if (!threadAlive || (memoryFullSince != 0 && now - memoryFullSince >= 30_000)) {
            stopReported = true;
            String why = threadAlive ? "ran out of memory" : "stopped";
            System.err.println("Forge " + why + " after " + busy / 1000 + " s busy, " + board + ", heap " + (used >> 20) + " of " + (max >> 20) + " MB");
            try {
                sink.accept(new JSONObject().put("type", "error").put("code", "FORGE_HOST")
                        .put("message", "Forge " + why + " with " + board + ". This game can't continue; start a new game.")
                        // ForgeRemote reads this: the next game starts in a fresh Forge process
                        .put("engineTimingsMs", new JSONObject().put("usedMb", (int) (used >> 20)).put("undo", "Low memory")));
            } catch (Exception ignored) { }
            return;
        }
        if (now - busyNoted >= 15_000) {   // the details, for the diagnostic report only
            busyNoted = now;
            diag("Forge is still working (" + busy / 1000 + " s) · " + board + (full ? " · memory nearly full" : ""),
                    busy >= 25_000 ? busyIn(gameStack) : "");
        }
        // Owner, Dec 15 ("the waiting messages are too verbose and often"): on screen, a short line after 30 s, then
        // once a minute; memory running out is said at once
        boolean fullNews = full && !busyFullShown;
        if (fullNews || busy >= 30_000 && now - busyShown >= 60_000) {
            busyShown = now;
            busyFullShown |= full;
            note("Forge is still working (" + busy / 1000 + " s)" + (full ? " · memory nearly full" : ""));
        }
    }
    private long busyShown;
    private boolean busyFullShown;

    /**
     * Owner, Dec 28 (14.8 s and 11 s pauses on an AI's turn, and nothing said what it was doing): while Forge works, its
     * game thread is looked at three times a second, and a wait of 3 s or more ends with one line in the diagnostic
     * report: whose turn, and how the time split between trying plays ahead, attacks, blocks, choices and the rules.
     */
    private final Map<String, Integer> waitSamples = new ConcurrentHashMap<>(), waitSteps = new ConcurrentHashMap<>();
    private volatile Thread gameThread;
    private static final String WAITING = "waiting for a player";
    private volatile int waitedForPerson;
    private void sampleWait(Game game) {
        if (busySince == 0 || left || gameOverSent) return;
        try {
            Thread t = gameThread;
            StackTraceElement[] stack = t == null || !t.isAlive() ? null : t.getStackTrace();
            if (stack == null || !inGame(stack)) {
                stack = null;
                Thread[] all = new Thread[Thread.activeCount() + 16];
                int n = Thread.enumerate(all);
                for (int i = 0; i < n && stack == null; i++) if (all[i] != null && all[i].getName().startsWith("Game-")) {
                    StackTraceElement[] st = all[i].getStackTrace();
                    if (inGame(st)) { gameThread = all[i]; stack = st; }
                }
            }
            if (stack != null && waitKind(stack).equals(WAITING)) waitedForPerson++;
            else if (stack != null) {
                Player turn = game.getPhaseHandler().getPlayerTurn();
                waitSamples.merge((turn == null ? "" : turn.getName() + "'s turn: ") + waitKind(stack), 1, Integer::sum);
                // Dec 29: the AI judges its plays on a thread of its own while the game thread only waits for it
                StackTraceElement[] working = waitsForAi(stack) ? aiThreadStack() : null;
                String steps = busyIn(working == null || working.length == 0 ? stack : working);
                if (!steps.isEmpty()) { String[] p = steps.replace(" · busy in: ", "").split(" < "); waitSteps.merge(p[0], 1, Integer::sum); }
            }
        } catch (RuntimeException ignored) { }
        emitter.schedule(() -> sampleWait(game), 330, TimeUnit.MILLISECONDS);
    }
    private static boolean waitsForAi(StackTraceElement[] stack) {
        for (StackTraceElement f : stack) {
            if (f.getClassName().equals("java.util.concurrent.FutureTask")) return true;
            if (f.getClassName().startsWith("forge.")) return false;
        }
        return false;
    }
    private static StackTraceElement[] aiThreadStack() {
        Thread[] all = new Thread[Thread.activeCount() + 16];
        int n = Thread.enumerate(all);
        for (int i = 0; i < n; i++) if (all[i] != null && all[i].getName().equals("Game AI Eval")) return all[i].getStackTrace();
        return null;
    }
    private static boolean inGame(StackTraceElement[] stack) {
        for (StackTraceElement f : stack) if (f.getClassName().startsWith("forge.game.")) return true;
        return false;
    }
    /** What Forge is doing, by the outermost AI step on its game thread. */
    static String waitKind(StackTraceElement[] stack) {
        boolean ai = false, picker = false, attack = false, block = false, play = false, land = false, attackAhead = false;
        for (StackTraceElement f : stack) {
            String c = f.getClassName(), m = f.getMethodName();
            if (c.startsWith("forge.gamemodes.match.input.")) return WAITING; // Forge is idle: another person is choosing
            if (!c.startsWith("forge.ai.")) continue;
            ai = true;
            picker |= c.endsWith("FlatMonteCarloPicker");
            attackAhead |= m.equals("refineAttackWithFlatMonteCarlo");
            land |= m.equals("refineLandChoice");
            attack |= m.equals("declareAttackers");
            block |= m.equals("declareBlockers") || m.equals("declareBlockersFor");
            play |= m.equals("chooseSpellAbilityToPlay");
        }
        if (attackAhead) return "trying attacks ahead";
        if (land) return "trying lands ahead";
        if (picker) return "trying plays ahead";
        if (attack) return "choosing attacks";
        if (block) return "choosing blocks";
        if (play) return "choosing a play";
        return ai ? "other AI choices" : "rules and triggers";
    }
    private void reportSlowWait(long now) {
        if (busySince == 0 || now - busySince < 3_000 || waitSamples.isEmpty()) return;
        if (waitedForPerson > waitSamples.values().stream().mapToInt(Integer::intValue).sum()) return; // mostly a friend's thinking time
        diag("Slow wait " + (now - busySince) / 1000 + " s · " + split(waitSamples, 5), " · most often in " + split(waitSteps, 3));
        waitSamples.clear(); waitSteps.clear();
    }
    /** "a 60%, b 40%": the largest [most] entries. */
    static String split(Map<String, Integer> counts, int most) {
        int total = Math.max(1, counts.values().stream().mapToInt(Integer::intValue).sum());
        List<Map.Entry<String, Integer>> all = new ArrayList<>(counts.entrySet());
        all.sort((a, b) -> b.getValue() - a.getValue());
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : all) if (out.size() < most) out.add(e.getKey() + " " + 100 * e.getValue() / total + "%");
        return String.join(", ", out);
    }
    /**
     * Owner, Dec 12 ("make slow waits explain themselves"): from 25 s on, each "still working" note also says where Forge's
     * game thread is right now: the innermost Forge steps (one per class, newest first), e.g. "busy in: Card.getAbilityText
     * < CardView$CardStateView.updateKeywords < GameAction.checkStaticAbilitiesInner < ...". Several notes in a row show
     * where a long wait goes, for any deck, without a debugger.
     */
    static String busyIn(StackTraceElement[] stack) {
        if (stack == null) return "";
        List<String> steps = new ArrayList<>();
        String lastClass = null;
        for (StackTraceElement f : stack) {
            String c = f.getClassName();
            if (!c.startsWith("forge.") || c.startsWith("forge.util.") || c.startsWith("forge.gamemodes.") || c.contains("$$Lambda") || c.endsWith(".ChimeraStacks")) continue;
            if (f.getMethodName().startsWith("lambda$")) continue;
            String cls = c.substring(c.lastIndexOf('.') + 1);
            if (cls.equals(lastClass)) continue;
            lastClass = cls;
            steps.add(cls + "." + (f.getMethodName().length() > 28 ? f.getMethodName().substring(0, 28) + "…" : f.getMethodName()));   // the report hides words of 32 letters or more
            if (steps.size() == 8) break;
        }
        return steps.isEmpty() ? "" : " · busy in: " + String.join(" < ", steps);
    }
    private volatile Input lastAutoPaid;
    private volatile Input lastPrompted;
    /** Dec 13: the last question answered automatically, and the last one cancelled because the answer didn't take. */
    private volatile Input autoAnswered, autoCancelled;
    private volatile Input lifeAsked; // the payment waiting on "pay with life?"
    /** This person's "always yes" optional triggers (Forge's yieldKey: card and trigger), for this game. */
    private final java.util.Set<String> alwaysAccept = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Owner, Dec 5: "NO · ALWAYS THIS GAME", the same per card and trigger, answered no without asking. */
    private final java.util.Set<String> alwaysDecline = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Card names behind each always answer, for the hand menu's "Ask again" ({@code yieldKey -> "Name (always yes)"}). */
    private final Map<String, String> alwaysNames = new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * Owner, Dec 5 (Cream of the Crop asked "choose cards to put on top" 17 times in a row): "SKIP · REST OF TURN" on a
     * card's repeated follow-up choices. Card id -> the turn it was set on; its choices that turn take the default.
     */
    private final Map<Integer, Integer> skipRestSource = new java.util.concurrent.ConcurrentHashMap<>();
    /** Follow-up choices asked per resolving card this turn ({@code "turn:cardId" -> count}): SKIP is offered from the second. */
    private final Map<String, Integer> followUps = new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * Owner, Dec 5 (the game slowed to 6-20 s per update by turn 35): every table rebuilt the whole game log and ran each
     * line's text clean-up again, up to ~6,000 lines a time. Log entries never change, so each one's text is made once
     * per game: entry -> {line text, detail text}.
     */
    private final Map<forge.game.GameLogEntry, String[]> logCache = java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
    private volatile int mulligans = -1;
    private volatile boolean inMulligan;
    private volatile int chosenAbilityId = -1;
    private int version;
    /** Forge prompts answered with a default instead of the player (milestone 1 gap list). */
    public final List<String> defaultedPrompts = new ArrayList<>();

    /** This view's seat: the host is {@link #HUMAN_ID}; a Wi-Fi/internet guest is the seat it took ("offline-ai", ...). */
    private final String me;
    /** The view that owns the game (the host's); itself for the host. */
    private final ArcanaForgeHost primary;
    /** Every person's view of this game, the host's first. Shared by all views. */
    private final List<ArcanaForgeHost> views;

    public ArcanaForgeHost(Consumer<JSONObject> sink) {
        this.sink = ordered(sink);
        this.me = HUMAN_ID;
        this.primary = this;
        this.views = new java.util.concurrent.CopyOnWriteArrayList<>(new ArrayList<>(java.util.Arrays.asList(this)));
        this.seatIds = new java.util.IdentityHashMap<>();
        if (edtThread == null) edt.submit(() -> { edtThread = Thread.currentThread(); forge.game.ChimeraStacks.setGuiThread(edtThread); });
    }

    /**
     * Dec 15 (soak 34, stacks on: "nonmonotonic stateVersion 48 after 49"): two threads build tables at once (the game's
     * and Forge's UI thread, which acts during a choice), each numbering its table when it starts building it; the one
     * numbered first could be sent second. Every message now goes out one at a time, numbered as it is sent.
     */
    private Consumer<JSONObject> ordered(final Consumer<JSONObject> raw) {
        return m -> {
            synchronized (sendLock) {
                if (m != null && m.has("stateVersion")) {
                    final int v = Math.max(m.optInt("stateVersion"), sentVersion + 1);
                    sentVersion = v;
                    try {   // Android's org.json declares JSONException
                        m.put("stateVersion", v);
                        if (m.optString("interactionEpoch").startsWith("forge-")) m.put("interactionEpoch", "forge-" + v);
                    } catch (Exception e) { /* a number and a string always fit */ }
                }
                if (DROP_QUESTION > 0 && m != null && m.optJSONObject("pendingDecision") != null && ++questionsSent == DROP_QUESTION) return;   // test only
                raw.accept(m);
                if (m != null && "stateUpdate".equals(m.optString("type"))) {
                    JSONObject q = m.optJSONObject("pendingDecision");
                    if (q != null) sentDecisionId = q.optString("id");
                    lastSentAt = System.currentTimeMillis();
                    if (m.optBoolean("interactive") && q == null) lastMoveSentAt = lastSentAt;
                    lastSentWhat = (q != null ? "question " + q.optString("type") + " " + q.optString("id")
                            : m.optBoolean("interactive") ? "your move (" + m.optString("forgeInput") + ")" : "table")
                            + " v" + m.optInt("stateVersion");
                }
            }
        };
    }
    private int sentVersion, questionsSent;
    /** Test only (-Dchimera.test.dropQuestion=N): the Nth question is lost on its way, as on the phone (see checkShown). */
    private static final int DROP_QUESTION = Integer.getInteger("chimera.test.dropQuestion", 0);
    private volatile String sentDecisionId, lastSentWhat = "nothing yet";
    private volatile Object sentForInput;
    private volatile long lastSentAt, lastMoveSentAt;

    /** A guest's view of the host's game: its own messages, questions and hidden cards. */
    private ArcanaForgeHost(ArcanaForgeHost primary, String seatId, Consumer<JSONObject> sink) {
        this.sink = ordered(sink);
        this.me = seatId;
        this.primary = primary;
        this.views = primary.views;
        this.seatIds = primary.seatIds;
    }

    // ---------------------------------------------------------------- multiplayer (Wi-Fi / internet guests)

    private final Map<String, Seat> guestSeats = new LinkedHashMap<>();

    /**
     * Arcana's setGuest: a person takes an opponent seat before the game starts, with their own deck. Their messages
     * come in through {@link #handleFrom}; everything for them goes to {@code guestSink}.
     */
    public synchronized void addGuest(String seatId, Seat seat, Consumer<JSONObject> guestSink) {
        if (primary != this) throw new IllegalStateException("guests join the host's game");
        if (match != null) throw new IllegalStateException("Remote seats must join before the game starts.");
        if (seatId.equals(HUMAN_ID)) throw new IllegalArgumentException("The host's own seat can't be a guest.");
        views.removeIf(v -> v.me.equals(seatId));
        guestSeats.put(seatId, seat);
        ArcanaForgeHost view = new ArcanaForgeHost(this, seatId, guestSink);
        views.add(view);
        try { guestSink.accept(new JSONObject().put("type", "connected").put("playerId", seatId).put("token", "offline")); }
        catch (Exception ignored) { }
    }

    /** True once a person other than the host has a seat. */
    public boolean hasGuests() { return views.size() > 1 || !guestSeats.isEmpty(); }

    /** A message from the person in {@code seatId} (the host is {@link #HUMAN_ID}). */
    public void handleFrom(String seatId, JSONObject message) {
        if (seatId == null || seatId.equals(me)) { handle(message); return; }
        for (ArcanaForgeHost v : views) if (v.me.equals(seatId)) { v.handle(message); return; }
    }

    private volatile boolean left;

    /**
     * A guest disconnected or quit: the AI plays their seat from here (Forge's own takeover, FServerManager.convertToAI),
     * so nobody is left waiting on a person who isn't there. Arcana's message: "X left. The AI is playing their seat now."
     */
    public void guestLeft(String seatId) {
        ArcanaForgeHost view = null;
        for (ArcanaForgeHost v : views) if (!v.me.equals(HUMAN_ID) && v.me.equals(seatId)) view = v;
        if (view == null) return;
        String name = guestSeats.containsKey(seatId) ? guestSeats.get(seatId).name() : "Your friend";
        Game game = match == null ? null : match.getGame();
        PlayerControllerHuman pch = view.humanController();
        view.left = true;
        views.remove(view);
        if (game != null && !game.isGameOver()) {
            if (pch != null) {
                Player p = pch.getPlayer();
                forge.ai.LobbyPlayerAi ai = new forge.ai.LobbyPlayerAi(p.getName(), null);
                p.dangerouslySetController(new forge.ai.PlayerControllerAi(game, p, ai));
                p.getRegisteredPlayer().setPlayer(ai);
                try { view.answers.offer(new JSONObject().put("left", true)); } // a question they were answering: unblock it
                catch (Exception ignored) { } // Android's org.json declares JSONException
                pch.getInputQueue().clearInputs(); // unblocks Forge's game thread if it was waiting on their input
            }
        } else guestSeats.remove(seatId);
        for (ArcanaForgeHost v : views) v.error(name + " left. The AI is playing their seat now.");
        scheduleEmit();
    }

    // ---------------------------------------------------------------- startup

    /** Loads Forge's card database once. {@code assetsDir} is the folder holding Forge's {@code res/}. */
    private static boolean forgeLoaded;
    /** Set true on Android before {@link #initForge}. */
    public static volatile boolean lazyCards;

    /** One seat: a name, its deck as card names (without its commanders), and an optional commander or two (owner, Dec 27). */
    public record Seat(String name, List<String> deck, String commander, String secondCommander) {
        public Seat(String name, List<String> deck, String commander) { this(name, deck, commander, null); }
    }

    /** The part of a commander's name before the comma: "Ghalta, Primal Hunger" → "Ghalta". */
    public static String shortCommander(String commander) {
        if (commander == null) return "";
        String c = commander.trim();
        int slash = c.indexOf(" // ");
        if (slash > 0) c = c.substring(0, slash);
        int comma = c.indexOf(',');
        return (comma > 0 ? c.substring(0, comma) : c).trim();
    }

    private static final java.util.regex.Pattern GENERIC_NAME = java.util.regex.Pattern.compile(
            "(?i)\\s*(|you|player|player \\d+|human|host|guest|guest \\d+|opponent|opponent \\d+|computer|computer \\d+|ai|ai \\d+|ai player|ai player \\d+|offline ai|ai · .*)\\s*");

    /** Owner, Nov 23: AI players are "AI · <commander>"; people show their commander unless they named themselves. */
    public static String seatDisplayName(String name, String commander, boolean person) {
        String n = name == null ? "" : name.trim();
        String c = shortCommander(commander);
        if (c.isEmpty()) return n.isEmpty() ? (person ? "Player" : "AI") : n;
        if (!GENERIC_NAME.matcher(n).matches()) return n;
        return person ? c : "AI · " + c;
    }

    /** Owner, Dec 27: a two-commander player without a name of their own shows both: "AI · Tymna the Weaver & Thrasios". */
    public static String seatDisplayName(String name, String commander, String second, boolean person) {
        String b = shortCommander(second);
        return seatDisplayName(name, b.isEmpty() ? commander : shortCommander(commander) + " & " + b, person);
    }

    /** Two players with the same name get "2", "3"... so attacks and targets still say who is who. */
    public static void dedupeNames(List<String> names) {
        Map<String, Integer> seen = new LinkedHashMap<>();
        for (int i = 0; i < names.size(); i++) {
            String key = names.get(i).toLowerCase(java.util.Locale.ROOT);
            int n = seen.merge(key, 1, Integer::sum);
            if (n > 1) names.set(i, names.get(i) + " " + n);
        }
    }

    private final java.util.IdentityHashMap<RegisteredPlayer, String> seatIds;
    private List<Seat> pendingSeats;
    private java.util.function.Supplier<String> assetsDir;

    /** Arcana-style setup: seats[0] is you, the rest are Forge AIs. The game starts on "createQuickGameLobby". */
    public void prepare(List<Seat> seats, java.util.function.Supplier<String> forgeAssetsDir) { this.pendingSeats = nameBlankSeats(seats); this.assetsDir = forgeAssetsDir; }

    /** Owner, Nov 12: a blank seat name made prompts read "loses the game" and "activated Sauron". Give it a number instead. */
    static List<Seat> nameBlankSeats(List<Seat> seats) {
        List<Seat> named = new ArrayList<>();
        for (int i = 0; i < seats.size(); i++) {
            Seat s = seats.get(i);
            boolean blank = s.name() == null || s.name().trim().isEmpty();
            named.add(blank ? new Seat("Player " + (i + 1), s.deck(), s.commander(), s.secondCommander()) : s);
        }
        return named;
    }

    private static String seatId(int i) { return i == 0 ? HUMAN_ID : i == 1 ? AI_ID : AI_ID + "-" + i; }

    /** The loading screen's progress bar (fraction 0..1, what's happening); set by the app. */
    public static volatile java.util.function.BiConsumer<Float, String> progress;

    private static void progress(float f, String what) {
        java.util.function.BiConsumer<Float, String> p = progress;
        if (p != null) try { p.accept(f, what); } catch (RuntimeException ignored) { }
    }

    private void startPrepared() {
        try {
            progress(0.04f, "Starting Forge…");
            String dir = assetsDir.get(); // unpacks Forge's files the first time after an install (reports its own progress)
            if (!forgeLoaded) progress(0.35f, "Loading Forge's card rules…");
            initForge(dir, this);
            // Owner, Dec 19: AI seats asking for a random deck of a 60-card format get one now (named for the name line below)
            java.util.Map<Integer, GeneratedDeck> generated = new java.util.HashMap<>();
            for (int i = 0; i < pendingSeats.size(); i++) {
                Seat x = guestSeats.getOrDefault(seatId(i), pendingSeats.get(i));
                String randomFormat = randomDeckFormat(x.deck());
                if (randomFormat != null) generated.put(i, formatAiDeck(randomFormat, new java.util.Random()));
            }
            int withCommander = 0;
            for (int i = 0; i < pendingSeats.size(); i++) {
                Seat x = guestSeats.getOrDefault(seatId(i), pendingSeats.get(i));
                if (x.commander() != null && !x.commander().isEmpty()) withCommander++;
            }
            boolean commander = withCommander == pendingSeats.size();
            // Owner, Dec 20 (every format in multiplayer): one table, one format. A Commander deck among 60-card decks
            // would quietly play without Commander rules, so refuse it (the app checks each deck against the room first).
            if (withCommander > 0 && !commander)
                throw new IllegalStateException("every player needs a deck of the same format (" + withCommander + " of "
                        + pendingSeats.size() + " brought a Commander deck)");
            // Owner, Dec 20 ("only the maximum allowed players per format", then "Ffa sounds cool"): 60-card tables seat up
            // to 4 (1 on 1, or Free-for-All), as Commander does
            if (pendingSeats.size() > 4)
                throw new IllegalStateException("tables seat at most 4 players; this one has " + pendingSeats.size());
            // Owner, Nov 23: "it just says AI Player and it's hard to tell who is who when attacking": every player is
            // shown by their commander, e.g. "AI · Ghalta"; a person keeps a name they set themselves.
            List<String> shown = new ArrayList<>();
            for (int i = 0; i < pendingSeats.size(); i++) {
                Seat x = guestSeats.getOrDefault(seatId(i), pendingSeats.get(i));
                boolean person = i == 0;
                for (ArcanaForgeHost v : views) if (v.me.equals(seatId(i))) person = true;
                // a random Standard deck is shown by its name the way a commander is: "AI · Sultai Reanimator"
                shown.add(seatDisplayName(x.name(), generated.containsKey(i) ? generated.get(i).name() : x.commander(),
                        generated.containsKey(i) ? null : x.secondCommander(), person));
            }
            dedupeNames(shown);
            List<RegisteredPlayer> players = new ArrayList<>();
            JSONArray lobby = new JSONArray(), started = new JSONArray();
            java.util.Map<RegisteredPlayer, IGuiGame> guis = new java.util.HashMap<>();
            for (int i = 0; i < pendingSeats.size(); i++) {
                Seat seat = guestSeats.getOrDefault(seatId(i), pendingSeats.get(i));
                progress(0.6f + 0.25f * i / pendingSeats.size(), "Building decks (" + (i + 1) + " of " + pendingSeats.size() + ")…");
                ArcanaForgeHost person = null;
                for (ArcanaForgeHost v : views) if (v.me.equals(seatId(i))) person = v;
                Map<String, Integer> counts = new LinkedHashMap<>();
                for (String c : seat.deck()) counts.merge(c, 1, Integer::sum);
                Deck d = generated.containsKey(i) ? generated.get(i).deck() : deck(seat.name(), counts);
                if (commander) d.getOrCreate(forge.deck.DeckSection.Commander).add(card(seat.commander()), 1);
                if (commander && seat.secondCommander() != null && !seat.secondCommander().isEmpty()) // Partner, Background, ... (owner, Dec 27)
                    d.getOrCreate(forge.deck.DeckSection.Commander).add(card(seat.secondCommander()), 1);
                RegisteredPlayer rp = commander ? RegisteredPlayer.forCommander(d) : new RegisteredPlayer(d);
                // Owner, Nov 13: the host's own player was Forge's default "Human" (or blank) in prompts and the winner line.
                // It is named after its commander now, e.g. "Pay {2}{G}{G} for Summoner's Pact? Pantlaza, Sun-Favored loses the game."
                if (i == 0) GamePlayerUtil.getGuiPlayer().setName(shown.get(i));
                rp.setPlayer(i == 0 ? GamePlayerUtil.getGuiPlayer()
                        : person != null ? new forge.player.LobbyPlayerHuman(shown.get(i)) : GamePlayerUtil.createAiPlayer(shown.get(i), i));
                if (person != null) guis.put(rp, person.guiGame());
                seatIds.put(rp, seatId(i));
                players.add(rp);
                lobby.put(new JSONObject().put("playerId", seatId(i)).put("name", shown.get(i)));
                started.put(new JSONObject().put("playerId", seatId(i)).put("isYou", i == 0));
            }
            if (!unknownCards.isEmpty()) error("Forge doesn't have " + unknownCards.size() + " card(s), left out: " + String.join(", ", unknownCards));
            if (!aliasedCards.isEmpty()) System.out.println("Forge matched card names: " + String.join("; ", aliasedCards));
            match = GuiBase.getInterface().hostMatch();
            for (ArcanaForgeHost v : views) { // each person: their own seat as "you"
                v.match = match;
                JSONArray mine = new JSONArray();
                for (int i = 0; i < started.length(); i++) {
                    String id = started.getJSONObject(i).getString("playerId");
                    mine.put(new JSONObject().put("playerId", id).put("isYou", id.equals(v.me)));
                }
                v.resumeLobby = new JSONObject().put("type", "quickGameLobbyState").put("lobbyId", "offline").put("youPlayerId", v.me)
                        .put("vsAi", views.size() == 1).put("players", lobby);
                v.resumeStarted = new JSONObject().put("type", "gameStarted").put("players", mine);
                v.sink.accept(new JSONObject(v.resumeLobby.toString()));
                v.sink.accept(new JSONObject(v.resumeStarted.toString()));
            }
            applyStartBoard(match);
            progress(0.9f, "Shuffling and dealing opening hands…");
            match.startMatch(rules(commander), null, players, guis, null);
            progress(1f, "Ready");
        } catch (Throwable t) {
            error("Forge could not start the game: " + describe(t));
            t.printStackTrace();
        }
    }

    /**
     * Owner, Dec 12: a Forge error during an AI's turn ended the game loop, and nothing said so: the table showed "Forge
     * is still working" for a minute, then "Forge stopped", and the error itself went only to the console. An error
     * that ends one of Forge's game threads now ends the game at once with what went wrong, which reaches the
     * diagnostics. Installed again after Forge loads (Forge may set its own handler); the one before is still called.
     */
    private static final class CrashHandler implements Thread.UncaughtExceptionHandler {
        final Thread.UncaughtExceptionHandler before;
        CrashHandler(Thread.UncaughtExceptionHandler before) { this.before = before; }
        @Override public void uncaughtException(Thread t, Throwable e) {
            try {
                ArcanaForgeHost h = current;
                if (h != null && t.getName().startsWith("Game-")) h.gameCrashed(e);
            } catch (Throwable ignored) { }
            if (before != null) before.uncaughtException(t, e);
            else { System.err.print("Exception in thread \"" + t.getName() + "\" "); e.printStackTrace(); }
        }
    }

    private static synchronized void installCrashHandler() {
        Thread.UncaughtExceptionHandler now = Thread.getDefaultUncaughtExceptionHandler();
        if (!(now instanceof CrashHandler)) Thread.setDefaultUncaughtExceptionHandler(new CrashHandler(now));
    }

    void gameCrashed(Throwable e) {
        if (stopReported || stopping) return;
        stopReported = true;
        String what = crashSummary(e);
        System.err.println("Forge's game thread ended with an error: " + what);
        Runtime rt = Runtime.getRuntime();
        try {
            sink.accept(new JSONObject().put("type", "error").put("code", "FORGE_HOST")
                    .put("message", "Forge hit an error and stopped this game. This game can't continue; start a new game. Error: " + what)
                    // ForgeRemote reads this: the next game starts in a fresh Forge process
                    .put("engineTimingsMs", new JSONObject().put("usedMb", (int) ((rt.totalMemory() - rt.freeMemory()) >> 20)).put("undo", "Low memory")));
        } catch (Exception ignored) { }
    }

    /** "IllegalStateException: message · at Class.method:line < ... (cause: ...)": what failed, and where in Forge. */
    static String crashSummary(Throwable e) {
        StringBuilder b = new StringBuilder();
        for (Throwable x = e; x != null && b.length() < 1500; x = x.getCause() == x ? null : x.getCause()) {
            if (x != e) b.append(" · caused by ");
            String msg = String.valueOf(x.getMessage());
            b.append(x.getClass().getSimpleName()).append(": ").append(msg.length() > 200 ? msg.substring(0, 200) + "…" : msg);
            int n = 0;
            for (StackTraceElement f : x.getStackTrace()) {
                String c = f.getClassName();
                if (!c.startsWith("forge.") || c.contains("$$Lambda")) continue;
                b.append(n == 0 ? " · at " : " < ").append(c.substring(c.lastIndexOf('.') + 1)).append('.').append(f.getMethodName()).append(':').append(f.getLineNumber());
                if (++n == 10) break;
            }
        }
        return b.toString();
    }

    public static synchronized void initForge(String assetsDir, ArcanaForgeHost owner) {
        // Token-stacks test build (owner, Dec 11: "A", a separate APK): stacks on unless -Dchimera.stacks=false
        forge.game.ChimeraStacks.setEnabled(!"false".equals(System.getProperty("chimera.stacks")));
        current = owner;
        installCrashHandler();
        if (forgeLoaded) return;
        // Forge keeps prefs/caches under user.home; Android has no usable home folder, so use the app's own storage.
        String home = System.getProperty("user.home");
        if (home == null || home.isEmpty() || !new java.io.File(home).canWrite()) System.setProperty("user.home", assetsDir);
        GuiBase.setInterface(guiBase(assetsDir));
        FModel.initialize(null, prefs -> { // phones: parse card scripts on demand instead of all ~30k at start
            prefs.setPref(forge.localinstance.properties.ForgePreferences.FPref.LOAD_CARD_SCRIPTS_LAZILY, lazyCards);
            prefs.setPref(forge.localinstance.properties.ForgePreferences.FPref.YIELD_SKIP_PHASE_DELAY, true);
            // Scry and similar: Forge's plain questions (top/bottom, which to bottom, order), all bridged, instead of
            // dragging cards around the whole library (manipulateCardList; found by the soak test, Nov 8).
            prefs.setPref(forge.localinstance.properties.ForgePreferences.FPref.UI_SELECT_FROM_CARD_DISPLAYS, false);
            prefs.setPref(forge.localinstance.properties.ForgePreferences.FPref.YIELD_SKIP_RESOLVE_DELAY, true);
            // Dec 6: Forge's own replay files (not the app's game history, which the app keeps itself) re-encoded the whole
            // table on every game event and wrote it to storage: 2.3 MB at the start of a 10,000-card game. Nothing reads them.
            // (-Dchimera.keepReplays=true keeps Forge's default, for the proofs that measure what it costs)
            if (!Boolean.getBoolean("chimera.keepReplays"))
                prefs.setPref(forge.localinstance.properties.ForgePreferences.FPref.UI_RECORD_REPLAYS, false);
            return null;
        });
        forgeLoaded = true;
        installCrashHandler();
    }

    /** Starts a one-on-one game: you against Forge's AI. Decks are card name → count. */
    public void startGame(Map<String, Integer> yourDeck, Map<String, Integer> aiDeck) throws Exception {
        startGame(yourDeck, aiDeck, 1);
    }

    /** Test-only with ais > 1: you against that many Forge AIs, each with aiDeck (a four-player table is 3). */
    public void startGame(Map<String, Integer> yourDeck, Map<String, Integer> aiDeck, int ais) throws Exception {
        RegisteredPlayer you = new RegisteredPlayer(deck("You", yourDeck));
        you.setPlayer(GamePlayerUtil.getGuiPlayer());
        List<RegisteredPlayer> players = new ArrayList<>(java.util.Arrays.asList(you));
        JSONArray seen = new JSONArray().put(new JSONObject().put("playerId", HUMAN_ID).put("isYou", true));
        if (ais > 1) seatIds.put(you, HUMAN_ID);
        for (int i = 1; i <= ais; i++) {
            RegisteredPlayer ai = new RegisteredPlayer(deck("AI", aiDeck));
            ai.setPlayer(GamePlayerUtil.createAiPlayer(i == 1 ? "Forge AI" : "Forge AI " + i, i - 1));
            if (ais > 1) seatIds.put(ai, seatId(i));
            players.add(ai);
            seen.put(new JSONObject().put("playerId", seatId(i)).put("isYou", false));
        }
        match = GuiBase.getInterface().hostMatch();
        sink.accept(new JSONObject().put("type", "gameStarted").put("players", seen));
        applyStartBoard(match);
        match.startMatch(rules(commanderRulesForTest), null, players, you, guiGame());
    }

    /**
     * Owner, Dec 19 (Standard, best-of-1): an AI seat whose deck is just this marker gets a fresh random Standard deck
     * built by Forge (standardAiDeck). A seat without a commander already plays Forge's normal 60-card rules (20 life,
     * London mulligan), so no other switch is needed for Standard games.
     */
    public static final String RANDOM_STANDARD_DECK = "@random:Standard";
    /**
     * Owner, Dec 19 ("may as well incorporate the rest of the formats"): "@random:" + a 60-card format's name (Standard,
     * Pioneer, Historic, Modern, Legacy, Vintage, Pauper): Forge builds a random legal deck of that format for the seat.
     */
    public static final String RANDOM_DECK_PREFIX = "@random:";
    public static final java.util.List<String> SIXTY_CARD_FORMATS =
            java.util.Collections.unmodifiableList(java.util.Arrays.asList("Standard", "Pioneer", "Historic", "Modern", "Legacy", "Vintage", "Pauper"));

    /** The format a seat's random-deck marker asks for, or null when the seat brings its own deck. */
    static String randomDeckFormat(List<String> deck) {
        if (deck.size() != 1 || !deck.get(0).startsWith(RANDOM_DECK_PREFIX)) return null;
        String f = deck.get(0).substring(RANDOM_DECK_PREFIX.length());
        return SIXTY_CARD_FORMATS.contains(f) ? f : null;
    }

    /** A deck Forge built for an AI seat: its name (shown as "AI · name") and whether it came from a real archetype. */
    public record GeneratedDeck(Deck deck, String name, boolean archetype) { }

    private static final Object ARCHETYPES_LOCK = new Object();

    /**
     * A random Standard-legal deck for an AI seat. First choice: one of Forge's Standard archetypes (decks modelled on
     * real tournament lists, Standard.lda.dat), with cards that have rotated or been banned passed over by Forge. If
     * that can't give a legal 60, a random two-colour deck from today's Standard cards. Checked against Forge's own
     * Standard rules (sets, bans, 60 cards, 4 copies) before it is used.
     */
    public static GeneratedDeck standardAiDeck(java.util.Random rng) {
        return formatAiDeck("Standard", rng);
    }

    /** A random legal deck of a 60-card format for an AI seat, as for Standard above. */
    public static GeneratedDeck formatAiDeck(String formatName, java.util.Random rng) {
        final forge.game.GameFormat standard = forge.model.FModel.getFormats().get(formatName);
        synchronized (ARCHETYPES_LOCK) {
            // Forge loads its deck models only on desktop start-up; the phone loads cards lazily, so load Standard's here
            if (!forge.deck.CardArchetypeLDAGenerator.ldaArchetypes.containsKey(standard.getName())) {
                try {
                    forge.deck.CardArchetypeLDAGenerator.initializeFormat(standard.getName());
                } catch (RuntimeException e) {
                    System.err.println("Chimera: " + formatName + " deck models not loaded: " + e);
                }
            }
        }
        GeneratedDeck spare = null; // legal, but with too many or too few lands: only if nothing better turns up
        if (forge.deck.CardArchetypeLDAGenerator.ldaArchetypes.containsKey(standard.getName())) {
            for (int attempt = 0; attempt < 6; attempt++) {
                try {
                    Deck d = forge.deck.DeckgenUtil.buildLDACArchetypeDeck(standard, true);
                    if (!legalStandard(standard, d)) continue;
                    GeneratedDeck g = new GeneratedDeck(d, deckTitle(d, d.getName()), true);
                    if (sensibleLands(d)) return g;
                    if (spare == null) spare = g;
                } catch (RuntimeException ignored) { /* an archetype whose cards rotated away: try another */ }
            }
        }
        if (spare != null) return spare;
        final String[] colors = {"White", "Blue", "Black", "Red", "Green"};
        for (int attempt = 0; attempt < 10; attempt++) {
            int a = rng.nextInt(5), b = (a + 1 + rng.nextInt(4)) % 5;
            try {
                Deck d = forge.deck.DeckgenUtil.buildFormatColorDeck(java.util.Arrays.asList(colors[a], colors[b]), standard, true);
                if (legalStandard(standard, d)) return new GeneratedDeck(d, deckTitle(d, null), false);
            } catch (RuntimeException ignored) { /* try other colours */ }
        }
        throw new IllegalStateException("Forge could not build a " + formatName + " deck");
    }

    /** Dec 26: Forge now and then builds a legal 60 with 29 or 30 lands; the AI gets another deck instead. */
    private static boolean sensibleLands(Deck d) {
        int lands = 0;
        for (java.util.Map.Entry<forge.item.PaperCard, Integer> e : d.get(forge.deck.DeckSection.Main)) {
            if (e.getKey().getRules().getType().isLand()) lands += e.getValue();
        }
        return lands >= 20 && lands <= 28;
    }

    private static boolean legalStandard(forge.game.GameFormat standard, Deck d) {
        return d != null && d.has(forge.deck.DeckSection.Main) && d.get(forge.deck.DeckSection.Main).countAll() >= 60
                && standard.getDeckConformanceProblem(d) == null
                && forge.deck.DeckFormat.Constructed.getDeckConformanceProblem(d) == null;
    }

    private static final String[] STYLES = {"Aggro", "Midrange", "Control", "Tempo", "Ramp", "Combo", "Tokens", "Landfall",
            "Prowess", "Reanimator", "Burn"};
    private static final java.util.Map<String, String> GUILDS = new java.util.HashMap<>();
    static {
        String[][] g = {{"W", "Mono-White"}, {"U", "Mono-Blue"}, {"B", "Mono-Black"}, {"R", "Mono-Red"}, {"G", "Mono-Green"},
                {"WU", "Azorius"}, {"UB", "Dimir"}, {"BR", "Rakdos"}, {"RG", "Gruul"}, {"WG", "Selesnya"}, {"WB", "Orzhov"},
                {"UR", "Izzet"}, {"BG", "Golgari"}, {"WR", "Boros"}, {"UG", "Simic"}, {"WUB", "Esper"}, {"UBR", "Grixis"},
                {"BRG", "Jund"}, {"WRG", "Naya"}, {"WUG", "Bant"}, {"WBG", "Abzan"}, {"WUR", "Jeskai"}, {"UBG", "Sultai"},
                {"WBR", "Mardu"}, {"URG", "Temur"}};
        for (String[] x : g) GUILDS.put(x[0], x[1]);
    }

    /**
     * A short name for an AI's Standard deck: its colours (from the cards it plays) and the style its archetype is
     * known by, e.g. "Sultai Control", "Mono-Green Aggro". Forge's own archetype names carry the names of the players
     * whose lists they were modelled on ("Dimir Aggro Arianne Generated Deck").
     */
    static String deckTitle(Deck d, String raw) {
        StringBuilder colors = new StringBuilder();
        int mask = 0;
        for (java.util.Map.Entry<forge.item.PaperCard, Integer> e : d.get(forge.deck.DeckSection.Main)) {
            if (!e.getKey().getRules().getType().isLand()) mask |= e.getKey().getRules().getColor().getColor();
        }
        for (char c : new char[]{'W', 'U', 'B', 'R', 'G'}) {
            if ((mask & forge.card.MagicColor.fromName(c)) != 0) colors.append(c);
        }
        String shade = colors.length() >= 4 ? "Four-Color" : GUILDS.getOrDefault(colors.toString(), "Colorless");
        String style = null;
        String low = raw == null ? "" : raw.toLowerCase(java.util.Locale.ROOT);
        for (String st : STYLES) if (low.contains(st.toLowerCase(java.util.Locale.ROOT))) { style = st; break; }
        if (style == null && low.contains("red deck wins")) style = "Aggro";
        return shade + " " + (style == null ? "Midrange" : style);
    }

    /**
     * Forge's Commander rules (the command-zone choice when your commander dies, CR 903.9a; losing to 21 commander
     * damage, 704.6c) check the Commander *variant*, which Forge's own lobby adds; the game type alone doesn't
     * (phone, Nov 8 19:07: Ayula died and stayed in the graveyard, no question asked).
     */
    private static GameRules rules(boolean commander) {
        GameRules r = new GameRules(commander ? GameType.Commander : GameType.Constructed);
        if (commander) r.addAppliedVariant(GameType.Commander);
        // Owner, Dec 21 (odd windows at the start of the game): Forge's "AI can't play these cards well" warning lists the
        // AI's deck for deck builders; it reached the table as a reveal. Not a game event: off.
        r.setWarnAboutAICards(false);
        return r;
    }

    private volatile boolean commanderRulesForTest;
    /** Test-only: play {@link #startGame} under Commander rules (command zone, commander SBA) with a fixed board. */
    public void setCommanderRulesForTest(boolean on) { commanderRulesForTest = on; }
    /** Test-only: the running Forge game, for rules checks in the soak test (read-only). */
    public Game gameForTest() { return match == null ? null : match.getGame(); }

    /** Test only (SoakTest seat0=ai): Forge's AI plays the host's seat too, so a whole game runs on the real decks. */
    /**
     * Test only (EnterReplacementAudit, Dec 19): the AI answers any question for the host seat, while the game itself
     * stays where it is (its loop keeps waiting for your move), so a test can change the board without AI turns running
     * on another thread at the same time.
     */
    public void aiAnswersHostSeatForTest() {
        PlayerControllerHuman pch = humanController();
        Game game = gameForTest();
        if (pch == null || game == null || game.isGameOver()) return;
        Player p = pch.getPlayer();
        p.dangerouslySetController(new forge.ai.PlayerControllerAi(game, p, new forge.ai.LobbyPlayerAi(p.getName(), null)));
    }

    public void aiPlaysHostSeatForTest() {
        PlayerControllerHuman pch = humanController();
        Game game = gameForTest();
        if (pch == null || game == null || game.isGameOver()) return;
        Player p = pch.getPlayer();
        forge.ai.LobbyPlayerAi ai = new forge.ai.LobbyPlayerAi(p.getName(), null);
        p.dangerouslySetController(new forge.ai.PlayerControllerAi(game, p, ai));
        p.getRegisteredPlayer().setPlayer(ai);
        pch.getInputQueue().clearInputs();
        // nothing prompts this seat any more, so look at the table once a second (as a person watching would)
        Thread t = new Thread(() -> {
            while (!game.isGameOver() && !left) {
                scheduleEmit();
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
            }
            scheduleEmit();
        }, "test-watch");
        t.setDaemon(true);
        t.start();
    }

    private static PaperCard card(String name) {
        PaperCard pc = FModel.getMagicDb().getCommonCards().getCard(name);
        if (pc == null) throw new IllegalArgumentException("Forge has no card named " + name);
        return pc;
    }

    /** Cards Forge doesn't know, left out of the last game's decks (reported to the player). */
    public final List<String> unknownCards = new ArrayList<>();

    public final List<String> aliasedCards = new ArrayList<>();

    /**
     * Forge's card for a deck name. Exact name, then the front face of "A // B", then a unique Forge card whose
     * name ends with this one (Arcana's lists say "Middle School" for Forge's "Vault 75: Middle School").
     */
    public static PaperCard resolveCard(String card) {
        forge.card.CardDb db = FModel.getMagicDb().getCommonCards();
        PaperCard pc = db.getCard(card);
        if (pc == null && card.contains(" // ")) pc = db.getCard(card.substring(0, card.indexOf(" // ")));
        if (pc != null) return pc;
        String k = cardKey(card);
        if (k.isEmpty()) return null;
        List<String> hits = new ArrayList<>();
        for (String x : cardKeys()) if (x.endsWith("_" + k)) hits.add(x);
        if (hits.size() > 1) { // e.g. "The Necropolis": prefer a numbered title prefix ("Vault 12: …") over "Unseal the Necropolis"
            List<String> titled = new ArrayList<>();
            for (String x : hits) if (x.substring(0, x.length() - k.length() - 1).matches("[a-z]+_[0-9]+")) titled.add(x);
            hits = titled;
        }
        if (hits.size() != 1) return null;
        String hit = hits.get(0);
        FModel.getMagicDb().attemptToLoadCard(hit); // lazy mode: the key is its own transformed name
        for (PaperCard u : db.getUniqueCards()) if (cardKey(u.getName()).equals(hit)) return u;
        return null;
    }

    private static volatile java.util.Set<String> cardKeys;

    /** Forge's card-file keys (lazy mode keeps an index of all of them), or every loaded card's key. */
    @SuppressWarnings("unchecked")
    private static java.util.Set<String> cardKeys() {
        java.util.Set<String> keys = cardKeys;
        if (keys != null) return keys;
        keys = new java.util.HashSet<>();
        try {
            Object reader = field(FModel.getMagicDb(), "cardReader");
            for (String f : new String[]{"zipEntriesByCardName", "cardFilesByCardName"}) {
                Object m = field(reader, f);
                if (m instanceof Map<?, ?> map) for (Object x : map.keySet()) keys.add(String.valueOf(x));
            }
        } catch (Exception ignored) { }
        if (keys.isEmpty()) for (PaperCard u : FModel.getMagicDb().getCommonCards().getUniqueCards()) keys.add(cardKey(u.getName()));
        return cardKeys = keys;
    }

    /** Forge's card-file name rule (CardStorageReader.transformName). */
    static String cardKey(String name) {
        String n = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = Character.toLowerCase(n.charAt(i));
            if (c == '\'') continue;
            if ((c < 'a' || c > 'z') && (c < '0' || c > '9')) {
                if (b.length() > 0 && b.charAt(b.length() - 1) == '_') continue;
                if (c == ',' && b.length() > 0) continue;
                c = '_';
            }
            b.append(c);
        }
        int end = b.length();
        if (end > 0 && b.charAt(end - 1) == '_') end--;
        return b.substring(0, end);
    }

    private Deck deck(String name, Map<String, Integer> cards) {
        Deck d = new Deck(name);
        cards.forEach((card, n) -> {
            PaperCard pc = resolveCard(card);
            if (pc == null) { unknownCards.add(card); return; }
            if (!pc.getName().equalsIgnoreCase(card)) aliasedCards.add(card + " → " + pc.getName());
            d.getMain().add(pc, n);
        });
        return d;
    }

    /** This seat's lobby and game-start messages, sent again when its player rejoins after the app was closed. */
    private volatile JSONObject resumeLobby, resumeStarted;

    // ---------------------------------------------------------------- messages from the UI

    public void handle(JSONObject message) {
        Runnable work = () -> { try { handleUnsafe(message); } catch (Exception e) { error("Forge host problem: " + describe(e)); } };
        // see gameTasks: an answer is given by the game thread while it waits for you; if the game moved on before it
        // could, it is given from here, as before
        if (!onGameThread(work)) work.run();
    }

    private void handleUnsafe(JSONObject message) throws Exception {
        if (message.optString("type").equals("submitAction")) { lastPlayerActionAt = System.currentTimeMillis(); gcMsAtAction = gcMs(); }
        String t = message.optString("type");
        if (t.equals("connect")) { sink.accept(new JSONObject().put("type", "connected").put("playerId", me).put("token", "offline")); return; }
        if (t.equals("ping")) { sink.accept(new JSONObject().put("type", "pong")); return; }
        if (t.equals("guestLeft") && primary == this) { guestLeft(message.optString("seatId", AI_ID)); return; }
        if (t.equals("createQuickGameLobby") && primary != this) return; // only the host starts the game
        if (t.equals("createQuickGameLobby") && match == null && pendingSeats != null) { new Thread(this::startPrepared, "forge-start").start(); return; }
        PlayerControllerHuman you = humanController();
        if (you == null) return;
        String mt = message.optString("type");
        if (mt.equals("keepHand") || mt.equals("mulligan") || mt.equals("chooseBottomCards")) {
            String open = inputClassName(you.getInputQueue().getActualInput(you));
            // a late or doubled tap from the opening-hand screen must not answer whatever Forge asks next
            if (!open.equals("InputConfirmMulligan") && !open.equals("InputLondonMulligan")) { scheduleSelf(); return; }
        }
        switch (message.optString("type")) {
            case "submitAction" -> submit(you, message.getJSONObject("action"));
            // Forge's London mulligan deals the new 7 and asks for the bottom cards first, then keep/mulligan.
            // Arcana's order is: new hand → keep or mulligan → bottom cards. The host translates (tuckOffered).
            case "keepHand" -> {
                if (tuckOffered) sink.accept(handMessage("chooseBottomCards", you.getPlayer()).put("cardsToPutOnBottom", tuckCount));
                else ok(you);
            }
            case "mulligan" -> {
                mulligans++;
                if (tuckOffered) { tuckOffered = false; autoMulligan = true; bottom(you, firstHandIds(you, tuckCount)); } // shuffled back anyway
                else cancel(you);
            }
            case "chooseBottomCards" -> {
                if (tuckOffered) { tuckOffered = false; autoKeep = true; }
                bottom(you, message.optJSONArray("cardIds"));
            }
            case "concede" -> you.concede();
            case "coachRequest" -> { // owner, Nov 10: coach mode, "What would the AI do?"
                Thread coachThread = new Thread(() -> {
                    String text;
                    try { text = coach(); } catch (Throwable e) { text = "The coach couldn't think this one through (" + e.getClass().getSimpleName() + ")."; }
                    try { sink.accept(new JSONObject().put("type", "chimeraCoach").put("text", text)); } catch (Exception ignored) { }
                }, "forge-coach");
                coachThread.setDaemon(true); coachThread.start();
            }
            case "requestResync" -> { // after a reconnect: send the open question or mulligan offer again
                // Owner, Nov 21: a guest whose app Android closed comes back with nothing on screen. "resume" asks
                // for its seat and the game start again first, then the table and any open question as usual.
                if (message.optBoolean("resume") && resumeLobby != null && resumeStarted != null) {
                    sink.accept(new JSONObject(resumeLobby.toString()));
                    sink.accept(new JSONObject(resumeStarted.toString()).put("chimeraResumed", true)); // the same game: the app keeps its stops
                    lastPrompted = null;
                }
                Input now = you.getInputQueue().getActualInput(you);
                String kind = inputClassName(now);
                // Owner, Dec 15: for the report, whether this host had sent what Forge is asking (see checkShown)
                diag("The app asked for a refresh; last sent: " + lastSentWhat + ", " + (System.currentTimeMillis() - lastSentAt) / 1000
                        + " s ago; Forge is asking: " + (pending != null ? pending.json().optString("type") + " " + pending.id() : kind), "");
                if (kind.equals("InputConfirmMulligan") || kind.equals("InputLondonMulligan")) lastPrompted = null;
                if (pending != null) emitDecision(); else scheduleSelf();
            }
            case "arcanaSaveOffline" -> { } // sent when the app goes to the background; Forge games aren't saved yet, so nothing to say
            case "requestUndo" -> { // owner, Nov 23: take back your last play (Forge restores the copy from your previous prompt)
                if (!you.tryUndoLastAction()) {
                    String why = undoWhy(you.getPlayer().getGame(), you);
                    error("Can't undo: " + (why == null ? "nothing to take back" : why) + ".");
                    scheduleSelf();
                }
            }
            case "setRespondToOwnStack" -> respondToOwnStack = message.optBoolean("enabled");
            case "setQuietOpponentTurns" -> quietOpponentTurns = message.optBoolean("enabled");
            case "setPassToMyTurn" -> fastPass = message.optBoolean("enabled");
            case "chimeraForgetAlways" -> { // owner, Dec 5: the hand menu's "Ask again"
                int n = alwaysNames.size();
                alwaysAccept.clear(); alwaysDecline.clear(); alwaysNames.clear();
                if (lifePayRule != null) { lifePayRule = null; n++; }
                note(n == 0 ? "Nothing was set to always." : "Triggers will ask again (" + n + (n == 1 ? " card" : " cards") + " reset).");
                scheduleSelf();
            }
            default -> { }
        }
    }

    private static String undoNote(Game game, PlayerControllerHuman you) {
        try {
            if (game == null || you == null) return "-";
            if (you.canUndoLastAction()) return game.getUndoManager().depth() + " steps";
            String why = undoWhy(game, you);
            return why == null ? "none" : why;
        } catch (RuntimeException e) {
            return "?";
        }
    }

    /** Owner, Nov 23: why undo isn't possible right now, in Forge's words ("Card drawn", "Opponent acted"...). */
    private static String undoWhy(Game game, PlayerControllerHuman you) {
        if (game == null) return "the game hasn't started";
        if (game.getPhaseHandler().getPriorityPlayer() != you.getPlayer()) return "wait until it's your priority";
        String why = game.getUndoManager().whyNot();
        if (why == null || why.trim().isEmpty()) return "nothing to take back yet";
        why = why.trim();
        if (why.endsWith(".")) why = why.substring(0, why.length() - 1);
        return why.equals("Phase Begin") ? "a new step began" : why.toLowerCase(java.util.Locale.ROOT).equals("undo is off") ? "undo is off" : why;
    }

    /** Presses Forge's OK/Cancel on the live input (the controller's own relay lags behind headless). */
    private static void ok(PlayerControllerHuman you) {
        Input input = you.getInputQueue().getActualInput(you);
        if (input != null) input.selectButtonOK();
    }

    private static void cancel(PlayerControllerHuman you) {
        Input input = you.getInputQueue().getActualInput(you);
        if (input != null) input.selectButtonCancel();
    }

    private volatile boolean tuckOffered, autoKeep, autoMulligan, youChosePlay;
    private volatile int tuckCount;

    private JSONArray firstHandIds(PlayerControllerHuman you, int n) {
        JSONArray ids = new JSONArray();
        for (Card c : you.getPlayer().getCardsIn(ZoneType.Hand)) { if (ids.length() >= n) break; ids.put(cardId(c)); }
        return ids;
    }

    private void bottom(PlayerControllerHuman you, JSONArray ids) throws Exception {
        Input input = you.getInputQueue().getActualInput(you);
        if (input == null || ids == null) return;
        for (int i = 0; i < ids.length(); i++)
            for (Card c : you.getPlayer().getCardsIn(ZoneType.Hand))
                if (cardId(c).equals(ids.getString(i))) input.selectCard(c, null, null);
        ok(you);
    }

    private JSONObject handMessage(String type, Player p) throws Exception {
        JSONArray hand = new JSONArray();
        JSONObject cards = new JSONObject();
        for (Card c : p.getCardsIn(ZoneType.Hand)) { hand.put(cardId(c)); cards.put(cardId(c), card(c, ZoneType.Hand)); }
        return new JSONObject().put("type", type).put("hand", hand).put("cards", cards)
                .put("forgeHandZone", p.getZone(ZoneType.Hand).size()).put("forgeLibrary", p.getCardsIn(ZoneType.Library).size());
    }

    /** For "choose N" prompts (e.g. discard to hand size): pick the first N valid choices so OK is accepted. */
    private static void autoSelectMinimum(Input input) {
        Object min = field(input, "min"), choices = field(input, "validChoices");
        if (!(min instanceof Integer n) || !(choices instanceof Iterable<?> it)) return;
        int picked = 0;
        for (Object o : it) {
            if (picked >= n) break;
            if (o instanceof Card c && input.selectCard(c, null, null)) picked++;
        }
    }

    private static Object field(Object o, String name) {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            try { java.lang.reflect.Field f = k.getDeclaredField(name); f.setAccessible(true); return f.get(o); }
            catch (NoSuchFieldException e) { /* keep looking up the hierarchy */ }
            catch (ReflectiveOperationException e) { return null; }
        }
        return null;
    }

    /**
     * Forge creates anonymous subclasses for some human inputs, such as the cleanup discard; getSimpleName() is empty
     * on those, so the prompt was answered automatically. Classify through the nearest named superclass.
     * (Found by Goose's four-seat proof, PR #17.)
     */
    static String inputClassName(Input input) {
        if (input == null) return "";
        for (Class<?> c = input.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            String name = c.getSimpleName();
            if (!name.isEmpty()) return name;
        }
        return "UnknownInput";
    }

    /** JSONObject keys on both desktop org.json and Android (Android's JSONObject has only keys()). */
    /** Dev, side-by-side runs (-Dchimera.canonicalOrder=true): declare in an order that doesn't depend on card ids. */
    private static List<String> devCanonical(List<String> ids, Map<String, ?> entities) {
        if (Boolean.getBoolean("chimera.canonicalOrder")) {
            ids.sort(java.util.Comparator.comparing(id -> entities.get(id) instanceof Card c ? c.getName() + "|" + c.isTapped() + "|" + c.getNetPower() : String.valueOf(entities.get(id))));
        }
        return ids;
    }

    private static List<String> keys(JSONObject o) {
        List<String> out = new ArrayList<>();
        for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) out.add(it.next());
        return out;
    }

    private static int intField(Object o, String name) {
        try { java.lang.reflect.Field f = o.getClass().getDeclaredField(name); f.setAccessible(true); return f.getInt(o); }
        catch (ReflectiveOperationException e) { return 1; }
    }

    private void submit(PlayerControllerHuman you, JSONObject action) throws Exception {
        String type = action.optString("type");
        if (type.equals("SubmitDecision")) { answer(action.optJSONObject("response") == null ? new JSONObject() : action.getJSONObject("response")); return; }
        if (type.equals("DeclareAttackers") || type.equals("DeclareBlockers")) { declareCombat(you, action); return; }
        if (type.equals("PassPriority")) {
            // Only when Forge is offering priority (or a combat declaration, where OK means "none"); never while a
            // question is open, so a stray pass can't answer it (from Goose's PR #19).
            Input now = you.getInputQueue().getActualInput(you);
            String kind = inputClassName(now);
            if (pending != null || !(now instanceof InputPassPriority || kind.equals("InputAttack") || kind.equals("InputBlock"))) {
                // Owner list, Nov 10: Pass while a question is open brings the question back instead of a refusal.
                if (pending != null) { emitDecision(); return; }
                reject("Forge isn't offering a pass right now; answer the open question first.");
                scheduleEmit();
                return;
            }
            ok(you);
            return;
        }
        SpellAbility sa = offered.get(key(type, action.optString("cardId", action.optString("sourceId")), action.optString("abilityId")));
        if (sa == null) { reject("You can't do that right now (not enough mana, or it's no longer available)."); scheduleEmit(); return; }
        chosenAbilityId = sa.getId();
        castingNow = sa;
        Input input = you.getInputQueue().getActualInput(you);
        if (input == null || !input.selectAbility(sa)) { reject("That couldn't be done right now: " + sa); scheduleEmit(); }
    }

    // ---------------------------------------------------------------- state out to the UI

    /**
     * Coalesces Forge's GUI callbacks into one table update: 40 ms when Forge is waiting on the player, 300 ms while
     * its game thread is busy (AI turns), so the table isn't rebuilt for every callback while the AI is thinking.
     * An update is never dropped: one is always due after the latest callback.
     */
    /** Anything changed: every person's table updates (each from their own seat). */
    private void scheduleEmit() {
        for (ArcanaForgeHost v : views) v.scheduleSelf();
    }

    private void scheduleSelf() { scheduleIn(waitingOnPlayer() ? 40 : 300); }

    /** Opening hands: look again in 300 ms until turn 1 starts (nothing else wakes a person who has kept, see emit). */
    private void recheckMulligan() { scheduleIn(300); }

    private void scheduleIn(long delay) {
        if (left) return;
        long due = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delay);
        while (true) {
            long current = emitDueAt.get();
            if (current <= due) return; // an update is already due sooner; it will read the latest state
            if (emitDueAt.compareAndSet(current, due)) break;
        }
        emitter.schedule(() -> {
            if (System.nanoTime() < emitDueAt.get()) return; // superseded by a later due time... handled by its own task
            emitDueAt.set(Long.MAX_VALUE);
            emitSafely();
        }, delay, TimeUnit.MILLISECONDS);
    }

    private boolean waitingOnPlayer() {
        if (pending != null) return true;
        PlayerControllerHuman you = humanController();
        Input input = you == null ? null : you.getInputQueue().getActualInput(you);
        return input != null && !"InputLockUI".equals(inputClassName(input));
    }

    private volatile int raceRetries;

    /**
     * Forge's cost check asks the paying player which creatures/artifacts to tap for Convoke, Improvise and
     * Waterbend, even when only testing. For you, that question would block this thread forever, so such
     * spells are offered and Forge settles the payment when you cast (scenario F stalled on Stoke the Flames).
     */
    private static boolean asksWhilePricing(SpellAbility sa) {
        Card host = sa.getHostCard();
        return host != null && (host.hasKeyword(forge.game.keyword.Keyword.CONVOKE) || host.hasKeyword(forge.game.keyword.Keyword.IMPROVISE))
                || sa.hasParam("TapCreaturesForMana") || (sa.getMaxWaterbend() != null && sa.getMaxWaterbend() > 0);
    }
    /**
     * Whether you can pay for {@code sa}, without ever letting Forge stop to ask you something while it only checks.
     * Forge's cost check asks the payer during the check for Convoke/Improvise, Emerge, Offering, Delve, Assist,
     * "up to" reductions...; asked on this (non-game) thread, that question would wait forever (scenario F; soak 517:
     * an Eldrazi Emerge spell). Any such question aborts the check; the spell is offered and Forge asks when you cast.
     */
    /** Owner, Nov 9 ("Not enough mana for that"): abilities whose payment failed, with the mana you had then. */
    private final Map<String, String> failedPayments = new java.util.concurrent.ConcurrentHashMap<>();
    private static String payKey(SpellAbility sa) { return (sa.getHostCard() == null ? "" : sa.getHostCard().getId()) + "|" + sa.getDescription(); }
    private static String manaNow(Player me) {
        int untapped = 0;
        for (Card c : me.getCardsIn(ZoneType.Battlefield)) if (!c.isTapped() && !c.getManaAbilities().isEmpty()) untapped++;
        return untapped + "/" + me.getManaPool().totalMana() + "/" + me.getGame().getPhaseHandler().getTurn();
    }

    /**
     * Phone, Nov 13 (Kappa Cannoneer, {5}{U} Improvise): shown as playable from the turn it was drawn and cancelled
     * with "Not enough mana" eight times, because Convoke and Improvise spells are always offered (their real check
     * would stop to ask). This is a count that never asks: your mana, plus one for every untapped card that could
     * help pay. Only a spell that count cannot reach is held back. It leans towards offering: a mana rock counts
     * twice, commander tax is ignored, and with any cost reducer in play, or X in the cost, the spell is offered.
     */
    private static boolean clearlyShort(SpellAbility sa, Player me) {
        try {
            Card host = sa.getHostCard();
            if (host == null || sa.getPayCosts() == null || sa.getPayCosts().getCostMana() == null) return false;
            boolean convoke = host.hasKeyword(forge.game.keyword.Keyword.CONVOKE), improvise = host.hasKeyword(forge.game.keyword.Keyword.IMPROVISE);
            boolean waterbend = sa.getMaxWaterbend() != null && sa.getMaxWaterbend() > 0; // Dec 28: Aang's Iceberg, offered with too little mana
            if ((!convoke && !improvise && !waterbend) || sa.hasParam("TapCreaturesForMana")) return false; // other helpers: leave it to Forge
            forge.card.mana.ManaCost cost = sa.getPayCosts().getTotalMana();
            if (cost == null || cost.countX() > 0) return false;
            for (ZoneType zone : new ZoneType[] { ZoneType.Battlefield, ZoneType.Command })
                for (Card c : me.getGame().getCardsIn(zone))
                    for (forge.game.staticability.StaticAbility st : c.getStaticAbilities()) {
                        String mode = st.getParam("Mode");
                        if (mode != null && mode.contains("ReduceCost")) return false;
                    }
            int have = forge.ai.ComputerUtilMana.getAvailableManaEstimate(me, true) + me.getManaPool().totalMana();
            for (Card c : me.getCardsIn(ZoneType.Battlefield)) {
                if (c.isTapped()) continue;
                if (((convoke || waterbend) && c.isCreature()) || ((improvise || waterbend) && c.isArtifact())) have++;
            }
            return have < cost.getCMC();
        } catch (RuntimeException e) { return false; } // could not count: offer it, as before
    }

    /**
     * Owner, Dec 29 ("Kappa cannoneer pretty much always shows highlighted ... but I don't have the mana"): {@link
     * #clearlyShort} doesn't look at colors, counts a mana rock twice and gives up when anything in play reduces costs.
     * This is Forge's own price check, taxes and reductions included, with "which cards help pay?" answered here: every
     * untapped card that can help and makes no mana, and then each choice of up to {@value #ROCKS} that do (a rock tapped
     * for improvise makes no mana). True as soon as one way pays; also true whenever this could not be worked out.
     */
    private boolean payableWithHelpers(SpellAbility sa, Player me) {
        Card host = sa.getHostCard();
        if (host == null || sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) return true;
        forge.card.mana.ManaCost printed = sa.getPayCosts().getTotalMana();
        if (printed == null || printed.countX() > 0) return true;
        List<Card> makers = new ArrayList<>();
        for (Card c : forge.ai.ComputerUtilMana.getAvailableManaSources(me, true))
            if (c.isInPlay() && !c.isTapped() && (c.isArtifact() || c.isCreature())) makers.add(c);
        int choices = 1 << Math.min(ROCKS, makers.size());
        forge.game.card.CardCollection before = new forge.game.card.CardCollection(sa.getTappedForConvoke());
        PlayerControllerHuman you = humanController();
        Input asking = you == null ? null : you.getInputQueue().getInput();
        for (int choice = 0; choice < choices; choice++) for (boolean leastFlexibleFirst : new boolean[] { true, false }) {
            java.util.Set<Card> kept = new java.util.HashSet<>();   // cards that stay mana sources
            for (int i = 0; i < makers.size(); i++) if (i >= ROCKS || (choice & 1 << i) == 0) kept.add(makers.get(i));
            List<Card> helping = new ArrayList<>();
            PRICING.set(true);
            PlayerControllerHuman.CHIMERA_HELPERS.set((cost, untapped, artifacts, creatures, most) -> {
                List<Card> can = new ArrayList<>();
                for (Card c : untapped) if (!kept.contains(c) && !helping.contains(c) && c != host) can.add(c);
                // convoke pays colors too: cards of fewer colors take their color first
                can.sort(java.util.Comparator.comparingInt(c -> (leastFlexibleFirst ? 1 : -1) * Integer.bitCount(c.getColor().getColor() & 31)));
                Map<Card, forge.card.mana.ManaCostShard> chosen = forge.ai.ComputerUtilMana.getConvokeOrImproviseFromList(cost, can, artifacts, creatures);
                if (most != null) while (chosen.size() > most) chosen.remove(chosen.keySet().iterator().next());
                helping.addAll(chosen.keySet());
                return chosen;
            });
            try {
                forge.game.mana.ManaCostBeingPaid left = forge.ai.ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, me, true, 0, false);
                if (left == null || left.isPaid()) return true;
                forge.ai.ComputerUtilMana.CHIMERA_NOT_SOURCES.set(helping);
                sa.getTappedForConvoke().addAll(helping);
                if (forge.ai.ComputerUtilMana.canPayManaCost(left, sa, me, false) || filterPlan(left, sa, me, helping) != null) return true;
            } catch (AskedWhilePricing asked) {
                if (you != null) { Input stale = you.getInputQueue().getInput(); if (stale != null && stale != asking) you.getInputQueue().removeInput(stale); }
                return true; // something else needs an answer: Forge asks when you cast
            } catch (RuntimeException e) {
                return true;
            } finally {
                PlayerControllerHuman.CHIMERA_HELPERS.remove();
                forge.ai.ComputerUtilMana.CHIMERA_NOT_SOURCES.remove();
                sa.clearTappedForConvoke();
                sa.getTappedForConvoke().addAll(before);
                PRICING.set(false);
            }
            if (!host.hasKeyword(forge.game.keyword.Keyword.CONVOKE)) break; // the order only matters for colors
        }
        return false;
    }
    private static final int ROCKS = 5;

    // ---- Mana that costs mana (owner, Dec 29: "Voice of victory didn't highlight as playable" with a Plains and a
    // Skycloud Expanse, "{1}, {T}: Add {W}{U}"). Forge picks one land at a time, keeping lands back for the other cards in
    // your hand (a blue one there kept the Expanse for last, with nothing left to run it), and spends what a filter makes
    // at once, on whichever part of the cost comes first. So when Forge says a cost can't be paid and you have a filter
    // land or a Signet, the way to tap is worked out here, and an automatic payment then taps exactly that.
    // ManaPriceAudit compares this with trying everything; Z-filter-lands and Z-filter-random really cast.

    /** One use of a mana ability: what it makes and, for a filter, which floating mana pays for it (-1: nothing). */
    private record Tap(SpellAbility ability, int[] makes, int paidWith) { }
    private static final String[] MANA = { "W", "U", "B", "R", "G", "C" };

    static boolean payableWithFilters(SpellAbility sa, Player me) {
        if (sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost() || !hasFilter(me)) return false;
        forge.game.mana.ManaCostBeingPaid need = forge.ai.ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, me, true, 0, false);
        return need != null && filterPlan(need, sa, me, java.util.Collections.emptyList()) != null;
    }

    private static boolean hasFilter(Player me) {
        for (Card c : me.getCardsIn(ZoneType.Battlefield)) if (!c.isTapped()) for (SpellAbility ma : c.getManaAbilities()) if (ma.getPayCosts() != null && ma.getPayCosts().hasManaCost()) return true;
        return false;
    }

    /** An ability that only taps (and, for a filter, costs one mana) and simply makes mana; null for everything else. */
    private static List<int[]> simplyMakes(SpellAbility ma, SpellAbility paidFor, Player me, boolean painful) {
        forge.game.spellability.AbilityManaPart part = ma.getManaPart();
        if (part == null || ma.getPayCosts() == null || ma.getSubAbility() != null && !(painful && ma.getSubAbility().getApi() == forge.game.ability.ApiType.DealDamage && ma.getSubAbility().getSubAbility() == null) || !ma.getPayCosts().hasTapCost()
                || !ma.getPayCosts().getCostParts().stream().allMatch(p -> p instanceof forge.game.cost.CostPartMana || p instanceof forge.game.cost.CostTap || painful && p instanceof forge.game.cost.CostPayLife)
                || ma.getPayCosts().hasManaCost() && ma.getPayCosts().getTotalMana().getCMC() != 1) return null;
        ma.setActivatingPlayer(me);
        if (!ma.canPlay() || !part.meetsManaRestrictions(paidFor)) return null;
        String amount = ma.getParamOrDefault("Amount", "1");
        if (!amount.matches("[1-4]")) return null;
        int many = Integer.parseInt(amount);
        List<int[]> out = new ArrayList<>();
        if (part.isComboMana()) {
            if (ma.hasParam("Each") || part.getOrigProduced().contains("Different")) return null;
            List<Integer> colors = new ArrayList<>();
            for (String c : part.getComboColors(ma).trim().split(" ")) { int k = java.util.Arrays.asList(MANA).indexOf(c); if (k < 0) return null; if (!colors.contains(k)) colors.add(k); }
            combos(colors, 0, many, new int[6], out);
        } else if (part.isAnyMana()) {
            for (int k = 0; k < 5; k++) { int[] one = new int[6]; one[k] = many; out.add(one); }
        } else {
            String made = part.isSpecialMana() ? null : part.mana(ma);
            if (made == null || !made.matches("[WUBRGC]( [WUBRGC])*")) return null;
            int[] all = new int[6];
            for (String c : made.split(" ")) all[java.util.Arrays.asList(MANA).indexOf(c)] += many;
            out.add(all);
        }
        return out;
    }

    private static void combos(List<Integer> colors, int from, int left, int[] so, List<int[]> out) {
        if (left == 0) { out.add(so.clone()); return; }
        for (int i = from; i < colors.size(); i++) { so[colors.get(i)]++; combos(colors, i, left - 1, so, out); so[colors.get(i)]--; }
    }

    /**
     * How to tap for {@code need} with at least one filter, lands first and then the filters in order, with as few
     * cards as possible; null when there's no way (or the board is too large to say). Lands that cost life or hurt are
     * used only when it takes one. {@code helping}: cards already tapped to help pay.
     */
    private static List<Tap> filterPlan(forge.game.mana.ManaCostBeingPaid need, SpellAbility sa, Player me, java.util.Collection<Card> helping) {
        List<Tap> plan = filterPlan(need, sa, me, helping, false);
        return plan != null || me.getLife() < 6 ? plan : filterPlan(need, sa, me, helping, true);
    }

    private static List<Tap> filterPlan(forge.game.mana.ManaCostBeingPaid need, SpellAbility sa, Player me, java.util.Collection<Card> helping, boolean painful) {
        forge.game.mana.ManaPool pool = me.getManaPool();
        byte[] atom = new byte[6];
        int[] have = new int[6];
        for (int k = 0; k < 6; k++) { atom[k] = (byte) forge.card.mana.ManaAtom.fromName(MANA[k]); have[k] = pool.getAmountOfColor(atom[k]); }
        // the colored part of the cost: for each symbol, which mana pays it
        List<Integer> symbols = new ArrayList<>();
        int generic = 0;
        for (forge.card.mana.ManaCostShard shard : need.getUnpaidShards()) {
            if (shard == forge.card.mana.ManaCostShard.X || shard.isSnow()) return null;
            if (shard == forge.card.mana.ManaCostShard.GENERIC) { generic++; continue; }
            symbols.add(paidBy(shard, atom, pool));
        }
        symbols.sort(java.util.Comparator.comparingInt(Integer::bitCount));
        if (symbols.size() + generic == 0) return null;
        // each card's uses; cards that can do the same are one kind
        Map<String, List<List<Tap>>> kinds = new java.util.TreeMap<>();
        int most = 0;
        for (int k = 0; k < 6; k++) most += have[k];
        for (Card c : me.getCardsIn(ZoneType.Battlefield)) {
            if (c.isTapped() || c.getManaAbilities().isEmpty() || helping.contains(c)) continue;
            List<Tap> uses = new ArrayList<>();
            StringBuilder kind = new StringBuilder();
            boolean filter = false;
            int best = 0;
            for (SpellAbility ma : c.getManaAbilities()) {
                List<int[]> makes = simplyMakes(ma, sa, me, painful);
                if (makes == null) continue;
                int costs = 0;
                if (ma.getPayCosts().hasManaCost()) {
                    filter = true;
                    costs = paidBy(new forge.game.mana.ManaCostBeingPaid(ma.getPayCosts().getTotalMana()).getUnpaidShards().get(0), atom, pool);
                }
                for (int[] made : makes) {
                    kind.append(costs).append(java.util.Arrays.toString(made));
                    best = Math.max(best, java.util.Arrays.stream(made).sum() - (costs == 0 ? 0 : 1));
                    if (costs == 0) uses.add(new Tap(ma, made, -1));
                    else for (int k = 0; k < 6; k++) if ((costs >> k & 1) != 0) uses.add(new Tap(ma, made, k));
                }
            }
            if (uses.isEmpty()) continue;
            most += best;
            // plain lands first, the least flexible of them first
            if (painful && c.getManaAbilities().stream().anyMatch(ma -> costsLife(ma) || ma.getSubAbility() != null)) kind.append('!');
            kinds.computeIfAbsent((filter ? "1" : "0") + (char) ('a' + Math.min(20, uses.size())) + kind, x -> new ArrayList<>()).add(uses);
        }
        if (most < symbols.size() + generic) return null;
        List<List<List<Tap>>> groups = new ArrayList<>(kinds.values());
        int cards = 0;
        for (List<List<Tap>> g : groups) cards += g.size();
        int[] left = { 30_000 };
        for (int limit = 1; limit <= cards && left[0] > 0; limit++) {
            List<Tap> plan = tapStep(groups, new int[groups.size()], have, limit, 0, symbols, generic, new java.util.HashSet<>(), left);
            if (plan != null) return plan;
        }
        return null;
    }

    private static int paidBy(forge.card.mana.ManaCostShard shard, byte[] atom, forge.game.mana.ManaPool pool) {
        int by = 0;
        for (int k = 0; k < 6; k++) if (shard == forge.card.mana.ManaCostShard.GENERIC || pool.canPayForShardWithColor(shard, atom[k])) by |= 1 << k;
        return by;
    }

    private static boolean covers(int[] have, List<Integer> symbols, int at, int spare) {
        if (at == symbols.size()) return true;
        for (int k = 0; k < 6; k++) if ((symbols.get(at) >> k & 1) != 0 && have[k] > 0) {
            have[k]--;
            boolean rest = covers(have, symbols, at + 1, spare);
            have[k]++;
            if (rest) return true;
        }
        return false;
    }

    /** {@code from}: plain lands are tapped in order (which first doesn't matter), a filter may follow any other. */
    private static List<Tap> tapStep(List<List<List<Tap>>> groups, int[] used, int[] have, int limit, int from, List<Integer> symbols, int generic, java.util.Set<String> seen, int[] left) {
        int total = java.util.Arrays.stream(have).sum();
        if (total >= symbols.size() + generic && covers(have, symbols, 0, 0)) return new ArrayList<>();
        if (limit == 0 || left[0]-- <= 0 || !seen.add(from + java.util.Arrays.toString(used) + java.util.Arrays.toString(have))) return null;
        for (int g = 0; g < groups.size(); g++) {
            if (used[g] == groups.get(g).size()) continue;
            for (Tap t : groups.get(g).get(used[g])) {
                if (t.paidWith() < 0 ? g < from : have[t.paidWith()] == 0) continue;
                int[] next = have.clone();
                if (t.paidWith() >= 0) next[t.paidWith()]--;
                for (int k = 0; k < 6; k++) next[k] += t.makes()[k];
                used[g]++;
                List<Tap> rest = tapStep(groups, used, next, limit - 1, t.paidWith() < 0 ? g : groups.size(), symbols, generic, seen, left);
                used[g]--;
                if (rest != null) { rest.add(0, t); return rest; }
            }
        }
        return null;
    }

    private static List<Tap> filterPlanFor(Input input, SpellAbility paidFor, Player payer) {
        if (paidFor == null || !(field(input, "manaCost") instanceof forge.game.mana.ManaCostBeingPaid mc) || !hasFilter(payer)) return null;
        try { return filterPlan(new forge.game.mana.ManaCostBeingPaid(mc), paidFor, payer, java.util.Collections.emptyList()); }
        catch (RuntimeException e) { return null; }
    }

    /**
     * The open payment needs a filter land or a Signet: tap for it as planned, every land's mana floating until the end,
     * then let Forge pay from what floats. Mana that costs life is asked about first. False when there is no such plan.
     */
    private boolean payWithFilter(InputPayMana input, SpellAbility paidFor, PlayerControllerHuman you) throws Exception {
        List<Tap> plan = filterPlanFor(input, paidFor, you.getPlayer());
        if (plan == null) return false;
        List<SpellAbility> life = new ArrayList<>();
        for (Tap t : plan) if (costsLife(t.ability())) life.add(t.ability());
        if (!life.isEmpty()) askToPayWithLife(input, paidFor, you, life, () -> tapAndPay(input, paidFor, you, plan));
        else { lastAutoPaid = input; tapAndPay(input, paidFor, you, plan); }
        return true;
    }

    /** Would Forge's own payment tap a filter land or a Signet? */
    private static boolean paysThroughFilter(InputPayMana input, SpellAbility paidFor, Player me) {
        if (paidFor == null || !(field(input, "manaCost") instanceof forge.game.mana.ManaCostBeingPaid mc) || !hasFilter(me)) return false;
        PRICING.set(true);
        try {
            forge.game.card.CardCollection taps = forge.ai.ComputerUtilMana.getManaSourcesToPayCost(new forge.game.mana.ManaCostBeingPaid(mc), paidFor, me, Boolean.TRUE.equals(field(input, "effect")));
            return taps != null && taps.anyMatch(c -> c.getManaAbilities().anyMatch(ma -> ma.getPayCosts() != null && ma.getPayCosts().hasManaCost()));
        } catch (RuntimeException e) {
            return false;
        } finally {
            PRICING.set(false);
        }
    }

    private void tapAndPay(InputPayMana input, SpellAbility paidFor, PlayerControllerHuman you, List<Tap> plan) {
        Player me = you.getPlayer();
        Game game = me.getGame();
        diag("Paying for " + (paidFor.getHostCard() == null ? "an ability" : paidFor.getHostCard().getName()) + " with " + plan.stream().map(t -> t.ability().getHostCard().getName()).collect(java.util.stream.Collectors.joining(", ")), "");
        game.getAction().invoke(() -> {
            forge.gui.FThreads.invokeInEdtAndWait(() -> { });   // Forge may still be working out what to highlight for this payment
            // Forge's automatic payer taps, as when it pays by itself: nothing to ask, the colors are already chosen
            me.runWithController(() -> { for (Tap t : plan) if (!tap(t, me)) break; }, new forge.ai.PlayerControllerAi(game, me, me.getOriginalLobbyPlayer()));
            ok(you);
        });
    }

    private static boolean tap(Tap t, Player me) {
        forge.game.spellability.AbilityManaPart part = t.ability().getManaPart();
        if (part.isAnyMana() || part.isComboMana()) {
            List<String> colors = new ArrayList<>();
            for (int k = 0; k < 6; k++) for (int n = 0; n < t.makes()[k]; n++) colors.add(MANA[k]);
            part.setExpressChoice(part.isAnyMana() ? colors.get(0) : String.join(" ", colors));
        }
        // a filter is paid with the planned color: everything else floating is out of reach for that moment
        List<forge.game.mana.Mana> aside = new ArrayList<>();
        if (t.paidWith() >= 0) {
            byte color = (byte) forge.card.mana.ManaAtom.fromName(MANA[t.paidWith()]);
            boolean kept = false;
            for (forge.game.mana.Mana m : new ArrayList<>(com.google.common.collect.Lists.newArrayList(me.getManaPool()))) {
                if (!kept && m.getColor() == color) kept = true; else aside.add(m);
            }
            for (forge.game.mana.Mana m : aside) me.getManaPool().removeManaNoEvent(m);
        }
        try { return forge.game.player.PlaySpellAbility.playSpellAbility(me.getController(), me, t.ability()); }
        finally { for (forge.game.mana.Mana m : aside) me.getManaPool().addManaNoEvent(m); }
    }

    /** Which of a token's own abilities could be played this update, by {@link #twinCard} (null: work it out per card). */
    private final Map<String, int[]> playableKinds = new java.util.HashMap<>();

    /**
     * Owner, Dec 11: Card.getAllPossibleAbilities for each of 400 identical Treasures/Food asks every static, cost and
     * replacement in play the same questions 400 times. A token twin of one already worked out (same card, same state,
     * same controller) gets the same answer: the same of its own abilities, by position.
     */
    /**
     * Every card this player might play or activate something from right now. Owner, Dec 14 ("I can't use Dauthi
     * Voidwalker's ability"): only the player's own hand, battlefield, command zone, graveyard and exile were looked at,
     * so a card they may play from somewhere else was never offered: an opponent's exiled card (Dauthi Voidwalker, Gonti,
     * Hostage Taker, Thief of Sanity...), an opponent's graveyard or hand, the top of a library (Future Sight, Bolas's
     * Citadel, Courser of Kruphix...), the sideboard or the stack. Those come from Forge's own list of cards a player may
     * use outside their usual zones (Player.getCardsActivatableInExternalZones, which Forge's desktop game uses).
     */
    private static List<Card> playSources(Player me) {
        java.util.LinkedHashSet<Card> out = new java.util.LinkedHashSet<>();
        for (ZoneType z : new ZoneType[]{ZoneType.Hand, ZoneType.Battlefield, ZoneType.Command, ZoneType.Graveyard, ZoneType.Exile})
            for (Card c : me.getCardsIn(z)) out.add(c);
        try {
            for (Card c : me.getCardsActivatableInExternalZones(true)) out.add(c);
        } catch (RuntimeException e) {
            // a rules edge case in one zone shouldn't hide the player's ordinary plays
        }
        return new ArrayList<>(out);
    }

    private List<SpellAbility> possibleAbilities(Card c, ZoneType z, Player me) {
        String kind = z == ZoneType.Battlefield && c.isToken() && !c.isFaceDown() ? twinCard(c) : null;
        int[] known = kind == null ? null : playableKinds.get(kind);
        if (known != null && !CHECK_KINDS) {
            List<SpellAbility> own = new ArrayList<>(c.getSpellAbilities()), out = new ArrayList<>();
            for (int i : known) { SpellAbility sa = own.get(i); sa.setActivatingPlayer(me); out.add(sa); }
            return out;
        }
        List<SpellAbility> all = c.getAllPossibleAbilities(me, true);
        if (kind != null) {
            List<SpellAbility> own = new ArrayList<>(c.getSpellAbilities());
            int[] idx = new int[all.size()];
            boolean mappable = true;
            for (int i = 0; i < all.size() && mappable; i++) { idx[i] = own.indexOf(all.get(i)); mappable = idx[i] >= 0; }
            if (CHECK_KINDS && known != null && !(mappable && java.util.Arrays.equals(known, idx)))
                throw new IllegalStateException("Chimera: playable kind " + kind + " differs for " + c);
            if (mappable && known == null) playableKinds.put(kind, idx);
        }
        return all;
    }

    /** A token as far as which of its abilities can be played or paid for: twins give the same key. */
    private static String twinCard(Card c) {
        return c.getName() + "|" + c.getController().getId() + "|" + c.isTapped() + "|" + c.hasSickness() + "|" + c.isPhasedOut()
                + "|" + c.getCounters() + "|" + c.getNetPower() + "/" + c.getNetToughness() + "|" + c.getKeywords() + "|" + c.getAttachedCards().size()
                + "|" + c.isAttachedToEntity() + "|" + c.getPaperCard() + "|" + c.getSpellAbilities().size() + "|" + c.getCurrentStateName();
    }

    /** Abilities priced this update, by {@link #twinKind}. */
    private final Map<String, Boolean> pricedKinds = new java.util.HashMap<>();
    /** -Dchimera.checkKinds=true: price every one anyway and stop if a reused answer would have been different. */
    private static final boolean CHECK_KINDS = Boolean.getBoolean("chimera.checkKinds");

    /** A token and one of its abilities, as far as paying for it goes: twins give the same key. */
    private static String twinKind(Card c, SpellAbility sa) {
        int index = c.getSpellAbilities().indexOf(sa);
        return index < 0 ? null : twinCard(c) + "|" + index + "|" + sa;   // granted or alternative: priced one by one
    }

    /**
     * Owner, Dec 28 (Fierce Guardianship offered with no noncreature spell to counter: tapping it did nothing): Forge
     * lists a spell or ability by timing and cost, and looks for targets only once you play it. False when it needs a
     * target (or modes) that isn't there. Anything that depends on a choice made while casting (X, an optional cost,
     * the first target) counts as fine: an extra offer is better than a missing one.
     */
    private static boolean hasLegalTargets(SpellAbility sa) {
        try {
            if (targetsExist(sa)) return true;
            for (forge.game.spellability.OptionalCostValue extra : forge.game.GameActionUtil.getOptionalCostValues(sa)) // kicked or bargained it may differ
                if (targetsExist(forge.game.GameActionUtil.addOptionalCosts(sa, new ArrayList<>(java.util.Arrays.asList(extra))))) return true;
            return false;
        } catch (RuntimeException e) { return true; }
    }

    private static boolean targetsExist(SpellAbility sa) {
        if (sa.getApi() == forge.game.ability.ApiType.Charm) {
            String min = sa.hasParam("MinCharmNum") ? sa.getParam("MinCharmNum") : sa.hasParam("CharmNum") ? sa.getParam("CharmNum") : "1";
            if (!min.matches("\\d+") || Integer.parseInt(min) == 0 || sa.hasParam("Chooser")) return true;
            int possible = forge.game.ability.effects.CharmEffect.makePossibleOptions(sa).size();
            return sa.hasParam("CanRepeatModes") ? possible > 0 : possible >= Integer.parseInt(min);
        }
        for (SpellAbility part = sa; part != null; part = part.getSubAbility()) {
            forge.game.spellability.TargetRestrictions tgt = part.getTargetRestrictions();
            if (tgt == null || !part.usesTargeting() || part.hasParam("TargetingPlayer")) continue;
            if (part != sa && dependsOnFirstTarget(part)) continue;
            if (dependsOnCasting(tgt.getValidTgts(), part)) continue;
            int need = tgt.getMinTargets(part.getHostCard(), part);
            if (need > 0 && !enoughTargets(part, tgt, need)) return false;
        }
        return true;
    }

    private static boolean dependsOnFirstTarget(SpellAbility part) {
        for (String key : part.getMapParams().keySet()) if (key.startsWith("TargetsWith") || key.startsWith("Condition") || key.equals("TargetUnique")) return true;
        for (String v : part.getTargetRestrictions().getValidTgts()) if (v.contains("Targeted") || v.contains("Parent") || v.contains("Remembered") || v.contains("Chosen")) return true;
        return false;
    }

    /** "cmcLEX", "powerLEY"...: a limit that is a number only once X, a sacrifice or another choice is made. */
    private static final java.util.regex.Pattern VARIABLE_LIMIT = java.util.regex.Pattern.compile("(?:EQ|LE|GE|LT|GT|NE)[A-Z]");
    private static boolean dependsOnCasting(String[] valid, SpellAbility part) {
        if (valid != null) for (String v : valid)
            if (VARIABLE_LIMIT.matcher(v).find() || v.contains("Sacrificed") || v.contains("Discarded") || v.contains("Exiled") || v.contains("ChosenType") || v.contains("Tapped.")) return true;
        return false;
    }

    private static boolean enoughTargets(SpellAbility part, forge.game.spellability.TargetRestrictions tgt, int need) {
        List<ZoneType> zones = tgt.getZone();
        if (zones == null || zones.contains(ZoneType.Library)) return true;
        Game game = part.getActivatingPlayer().getGame();
        int found = 0;
        if (zones.contains(ZoneType.Stack)) {
            for (forge.game.spellability.SpellAbilityStackInstance si : game.getStack())
                if (part.canTargetSpellAbility(si.getSpellAbility()) && ++found >= need) return true;
            if (zones.size() == 1) return false;
        }
        boolean perController = tgt.isDifferentControllers() || tgt.isForEachPlayer();
        java.util.Set<Player> controllers = new java.util.HashSet<>();
        if (!perController) for (Player p : game.getPlayers()) if (part.canTarget(p) && ++found >= need) return true;
        for (ZoneType z : zones) {
            if (z == ZoneType.Stack) continue;
            for (Card c : game.getCardsIn(z)) {
                if (c == part.getHostCard() && part.isSpell()) continue; // it will be on the stack by then
                if (!part.canTarget(c) || perController && !controllers.add(c.getController())) continue;
                if (++found >= need) return true;
            }
        }
        return false;
    }

    private boolean affordable(SpellAbility sa, Player me) {
        String failed = failedPayments.get(payKey(sa));
        if (failed != null) { if (failed.equals(manaNow(me))) return false; failedPayments.remove(payKey(sa)); }
        if (asksWhilePricing(sa)) return !clearlyShort(sa, me) && payableWithHelpers(sa, me);
        PlayerControllerHuman you = humanController();
        Input before = you == null ? null : you.getInputQueue().getInput();
        PRICING.set(true);
        try { return forge.ai.ComputerUtilMana.canPayManaCost(sa, me, 0, false) || payableWithPhyrexianLife(sa, me) || payableWithFilters(sa, me); }
        catch (AskedWhilePricing asked) {
            if (you != null) { Input stale = you.getInputQueue().getInput(); if (stale != null && stale != before) you.getInputQueue().removeInput(stale); }
            return true;
        }
        finally { PRICING.set(false); }
    }

    /**
     * Owner, Dec 16 (K'rrik, Son of Yawgmoth from the command zone, four Swamps, 40 life: "Not castable right now"):
     * Forge's automatic payment pays each Phyrexian symbol with mana before the generic part ("pay phyrexian, keep mana
     * for colorless") and never goes back to pay life instead, so {4}{B/P}{B/P}{B/P} with four Swamps spends three on
     * {B/P} and fails on {4}. Any cost mixing Phyrexian and other mana (Dismember, Birthing Pod...) was priced too high.
     * When the normal check fails, try again with 1, 2... of the Phyrexian symbols paid with 2 life each, as long as
     * you have the life (paying it is the player's choice when they actually pay).
     */
    private static boolean payableWithPhyrexianLife(SpellAbility sa, Player me) {
        if (sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) return false;
        forge.game.mana.ManaCostBeingPaid cost = forge.ai.ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, me, true, 0, false);
        if (cost == null) return false;
        for (int paid = 1; payOneWithLife(cost, me); paid++) {
            if (!me.canPayLife(2 * paid, false, sa)) return false;
            if (forge.ai.ComputerUtilMana.canPayManaCost(cost, sa, me, false)) return true;
        }
        return false;
    }

    // ---- Mana that costs life (owner, Nov 17: Treasonous Ogre paid 3 life a time, silently, down to 1 life) ----

    /**
     * Your mana abilities that automatic payment holds back, on the battlefield or in the command zone: ones that cost
     * life ("Pay 3 life: Add {R}") and, owner Dec 5, ones that sacrifice something else (Phyrexian Tower sacrificed
     * Umbris, the creature Irenicus's Vile Duplication was copying, and the spell fizzled). A Treasure or Lotus Petal
     * sacrificing itself is its normal use and is not held back.
     */
    private static List<SpellAbility> lifeManaAbilities(Player p) {
        List<SpellAbility> out = new ArrayList<>();
        if (p == null) return out;
        for (ZoneType z : new ZoneType[] { ZoneType.Battlefield, ZoneType.Command })
            for (Card c : p.getCardsIn(z))
                for (SpellAbility ma : c.getManaAbilities())
                    if (costsLife(ma) || sacrificesOther(ma)) out.add(ma);
        return out;
    }

    private static boolean costsLife(SpellAbility ma) {
        return ma.getPayCosts() != null && ma.getPayCosts().getCostParts().stream().anyMatch(part -> part instanceof forge.game.cost.CostPayLife);
    }

    /** "{T}, Sacrifice a creature: Add {B}{B}": a sacrifice of something other than the ability's own card. */
    private static boolean sacrificesOther(SpellAbility ma) {
        return ma.getPayCosts() != null && ma.getPayCosts().getCostParts().stream()
                .anyMatch(part -> part instanceof forge.game.cost.CostSacrifice && !part.payCostFromSource());
    }

    /** "Treasonous Ogre (Pay 3 life: Add {R})", one per card. */
    private static String lifeManaText(List<SpellAbility> lifeMana) {
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        for (SpellAbility ma : lifeMana) names.add((ma.getHostCard() == null ? "a card" : ma.getHostCard().getName()) + " (" + ma.toUnsuppressedString().trim().replaceAll("\\.$", "") + ")");
        // (life and sacrifice abilities both: their own cost text says which)
        return String.join(", ", names);
    }

    /**
     * Forge's automatic payment keeps each life-costing mana ability's "AILifeThreshold" (life it must leave you with).
     * Raised out of reach, the payment can't use it; the old values come back afterwards.
     */
    private static final String NO_LIFE = String.valueOf(Integer.MAX_VALUE / 2);
    /** Marks the old activation limit of a sacrifice ability that had none. */
    private static final String NO_LIMIT = "<none>";
    /**
     * Holds the abilities back from Forge's payment: each gets an activation limit of 0 for the moment (owner, Dec 5:
     * sacrifice abilities; Dec 19: life abilities too), so it can't be played; one without restrictions has its life
     * threshold raised out of reach instead. Keys "sac:" (limit) / "life:" (threshold).
     */
    private static Map<SpellAbility, String> withoutLifeMana(List<SpellAbility> lifeMana) {
        Map<SpellAbility, String> before = new java.util.HashMap<>();
        for (SpellAbility ma : lifeMana) {
            // Forge upgrade (Dec 19): Forge now reads AILifeThreshold only for AI players, so raising it no longer holds a
            // life ability back from your payment; an activation limit of 0 does, for life and sacrifice abilities alike
            if (ma.getRestrictions() != null) {
                String limit = ma.getRestrictions().getLimitToCheck();
                before.put(ma, "sac:" + (limit == null ? NO_LIMIT : limit));
                ma.getRestrictions().setLimitToCheck("0");
            } else {
                before.put(ma, "life:" + (ma.hasParam("AILifeThreshold") ? ma.getParam("AILifeThreshold") : NO_LIMIT));
                ma.putParam("AILifeThreshold", NO_LIFE);
            }
        }
        return before;
    }
    private static void restoreLifeMana(Map<SpellAbility, String> before) {
        for (Map.Entry<SpellAbility, String> e : before.entrySet()) {
            String v = e.getValue();
            if (v.startsWith("sac:")) {
                String limit = v.substring(4);
                e.getKey().getRestrictions().setLimitToCheck(NO_LIMIT.equals(limit) ? null : limit);
            } else {
                String old = v.substring(5);
                if (NO_LIMIT.equals(old)) e.getKey().removeParam("AILifeThreshold"); else e.getKey().putParam("AILifeThreshold", old);
            }
        }
    }

    /** Can the open payment be made now, leaving out {@code avoided} mana abilities? Never stops to ask you while checking. */
    private boolean canPayNow(Input input, SpellAbility paidFor, Player payer, List<SpellAbility> avoided) {
        return canPayNow(input, field(input, "manaCost") instanceof forge.game.mana.ManaCostBeingPaid mc ? mc : null, paidFor, payer, avoided);
    }

    /** As above, for this cost (a copy is priced: the cost itself isn't changed). */
    private boolean canPayNow(Input input, forge.game.mana.ManaCostBeingPaid cost, SpellAbility paidFor, Player payer, List<SpellAbility> avoided) {
        Map<SpellAbility, String> before = withoutLifeMana(avoided);
        PRICING.set(true);
        try {
            return cost != null
                    ? forge.ai.ComputerUtilMana.canPayManaCost(new forge.game.mana.ManaCostBeingPaid(cost), paidFor, payer, Boolean.TRUE.equals(field(input, "effect")))
                    : forge.ai.ComputerUtilMana.canPayManaCost(paidFor, payer, 0, false);
        } catch (AskedWhilePricing asked) {
            return true; // Forge will ask while paying
        } catch (RuntimeException e) {
            return avoided.isEmpty(); // could not check: never assume the life-free payment works
        } finally {
            PRICING.set(false);
            restoreLifeMana(before);
        }
    }

    /**
     * Forge's automatic payment, with your life-costing mana held back. Forge's own "Auto" button pays on a game thread
     * (InputPayMana.onOk); pressing it from one runs the payment right here, so the held-back abilities come back only
     * after it has finished.
     */
    private void payWithoutLife(PlayerControllerHuman you, List<SpellAbility> lifeMana) {
        Game game = you.getPlayer().getGame();
        game.getAction().invoke(() -> {
            Map<SpellAbility, String> before = withoutLifeMana(lifeMana);
            try { ok(you); } finally { restoreLifeMana(before); }
        });
    }

    /**
     * Pays one symbol of this cost with 2 life the way Forge does when you click your life total during a payment
     * (InputPayManaOfCostPayment.onPlayerSelected): a Phyrexian symbol, else {B} when you have K'rrik's "PayLifeInsteadOf:B".
     */
    private static boolean payOneWithLife(forge.game.mana.ManaCostBeingPaid cost, Player p) {
        if (cost.payPhyrexian()) return true;
        if (!p.hasKeyword("PayLifeInsteadOf:B") || !cost.hasAnyKind(forge.card.mana.ManaAtom.BLACK)) return false;
        String before = cost.toString();
        cost.decreaseShard(forge.card.mana.ManaCostShard.BLACK, 1);
        return !cost.toString().equals(before);
    }

    /**
     * How many symbols of this payment you could pay with life, each leaving a rest your mana can pay (the life-costing
     * mana abilities held back): 0 is "mana only". Empty when no symbol can be paid with life. Owner, Dec 16: Forge's
     * automatic payment spends mana on Phyrexian symbols first and then can't pay the generic part ({4}{B/P}{B/P}{B/P}
     * with four Swamps); and with K'rrik you may want life instead of mana anyway.
     */
    private List<Integer> lifeChoices(Input input, SpellAbility paidFor, Player payer, List<SpellAbility> avoided) {
        List<Integer> out = new ArrayList<>();
        if (!(field(input, "manaCost") instanceof forge.game.mana.ManaCostBeingPaid mc)) return out;
        int already = field(input, "phyLifeToLose") instanceof Integer n ? n : 0;
        boolean effect = Boolean.TRUE.equals(field(input, "effect"));
        forge.game.mana.ManaCostBeingPaid rest = new forge.game.mana.ManaCostBeingPaid(mc);
        if (!payOneWithLife(new forge.game.mana.ManaCostBeingPaid(mc), payer)) return out;
        for (int k = 0; ; k++) {
            if (k > 0 && (!payOneWithLife(rest, payer) || !payer.canPayLife(already + 2 * k, effect, paidFor))) break;
            if (rest.isPaid() || canPayNow(input, rest, paidFor, payer, avoided)) out.add(k);
        }
        return out;
    }

    /** "Always this game" for life payments (owner, Dec 16): "all" = as much life as possible, "mana" = mana first. */
    private volatile String lifePayRule;

    /** "Pay {4}{B/P}{B/P}{B/P} for K'rrik: how much with life?" One choice per amount that works, plus the two always rules. */
    private void chooseLifeSymbols(Input input, SpellAbility paidFor, PlayerControllerHuman you, List<Integer> choices, List<SpellAbility> lifeMana, boolean optional) throws Exception {
        final Input payInput = input;
        int fewest = choices.get(0), most = choices.get(choices.size() - 1);
        String rule = lifePayRule;
        // an optional payment ("you may pay {W/B}": extort) always asks whether to pay; the always rules only say how
        if (optional) lastPrompted = input;
        if (rule != null && !optional) { lastAutoPaid = payInput; payLifeSymbols(payInput, you, rule.equals("all") ? most : fewest, lifeMana); return; }
        lifeAsked = input;
        String what = paidFor.getHostCard() == null ? "this" : paidFor.getHostCard().getName();
        String cost = String.valueOf(field(input, "manaCost")).trim();
        JSONArray options = new JSONArray();
        for (int k : choices) options.put(k == 0 ? "Mana only" : "Pay " + (2 * k) + " life" + (k == most && lastSymbolsFree(input, k, you.getPlayer()) ? ", no mana" : ", mana for the rest"));
        if (optional) options.put("Don't pay");
        else { options.put("Always as much life as possible this game"); options.put("Always mana first this game"); }
        String prompt = optional
                ? "Pay " + cost + " for " + what + "? " + paidFor.getStackDescription() + " You may pay with life. You have " + you.getPlayer().getLife() + " life."
                : "Pay " + cost + " for " + what + ": how much with life? You have " + you.getPlayer().getLife() + " life.";
        JSONObject d = decisionBase("ChooseOptionDecision", prompt).put("options", options).put("canCancel", !optional);
        openForInput(d, new java.util.HashMap<>(), r -> {
            lastAutoPaid = payInput;
            int i = r.optInt("optionIndex", -1);
            if (!optional && i == choices.size()) { lifePayRule = "all"; i = choices.size() - 1; }
            else if (!optional && i == choices.size() + 1) { lifePayRule = "mana"; i = 0; }
            if (i < 0 || i >= choices.size()) { cancel(you); if (!optional) note(what + " was cancelled."); return; }
            payLifeSymbols(payInput, you, choices.get(i), lifeMana);
        });
    }

    /** Whether paying this many symbols with life leaves nothing for mana. */
    private boolean lastSymbolsFree(Input input, int k, Player payer) {
        if (!(field(input, "manaCost") instanceof forge.game.mana.ManaCostBeingPaid mc)) return false;
        forge.game.mana.ManaCostBeingPaid rest = new forge.game.mana.ManaCostBeingPaid(mc);
        for (int i = 0; i < k; i++) payOneWithLife(rest, payer);
        return rest.isPaid();
    }

    /** Pays k symbols with life as clicking your life total does, then the rest automatically (life-costing mana held back). */
    private void payLifeSymbols(Input payInput, PlayerControllerHuman you, int k, List<SpellAbility> lifeMana) {
        for (int i = 0; i < k; i++) payInput.selectPlayer(you.getPlayer(), null);
        if (lifeMana.isEmpty()) ok(you); else payWithoutLife(you, lifeMana);
    }

    /** Paying needs mana that costs life: ask first. No: the spell is cancelled, and you can tap mana yourself. */
    private void askToPayWithLife(Input input, SpellAbility paidFor, PlayerControllerHuman you, List<SpellAbility> lifeMana) throws Exception { askToPayWithLife(input, paidFor, you, lifeMana, () -> ok(you)); }

    private void askToPayWithLife(Input input, SpellAbility paidFor, PlayerControllerHuman you, List<SpellAbility> lifeMana, Runnable pay) throws Exception {
        final Input payInput = input;
        lifeAsked = input;
        String what = paidFor.getHostCard() == null ? "this" : paidFor.getHostCard().getName();
        String cost = String.valueOf(field(input, "manaCost")).trim();
        boolean sacrifice = lifeMana.stream().anyMatch(ArcanaForgeHost::sacrificesOther);
        boolean life = lifeMana.stream().anyMatch(ArcanaForgeHost::costsLife);
        // Owner, Dec 5: a sacrifice is never made without asking; tapping it yourself lets you pick what to sacrifice.
        JSONObject d = decisionBase("YesNoDecision", "Paying " + cost + " for " + what + " needs mana from " + lifeManaText(lifeMana) + "."
                + (life ? " You have " + you.getPlayer().getLife() + " life." : "")
                + (sacrifice ? " Paying automatically lets the game pick what to sacrifice; to pick it yourself, cancel, tap that mana first, then cast again." : "")
                + (sacrifice && life ? " Pay with life and a sacrifice?" : sacrifice ? " Let the game pick what to sacrifice?" : " Pay with life?"))
                .put("yesText", sacrifice ? "Pay, the game picks" : "Pay with life").put("noText", "Cancel, I'll tap mana myself");
        openForInput(d, new java.util.HashMap<>(), r -> {
            if (r.optBoolean("choice")) { lastAutoPaid = payInput; pay.run(); }
            else { lastAutoPaid = payInput; cancel(you); note(what + " was cancelled. Tap the mana you want to use first, then cast it again."); }
        });
    }

    // ---- Life ledger (owner, Nov 17: "I need to figure out how I lost so much life"): every life change, with its cause ----

    private final Object lifeLock = new Object();
    private final List<JSONObject> lifeEvents = new ArrayList<>();
    private volatile Game lifeWatched;
    private volatile Player lifeYou; // this view's own player, for "You" in the log

    private void watchLife(Game game) {
        if (lifeWatched == game) return;
        synchronized (lifeLock) { lifeEvents.clear(); playEvents.clear(); }
        lifeWatched = game;
        alwaysAccept.clear(); alwaysDecline.clear(); alwaysNames.clear(); skipRestSource.clear(); followUps.clear(); // per game
        lifePayRule = null;
        logCache.clear();
        ChimeraLog.attach(game); // owner, Dec 2: the detailed game log (one writer per game)
        game.subscribeToEvents(new LifeLedger(game));
        game.subscribeToEvents(new PlayLedger(game));
    }

    /** The life changes not yet sent to the app (oldest first); put back with {@link #unsendLife} if not sent. */
    private JSONArray takeLife() {
        synchronized (lifeLock) {
            JSONArray out = new JSONArray();
            for (JSONObject e : lifeEvents) { e.remove("pending"); e.remove("fid"); out.put(e); }
            lifeEvents.clear();
            return out;
        }
    }
    private void unsendLife(JSONArray sent) {
        synchronized (lifeLock) { for (int i = sent.length() - 1; i >= 0; i--) lifeEvents.add(0, sent.optJSONObject(i)); }
    }

    // ---- Played cards (owner, Nov 29: "when a player other than myself plays a card, the played card's image popped up") ----
    // Arcana's played-card popup, recent-plays strip, ability banners and opponent-turn recap all read the update's
    // "events" in Argentum's shape (spellCast, permanentEntered, abilityActivated/abilityTriggered, creatureAttacked,
    // creatureDied, lifeChanged). Forge sent an empty list, so none of them ever appeared in Forge games.

    /** The plays not yet sent to the app (oldest first). Guarded by lifeLock; "fid" is the acting player's Forge id. */
    private final List<JSONObject> playEvents = new ArrayList<>();

    private void addPlay(Game game, JSONObject e) {
        synchronized (lifeLock) { if (lifeWatched == game && playEvents.size() < 400) playEvents.add(e); }
    }

    /** This update's plays, with "isYours" for this view's own seat; put back with {@link #unsendPlays} if not sent. */
    private JSONArray takePlays() {
        Player you = lifeYou;
        synchronized (lifeLock) {
            JSONArray out = new JSONArray();
            for (JSONObject e : playEvents) {
                if (!e.has("fid")) { out.put(e); continue; } // put back by unsendPlays: already done
                int fid = e.optInt("fid", -1);
                e.remove("fid");
                try {
                    boolean yours = you != null && fid == you.getId();
                    e.put("isYours", yours);
                    String who = e.optString("who");
                    e.remove("who");
                    if (e.has("verb")) { // "Goose cast Lightning Bolt", "You played Forest"
                        e.put("description", (yours ? "You" : who) + " " + e.optString("verb"));
                        e.remove("verb");
                    }
                } catch (Exception ignored) { }
                out.put(e);
            }
            playEvents.clear();
            return out;
        }
    }
    private void unsendPlays(JSONArray sent) {
        // Already worked out for this seat (isYours, description); takePlays leaves such entries as they are.
        synchronized (lifeLock) { for (int i = sent.length() - 1; i >= 0; i--) playEvents.add(0, sent.optJSONObject(i)); }
    }

    /** Listens to Forge's game events (on its game thread) and writes down what each player played, in Argentum's shape. */
    public final class PlayLedger {
        private final Game game;
        PlayLedger(Game game) { this.game = game; }

        private String name(forge.game.player.PlayerView pv) {
            if (pv == null) return "A player";
            for (Player p : game.getRegisteredPlayers())
                if (p.getId() == pv.getId() && p.getName() != null && !p.getName().trim().isEmpty()) return p.getName();
            return pv.getName();
        }

        private JSONObject base(String type, forge.game.player.PlayerView by) throws Exception {
            return new JSONObject().put("type", type).put("fid", by == null ? -1 : by.getId()).put("who", name(by));
        }

        /** A note on the table of the person this happened to (nobody, for an AI). */
        private void tell(forge.game.player.PlayerView to, String text) {
            if (to == null) return;
            for (ArcanaForgeHost v : views) {
                PlayerControllerHuman person = v.humanController();
                if (person != null && person.getPlayer() != null && person.getPlayer().getId() == to.getId()) v.note(text);
            }
        }

        /**
         * Owner, Dec 28 (Master Transmuter returned a token copy, then nothing happened): a spell or activated ability
         * that puts a card from your hand onto the battlefield asks nothing when no card in hand fits. Say so.
         */
        @com.google.common.eventbus.Subscribe
        public void resolved(forge.game.event.GameEventSpellResolved ev) {
            try {
                SpellAbility sa = game.getStack().peekAbility();
                if (ev.hasFizzled() || ev.spell() == null || sa == null || sa.getId() != ev.spell().getId() || sa.isTrigger()) return;
                Player by = sa.getActivatingPlayer();
                for (SpellAbility part = sa; part != null && by != null; part = part.getSubAbility()) {
                    if (part.getApi() != forge.game.ability.ApiType.ChangeZone || !"Hand".equals(part.getParam("Origin")) || !"Battlefield".equals(part.getParam("Destination"))
                            || !part.hasParam("ChangeType") || part.hasParam("Defined") || part.hasParam("DefinedPlayer") || part.hasParam("Chooser")
                            || !part.metConditions()) continue;
                    boolean asked = false;
                    for (ArcanaForgeHost v : views) asked |= v.askedDuring == sa.getId();
                    if (asked || !forge.game.card.CardLists.getValidCards(by.getCardsIn(ZoneType.Hand), part.getParam("ChangeType"), by, sa.getHostCard(), part).isEmpty()) return;
                    tell(by.getView(), sa.getHostCard().getName() + ": you have no card in hand that it can put onto the battlefield.");
                    return;
                }
            } catch (Exception ignored) { }
        }

        /** A spell cast, or an ability put on the stack (mana abilities never get here: they don't use the stack). */
        @com.google.common.eventbus.Subscribe
        public void cast(forge.game.event.GameEventSpellAbilityCast ev) {
            try {
                if (ev.sa() == null || ev.si() == null) return;
                forge.game.card.CardView host = ev.sa().getHostCard();
                if (host == null) return;
                forge.game.player.PlayerView by = ev.si().getActivatingPlayer();
                // A face-down spell (morph, disguise...) keeps its name hidden from the other players.
                boolean hidden = host.isFaceDown();
                String cardName = hidden ? "Face-down spell" : host.getName();
                if (ev.sa().isSpell()) {
                    List<String> aimed = new ArrayList<>(); // Forge's own target text carries card numbers ("Bear (123)")
                    if (!hidden) {
                        if (ev.si().getTargetPlayers() != null) for (forge.game.player.PlayerView t : ev.si().getTargetPlayers()) aimed.add(name(t));
                        if (ev.si().getTargetCards() != null) for (forge.game.card.CardView t : ev.si().getTargetCards()) aimed.add(t.isFaceDown() ? "a face-down card" : t.getName());
                    }
                    String target = aimed.isEmpty() ? "" : " targeting " + String.join(", ", aimed);
                    JSONObject e = base("spellCast", by).put("spellId", cardId(host.getId())).put("spellName", cardName).put("verb", "cast " + cardName + target);
                    if (hidden) e.put("chimeraFaceDown", true);
                    addPlay(game, e);
                } else {
                    String text = ev.si().getText();
                    if (text == null || text.trim().isEmpty()) text = ev.sa().getDescription();
                    if (text == null || text.trim().isEmpty() || hidden) return;
                    addPlay(game, base(ev.si().isTrigger() ? "abilityTriggered" : "abilityActivated", by)
                            .put("sourceId", cardId(host.getId())).put("sourceName", host.getName()).put("abilityDescription", plain(text)));
                }
            } catch (Exception ignored) { }
        }

        @com.google.common.eventbus.Subscribe
        public void land(forge.game.event.GameEventLandPlayed ev) {
            try {
                if (ev.land() == null) return;
                String n = ev.land().getName();
                addPlay(game, base("permanentEntered", ev.player()).put("cardId", cardId(ev.land().getId())).put("cardName", n).put("verb", "played " + n));
            } catch (Exception ignored) { }
        }

        @com.google.common.eventbus.Subscribe
        public void attackers(forge.game.event.GameEventAttackersDeclared ev) {
            try {
                if (ev.attackersMap() == null) return;
                for (forge.game.card.CardView c : ev.attackersMap().values())
                    addPlay(game, base("creatureAttacked", ev.player()).put("creatureId", cardId(c.getId())).put("creatureName", c.getName()));
            } catch (Exception ignored) { }
        }

        @com.google.common.eventbus.Subscribe
        public void zone(forge.game.event.GameEventCardChangeZone ev) {
            try {
                if (ev.card() == null || ev.from() == null || ev.to() == null) return;
                if (ev.card().isToken() && ev.from().zoneType() == ZoneType.Battlefield && (ev.to().zoneType() == ZoneType.Hand || ev.to().zoneType() == ZoneType.Library)) {
                    String where = ev.to().zoneType() == ZoneType.Hand ? "hand" : "library";
                    tell(ev.card().getOwner(), ev.card().getName() + " was a token, so it left the game instead of going to your " + where + ".");
                    return;
                }
                if (ev.from().zoneType() != ZoneType.Battlefield || ev.to().zoneType() != ZoneType.Graveyard) return;
                forge.game.card.CardView.CardStateView st = ev.card().getCurrentState();
                if (st == null || !st.isCreature()) return;
                addPlay(game, base("creatureDied", ev.card().getController()).put("creatureId", cardId(ev.card().getId())).put("creatureName", ev.card().getName()));
            } catch (Exception ignored) { }
        }

        @com.google.common.eventbus.Subscribe
        public void life(forge.game.event.GameEventPlayerLivesChanged ev) {
            try {
                if (ev.player() == null || ev.newLives() == ev.oldLives()) return;
                Player p = null;
                for (Player q : game.getRegisteredPlayers()) if (q.getId() == ev.player().getId()) p = q;
                addPlay(game, base("lifeChanged", ev.player()).put("playerId", p == null ? JSONObject.NULL : playerId(p))
                        .put("oldLife", ev.oldLives()).put("newLife", ev.newLives()));
            } catch (Exception ignored) { }
        }
    }

    /** Listens to Forge's game events (on its game thread) and writes down who lost or gained life, and why. */
    public final class LifeLedger {
        private final Game game;
        /** Damage dealt but not yet taken off a life total (Forge subtracts it afterwards, all at once). */
        private final Map<Integer, List<Object[]>> dealt = new java.util.HashMap<>();
        LifeLedger(Game game) { this.game = game; }

        private Player player(forge.game.player.PlayerView pv) {
            for (Player p : game.getRegisteredPlayers()) if (p.getId() == pv.getId()) return p;
            return null;
        }

        private JSONObject entry(forge.game.player.PlayerView pv, int from, int to, String cause) throws Exception {
            Player p = player(pv);
            // not humanController(): while Forge pays automatically, your seat is briefly run by its AI controller
            boolean isYou = p != null && p == lifeYou;
            PhaseHandler ph = game.getPhaseHandler();
            String name = p != null && p.getName() != null && !p.getName().trim().isEmpty() ? p.getName() : pv.getName();
            return new JSONObject().put("playerId", p == null ? JSONObject.NULL : playerId(p)).put("name", name).put("isYou", isYou).put("fid", pv.getId())
                    .put("from", from).put("to", to).put("change", to - from).put("cause", cause)
                    .put("turn", ph.getTurn()).put("step", ph.getPhase() == null ? "" : ph.getPhase().name().replace('_', ' '));
        }

        private void add(JSONObject e) { synchronized (lifeLock) { if (lifeWatched == game && lifeEvents.size() < 2000) lifeEvents.add(e); } }

        @com.google.common.eventbus.Subscribe
        public void damaged(forge.game.event.GameEventPlayerDamaged ev) {
            try {
                if (ev.infect()) { // poison, not life
                    int before = player(ev.target()) == null ? 0 : Math.max(0, player(ev.target()).getPoisonCounters() - ev.amount());
                    JSONObject e = entry(ev.target(), 0, 0, ev.amount() + " infect damage from " + ev.source().getName() + " (poison counters, not life)");
                    add(e.put("kind", "poison").put("change", 0).put("from", before).put("to", before + ev.amount()));
                    return;
                }
                synchronized (dealt) {
                    dealt.computeIfAbsent(ev.target().getId(), k -> new ArrayList<>())
                            .add(new Object[] { ev.source() == null ? "an unknown source" : ev.source().getName(), ev.amount(), ev.combat() });
                }
                if (ev.source() != null) lastDamageSource = ev.source().getName();
            } catch (Exception ignored) { }
        }

        /**
         * Owner, Dec 14 (Build 156: "gained 8 life (Forge didn't say from what)" in a Ghalta attack): lifelink life
         * comes right after its creature's damage (Forge deals each source's damage, then gives that source's
         * controller the life), so the last damage source is the one with lifelink.
         */
        private volatile String lastDamageSource;

        @com.google.common.eventbus.Subscribe
        public void creatureDamaged(forge.game.event.GameEventCardDamaged ev) {
            try { if (ev.source() != null) lastDamageSource = ev.source().getName(); } catch (Exception ignored) { }
        }

        @com.google.common.eventbus.Subscribe
        public void lifeChanged(forge.game.event.GameEventPlayerLivesChanged ev) {
            try {
                int change = ev.newLives() - ev.oldLives();
                if (change == 0) return;
                List<Object[]> hits;
                synchronized (dealt) { hits = dealt.remove(ev.player().getId()); }
                String cause;
                boolean pending = false;
                if (change < 0 && hits != null && !hits.isEmpty()) {
                    cause = damageText(hits);
                } else if (change < 0 && inCall("payLife")) {
                    cause = "paid " + (-change) + " life"; pending = true; // which card: the mana or spell it paid for, next
                } else if (change > 0 && lastDamageSource != null && inCall("forge.game.GameAction", "dealDamage")) {
                    cause = "gained " + change + " life from lifelink (" + lastDamageSource + ")";
                } else if (inCall("setLife")) {
                    cause = "life total set to " + ev.newLives() + by(" by ");
                } else {
                    cause = (change < 0 ? "lost " + (-change) + " life" : "gained " + change + " life") + by(change < 0 ? " to " : " from ");
                    if (cause.endsWith(" life")) cause += " (Forge didn't say from what)";
                }
                JSONObject e = entry(ev.player(), ev.oldLives(), ev.newLives(), cause);
                if (pending) e.put("pending", true);
                add(e);
                ChimeraLog.life(game, ev, ev.player().getId(), e.optString("name"), ev.oldLives(), ev.newLives(), cause); // owner, Dec 2: the game log too
            } catch (Exception ignored) { }
        }

        /** Mana added after life was paid: the life paid for that mana. */
        @com.google.common.eventbus.Subscribe
        public void mana(forge.game.event.GameEventManaPool ev) {
            if (ev.mode() != forge.game.event.EventValueChangeType.Added || !hasPending(ev.player())) return;
            Player p = player(ev.player());
            if (p == null) return;
            forge.game.mana.Mana last = null;
            try { for (forge.game.mana.Mana m : p.getManaPool()) last = m; } catch (RuntimeException ignored) { }
            if (last == null || last.getSourceCard() == null) return;
            finishPaid(ev.player(), " for mana from " + last.getSourceCard().getName());
        }

        /** A spell or ability cast after life was paid (Phyrexian mana, "As an additional cost, pay 2 life"...). */
        @com.google.common.eventbus.Subscribe
        public void cast(forge.game.event.GameEventSpellAbilityCast ev) {
            try {
                forge.game.card.CardView host = ev.sa().getHostCard();
                if (host != null && host.getController() != null && hasPending(host.getController()))
                    finishPaid(host.getController(), (ev.sa().isSpell() ? " to cast " : " to activate ") + host.getName());
            } catch (RuntimeException ignored) { }
        }

        private boolean hasPending(forge.game.player.PlayerView pv) {
            synchronized (lifeLock) {
                for (JSONObject e : lifeEvents) if (e.optBoolean("pending") && e.optInt("fid", -1) == pv.getId()) return true;
                return false;
            }
        }

        private void finishPaid(forge.game.player.PlayerView pv, String what) {
            synchronized (lifeLock) {
                for (int i = lifeEvents.size() - 1; i >= 0; i--) {
                    JSONObject e = lifeEvents.get(i);
                    if (!e.optBoolean("pending") || e.optInt("fid", -1) != pv.getId()) continue;
                    try { e.remove("pending"); e.put("cause", e.optString("cause") + what); } catch (Exception ignored) { }
                    return;
                }
            }
        }

        private String damageText(List<Object[]> hits) {
            Map<String, Integer> bySource = new LinkedHashMap<>();
            int total = 0; boolean combat = false;
            for (Object[] h : hits) { bySource.merge((String) h[0], (Integer) h[1], Integer::sum); total += (Integer) h[1]; combat |= (Boolean) h[2]; }
            StringBuilder b = new StringBuilder(total + (combat ? " combat" : "") + " damage");
            if (bySource.size() == 1) return b.append(" from ").append(bySource.keySet().iterator().next()).toString();
            b.append(":");
            boolean first = true;
            for (Map.Entry<String, Integer> e : bySource.entrySet()) { b.append(first ? " " : ", ").append(e.getValue()).append(" from ").append(e.getKey()); first = false; }
            return b.toString();
        }

        /** The spell or ability resolving now, if any ("lost 2 life to Vampire Nighthawk's trigger"). */
        private String by(String joiner) {
            try {
                if (!game.getStack().isResolving() || game.getStack().getResolvingAbility() == null) return "";
                SpellAbility sa = game.getStack().getResolvingAbility();
                return sa.getHostCard() == null ? "" : joiner + sa.getHostCard().getName() + (sa.isTrigger() ? " (trigger)" : sa.isSpell() ? "" : " (ability)");
            } catch (RuntimeException e) { return ""; }
        }
    }

    // ---- Owner, Dec 2: a more detailed game log ----------------------------------------------------------------------
    /**
     * Writes Chimera's own lines into Forge's game log, right after Forge's own line for the same event (Forge's log
     * listens first: it subscribes when the game is made). Who cast what and how (warp, flashback, from exile...),
     * what each ability does, what each spell targets and whose those targets are, cards moving between public zones
     * that Forge doesn't log (returned to hand, put into a library, back to the command zone, returned from the
     * graveyard or exile), tokens created, and every life change with its cause. One writer per game, however many
     * people are watching it. Our lines are told apart by the identity of their message string.
     */
    static final class ChimeraLog {
        /** Per game: our messages (by identity) -> {replaces the Forge line before it (1/0), acting player's Forge id}. */
        private static final Map<Game, Map<String, int[]>> LINES = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
        private final Game game;
        private ChimeraLog(Game game) { this.game = game; }

        static void attach(Game game) {
            synchronized (LINES) {
                if (LINES.containsKey(game)) return;
                LINES.put(game, java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>()));
            }
            ChimeraLog log = new ChimeraLog(game);
            WRITERS.put(game, new java.lang.ref.WeakReference<>(log));
            game.subscribeToEvents(log);
        }
        /**
         * This game's one writer. Owner, Dec 6 (a game stalled at 511 MB in the third long game in a row): the writer
         * refers to its game, so holding it here strongly kept every finished game in memory for good (~35 MB each;
         * a weak map's value must not refer to its own key). The game itself keeps its writer alive (it is subscribed
         * to the game's events), so a weak reference here is enough.
         */
        private static final Map<Game, java.lang.ref.WeakReference<ChimeraLog>> WRITERS = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

        /** {replaces, fid} for one of our lines, or null for Forge's own. */
        static int[] meta(Game game, String message) {
            Map<String, int[]> m = LINES.get(game);
            return m == null || message == null ? null : m.get(message);
        }

        @SuppressWarnings("StringOperationCanBeSimplified")
        private void add(forge.game.GameLogEntryType type, String text, boolean replaces, int fid) {
            Map<String, int[]> m = LINES.get(game);
            if (m == null || text == null || text.trim().isEmpty()) return;
            String msg = new String(text); // its own object, so it is recognised as ours
            m.put(msg, new int[] { replaces ? 1 : 0, fid });
            game.getGameLog().add(type, msg);
        }

        private String name(forge.game.player.PlayerView pv) {
            if (pv == null) return "A player";
            for (Player p : game.getRegisteredPlayers())
                if (p.getId() == pv.getId() && p.getName() != null && !p.getName().trim().isEmpty()) return p.getName();
            return pv.getName();
        }

        private static String name(Player p) { return p == null ? "a player" : p.getName(); }

        private static String zone(ZoneType z) {
            return switch (z) {
                case Battlefield -> "the battlefield"; case Graveyard -> "the graveyard"; case Exile -> "exile";
                case Library -> "the library"; case Hand -> "the hand"; case Command -> "the command zone"; case Stack -> "the stack";
                default -> z.name().toLowerCase(java.util.Locale.ROOT);
            };
        }

        /** "Smuggler's Copter (Miles)", "Pantlaza" (a player), "a face-down card". */
        private static String targets(forge.game.spellability.TargetChoices tc) {
            if (tc == null) return "";
            List<String> out = new ArrayList<>();
            for (Player p : tc.getTargetPlayers()) out.add(name(p));
            for (Card c : tc.getTargetCards())
                out.add(c.isFaceDown() ? "a face-down card" : c.getName() + (c.getController() == null ? "" : " (" + name(c.getController()) + ")"));
            for (SpellAbility s : tc.getTargetSpells()) if (s.getHostCard() != null) out.add(s.getHostCard().getName() + " (on the stack)");
            return String.join(", ", out);
        }

        @com.google.common.eventbus.Subscribe
        public void cast(forge.game.event.GameEventSpellAbilityCast ev) {
            try {
                if (ev.sa() == null || ev.si() == null || ev.sa().getHostCard() == null || ev.sa().getHostCard().isFaceDown()) return;
                forge.game.spellability.SpellAbilityStackInstance si = null;
                for (forge.game.spellability.SpellAbilityStackInstance s : game.getStack()) if (s.getId() == ev.si().getId()) si = s;
                if (si == null) return;
                SpellAbility sa = si.getSpellAbility();
                Card host = si.getSourceCard();
                if (host == null) return;
                String who = name(ev.si().getActivatingPlayer());
                int fid = ev.si().getActivatingPlayer() == null ? -1 : ev.si().getActivatingPlayer().getId();
                String aimed = targets(si.getTargetChoices());
                StringBuilder b = new StringBuilder(who);
                if (si.isSpell()) {
                    b.append(" cast ").append(host.getName());
                    List<String> how = new ArrayList<>();
                    if (sa != null && sa.getAlternativeCost() != null) how.add(altCostLabel(sa.getAlternativeCost()));
                    forge.game.zone.Zone from = host.getCastFrom();
                    if (from != null && from.getZoneType() != ZoneType.Hand) how.add("from " + zone(from.getZoneType()));
                    if (!how.isEmpty()) b.append(" (").append(String.join(", ", how)).append(")");
                    if (!aimed.isEmpty()) b.append(" targeting ").append(aimed);
                } else {
                    String does = tidy(plain(si.getStackDescription() == null ? "" : si.getStackDescription()));
                    String prefix = host.getName() + " - ";
                    if (does.startsWith(prefix)) does = does.substring(prefix.length()).trim();
                    b.append(si.isTrigger() ? "'s " + host.getName() + " triggered" : " activated " + host.getName());
                    if (!does.isEmpty()) b.append(": ").append(does);
                    if (!aimed.isEmpty() && !does.contains(aimed)) b.append(" → ").append(aimed);
                }
                add(forge.game.GameLogEntryType.STACK_ADD, b.toString(), true, fid);
            } catch (RuntimeException ignored) { }
        }

        @com.google.common.eventbus.Subscribe
        public void moved(forge.game.event.GameEventCardChangeZone ev) {
            try {
                forge.game.card.CardView c = ev.card();
                if (c == null || ev.to() == null) return;
                ZoneType to = ev.to().zoneType();
                ZoneType from = ev.from() == null ? ZoneType.None : ev.from().zoneType();
                String controller = name(c.getController());
                int fid = c.getController() == null ? -1 : c.getController().getId();
                if (c.isToken() && to == ZoneType.Battlefield && from == ZoneType.None) {
                    String token = c.isFaceDown() ? "a face-down token" : c.getName().toLowerCase(java.util.Locale.ROOT).endsWith("token") ? c.getName() : c.getName() + " token";
                    add(forge.game.GameLogEntryType.ZONE_CHANGE, controller + " created " + token, false, fid);
                    return;
                }
                if ((from == ZoneType.Battlefield && to != ZoneType.Stack && to != ZoneType.None) || to == ZoneType.Command) why(c, from, to);
                if (from == ZoneType.None || from == ZoneType.Stack || to == ZoneType.Stack) return; // casts and resolutions: the cast line
                if (from == ZoneType.Battlefield && (to == ZoneType.Graveyard || to == ZoneType.Exile)) return; // Forge logs these
                if (from == ZoneType.Library && to != ZoneType.Battlefield && to != ZoneType.Exile) return; // draws, tutors, mills (Forge logs mills)
                if (from == ZoneType.Hand && (to == ZoneType.Graveyard || to == ZoneType.Library)) return; // discards (Forge logs), hidden
                if (from == ZoneType.Hand && to == ZoneType.Battlefield && c.getCurrentState().isLand()) return; // a land played (Forge logs)
                if (c.isFaceDown() && to != ZoneType.Battlefield) return; // foretold, hidden exile
                String card = c.isFaceDown() ? "A face-down card" : c.getName();
                String owner = name(c.getOwner());
                String text = switch (to) {
                    case Battlefield -> card + " entered the battlefield from " + zone(from) + " (" + controller + ")";
                    case Hand -> card + " returned to " + owner + "'s hand from " + zone(from);
                    case Library -> card + " was put into " + owner + "'s library from " + zone(from);
                    case Command -> card + " went to the command zone from " + zone(from);
                    case Exile -> card + " was exiled from " + zone(from) + (from == ZoneType.Library ? " (top of " + owner + "'s library)" : "");
                    case Graveyard -> card + " was put into " + owner + "'s graveyard from " + zone(from);
                    default -> null;
                };
                if (text != null) add(forge.game.GameLogEntryType.ZONE_CHANGE, text, false, fid);
            } catch (RuntimeException ignored) { }
        }

        // ---- Owner, Dec 19 (rules judge): why a card left the battlefield, worked out while Forge moves it ----
        // Each reason goes into the details of the log line it belongs to, as "⚖ <sentence> ⟦<rule>|<topic>⟧"; the app shows
        // it with the rulebook's text for that rule (ChimeraJudge). Only public information: what left play, and why.
        private final java.util.ArrayList<Object[]> whys = new ArrayList<>(); // {Integer log position, String line}

        static java.util.List<Object[]> whys(Game game) {
            java.lang.ref.WeakReference<ChimeraLog> ref = WRITERS.get(game);
            ChimeraLog log = ref == null ? null : ref.get();
            if (log == null) return java.util.Collections.emptyList();
            synchronized (log.whys) { return new ArrayList<>(log.whys); }
        }

        private void why(forge.game.card.CardView c, ZoneType from, ZoneType to) {
            try {
                String line = reason(c, from, to);
                if (line == null) return;
                int at = game.getGameLog().size();
                synchronized (whys) {
                    whys.add(new Object[] { at, line });
                    if (whys.size() > 3000) whys.subList(0, 1000).clear();
                }
            } catch (RuntimeException ignored) { }
        }

        private static String judge(String text, String rule, String topic) { return "⚖ " + text + " ⟦" + rule + "|" + topic + "⟧"; }

        private String reason(forge.game.card.CardView c, ZoneType from, ZoneType to) {
            String name = c.isFaceDown() ? "A face-down card" : c.getName();
            java.util.Set<String> calls = new java.util.HashSet<>(); // "GameAction.destroy", "GameAction.checkStateEffects" ...
            boolean costPaid = false; // inside one of Forge's cost parts (CostSacrifice, CostExile, CostReturn...)
            for (StackTraceElement f : Thread.currentThread().getStackTrace()) {
                String cls = f.getClassName();
                if (!cls.startsWith("forge.game.")) continue;
                if (cls.startsWith("forge.game.cost.Cost") && !cls.equals("forge.game.cost.CostAdjustment")) costPaid = true;
                calls.add(cls.substring(cls.lastIndexOf('.') + 1) + "." + f.getMethodName());
            }
            String where = to == ZoneType.Graveyard ? "the graveyard" : zone(to);
            if (to == ZoneType.Command) {
                if (from != ZoneType.Graveyard && from != ZoneType.Exile && from != ZoneType.Battlefield) return null;
                return judge(name + " went to the command zone. When a commander is put into a graveyard or exile, its owner may move it to the command zone; " +
                        "it costs {2} more for each time it was cast from there before.", "903.9a", "commander");
            }
            if (calls.contains("GameAction.checkStateEffects") && !game.getStack().isResolving()) {
                Card lki = null;
                for (Card x : game.getLastStateBattlefield()) if (x.getId() == c.getId()) { lki = x; break; }
                if (lki == null) return judge(name + " was put into " + where + " by a state-based action: the game checks these each time a player would get priority.", "704.3", "state-based actions");
                if (lki.isCreature() && lki.getNetToughness() <= 0)
                    return judge(name + " had toughness " + lki.getNetToughness() + ". A creature with toughness 0 or less is put into its owner's graveyard " +
                            "as a state-based action. It isn't destroyed, so indestructible and regeneration don't save it.", "704.5f", "toughness");
                if (lki.isPlaneswalker() && lki.getCounters(forge.game.card.CounterEnumType.LOYALTY) <= 0)
                    return judge(name + " had no loyalty counters left. A planeswalker with 0 loyalty is put into its owner's graveyard as a state-based action.", "704.5i", "loyalty");
                if (lki.isAura() && !lki.isEnchanting())
                    return judge(name + " is an Aura that was no longer attached to something it could enchant, so it was put into its owner's graveyard " +
                            "as a state-based action.", "704.5m", "aura");
                if (lki.getType().isLegendary()) {
                    for (Card other : game.getLastStateBattlefield())
                        if (other.getId() != lki.getId() && other.getController() == lki.getController() && other.getType().isLegendary() && other.getName().equals(lki.getName()))
                            return judge(name + " is legendary and " + name(lki.getController()) + " controlled another with the same name. They kept one and " +
                                    "put the rest into the graveyard (the \"legend rule\"). This isn't destroying or sacrificing.", "704.5j", "legend rule");
                }
                if (lki.isSaga())
                    return judge(name + " reached its final chapter and that ability left the stack, so it was sacrificed as a state-based action.", "714.4", "saga");
                if (lki.isBattle())
                    return judge(name + " had no defense counters left, so it was put into its owner's graveyard as a state-based action.", "704.5v", "battle");
                // Forge's last-known copy can predate this turn's damage; the card's view still holds it
                int damage = Math.max(lki.getDamage(), c.getDamage());
                if (lki.isCreature() && damage > 0 && damage >= lki.getNetToughness())
                    return judge(name + " had " + damage + " damage marked on it and toughness " + lki.getNetToughness() + ": lethal damage, so it was " +
                            "destroyed as a state-based action. Damage stays marked until the cleanup step.", "704.5g", "lethal damage");
                if (lki.isCreature() && (damage > 0 || calls.contains("GameAction.destroy")))
                    return judge(name + " was dealt damage by a source with deathtouch. Any amount of damage from deathtouch is enough, so it was destroyed " +
                            "as a state-based action.", "704.5h", "deathtouch");
                return judge(name + " was put into " + where + " by a state-based action.", "704", "state-based actions");
            }
            // Forge's destroy() moves the card through sacrificeDestroy(), so "destroyed" is checked first
            String verb = calls.contains("GameAction.destroy") ? "destroyed"
                    : calls.contains("GameAction.sacrifice") || calls.contains("GameAction.sacrificeDestroy") ? "sacrificed"
                    : to == ZoneType.Exile ? "exiled"
                    : to == ZoneType.Hand ? "returned to its owner's hand"
                    : to == ZoneType.Library ? "put into its owner's library"
                    : "put into " + where;
            String topic = verb.equals("sacrificed") ? "sacrifice" : verb.equals("destroyed") ? "destroy" : verb.equals("exiled") ? "exile" : "";
            if (costPaid) {
                return judge(name + " was " + verb + " to pay a cost. Costs are paid while a spell is cast or an ability is activated, " +
                        "before anyone can respond, so it was gone even if the spell or ability was later countered.", "601.2h", topic.isEmpty() ? "cost" : topic);
            }
            if (game.getStack().isResolving()) {
                SpellAbility sa = game.getStack().getResolvingAbility();
                Card src = sa == null ? null : sa.getHostCard();
                if (src != null) {
                    String by = src.getId() == c.getId() || src.getName().equals(c.getName()) ? "its own " + (sa.isSpell() ? "spell" : "ability")
                            : src.getName() + (sa.getActivatingPlayer() == null ? "" : " (" + name(sa.getActivatingPlayer()) + "'s " + (sa.isSpell() ? "spell" : sa.isTrigger() ? "triggered ability" : "ability") + ")");
                    return judge(name + " was " + verb + " by " + by + " as it resolved.", "608.2", topic.isEmpty() ? "resolving" : topic);
                }
            }
            return null; // anything else (combat steps, phases): Forge's own lines already say what happened
        }

        /** From the life ledger: every life change with its cause. Several viewers' ledgers see the same event; once. */
        private final java.util.Set<Object> lifeSeen = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
        static void life(Game game, Object event, int fid, String who, int from, int to, String cause) {
            java.lang.ref.WeakReference<ChimeraLog> ref = WRITERS.get(game);
            ChimeraLog log = ref == null ? null : ref.get();
            if (log == null) return;
            synchronized (log.lifeSeen) { if (!log.lifeSeen.add(event)) return; }
            int change = to - from;
            log.add(forge.game.GameLogEntryType.LIFE, who + ": " + from + " → " + to + " (" + (change > 0 ? "+" : "−") + Math.abs(change) + "), " + cause, true, fid);
        }
    }

    /** Whether Forge's game thread is inside {@code Player.method} right now (how a life payment is told from a loss). */
    private static boolean inCall(String method) { return inCall("forge.game.player.Player", method); }

    private static boolean inCall(String cls, String method) {
        for (StackTraceElement f : Thread.currentThread().getStackTrace())
            if (f.getMethodName().equals(method) && f.getClassName().equals(cls)) return true;
        return false;
    }

    private static final ThreadLocal<Boolean> PRICING = ThreadLocal.withInitial(() -> false);
    private static final class AskedWhilePricing extends RuntimeException { AskedWhilePricing() { super(null, null, false, false); } }

    private volatile Input lastAutoPassed;
    /** Arcana's "respond to my own spells" (off: your own spells and abilities resolve without a stop, as Argentum did). */
    public volatile boolean respondToOwnStack;
    /** Arcana's "don't stop for AI spells": on AI turns, pass AI items that don't target you or yours. */
    public volatile boolean quietOpponentTurns;
    /**
     * Owner, Nov 13 (slowdown): while the app's "Pass to my turn" is running, Forge passes the empty priority windows of
     * opponents' turns itself. Before, each one cost a full table build, a send, the app's 300 ms settle and a pass back
     * (83 round trips in one logged game). Nothing is decided here that the app would decide differently: the stack is
     * empty and it is not this player's turn, where the app always passes. Anything else (a spell or ability on the
     * stack, a question, blockers, this player's own turn) switches this off and is shown as before; the app switches it
     * on again with its next automatic pass. The app only asks for it when no opponent-turn phase stop is set.
     */
    public volatile boolean fastPass;
    private volatile long fastPassedAt;
    /**
     * Phone, Nov 13 11:30 (stuck game): the app only lets you declare blockers again once it has seen a table from
     * outside the declare-blockers step. Passing silently from one block straight into the next attack left it
     * believing the old blocks were still being sent, so the blockers screen never opened. After any table shown
     * in the declare-blockers step, the next window outside that step is always shown before passing silently again.
     */
    private volatile boolean showAfterBlocks;

    private boolean autoPassStack(Game game, Player me) {
        if (game.getStack().isEmpty()) return false;
        forge.game.spellability.SpellAbilityStackInstance top = game.getStack().peek();
        if (top == null) return false;
        if (top.getActivatingPlayer() == me) return !(respondToOwnStack || practiceBoard); // lessons show your spell on the stack
        if (!quietOpponentTurns || game.getPhaseHandler().getPlayerTurn() == me) return false;
        for (forge.game.spellability.SpellAbilityStackInstance si : game.getStack()) if (targetsYours(si, me) || hitsYours(si.getSpellAbility(), me)) return false;
        // Owner, Nov 30 (like MTG Arena): never skip a spell you could answer (a counterspell, an instant, an ability).
        return !canRespond(me);
    }

    /**
     * Everything a stack item targets, its follow-up parts included. Owner, Dec 14 ("the game really needs an auto stop
     * during auto pass whenever anything of yours gets targeted"): only the first part's targets were looked at, so
     * "...then exile target creature" or "deal 3 damage to target creature" in a later part, and a counterspell aimed
     * at your spell, passed by in silence.
     */
    private static void collectTargets(forge.game.spellability.SpellAbilityStackInstance si, List<Player> players, List<Card> cards, List<SpellAbility> spells) {
        java.util.function.Consumer<forge.game.spellability.TargetChoices> add = tc -> {
            if (tc == null) return;
            for (Player p : tc.getTargetPlayers()) if (!players.contains(p)) players.add(p);
            for (Card c : tc.getTargetCards()) if (!cards.contains(c)) cards.add(c);
            for (SpellAbility t : tc.getTargetSpells()) if (!spells.contains(t)) spells.add(t);
        };
        add.accept(si.getTargetChoices());
        try {
            for (SpellAbility part = si.getSpellAbility(); part != null; part = part.getSubAbility()) add.accept(part.getTargets());
        } catch (RuntimeException ignored) { }
    }

    private static final java.util.Set<forge.game.ability.ApiType> HITS_CARDS = java.util.EnumSet.of(
            forge.game.ability.ApiType.Destroy, forge.game.ability.ApiType.DestroyAll, forge.game.ability.ApiType.ChangeZone,
            forge.game.ability.ApiType.ChangeZoneAll, forge.game.ability.ApiType.DealDamage, forge.game.ability.ApiType.DamageAll,
            forge.game.ability.ApiType.Sacrifice, forge.game.ability.ApiType.SacrificeAll, forge.game.ability.ApiType.PumpAll,
            forge.game.ability.ApiType.Tap, forge.game.ability.ApiType.TapAll, forge.game.ability.ApiType.GainControl,
            forge.game.ability.ApiType.Airbend, forge.game.ability.ApiType.Phases);

    /**
     * Owner, Dec 28 (Avatar's Wrath airbent every creature while "Pass to my turn" ran; it targets nothing, so nothing
     * stopped): would another player's spell or ability destroy, move, damage, shrink, tap, take or make you sacrifice
     * permanents of yours without targeting them? Read from the effect itself (which cards it applies to), so it covers
     * any board-wide card. Life loss and discards don't count: they'd stop auto-pass for every small ping.
     */
    static boolean hitsYours(SpellAbility sa, Player me) {
        try {
            if (sa == null || sa.getActivatingPlayer() == null || sa.getActivatingPlayer() == me) return false;
            Card host = sa.getHostCard();
            List<Card> mine = new ArrayList<>();
            for (Card c : me.getCardsIn(ZoneType.Battlefield)) mine.add(c);
            for (SpellAbility part = sa; part != null && !mine.isEmpty(); part = part.getSubAbility()) {
                forge.game.ability.ApiType api = part.getApi();
                if (api == null || !HITS_CARDS.contains(api)) continue;
                boolean all = api.name().endsWith("All");
                String defined = part.getParam("Defined"), valid = null;
                if (all) {
                    if (api == forge.game.ability.ApiType.ChangeZoneAll) {
                        if (!part.hasParam("Origin") || !part.getParam("Origin").contains("Battlefield")) continue;
                        valid = part.getParam("ChangeType");
                    } else valid = part.getParam("ValidCards");
                    if (api == forge.game.ability.ApiType.PumpAll && !(part.hasParam("NumDef") && part.getParam("NumDef").startsWith("-"))) continue;
                    if (defined != null && !defined.startsWith("Valid") && !forge.game.ability.AbilityUtils.getDefinedPlayers(host, defined, part).contains(me)) continue;
                    if (part.usesTargeting() && part.getTargets().getTargetPlayers().iterator().hasNext()) continue; // "all creatures target player controls": you, or not yours
                    if (valid == null) valid = "Permanent";
                } else if (defined != null && defined.startsWith("Valid ")) {
                    if (api == forge.game.ability.ApiType.ChangeZone && part.hasParam("Origin") && !part.getParam("Origin").contains("Battlefield") && !part.getParam("Origin").equals("All")) continue;
                    valid = defined.substring("Valid ".length());
                } else if (api == forge.game.ability.ApiType.Sacrifice && defined != null && part.hasParam("SacValid")
                        && forge.game.ability.AbilityUtils.getDefinedPlayers(host, defined, part).contains(me)) {
                    valid = part.getParam("SacValid"); // "each opponent sacrifices a creature"
                }
                if (valid != null && !forge.game.card.CardLists.getValidCards(mine, valid, part.getActivatingPlayer(), host, part).isEmpty()) return true;
            }
        } catch (RuntimeException e) { return false; }
        return false;
    }

    /** Does this stack item target you, a card you control or own, or a spell or ability of yours? */
    private static boolean targetsYours(forge.game.spellability.SpellAbilityStackInstance si, Player me) {
        List<Player> players = new ArrayList<>(); List<Card> cards = new ArrayList<>(); List<SpellAbility> spells = new ArrayList<>();
        collectTargets(si, players, cards, spells);
        for (Player p : players) if (p == me) return true;
        for (Card c : cards) if (c.getController() == me || c.getOwner() == me) return true;
        for (SpellAbility t : spells) if (t.getActivatingPlayer() == me) return true;
        return false;
    }

    /**
     * Has this player a real answer right now? Owner, Dec 2: only stop for real answers, not for every ability on the
     * board. Counts: any spell they can cast and afford at this moment (on an AI turn that means instants and flash),
     * and activated abilities whose effect is a typical response (see {@link #isAnswer}). Crew, tokens, card draw,
     * plain +X/+X pumps and the like don't count.
     */
    private boolean canRespond(Player me) {
        try {
            for (Card c : playSources(me))
                    for (SpellAbility sa : c.getAllPossibleAbilities(me, true)) {
                        if (sa.isLandAbility() || sa.isManaAbility()) continue;
                        if (!sa.isSpell() && !isAnswer(sa)) continue;
                        if (affordable(sa, me) && hasLegalTargets(sa)) return true;
                    }
        } catch (RuntimeException ignored) { return true; } // can't tell: show it rather than skip it
        return false;
    }

    private static final java.util.Set<forge.game.ability.ApiType> ANSWERS = java.util.EnumSet.of(
            forge.game.ability.ApiType.Counter, forge.game.ability.ApiType.ChangeTargets,
            forge.game.ability.ApiType.CopySpellAbility, forge.game.ability.ApiType.ControlSpell,
            forge.game.ability.ApiType.Protection, forge.game.ability.ApiType.ProtectionAll,
            forge.game.ability.ApiType.Regenerate, forge.game.ability.ApiType.PreventDamage,
            forge.game.ability.ApiType.Fog, forge.game.ability.ApiType.Phases,
            forge.game.ability.ApiType.Destroy, forge.game.ability.ApiType.DestroyAll,
            forge.game.ability.ApiType.DealDamage, forge.game.ability.ApiType.DamageAll,
            forge.game.ability.ApiType.Fight, forge.game.ability.ApiType.GainControl,
            forge.game.ability.ApiType.Charm);

    /** An activated ability that answers something: counter, redirect, protect, remove, bounce or flicker. */
    private static boolean isAnswer(SpellAbility sa) {
        for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
            forge.game.ability.ApiType api = s.getApi();
            if (api == null) continue;
            if (ANSWERS.contains(api)) return true;
            // Moving things off the battlefield or the stack (bounce, flicker, exile) is an answer; tutors aren't.
            if ((api == forge.game.ability.ApiType.ChangeZone || api == forge.game.ability.ApiType.ChangeZoneAll)) {
                String origin = s.getParamOrDefault("Origin", "");
                if (origin.contains("Battlefield") || origin.contains("Stack")) return true;
            }
            // Pumps only when they protect: hexproof, indestructible, shroud, protection, ward, phasing.
            if (api == forge.game.ability.ApiType.Pump || api == forge.game.ability.ApiType.PumpAll) {
                String kw = s.getParamOrDefault("KW", "") + " " + s.getParamOrDefault("KWChoice", "");
                if (kw.matches("(?s).*(Hexproof|Indestructible|Shroud|Protection|Ward|Phasing).*")) return true;
            }
        }
        return false;
    }

    /*
     * Owner, Dec 13 (turn 21, on "Pass to my turn": ConcurrentModificationException in
     * TriggerHandler.collectTriggerForWaiting, and the game could not go on). Working out what you can do (every way to
     * cast or activate each card, what you can afford, whether to stop for you) runs Forge's own checks, and they change
     * the game as they work (static abilities are applied again, which queues trigger events), just as Forge's own
     * screens do while its game thread waits for you. They ran on the app's threads: an update was still doing that
     * when your pass arrived from the app on another thread, the game thread went on, and both changed the same lists
     * at once. Now, while Forge's game thread waits for you, it is the one that does all of it (updates and your
     * answers, one at a time); nothing changes the game from another thread while the game runs.
     */
    private final java.util.concurrent.LinkedBlockingQueue<java.util.concurrent.FutureTask<?>> gameTasks = new java.util.concurrent.LinkedBlockingQueue<>();   // the host's (primary's), for its game
    /** This game's thread, while it waits for a player (null otherwise, and while it waits for a decision's answer); on the host (primary). */
    private volatile Thread waitingGameThread;

    /** Forge's "wait for the player": wait, and meanwhile do the work handed to the game thread. */
    private void awaitOnGameThread(CountDownLatch latch) throws InterruptedException {
        ArcanaForgeHost h = primary;
        Thread before = h.waitingGameThread;
        h.waitingGameThread = Thread.currentThread();
        try {
            while (latch.getCount() > 0) {
                java.util.concurrent.FutureTask<?> task = h.gameTasks.poll(20, TimeUnit.MILLISECONDS);
                if (task != null) task.run();
                if (stopping || h.stopping) return;
            }
        } finally {
            h.waitingGameThread = before;
        }
    }

    /**
     * Runs work that may change the game: on the game thread if it is waiting for a player (handed over and waited
     * for), else right here (no one is waiting, or this is the game thread). False if it was handed over but the game
     * moved on before it could run: the caller tries again later.
     */
    boolean onGameThread(Runnable work) {
        ArcanaForgeHost h = primary;
        Thread waiting = h.waitingGameThread;
        if (waiting == null || waiting == Thread.currentThread()) { work.run(); return true; }
        // Dec 13 (Data's counter cost): the work is run once, by whichever thread claims it. Work that asks a further
        // question (which kind of counter) stops the game thread waiting while it runs; before, that looked like "it
        // stopped waiting first" (a running task can still be cancelled) and the answer was given a second time from here.
        java.util.concurrent.atomic.AtomicBoolean claimed = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.FutureTask<Void> task = new java.util.concurrent.FutureTask<>(() -> { if (claimed.compareAndSet(false, true)) work.run(); }, null);
        h.gameTasks.add(task);
        while (true) {
            try {
                task.get(50, TimeUnit.MILLISECONDS);
                return true;
            } catch (java.util.concurrent.TimeoutException notYet) {
                if (h.waitingGameThread != waiting) {
                    if (!claimed.compareAndSet(false, true)) return true;   // the game thread is doing it (and may be asking you)
                    task.cancel(false);
                    return false;   // it stopped waiting first: given from here
                }
            } catch (java.util.concurrent.CancellationException e) {
                return false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                if (!claimed.compareAndSet(false, true)) return true;
                task.cancel(false);
                return false;
            } catch (java.util.concurrent.ExecutionException e) {
                Throwable c = e.getCause();
                if (c instanceof RuntimeException r) throw r;
                if (c instanceof Error err) throw err;
                throw new RuntimeException(c);
            }
        }
    }

    private void emitSafely() {
        // Forge has just asked you something but its game thread isn't waiting yet: look again in a moment, so that the
        // work is done by the waiting game thread (after 1 s, as before: from here)
        if (primary.waitingGameThread == null && pending == null && waitingOnPlayer()) {
            long now = System.nanoTime();
            if (notYetWaitingSince == 0) notYetWaitingSince = now;
            if (now - notYetWaitingSince < 1_000_000_000L) { scheduleIn(20); return; }
        }
        notYetWaitingSince = 0;
        if (!onGameThread(this::emitSafelyHere)) scheduleSelf();
    }
    private long notYetWaitingSince;

    private void emitSafelyHere() {
        try { emit(); }
        catch (java.util.ConcurrentModificationException | IndexOutOfBoundsException race) { // the game moved while being read
            if (++raceRetries <= 5) { scheduleSelf(); return; }
            error("Forge host problem: " + describe(race));
        }
        catch (Throwable t) { error("Forge host problem: " + describe(t)); t.printStackTrace(); }
        raceRetries = 0;
    }

    private void tuneAi(Game game) {
        if (primary != this) return; // the host's AI setting
        if (aiTuned == game) return;
        aiTuned = game;
        game.AI_TIMEOUT = Math.max(1, Math.min(game.AI_TIMEOUT, aiTimeoutSeconds)); // copies for rollouts inherit it
        if (Integer.getInteger("chimera.aiTimeout") != null) game.AI_TIMEOUT = Integer.getInteger("chimera.aiTimeout");   // dev: side-by-side runs without clock-dependent AI
        // Owner, Nov 23: undo is back ("take back a play if I pay for mana"). Forge records a copy of the game before each
        // of a person's priority prompts (its "Free" undo mode, set from Forge's preferences at every prompt) and keeps at
        // most a seventh of the memory limit as history. Games with only AI players record nothing until a person acts.
        game.getUndoManager().setMode(forge.game.undo.UndoManager.Mode.OFF);
        PlayerControllerHuman.chimeraLimit = this::mostPayable;   // Dec 26: replicate, kicker...: no more than your mana pays for
        forge.game.StormGuard.setAsker(this::stormWarning);   // Dec 9: the too-large warning (see stormWarning)
        game.AI_FLAT_MONTE_CARLO = aiStrength != AiStrength.OFF;
        // Owner, Nov 10: the app now gets more memory (less time cleaning it up), but Brutal keeps the phone-sized search it
        // has always had here; Forge would switch to its slower desktop search once the app has over 768 MB.
        boolean phoneSearch = onAndroid() && aiStrength == AiStrength.MAX;
        game.AI_FLAT_MONTE_CARLO_MAX = aiStrength == AiStrength.MAX && !phoneSearch;
        game.AI_FLAT_MONTE_CARLO_LITE = aiStrength == AiStrength.LITE || phoneSearch;
        // Apply the JVM proof override last. Strength selection used to re-enable rollouts.
        if (Boolean.getBoolean("chimera.noMonteCarlo")) {
            game.AI_FLAT_MONTE_CARLO = false;
            game.AI_FLAT_MONTE_CARLO_MAX = false;
            game.AI_FLAT_MONTE_CARLO_LITE = false;
        }
        System.out.println("Forge AI strength " + aiStrength + ", heap " + (Runtime.getRuntime().maxMemory() >> 20) + " MB");
    }

    private void emit() throws Exception {
        // token stacks (engine patch, when present): the board is shown with each stack as its face and a count;
        // rules the host asks about (can this be played, what does it cost) still see every card
        final Exception[] failed = new Exception[1];
        forge.game.ChimeraStacks.view(() -> {
            try {
                emitShown();
            } catch (Exception e) {
                failed[0] = e;
            }
        });
        if (failed[0] != null) throw failed[0];
    }

    private void emitShown() throws Exception {
        Game game = match == null ? null : match.getGame();
        if (game == null) return;
        if (!lossWatchStarted) { lossWatchStarted = true; emitter.schedule(this::watchForLoss, 1, TimeUnit.SECONDS); }
        tuneAi(game);
        watchLife(game);
        { PlayerControllerHuman h = humanController(); if (h != null) lifeYou = h.getPlayer(); }
        long buildStart = System.nanoTime();
        PlayerControllerHuman you = humanController();
        Input input = you == null ? null : you.getInputQueue().getActualInput(you);
        if (input instanceof InputPayMana) {
            if (pending != null) { emitDecision(); return; }
            SpellAbility paidFor = field(input, "saPaidFor") instanceof SpellAbility sa ? sa : null;
            boolean optionalTrigger = paidFor != null && (paidFor.isTrigger() || paidFor.getRootAbility().isTrigger());
            // Owner, Dec 5: the same for mana that sacrifices something else (Phyrexian Tower ate the spell's own target).
            // Owner, Nov 17 (lost 38 life on turn 5): Forge's automatic payment spent Treasonous Ogre's "Pay 3 life: Add {R}"
            // over and over without asking, down to 1 life. Mana that costs life is never spent automatically now: if the
            // cost can be paid without it, it is; if not, you're asked first.
            List<SpellAbility> lifeMana = paidFor == null ? new ArrayList<SpellAbility>() : lifeManaAbilities(you.getPlayer());
            if (optionalTrigger && input != lastAutoPaid && input != lastPrompted) {
                // "You may pay {1}" on a trigger (phone, Nov 8: Ultron's Robot): Forge's payment prompt is the choice
                // itself, so ask instead of paying automatically; if it can't be paid, say so and skip it.
                final Input payInput = input;
                lastPrompted = input;
                String cost = String.valueOf(field(input, "manaCost")).trim();
                String source = paidFor.getHostCard() == null ? "an ability" : paidFor.getHostCard().getName();
                // check the cost being asked for ("unless you pay {1}"), not the trigger's own cost, which is nothing
                // (soak seeds 118/130, Nov 8: Rhystic Study / Overencumbered looked payable with no mana open)
                // Owner, Dec 17: extort's {W/B} under K'rrik may be paid with 2 life: one question with the amounts and "Don't pay"
                List<Integer> lifeChoices = lifeChoices(input, paidFor, you.getPlayer(), lifeMana);
                if (lifeChoices.stream().anyMatch(k -> k > 0)) { chooseLifeSymbols(input, paidFor, you, lifeChoices, lifeMana, true); return; }
                boolean payable = canPayNow(input, paidFor, you.getPlayer(), new ArrayList<SpellAbility>());
                boolean byFilter = !payable && filterPlanFor(input, paidFor, you.getPlayer()) != null;
                if (!asksWhilePricing(paidFor) && !payable && !byFilter) {
                    note("You can't pay " + cost + " for " + source + " right now, so it was skipped."); // a note, not an error (owner list, Nov 10)
                    cancel(you);
                    return;
                }
                boolean needsLife = !lifeMana.isEmpty() && !canPayNow(input, paidFor, you.getPlayer(), lifeMana);
                JSONObject d = decisionBase("YesNoDecision", "Pay " + cost + " for " + source + "? " + paidFor.getStackDescription()
                        + (needsLife ? " This needs mana from " + lifeManaText(lifeMana) + "." + (lifeMana.stream().anyMatch(ArcanaForgeHost::costsLife) ? " You have " + you.getPlayer().getLife() + " life." : "")
                                + (lifeMana.stream().anyMatch(ArcanaForgeHost::sacrificesOther) ? " The game picks what to sacrifice." : "") : ""))
                        .put("yesText", needsLife ? "Pay " + cost + (lifeMana.stream().anyMatch(ArcanaForgeHost::sacrificesOther) ? " (sacrifice)" : " with life") : "Pay " + cost).put("noText", "Don't pay");
                openForInput(d, new java.util.HashMap<>(), r -> {
                    if (!r.optBoolean("choice")) { cancel(you); return; }
                    lastAutoPaid = payInput;
                    List<Tap> plan = byFilter ? filterPlanFor(payInput, paidFor, you.getPlayer()) : null;
                    if (plan != null) { tapAndPay((InputPayMana) payInput, paidFor, you, plan); return; }
                    if (needsLife || lifeMana.isEmpty()) ok(you); else payWithoutLife(you, lifeMana);
                });
                return;
            }
            // waiting for the answer; once you said "pay" and it still isn't paid, cancel below instead of waiting forever
            if (optionalTrigger && input == lastPrompted && input != lastAutoPaid) return;
            if (input == lifeAsked && input != lastAutoPaid) return; // waiting for "pay with life?"
            // Spells and abilities you chose: auto-pay (Argentum's default); if that can't pay, cancel instead of looping
            if (input != lastAutoPaid) {
                // Owner, Dec 16 (K'rrik): Phyrexian symbols, and {B} under K'rrik, may be paid with 2 life each: you pick how many
                List<Integer> lifeChoices = paidFor == null ? new ArrayList<Integer>() : lifeChoices(input, paidFor, you.getPlayer(), lifeMana);
                if (lifeChoices.stream().anyMatch(k -> k > 0)) { chooseLifeSymbols(input, paidFor, you, lifeChoices, lifeMana, false); return; }
                // Forge can say yes and then run its filters in an order that doesn't work out: those go by the exact plan too
                if (input instanceof InputPayMana paying && paysThroughFilter(paying, paidFor, you.getPlayer()) && payWithFilter(paying, paidFor, you)) return;
                boolean manaPays = paidFor == null || canPayNow(input, paidFor, you.getPlayer(), lifeMana);
                if (manaPays && !lifeMana.isEmpty()) { lastAutoPaid = input; payWithoutLife(you, lifeMana); return; }
                if (!manaPays && !lifeMana.isEmpty() && canPayNow(input, paidFor, you.getPlayer(), new ArrayList<SpellAbility>())) { askToPayWithLife(input, paidFor, you, lifeMana); return; }
                if (!manaPays && input instanceof InputPayMana paying && payWithFilter(paying, paidFor, you)) return;
                lastAutoPaid = input; ok(you);
            } else {
                if (paidFor != null) {
                    failedPayments.put(payKey(paidFor), manaNow(you.getPlayer())); // don't offer it again until your mana changes
                    diag("Payment failed: " + field(input, "manaCost") + " left to pay for " + (paidFor.getHostCard() == null ? "an ability" : paidFor.getHostCard().getName())
                            + "; untapped sources/pool/turn " + manaNow(you.getPlayer()), "");
                }
                cancel(you); error("Not enough mana for that, so it was cancelled.");
            }
            return;
        }
        if (input != null && input != lastPrompted) {
            String kind = inputClassName(input);
            // YES · ALWAYS THIS GAME for this card's optional trigger (owner, Nov 11: Burgeoning): answer without asking.
            if (kind.equals("InputConfirm") && field(input, "sa") instanceof forge.game.trigger.WrappedAbility w
                    && w.getTrigger() != null && alwaysAccept.contains(w.yieldKey())) {
                lastPrompted = input; ok(you); return;
            }
            // NO · ALWAYS THIS GAME (owner, Dec 5): declined without asking.
            if (kind.equals("InputConfirm") && field(input, "sa") instanceof forge.game.trigger.WrappedAbility w
                    && w.getTrigger() != null && alwaysDecline.contains(w.yieldKey())) {
                lastPrompted = input; cancel(you); return;
            }
            if (kind.equals("InputConfirm") && game.getPhaseHandler().getTurn() == 0) { // play or draw: Arcana's offline host doesn't ask; take the play
                lastPrompted = input; youChosePlay = true; defaultedPrompts.add("play or draw: play"); ok(you); return;
            }
            // Owner, Nov 9: "Can't it just randomize?" Forge picks the coin-toss winner at random; when that's you, it asked
            // who should start (desktop wording, and the game stalled after the answer). Now the winner simply goes first.
            if (kind.equals("InputSelectEntitiesFromList") && game.getPhaseHandler().getTurn() == 0
                    && field(input, "validChoices") instanceof Iterable<?> choices && allPlayers(choices)) {
                lastPrompted = input; youChosePlay = true; defaultedPrompts.add("coin toss won: you go first");
                input.selectPlayer(you.getPlayer(), null);
                input.selectButtonOK(); // ignored by Forge if picking one already finished it
                return;
            }
            if (kind.equals("InputConfirmMulligan") && practiceBoard) { // a tutorial lesson's board: its hand is the lesson's
                lastPrompted = input; defaultedPrompts.add("practice board: kept"); ok(you); return;
            }
            if (kind.equals("InputConfirmMulligan") && (autoKeep || autoMulligan)) { // already answered on Arcana's screen
                lastPrompted = input;
                boolean keep = autoKeep; autoKeep = false; autoMulligan = false;
                if (keep) ok(you); else cancel(you);
                return;
            }
            if (kind.equals("InputConfirmMulligan")) {
                lastPrompted = input; mulligans = mulligans < 0 ? 0 : mulligans; inMulligan = true;
                sink.accept(handMessage("mulliganDecision", you.getPlayer()).put("mulliganCount", mulligans)
                        .put("cardsToPutOnBottom", 0).put("isOnThePlay", youChosePlay));
                recheckMulligan(); // the last person to keep is followed only by AI turns, which wake no one
                return;
            }
            if (kind.equals("InputLondonMulligan")) { // the new hand first, as Arcana expects; bottom cards after "keep"
                lastPrompted = input; inMulligan = true; tuckOffered = true; tuckCount = intField(input, "toReturn");
                sink.accept(handMessage("mulliganDecision", you.getPlayer()).put("mulliganCount", Math.max(mulligans, 1))
                        .put("cardsToPutOnBottom", tuckCount).put("isOnThePlay", youChosePlay));
                recheckMulligan();
                return;
            }
        }
        if (you == null) return; // no human seat (yet): nothing to show
        // You lost (or the game ended): tell Arcana even though Forge no longer lists you, and even if the
        // remaining AIs play on in a multiplayer game (proof, Nov 8: losing left the app waiting forever).
        if (!gameOverSent && (game.isGameOver() || you.getPlayer().hasLost())) {
            gameOverSent = true;
            sink.accept(fill(new JSONObject().put("type", "stateUpdate").put("state", state(game, you.getPlayer()))
                    .put("legalActions", new JSONArray()).put("pendingDecision", JSONObject.NULL).put("stateVersion", ++version)
                    .put("interactive", false).put("interactionEpoch", "forge-" + version).put("priorityMode", "auto")
                    .put("chimeraLifeEvents", takeLife()), "top"));
            sink.accept(new JSONObject().put("type", "gameOver").put("winnerId", winnerId(game))
                    .put("losers", losers(game)) // owner, Dec 5: the report said "losers=not supplied"
                    .put("reason", you.getPlayer().hasLost() && !game.isGameOver() ? "ELIMINATED" : "GAME_OVER")
                    .put("chimeraReveal", reveal(game, you.getPlayer())));
            return;
        }
        if (gameOverSent) return;
        // Forge shuffles and deals between mulligan prompts (and the AI mulligans too): that's still the mulligan.
        // Arcana shows the opening-hand screen only until the first game state, so send nothing until turn 1
        // (phone, Nov 8 11:31: after "Mulligan" the new hand never appeared).
        // Phone, Nov 11 (host + friend + 2 AIs): after keeping, nothing asked this person anything again until their
        // own turn or a spell, because AI turns pass in silence. The host sat on the loading screen through whole AI
        // turns. Keep looking (cheap: nothing is built) until turn 1 starts, so everyone sees the table from its start.
        if (inMulligan && game.getPhaseHandler().getTurn() == 0) { recheckMulligan(); return; }
        if (inMulligan) { // Argentum's order: mulliganComplete, then the first game state
            inMulligan = false;
            fastPass = false; // a new game never starts with the last game's "Pass to my turn"
            sink.accept(new JSONObject().put("type", "mulliganComplete").put("finalHandSize", you.getPlayer().getCardsIn(ZoneType.Hand).size()));
        }
        if (pending != null) { fastPass = false; emitDecision(); return; } // an open question stays on screen until answered
        boolean priority = input instanceof InputPassPriority;
        if (priority && input != lastAutoPassed && autoPassStack(game, you.getPlayer())) {
            lastAutoPassed = input;
            game.getUndoManager().promptPassedFor(you.getPlayer()); // owner, Dec 28: undo goes back past it
            if (forge.game.undo.UndoManager.CHIMERA_LIFE_UNDO && primary == this) {
                game.getUndoManager().chimeraAutoLifePass(game, you.getPlayer(),
                        () -> !respondToOwnStack && !practiceBoard && pending == null);
            }
            ok(you);
            return;
        }
        boolean blockStep = game.getPhaseHandler().getPhase() == PhaseType.COMBAT_DECLARE_BLOCKERS;
        if (priority && fastPass) {
            if (!showAfterBlocks && !blockStep && game.getStack().isEmpty() && game.getPhaseHandler().getPlayerTurn() != you.getPlayer()) {
                if (input != lastAutoPassed) { lastAutoPassed = input; fastPassedAt = System.nanoTime(); game.getUndoManager().promptPassedFor(you.getPlayer()); ok(you); return; }
                // The same window again: Forge is still taking the pass. If it hasn't after 1.5 s, show the table instead.
                if (System.nanoTime() - fastPassedAt < 1_500_000_000L) return;
            }
            fastPass = false; // something to show: the app decides, and asks again with its next automatic pass
        }
        String inputKind = inputClassName(input);
        boolean combatInput = inputKind.equals("InputAttack") || inputKind.equals("InputBlock");
        if (combatInput) fastPass = false;
        if (blockStep || inputKind.equals("InputBlock")) showAfterBlocks = true; // this table is from the block step
        // InputLockUI is Forge's "waiting for actions" lock while its game thread works: not a decision. Show state only.
        if (inputKind.equals("InputLockUI")) input = null;
        if (input != null && !priority && !combatInput && input != lastPrompted && decisionForInput(input, you, game)) { lastPrompted = input; return; }
        // Owner, Dec 13 (Data's counter cost: the game stopped): an automatic answer Forge didn't accept left it waiting
        // on a question nobody would answer again. Still the same question: cancel it (Forge's cancel pays nothing).
        if (input != null && !priority && !combatInput && input == lastPrompted && input == autoAnswered && pending == null) {
            if (input != autoCancelled) {
                autoCancelled = input;
                defaultedPrompts.add("cancelled unanswerable " + inputKind);
                error("Forge was still waiting on a question Arcana can't show (" + inputKind + "); it was cancelled.");
                cancel(you);
                return;
            }
            error("Forge is stuck on a question Arcana can't show (" + inputKind + "). Please send diagnostics.");
            autoAnswered = null;
        }
        if (input != null && !priority && !combatInput && input != lastPrompted) {
            notice("input-" + inputKind, "Forge asked something Arcana can't show yet (" + inputKind + "); it was answered automatically.");
            autoAnswered = input;
            // Milestone 1 stand-in until combat/targets reach Arcana's screens: Forge's default (no attack,
            // no block, its suggested target) so the game never waits on a prompt the UI can't show yet.
            lastPrompted = input;
            defaultedPrompts.add("auto-answered " + inputKind);
            autoSelectMinimum(input);
            ok(you);
            return;
        }
        // Before the first turn there's only the opening hand: Arcana leaves its mulligan screen at the first state, so a
        // person still waiting for theirs (another player is choosing) gets nothing yet.
        if (game.getPhaseHandler().getTurn() == 0) return;
        JSONArray legal = new JSONArray();
        long legalStart = System.nanoTime();
        forge.ai.ComputerUtilMana.beginPricing();   // Dec 11: mana sources worked out once for this board
        try {
        offered.clear();
        pricedKinds.clear();
        playableKinds.clear();
        if (combatInput) legal.put(inputKind.equals("InputAttack") ? attackAction(input, you.getPlayer()) : blockAction(input, you.getPlayer()));
        if (priority) {
            Player me = you.getPlayer();
            legal.put(action("PassPriority", "Pass priority", new JSONObject().put("type", "PassPriority").put("playerId", this.me)));
            {
                for (Card c : playSources(me)) {
                    ZoneType z = c.getZone() == null ? ZoneType.None : c.getZone().getZoneType();
                    for (SpellAbility sa : possibleAbilities(c, z, me)) {
                        // Mana abilities are offered too, so you can choose which lands/sources to tap and float mana;
                        // Forge's automatic payment then uses the floating mana first.
                        String type = sa.isLandAbility() ? "PlayLand" : sa.isSpell() ? "CastSpell" : "ActivateAbility";
                        String cardId = cardId(c);
                        // Owner, Dec 2 (warp bug): every way to cast or play a card has its own id. Before, a card's
                        // normal cast and its warp cast shared one key and the later one (warp) replaced the
                        // first, so tapping the normal cast could warp the card.
                        String abilityId = "sa" + sa.getId();
                        JSONObject a = new JSONObject().put("type", type).put("playerId", this.me).put("abilityId", abilityId);
                        if (type.equals("ActivateAbility")) a.put("sourceId", cardId); else a.put("cardId", cardId);
                        // Owner, Dec 11 (Rocco: 400 Treasures and Food, 90+ s per update): identical permanents (same
                        // card, same state, same controller) can pay for the same ability equally, so it is priced once
                        // per kind and the answer reused; each one is still offered with its own id.
                        String kind = z == ZoneType.Battlefield && c.isToken() ? twinKind(c, sa) : null;
                        Boolean known = kind == null ? null : pricedKinds.get(kind);
                        boolean affordable = sa.isLandAbility() || sa.isManaAbility() || (known != null ? known : affordable(sa, me));
                        if (kind != null && known == null) pricedKinds.put(kind, affordable);
                        if (CHECK_KINDS && known != null && known != affordable(sa, me))
                            throw new IllegalStateException("Chimera: priced kind " + kind + " differs for " + c);
                        boolean noTarget = affordable && !sa.isLandAbility() && !sa.isManaAbility() && !hasLegalTargets(sa);
                        if (noTarget) affordable = false;
                        if (affordable) {
                            offered.put(key(type, cardId, abilityId), sa);
                            // An action built without an ability id (an older client, or the app's own cast/replay
                            // shortcuts) means the card's first, ordinary way to cast or play it, never an alternative cost.
                            if (!type.equals("ActivateAbility")) offered.putIfAbsent(key(type, cardId, ""), sa);
                        }
                        // Owner, Nov 10: "it only says 'play land'": name the land (Forge's own text for it is "Play land").
                        String label = sa.isManaAbility() ? "Tap for mana: " + sa : sa.isLandAbility() ? "Play " + c.getName() : sa.toString();
                        // Owner, Dec 2: an alternative cost (warp, flashback, ...) or a mode is listed with its card's
                        // name, without the reminder text: "Starfield Vocalist — Warp {1}{U}".
                        if (type.equals("CastSpell") && !label.contains(c.getName())) {
                            String bare = label.replaceAll("(?s)\\s*\\([^()]*\\)\\s*$", "").trim();
                            label = c.getName() + " — " + (bare.isEmpty() ? label.trim() : bare);
                        }
                        JSONObject offer = action(type, label, a).put("isAffordable", affordable);
                        if (sa.isManaAbility()) offer.put("isManaAbility", true);
                        if (noTarget) offer.put("chimeraWhyNot", sa.getApi() == forge.game.ability.ApiType.Charm ? "No mode has a legal target right now." : "There's no legal target right now.");
                        legal.put(offer);
                    }
                }
            }
        }
        } finally {
            forge.ai.ComputerUtilMana.endPricing();
        }
        long legalMs = (System.nanoTime() - legalStart) / 1_000_000, stateStart = System.nanoTime();
        JSONObject builtState = state(game, you == null ? null : you.getPlayer());
        long stateMs = (System.nanoTime() - stateStart) / 1_000_000;
        JSONObject update = new JSONObject()
                .put("type", "stateUpdate")
                .put("state", builtState)
                .put("legalActions", legal)
                .put("pendingDecision", JSONObject.NULL)
                .put("nextStopPoint", JSONObject.NULL)
                .put("undoAvailable", priority && you != null && you.canUndoLastAction())
                .put("chimeraUndoSteps", priority && you != null && you.canUndoLastAction() ? game.getUndoManager().depth() : 0)
                .put("chimeraUndoWhy", priority && you != null && !you.canUndoLastAction() ? String.valueOf(undoWhy(game, you)) : "")
                .put("priorityMode", "auto")
                .put("stateVersion", ++version)
                .put("chimeraAttackWarning", attackWarning(game, you.getPlayer()))
                .put("interactive", priority || combatInput)
                .put("interactionEpoch", "forge-" + version)
                .put("forgeInput", input == null ? "none" : inputClassName(input));
        fill(update, "top");
        if (priority || combatInput) { // Arcana's diagnostic log shows these: "engine N ms, stages {...}"
            long now = System.currentTimeMillis();
            if (lastPlayerActionAt > 0) update.put("engineMs", now - lastPlayerActionAt);
            // Owner, Dec 5: where the build time goes: legal actions, the table (and within it the game log).
            update.put("engineTimingsMs", new JSONObject().put("build", (System.nanoTime() - buildStart) / 1_000_000)
                    .put("legal", legalMs).put("state", stateMs).put("log", lastLogMs)
                    .put("kb", update.toString().length() / 1024).put("heapMb", Runtime.getRuntime().maxMemory() >> 20)
                    // Owner, Nov 9: is memory costing time? Memory in use now, and time spent cleaning it since your action.
                    .put("usedMb", (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20)
                    .put("gcMs", gcMsAtAction >= 0 && gcMs() >= 0 ? gcMs() - gcMsAtAction : -1)
                    .put("ai", aiStrength.name())
                    // Owner, Dec 6 ("undo is pretty hit and miss"): undo's state at every stop, for the diagnostic log only
                    // (no UI): how many steps can be taken back, or Forge's reason it can't ("randomness used", ...).
                    .put("undo", undoNote(game, you))
                    // Owner, Dec 12: did tokens stack, and if not, why (stacks test branch; on bigger boards only)
                    .put("stacks", forge.game.ChimeraStacks.battlefieldSize(game) >= 100 ? forge.game.ChimeraStacks.summary(game) : null));
            lastPlayerActionAt = 0;
        }
        // Forge's game thread can ask a question while this table was being built (it was checked for one many
        // milliseconds ago, above). A table without the question, sent after it, cleared the prompt on the phone and
        // left the game waiting forever (owner's report, Nov 12: trigger order, turn 12). The question stays the last word.
        JSONArray life = takeLife(); // Arcana's diagnostic log writes each one down (owner, Nov 17)
        if (life.length() > 0) update.put("chimeraLifeEvents", life);
        JSONArray plays = takePlays(); // owner, Nov 29: the played-card popup, recent plays, banners and turn recap
        update.put("events", plays);
        boolean sent;
        synchronized (sendLock) { sent = pending == null; if (sent) sink.accept(update); }
        if (!sent) { unsendLife(life); unsendPlays(plays); }
        if (sent && (priority || combatInput)) sentForInput = input;   // see checkShown
        if (sent && !blockStep && !inputKind.equals("InputBlock")) showAfterBlocks = false; // the app has now seen another step
        if (!sent) emitDecision();
    }

    /** A state with nothing to do yet (Argentum sends one before each mulligan prompt). */
    private JSONObject passiveUpdate(Game game, PlayerControllerHuman you) throws Exception {
        return fill(new JSONObject().put("type", "stateUpdate").put("state", state(game, you.getPlayer()))
                .put("legalActions", new JSONArray()).put("pendingDecision", JSONObject.NULL).put("stateVersion", ++version)
                .put("interactive", false).put("interactionEpoch", "forge-" + version).put("priorityMode", "auto"), "top");
    }

    /**
     * After a game (owner, Nov 10): each AI's deck, and the cards that dealt you the most damage (from Forge's log).
     */
    private JSONObject reveal(Game game, Player me) {
        JSONObject out = new JSONObject();
        try {
            JSONArray decks = new JSONArray();
            for (Player p : game.getRegisteredPlayers()) {
                if (p == me || !p.isAI() || p.getRegisteredPlayer() == null) continue;
                forge.deck.Deck d = p.getRegisteredPlayer().getDeck();
                JSONArray cards = new JSONArray();
                for (Map.Entry<forge.item.PaperCard, Integer> e : d.getMain()) cards.put(new JSONObject().put("name", e.getKey().getName()).put("count", e.getValue()));
                String commander = d.getCommanders().isEmpty() ? null : d.getCommanders().get(0).getName();
                decks.put(new JSONObject().put("player", p.getName()).put("commander", commander == null ? JSONObject.NULL : commander)
                        .put("secondCommander", d.getCommanders().size() > 1 ? d.getCommanders().get(1).getName() : JSONObject.NULL)
                        .put("lost", p.hasLost()).put("cards", cards));
            }
            out.put("decks", decks);
            Map<String, Integer> hurt = new LinkedHashMap<>();
            java.util.regex.Pattern dmg = java.util.regex.Pattern.compile("^(?:Damage: )?(.+?) deals (\\d+) (?:combat |non-combat |noncombat )?damage to (.+?)\\.?$");
            for (forge.game.GameLogEntry e : game.getGameLog().getAllEntries()) {
                if (e.type() != forge.game.GameLogEntryType.DAMAGE) continue;
                java.util.regex.Matcher m = dmg.matcher(e.message().trim());
                if (m.find() && m.group(3).trim().startsWith(me.getName()))
                    hurt.merge(m.group(1).trim().replaceAll(" \\(\\d+\\)$", ""), Integer.parseInt(m.group(2)), Integer::sum);
            }
            JSONArray top = new JSONArray();
            List<Map.Entry<String, Integer>> ranked = new ArrayList<>(hurt.entrySet());
            ranked.sort((a, b) -> b.getValue() - a.getValue());
            for (Map.Entry<String, Integer> en : ranked.subList(0, Math.min(5, ranked.size())))
                top.put(new JSONObject().put("source", en.getKey()).put("damage", en.getValue()));
            out.put("hurtYou", top);
        } catch (Exception e) { System.err.println("reveal failed: " + describe(e)); }
        return out;
    }

    /**
     * Coach mode (owner, Nov 10): Forge's AI looks at a copy of the game from your seat and says what it would do now.
     * The real game is never touched; the copy is thrown away.
     */
    private String coach() {
        Game game = match == null ? null : match.getGame();
        PlayerControllerHuman you = humanController();
        if (game == null || you == null) return "The coach needs a game in progress.";
        Player me = you.getPlayer();
        if (game.getPhaseHandler().getPriorityPlayer() != me) return "Ask again when it's your move: the coach suggests plays when you have priority.";
        forge.ai.simulation.GameCopier copier = new forge.ai.simulation.GameCopier(game);
        Game copy = copier.makeCopy();
        Player cme = copy.getPlayer(me.getId());
        if (cme == null || !(cme.getController() instanceof forge.ai.PlayerControllerAi ai)) return "The coach couldn't take your seat in its copy of the game.";
        List<String> lines = new ArrayList<>();
        List<SpellAbility> plays = ai.getAi().chooseSpellAbilityToPlay();
        if (plays != null) for (SpellAbility sa : plays) {
            if (sa == null) continue;
            String what = sa.isLandAbility() ? "Play " + sa.getHostCard().getName()
                    : sa.isSpell() ? "Cast " + sa.getHostCard().getName()
                    : "Use " + sa.getHostCard().getName() + ": " + sa.getDescription();
            List<String> targets = new ArrayList<>();
            for (SpellAbility part = sa; part != null; part = part.getSubAbility())
                if (part.getTargets() != null) for (Object t : part.getTargets()) targets.add(t instanceof Card c ? c.getName() : t instanceof Player p ? (p == cme ? "you" : p.getName()) : String.valueOf(t));
            lines.add(what + (targets.isEmpty() ? "" : " → " + String.join(", ", targets)));
        }
        boolean myTurn = copy.getPhaseHandler().isPlayerTurn(cme);
        forge.game.phase.PhaseType ph = copy.getPhaseHandler().getPhase();
        if (lines.isEmpty() && myTurn && ph != null && ph.isBefore(forge.game.phase.PhaseType.COMBAT_DECLARE_ATTACKERS)) {
            try {
                forge.game.combat.Combat combat = new forge.game.combat.Combat(cme);
                new forge.ai.AiAttackController(cme).declareAttackers(combat);
                Map<String, List<String>> byDefender = new LinkedHashMap<>();
                for (Card a : combat.getAttackers()) {
                    Object d = combat.getDefenderByAttacker(a);
                    String name = d instanceof Player p ? p.getName() : d instanceof Card c ? c.getName() : "?";
                    byDefender.computeIfAbsent(name, k -> new ArrayList<>()).add(a.getName());
                }
                byDefender.forEach((d, as) -> lines.add("Attack " + d + " with " + String.join(", ", as)));
            } catch (RuntimeException ignored) { }
        }
        if (lines.isEmpty()) return "Pass: the AI wouldn't do anything right now.";
        return String.join("\n", lines);
    }

    /** Everyone who has lost, with Forge's reason (life, commander damage, poison, conceded...). */
    private JSONArray losers(Game game) {
        JSONArray out = new JSONArray();
        try {
            for (Player p : game.getRegisteredPlayers()) {
                if (!p.hasLost()) continue;
                forge.game.player.PlayerOutcome o = p.getOutcome();
                JSONObject loss = new JSONObject().put("playerId", playerId(p)).put("playerName", p.getName());
                if (o != null && o.lossState != null) loss.put("reason", o.lossState.name());
                out.put(loss);
            }
        } catch (Exception e) { /* the game is being torn down: report what we have */ }
        return out;
    }

    private Object winnerId(Game game) {
        for (Player p : game.getPlayers()) if (!p.hasLost() && game.isGameOver()) return playerId(p);
        return JSONObject.NULL;
    }

    private static JSONObject action(String actionType, String description, JSONObject action) throws Exception {
        return new JSONObject().put("actionType", actionType).put("description", description).put("action", action).put("isAffordable", true);
    }

    private volatile forge.game.combat.Combat stateCombat;

    private Object idOrNull(forge.game.GameEntity e) {
        if (e instanceof Card c) return cardId(c);
        String id = idOf(e);
        return id == null ? JSONObject.NULL : id;
    }

    private JSONObject state(Game game, Player viewer) throws Exception {
        final Exception[] failed = new Exception[1];
        final JSONObject shown = forge.game.ChimeraStacks.view(() -> {   // token stacks shown as faces with counts
            try {
                return stateShown(game, viewer);
            } catch (Exception e) {
                failed[0] = e;
                return null;
            }
        });
        if (failed[0] != null) throw failed[0];
        return shown;
    }

    private JSONObject stateShown(Game game, Player viewer) throws Exception {
        PhaseHandler ph = game.getPhaseHandler();
        stateCombat = game.getCombat();
        JSONObject cards = new JSONObject();
        JSONArray zones = new JSONArray();
        JSONArray players = new JSONArray();
        for (Player p : game.getRegisteredPlayers()) { // everyone who started: a player who lost stays, with hasLost
            String pid = playerId(p);
            for (ZoneType z : new ZoneType[]{ZoneType.Library, ZoneType.Hand, ZoneType.Battlefield, ZoneType.Graveyard, ZoneType.Exile, ZoneType.Command}) {
                Collection<Card> in = p.getCardsIn(z);
                if (z == ZoneType.Battlefield) in = withPhasedOut(p, in);
                boolean visible = z != ZoneType.Library && (z != ZoneType.Hand || p == viewer);
                JSONArray ids = new JSONArray();
                int shown = 0;
                if (visible) for (Card c : in) {
                    // Owner, Nov 9: Forge keeps an invisible "Commander Effect" in the command zone; Arcana took it for the
                    // commander once the real one left (blank player chips, "Co…" commander button). Emblems stay.
                    if (z == ZoneType.Command && internalEffect(c)) continue;
                    ids.put(cardId(c)); cards.put(cardId(c), card(c, z)); shown++;
                }
                // Owner, Dec 16 ("Top of library effects do not work"): library cards this viewer may look at (Future Sight,
                // Courser of Kruphix, Bolas's Citadel, a revealed top card...) go out one by one with their positions, which
                // Arcana's Library button shows ("Top of your library") with the play/cast actions Forge offers for them.
                // Owner, Dec 20 ("how it works when a player plays with their hand revealed"): another player's hand cards
                // this viewer may see (Telepathy, Revelation, a card revealed from a hand...) go out too, as Forge decides;
                // Arcana shows them under that player's REVEALED button. The zone stays not visible (the rest are hidden).
                if (z == ZoneType.Hand && viewer != null && p != viewer) {
                    HandProbe probe = primary.handProbeForTest;
                    if (probe != null) probe.capture(me, viewer, pid, p, ids);
                    for (Card c : in) {
                        // Forge treats a zoneless view as public. During a move, wait for the view to
                        // agree with the hand before trusting its per-viewer permission.
                        var view = c.getView();
                        if (view.getZone() == ZoneType.Hand && p.getView().equals(view.getController())
                                && view.canBeShownTo(viewer.getView())) {
                            ids.put(cardId(c)); cards.put(cardId(c), card(c, z));
                        }
                    }
                }
                JSONArray positions = null;
                if (z == ZoneType.Library && viewer != null) {
                    int at = 0;
                    for (Card c : in) {
                        if (c.getView().canBeShownTo(viewer.getView())) {
                            if (positions == null) positions = new JSONArray();
                            ids.put(cardId(c)); cards.put(cardId(c), card(c, z)); positions.put(at);
                        }
                        at++;
                    }
                }
                int size = z == ZoneType.Command && visible ? shown : z == ZoneType.Battlefield ? p.getZone(z).size() : in.size();
                zones.put(new JSONObject().put("zoneId", new JSONObject().put("zoneType", zoneName(z)).put("ownerId", pid))
                        .put("cardIds", ids).put("size", size).put("isVisible", visible).put("positions", positions == null ? JSONObject.NULL : positions));
            }
            players.put(fillPlayer(new JSONObject().put("playerId", pid).put("name", p.getName()).put("life", p.getLife())
                    .put("handSize", p.getCardsIn(ZoneType.Hand).size()).put("librarySize", p.getCardsIn(ZoneType.Library).size())
                    .put("graveyardSize", p.getCardsIn(ZoneType.Graveyard).size()).put("exileSize", p.getCardsIn(ZoneType.Exile).size())
                    .put("landsPlayedThisTurn", p.getLandsPlayedThisTurn()).put("hasLost", p.hasLost()).put("poisonCounters", p.getPoisonCounters())
                    .put("maxHandSize", p.getMaxHandSize()).put("commanderDamage", commanderDamage(p)).put("activeEffects", new JSONArray())
                    .put("manaPool", manaPool(p)).put("commanderTax", commanderTax(p)).put("chimeraCommanders", commanderIds(p)).put("chimeraCommanderNames", commanderNames(p))
                    .put("chimeraStatus", playerStatus(game, p))));
        }
        JSONArray stack = new JSONArray();
        List<forge.game.spellability.SpellAbilityStackInstance> items = new ArrayList<>();
        for (forge.game.spellability.SpellAbilityStackInstance si : game.getStack()) items.add(si); // top first
        java.util.Collections.reverse(items); // Arcana's stack zone lists the bottom first
        for (forge.game.spellability.SpellAbilityStackInstance si : items) {
            JSONObject item = stackItem(si);
            stack.put(item.getString("id")); cards.put(item.getString("id"), item);
        }
        zones.put(new JSONObject().put("zoneId", new JSONObject().put("zoneType", "Stack").put("ownerId", JSONObject.NULL))
                .put("cardIds", stack).put("size", stack.length()).put("isVisible", true).put("positions", JSONObject.NULL));
        PhaseType phase = ph.getPhase();
        return fill(new JSONObject()
                .put("deck", new JSONArray())
                .put("viewingPlayerId", viewer == null ? JSONObject.NULL : playerId(viewer))
                .put("cards", cards).put("zones", zones).put("players", players)
                .put("currentPhase", phaseName(phase)).put("currentStep", stepName(phase))
                .put("activePlayerId", ph.getPlayerTurn() == null ? JSONObject.NULL : playerId(ph.getPlayerTurn()))
                .put("priorityPlayerId", ph.getPriorityPlayer() == null ? JSONObject.NULL : playerId(ph.getPriorityPlayer()))
                .put("turnNumber", ph.getTurn()).put("isGameOver", game.isGameOver()).put("winnerId", game.isGameOver() ? winnerId(game) : JSONObject.NULL)
                .put("combat", JSONObject.NULL).put("gameLog", timedGameLog(game, viewer))
                .put("chimeraDayNight", game.isDay() ? "Day" : game.isNight() ? "Night" : JSONObject.NULL)
                .put("chimeraDefenders", defenders(stateCombat))
                .put("chimeraAlways", new JSONArray(new java.util.TreeSet<>(alwaysNames.values()))), "state");
    }

    /** Owner, Nov 23: the players being attacked (an attacked planeswalker or battle counts for its controller). */
    private JSONArray defenders(forge.game.combat.Combat combat) {
        JSONArray out = new JSONArray();
        if (combat == null) return out;
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        try {
            for (Card a : combat.getAttackers()) {
                forge.game.GameEntity d = combat.getDefenderByAttacker(a);
                Player p = d instanceof Player pl ? pl : d instanceof Card c ? c.getController() : null;
                if (p != null) seen.add(playerId(p));
            }
        } catch (RuntimeException ignored) { } // combat changing under us: no defenders this time
        for (String id : seen) out.put(id);
        return out;
    }

    private static final java.util.Set<forge.game.GameLogEntryType> LOGGED = logged();
    /** Forge's medium detail, plus control changes and replacement effects (owner, Dec 2: a more detailed log). */
    private static java.util.Set<forge.game.GameLogEntryType> logged() {
        java.util.Set<forge.game.GameLogEntryType> t = java.util.EnumSet.noneOf(forge.game.GameLogEntryType.class);
        t.addAll(forge.game.GameLogVerbosity.MEDIUM.getIncludedTypes());
        t.add(forge.game.GameLogEntryType.PLAYER_CONTROL);
        t.add(forge.game.GameLogEntryType.EFFECT_REPLACED);
        return t;
    }

    /**
     * Forge's game log for Arcana's (owner, Nov 9: "the game log doesn't appear to be recording the game"; the bridge
     * sent it empty). Forge's medium detail: turns, spells and abilities, what resolves, combat, damage, life, lands,
     * discards, cards changing zones; no mana or phase lines. Oldest first, the last 200. Your lines are marked yours.
     */
    private volatile long lastLogMs;
    private JSONArray timedGameLog(Game game, Player viewer) throws Exception {
        long t0 = System.nanoTime();
        try { return gameLog(game, viewer); } finally { lastLogMs = (System.nanoTime() - t0) / 1_000_000; }
    }

    private JSONArray gameLog(Game game, Player viewer) throws Exception {
        JSONArray out = new JSONArray();
        java.util.List<forge.game.GameLogEntry> all = game.getGameLog().getAllEntries();
        java.util.List<forge.game.GameLogEntry> shown = new ArrayList<>();
        java.util.List<Integer> at = new ArrayList<>(); // each shown entry's place in the full log
        Map<forge.game.GameLogEntry, Integer> repeats = new java.util.IdentityHashMap<>(); // shown entry -> extra identical lines folded into it
        // Owner, Dec 2: Chimera's more detailed line takes the place of Forge's own line for the same event (Forge writes
        // its line just after ours, or just before).
        java.util.Set<Integer> replaced = new java.util.HashSet<>();
        for (int k = 0; k < all.size(); k++) {
            forge.game.GameLogEntry e = all.get(k);
            int[] ours = e == null ? null : ChimeraLog.meta(game, e.message());
            if (ours == null || ours[0] != 1) continue;
            int hit = -1;
            for (int j = k + 1; j < Math.min(all.size(), k + 6) && hit < 0; j++)
                if (all.get(j) != null && all.get(j).type() == e.type() && ChimeraLog.meta(game, all.get(j).message()) == null && !replaced.contains(j)) hit = j;
            for (int j = k - 1; j >= Math.max(0, k - 5) && hit < 0; j--)
                if (all.get(j) != null && all.get(j).type() == e.type() && ChimeraLog.meta(game, all.get(j).message()) == null && !replaced.contains(j)) hit = j;
            if (hit >= 0) replaced.add(hit);
        }
        for (int k = 0; k < all.size(); k++) {
            forge.game.GameLogEntry e = all.get(k);
            if (e == null || !LOGGED.contains(e.type()) || e.message() == null || e.message().trim().isEmpty() || replaced.contains(k)) continue;
            int[] ours = ChimeraLog.meta(game, e.message());
            // Several identical lines in a row (tokens made together): one line with a count.
            if (ours != null && !shown.isEmpty() && shown.get(shown.size() - 1).message().equals(e.message()) && ChimeraLog.meta(game, shown.get(shown.size() - 1).message()) != null) {
                repeats.merge(shown.get(shown.size() - 1), 1, Integer::sum);
                continue;
            }
            shown.add(e); at.add(k);
        }
        int from = Math.max(0, shown.size() - 200);
        java.util.List<Object[]> whys = ChimeraLog.whys(game);
        int w = 0;
        for (int i = from; i < shown.size(); i++) {
            forge.game.GameLogEntry e = shown.get(i);
            int extra = repeats.getOrDefault(e, 0);
            JSONObject line = new JSONObject().put("description", cachedLog(e)[0] + (extra > 0 ? " (×" + (extra + 1) + ")" : ""))
                    .put("type", e.type() == forge.game.GameLogEntryType.TURN ? "turnChanged" : e.type().name().toLowerCase(java.util.Locale.ROOT))
                    .put("eventIndex", i);
            int[] ours = ChimeraLog.meta(game, e.message());
            if (viewer != null && ours != null && ours[1] >= 0) line.put("isYours", ours[1] == viewer.getId());
            else if (viewer != null && e.sourceCard() != null && e.sourceCard().getController() != null)
                line.put("isYours", e.sourceCard().getController().getId() == viewer.getId());
            // Owner, Nov 9: medium detail in the list, full detail on tap. Everything Forge logged from this entry up to
            // the next shown one (mana, phases, damage, zone moves...), at most 30 lines.
            int end = i + 1 < shown.size() ? at.get(i + 1) : all.size();
            JSONArray details = new JSONArray();
            // Owner, Dec 19 (rules judge): the reasons for what happened in this line's stretch of the log, first
            while (w < whys.size() && (Integer) whys.get(w)[0] < at.get(i)) w++;
            for (int v = w; v < whys.size() && (Integer) whys.get(v)[0] < end && details.length() < 8; v++) details.put((String) whys.get(v)[1]);
            for (int k = at.get(i) + 1; k < end && details.length() < 30; k++) {
                forge.game.GameLogEntry d = all.get(k);
                if (d != null && d.message() != null && !d.message().trim().isEmpty()) details.put(cachedLog(d)[1]);
            }
            if (details.length() > 0) line.put("details", details);
            out.put(line);
        }
        return out;
    }

    /** One log entry's {line text, detail text}, made once per game (see {@link #logCache}). */
    private String[] cachedLog(forge.game.GameLogEntry e) {
        String[] t = logCache.get(e);
        if (t == null) { t = new String[] { logText(e), tidy(plain(e.message())) }; logCache.put(e, t); }
        return t;
    }

    private static final java.util.regex.Pattern TIDY_CARD = java.util.regex.Pattern.compile("\\s*\\(\\[[^\\]]*\\]\\)");
    private static final java.util.regex.Pattern TIDY_TAIL = java.util.regex.Pattern.compile("\\s*\\[[A-Za-z ]+:[^\\]]*\\]\\s*$");
    private static final java.util.regex.Pattern TIDY_TARGETING = java.util.regex.Pattern.compile("\\s*\\(Targeting: [^)]*\\)");

    /** Forge's debugging tails off a log line: " [Zone Changer: X]", " ([Aspiring Champion - Creature 3 / 3])". */
    static String tidy(String text) {
        String t = text;
        for (int i = 0; i < 4; i++) {
            String next = TIDY_TARGETING.matcher(TIDY_TAIL.matcher(TIDY_CARD.matcher(t).replaceAll("")).replaceAll("")).replaceAll("");
            if (next.equals(t)) break;
            t = next;
        }
        return t.trim();
    }

    /** One log entry as the app shows it. A spell resolving reads "Lightning Bolt resolved"; an ability, "Resolved: ...". */
    private static String logText(forge.game.GameLogEntry e) {
        String t = tidy(plain(e.message()));
        if (e.type() == forge.game.GameLogEntryType.STACK_RESOLVE && e.sourceCard() != null && e.sourceCard().getName() != null) {
            String n = e.sourceCard().getName();
            if (t.equals(n) || t.startsWith(n + " - ")) return n + " resolved";
            // An ability: its text is already on the line where it went on the stack.
            if (!t.contains(" fizzles")) return n + "'s ability resolved";
        }
        return t;
    }

    private static JSONObject fillPlayer(JSONObject p) throws Exception { return fill(p, "player"); }

    /**
     * Phone, Nov 14 (Borg Queen game): "Pass to my turn" passed through the declare-blockers step and the player died
     * to 57 damage without a word, because there was nothing to block with and so no block question. When blocks are
     * in and the unblocked attackers would kill this player (life, or 21 from one commander), the table says so and
     * the app stops passing once. JSONObject.NULL when there is nothing to warn about.
     */
    private static Object attackWarning(Game game, Player me) {
        try {
            if (game.getPhaseHandler().getPlayerTurn() == me || game.getPhaseHandler().getPhase() != PhaseType.COMBAT_DECLARE_BLOCKERS) return JSONObject.NULL;
            forge.game.combat.Combat combat = game.getCombat();
            if (combat == null) return JSONObject.NULL;
            int damage = 0, attackers = 0;
            String commander = null;
            for (Card a : combat.getAttackersOf(me)) {
                if (combat.isBlocked(a)) continue;
                int d = Math.max(0, a.getNetCombatDamage());
                attackers++; damage += d;
                if (a.isCommander()) {
                    int before = 0;
                    for (Map.Entry<Card, Integer> e : me.getCommanderDamage()) if (e.getKey().equals(a)) before = e.getValue();
                    if (before + d >= 21) commander = ownName(a);
                }
            }
            if (attackers == 0) return JSONObject.NULL;
            if (damage >= me.getLife()) return damage + " unblocked damage is coming and you have " + me.getLife() + " life. You can respond.";
            if (commander != null) return commander + " is about to reach 21 commander damage on you. You can respond.";
            return JSONObject.NULL;
        } catch (RuntimeException e) { return JSONObject.NULL; } // combat changed while being read: no warning
    }

    /**
     * Phone, Nov 14: "Choose a card" twice after attacking, with no hint of what was asking. When Forge's question is
     * that bare and an ability is resolving, name its card: "Choose a card for Locutus of Borg".
     */
    private String withSource(String prompt) {
        try {
            if (prompt == null || !prompt.trim().matches("(?i)choose (a |an |one |\\d+ )?(card|creature|permanent|land|artifact)s?\\.?")) return prompt;
            Game game = match == null ? null : match.getGame();
            if (game == null || game.getStack().isEmpty() || !game.getStack().isResolving()) return prompt;
            SpellAbility sa = game.getStack().peekAbility();
            Card host = sa == null ? null : sa.getHostCard();
            return host == null ? prompt : prompt.trim().replaceAll("\\.$", "") + " for " + host.getName();
        } catch (RuntimeException e) { return prompt; }
    }

    private JSONArray commanderDamage(Player p) throws Exception {
        JSONArray out = new JSONArray();
        for (Map.Entry<Card, Integer> e : p.getCommanderDamage())
            if (e.getValue() > 0) out.put(new JSONObject().put("commanderId", cardId(e.getKey())).put("commanderName", ownName(e.getKey())).put("amount", e.getValue()));
        return out;
    }

    /** Chimera (owner, Nov 9: Commander button): each commander's tax, by card id (2 per earlier cast from the command zone). */
    private JSONObject commanderTax(Player p) throws Exception {
        JSONObject out = new JSONObject();
        for (Card c : p.getCommanders()) if (c != null) out.put(String.valueOf(cardId(c)), 2 * p.getCommanderCast(c));
        return out;
    }

    /** Owner, Dec 27: the player's commanders in deck order, so the table keeps showing the same one first. */
    private JSONArray commanderIds(Player p) {
        JSONArray out = new JSONArray();
        for (Card c : p.getCommanders()) if (c != null) out.put(String.valueOf(cardId(c)));
        return out;
    }

    /** Owner, Dec 28: the commanders' own names in deck order, whatever they are copying or wherever they are. */
    private static JSONArray commanderNames(Player p) {
        JSONArray out = new JSONArray();
        for (Card c : p.getCommanders()) if (c != null) out.put(ownName(c));
        return out;
    }

    /** What is true of a card now beyond its text: full lines for the enlarged card, a few short tags for the card itself. */
    static final class Facts {
        final List<String> lines = new ArrayList<>(), tags = new ArrayList<>();
        void add(String line, String tag) { lines.add(line); if (tag != null) tags.add(tag.toUpperCase(java.util.Locale.ROOT)); }
    }

    /**
     * Owner, Dec 28 ("audit for other display issues"): everything public that Forge's own card panel tells a player
     * (CardDetailUtil.composeCardText) and Arcana never got: choices made for the card, states with no counter, what it
     * exiled. Choices are read from Forge's view, which leaves out the ones made secretly.
     */
    static Facts facts(Card c, Player viewer) {
        Facts f = new Facts();
        forge.game.card.CardView v = c.getView();
        boolean inPlay = c.isInZone(ZoneType.Battlefield);
        if (c.isPhasedOut()) f.add("Phased out: treated as though it doesn't exist until it phases in · " + c.getType(), "Phased out");
        if (inPlay && c.isGoaded()) f.add("Goaded by " + names(c.getGoaded()) + ": must attack, and not them if able", "Goaded");
        if (c.isDetained()) f.add("Detained: can't attack, block or use abilities", "Detained");
        if (v.isExertedThisTurn()) f.add("Exerted: won't untap next untap step", "Exerted");
        if (c.isSuspected()) f.add("Suspected: has menace and can't block", "Suspected");
        if (c.isRingBearer()) f.add("Ring-bearer", "Ring-bearer");
        if (inPlay && c.hasRemoveIntrinsic()) f.add("Has lost its printed abilities", null);
        if (c.isMonstrous()) f.add("Monstrous", null);
        if (c.isRenowned()) f.add("Renowned", null);
        if (c.isSaddled()) f.add("Saddled", "Saddled");
        if (c.isHarnessed()) f.add("Harnessed", "Harnessed");
        if (c.isSolved()) f.add("Case solved", "Solved");
        String type = join(v.getChosenType(), v.getChosenType2());
        if (!type.isEmpty()) f.add("Chosen type: " + type, type);
        if (v.getChosenColors() != null && !v.getChosenColors().isEmpty()) { String s = capital(String.join(", ", v.getChosenColors())); f.add("Chosen color: " + s, s); }
        if (v.getChosenNumber() != null && !v.getChosenNumber().isEmpty()) f.add("Chosen number: " + v.getChosenNumber(), "# " + v.getChosenNumber());
        if (v.getChosenPlayer() != null) f.add("Chosen player: " + v.getChosenPlayer().getName(), "→ " + v.getChosenPlayer().getName());
        if (v.getChosenMode() != null && !v.getChosenMode().isEmpty()) f.add("Chosen: " + v.getChosenMode(), v.getChosenMode());
        if (v.getNamedCard() != null && !v.getNamedCard().isEmpty()) { String s = String.join(", ", v.getNamedCard()); f.add("Named card: " + s, s); }
        if (inPlay && c.getType().hasStringType("Class")) f.add("Class level " + c.getClassLevel(), "Level " + c.getClassLevel());
        if (inPlay && c.isRoom()) {
            List<String> open = new ArrayList<>();
            for (forge.card.CardStateName s : c.getUnlockedRooms()) if (c.hasState(s)) open.add(c.getState(s).getName());
            f.add(open.isEmpty() ? "No door unlocked" : "Unlocked: " + String.join(", ", open), null);
        }
        if (v.getCurrentRoom() != null && !v.getCurrentRoom().isEmpty()) f.add("In room: " + v.getCurrentRoom(), v.getCurrentRoom());
        if (v.getRingLevel() > 0 && c.isInZone(ZoneType.Command)) f.add("Ring level " + v.getRingLevel(), "Level " + v.getRingLevel());
        if (v.getProtectingPlayer() != null) f.add("Protected by " + v.getProtectingPlayer().getName(), null);
        if (v.getEnchantedPlayer() != null) f.add("Enchanting " + v.getEnchantedPlayer().getName(), "→ " + v.getEnchantedPlayer().getName());
        if (v.getPairedWith() != null) f.add("Paired with " + v.getPairedWith().getName(), null);
        if (v.getShieldCount() > 0) f.add("Regeneration shields: " + v.getShieldCount(), "Regen ×" + v.getShieldCount());
        if (v.getPreventNextDamage() > 0) f.add("Prevents the next " + v.getPreventNextDamage() + " damage to it this turn", null);
        String must = cardNames(v.getMustBlockCards(), viewer);
        if (!must.isEmpty()) f.add("Must block " + must, "Must block");
        String gone = cardNames(v.getExiledCards(), viewer), imprint = cardNames(v.getImprintedCards(), viewer), until = cardNames(v.getUntilLeavesBattlefield(), viewer);
        if (!until.isEmpty()) f.add("Until this leaves the battlefield, exiles " + until, null);
        if (!gone.isEmpty() && !gone.equals(until)) f.add("Exiled with it: " + gone, null);
        if (!imprint.isEmpty() && !imprint.equals(gone)) f.add("Imprinted: " + imprint, null);
        String encoded = cardNames(v.getEncodedCards(), viewer);
        if (!encoded.isEmpty()) f.add("Encoded: " + encoded, null);
        if (c.isInZone(ZoneType.Exile)) {
            if (c.isPlotted()) f.add("Plotted: its owner may cast it for free on a later turn", "Plotted");
            if (c.isForetold()) f.add("Foretold", "Foretold");
            if (c.isOnAdventure()) f.add("On an adventure: its owner may cast it from exile", "On adventure");
            if (c.isWarped()) f.add("Warped: its owner may cast it from exile", "Warped");
        }
        if (inPlay && c.getOwner() != null && c.getOwner() != c.getController()) f.add("Owned by " + c.getOwner().getName(), null);
        if (c.hasKeyword(forge.game.keyword.Keyword.STORM) && c.getGame() != null)
            f.add("Spells cast this turn: " + c.getGame().getStack().getSpellsCastThisTurn().size(), null);
        return f;
    }

    /** Names of the permanents and effects whose static abilities give things out, by the ability's id (this game). */
    private final Map<Long, String> staticSources = new java.util.concurrent.ConcurrentHashMap<>();
    private Game staticSourcesOf;

    private String sourceOf(Game game, long staticId) {
        if (staticId <= 0 || game == null) return "";
        if (staticSourcesOf != game) { staticSources.clear(); staticSourcesOf = game; }
        String known = staticSources.get(staticId);
        if (known != null) return known;
        for (ZoneType z : new ZoneType[] { ZoneType.Battlefield, ZoneType.Command })
            for (Card s : game.getCardsIn(z)) for (forge.game.staticability.StaticAbility st : s.getStaticAbilities())
                staticSources.putIfAbsent((long) st.getId(), s.isFaceDown() ? "" : s.getName().replaceAll("'s Effect$|\\s*\\(\\d+\\)'s Effect$", ""));
        return staticSources.computeIfAbsent(staticId, k -> "");
    }

    private static final Map<String, String> REMINDERS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Owner, Dec 28 ("when you tap on a card to view it... display all added abilities, counters, etc"): every keyword and
     * ability the card has now that isn't its own, each as {"text":..,"source":..}; the source is empty when Forge doesn't
     * keep it (an effect that lasts until end of turn). Nothing is read for a card nothing has changed.
     */
    private JSONArray added(Card c) throws Exception {
        JSONArray out = new JSONArray();
        if (c.isChimeraDormant()) return out;
        java.util.LinkedHashMap<String, String> found = new java.util.LinkedHashMap<>();
        java.util.Set<String> own = new java.util.HashSet<>();
        for (forge.game.keyword.KeywordInterface k : c.getCurrentState().getIntrinsicKeywords()) own.add(k.getOriginal());
        for (forge.game.keyword.KeywordInterface k : c.getKeywords()) {
            if (k == null || k.getTitle() == null || k.getTitle().trim().isEmpty() || own.contains(k.getOriginal())) continue;
            String title = k.getTitle().trim();
            String reminder = REMINDERS.computeIfAbsent(k.getOriginal(), o -> { String r = k.getReminderText(); return r == null ? "" : plain(r.replaceAll("^\\s*\\(|\\)\\s*$", "")); });
            found.putIfAbsent(reminder.isEmpty() ? title : title + ": " + reminder, k.getStatic() == null ? "" : sourceOf(c.getGame(), k.getStatic().getId()));
        }
        for (com.google.common.collect.Table.Cell<Long, Long, forge.game.card.ICardTraitChanges> cell : c.getChangedCardTraits().cellSet()) {
            if (!(cell.getValue() instanceof forge.game.card.CardTraitChanges t)) continue;
            String from = sourceOf(c.getGame(), cell.getColumnKey());
            for (SpellAbility a : t.getAbilities()) addTrait(found, a.toString(), from);
            for (forge.game.trigger.Trigger a : t.getTriggers()) addTrait(found, a.toString(), from);
            for (forge.game.replacement.ReplacementEffect a : t.getReplacements()) addTrait(found, a.toString(), from);
            for (forge.game.staticability.StaticAbility a : t.getStaticAbilities()) addTrait(found, a.toString(), from);
        }
        for (Map.Entry<String, String> f : found.entrySet()) if (out.length() < 16) out.put(new JSONObject().put("text", f.getKey()).put("source", f.getValue()));
        return out;
    }

    private static void addTrait(Map<String, String> found, String text, String from) {
        String t = text == null ? "" : plain(text.trim());
        if (!t.isEmpty()) found.putIfAbsent(t, from);
    }

    private static String join(String a, String b) { return (a == null ? "" : a) + (b == null || b.isEmpty() ? "" : ", " + b); }
    private static String capital(String s) { return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + s.substring(1); }
    private static String names(Iterable<Player> players) {
        List<String> out = new ArrayList<>();
        for (Player p : players) out.add(p.getName());
        return String.join(", ", out);
    }
    /** Names of related cards; one this player may not look at stays "a face-down card". */
    private static String cardNames(Iterable<forge.game.card.CardView> cards, Player viewer) {
        List<String> out = new ArrayList<>();
        if (cards != null) for (forge.game.card.CardView x : cards) {
            boolean known = !x.isFaceDown() && !(x.getZone() != null && x.getZone().isHidden()) || viewer != null && (x.isFaceDown() ? x.canFaceDownBeShownTo(viewer.getView()) : x.canBeShownTo(viewer.getView()));
            out.add(known ? x.isFaceDown() && x.getAlternateState() != null ? x.getAlternateState().getName() : x.getName() : "a face-down card");
        }
        return String.join(", ", out);
    }

    /** The name printed on the card itself: a Clone that is a copy of Grizzly Bears is still "Clone". A token has only its name now. */
    static String ownName(Card c) {
        return c.isToken() || c.getPaperCard() == null ? c.getName() : c.getPaperCard().getName();
    }

    /**
     * Owner, Dec 28 ("nothing to signify which is the copy"): how a card is a copy, or null when it is the real thing.
     * "clone" is a card that became a copy (Clone, Sakashima, Vesuva, Thespian's Stage), "token" a token that is a copy
     * of a card (Cackling Counterpart, Helm of the Host), "spell" a copy of a spell (Twincast). Asked of Forge's own
     * record of copying, so it holds for every card that copies, not a list of names.
     */
    static String copyKind(Card c) {
        if (c.isFaceDown()) return null;
        if (c.isToken()) return c.getCopiedPermanent() != null || c.isCloned() ? "token" : null;
        if (c.isCopiedSpell() || c.getCopiedPermanent() != null) return "spell";
        return c.isCloned() ? "clone" : null;
    }

    private static JSONObject manaPool(Player p) throws Exception {
        forge.game.mana.ManaPool pool = p.getManaPool();
        return new JSONObject().put("white", pool.getAmountOfColor(forge.card.MagicColor.WHITE)).put("blue", pool.getAmountOfColor(forge.card.MagicColor.BLUE))
                .put("black", pool.getAmountOfColor(forge.card.MagicColor.BLACK)).put("red", pool.getAmountOfColor(forge.card.MagicColor.RED))
                .put("green", pool.getAmountOfColor(forge.card.MagicColor.GREEN)).put("colorless", pool.getAmountOfColor((byte) forge.card.MagicColor.COLORLESS))
                .put("restrictedMana", new JSONArray());
    }

    private JSONObject card(Card c, ZoneType z) throws Exception {
        JSONArray types = new JSONArray();
        if (c.isLand()) types.put("LAND");
        if (c.isCreature()) types.put("CREATURE");
        if (c.isArtifact()) types.put("ARTIFACT");
        if (c.isEnchantment()) types.put("ENCHANTMENT");
        if (c.isPlaneswalker()) types.put("PLANESWALKER");
        if (c.isInstant()) types.put("INSTANT");
        if (c.isSorcery()) types.put("SORCERY");
        JSONObject card = new JSONObject().put("id", cardId(c)).put("name", c.getName())
                .put("manaCost", c.getManaCost() == null ? "" : c.getManaCost().getShortString()).put("manaValue", c.getCMC())
                .put("typeLine", c.getType().toString()).put("cardTypes", types).put("subtypes", new JSONArray(new ArrayList<>(c.getType().getSubtypes())))
                .put("colors", new JSONArray()).put("oracleText", text(c))
                .put("power", c.isCreature() ? c.getNetPower() : JSONObject.NULL).put("toughness", c.isCreature() ? c.getNetToughness() : JSONObject.NULL)
                .put("isTapped", c.isTapped()).put("hasSummoningSickness", c.hasSickness())
                .put("controllerId", playerId(c.getController())).put("ownerId", playerId(c.getOwner()))
                .put("zone", new JSONObject().put("zoneType", zoneName(z)).put("ownerId", playerId(c.getOwner())))
                .put("keywords", new JSONArray()).put("counters", new JSONObject()).put("attachments", new JSONArray()).put("targets", new JSONArray())
                .put("isAttacking", stateCombat != null && stateCombat.isAttacking(c)).put("isBlocking", stateCombat != null && stateCombat.isBlocking(c))
                .put("attackingTarget", stateCombat != null && stateCombat.isAttacking(c) ? idOrNull(stateCombat.getDefenderByAttacker(c)) : JSONObject.NULL);
        cardDetails(card, c);
        // The picture: Arcana's mulligan screen shows only this field, and the table otherwise looks every card up
        // on Scryfall one at a time (owner, Nov 8 23:06: blank cards, no art on the mulligan screen).
        // Forge's internal effect objects ("Commander Effect") have no picture (owner, Nov 9 diagnostics).
        if ((!card.optBoolean("isFaceDown") || faceUpFor(c)) && !internalEffect(c)) {
            String img = c.isToken() ? chosenPicture(c.getName(), c.getOwner() == null ? null : playerId(c.getOwner())) : null;
            if (img == null && c.isToken()) img = tokenPicture(c);
            if (img == null) img = picture(card.optBoolean("isFaceDown") ? card.optString("revealedName") : c.getName(), c.getOwner() == null ? null : playerId(c.getOwner()));
            if (img != null) card.put("imageUri", img);
        }
        return fill(card, "card");
    }

    /**
     * Card name -> picture link, set by the app (Arcana's bundled card data, which the build fills for Forge's cards
     * too). Null: no pictures from the bridge.
     */
    public static volatile java.util.function.BiFunction<String, String, String> pictures;

    /** Owner, Dec 13 (Token art): a picture someone chose for this name and seat, else null. Asked first for tokens. */
    public static volatile java.util.function.BiFunction<String, String, String> chosenPictures;

    private static String chosenPicture(String name, String ownerSeat) {
        java.util.function.BiFunction<String, String, String> f = chosenPictures;
        if (f == null || name == null || name.trim().isEmpty()) return null;
        try { String url = f.apply(name, ownerSeat); return url == null || url.trim().isEmpty() ? null : url; } catch (RuntimeException e) { return null; }
    }

    /** {@code ownerSeat}: whose deck the card is from, for the art chosen in that deck (Change art). */
    private static boolean onAndroid() {
        try { Class.forName("android.os.Build"); return true; } catch (Throwable e) { return false; }
    }

    private static boolean allPlayers(Iterable<?> choices) {
        boolean any = false;
        for (Object o : choices) { if (!(o instanceof Player)) return false; any = true; }
        return any;
    }

    /** Owner, Dec 28 (display audit): Forge's battlefield list leaves phased-out permanents out, so they vanished from the table. */
    private static Collection<Card> withPhasedOut(Player p, Collection<Card> in) {
        List<Card> all = null;
        for (Card c : p.getCardsIn(ZoneType.Battlefield, false)) if (c.isPhasedOut()) { if (all == null) all = new ArrayList<>(in); all.add(c); }
        return all == null ? in : all;
    }

    /** Forge's rule-keeping objects (commander effect and the like): not cards a player has; emblems are kept. */
    private static boolean internalEffect(Card c) {
        return c.isImmutable() && !c.isEmblem();
    }

    private static final java.util.Map<String, String> tokenPictures = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Owner, Dec 13: Treasures showed as Dinosaurs. A search by the token's name finds Scryfall's double-sided "Dinosaur //
     * Treasure" first. Forge knows the token's own printing (its picture key: "t:script|SET|number|n", "$alt" for the
     * back face), the way it downloads token pictures itself: that exact printing on Scryfall. Null when Forge has no
     * printing for it (custom sets, a token copy of a card): the lookup by name then.
     */
    static String tokenPicture(Card c) {
        String key = c.getCurrentState() == null ? null : c.getCurrentState().getImageKey();
        if (key == null || !key.startsWith(forge.ImageKeys.TOKEN_PREFIX)) return null;
        return tokenPictures.computeIfAbsent(key, k -> { String u = tokenPictureFor(k); return u == null ? "" : u; }).isEmpty() ? null : tokenPictures.get(key);
    }

    static String tokenPictureFor(String key) {
        try {
            String k = key.substring(forge.ImageKeys.TOKEN_PREFIX.length());
            String face = "";
            if (k.endsWith(forge.ImageKeys.BACKFACE_POSTFIX)) { face = "back"; k = k.substring(0, k.length() - forge.ImageKeys.BACKFACE_POSTFIX.length()); }
            String[] parts = k.split("\\|");
            if (parts.length < 2) return null;
            forge.card.CardEdition ed = forge.StaticData.instance().getEditions().get(parts[1]);
            if (ed == null || ed.getType() == forge.card.CardEdition.Type.CUSTOM_SET) return null;
            String number = parts.length > 2 ? parts[2] : null;
            if (number == null || number.isEmpty()) {
                for (forge.card.CardEdition.EditionEntry e : ed.getTokens().get(parts[0])) {
                    if (e.collectorNumber() != null && !e.collectorNumber().isEmpty()) { number = e.collectorNumber(); break; }
                }
            }
            if (number == null || number.isEmpty()) return null;
            if (number.endsWith("☇")) { face = "back"; number = number.substring(0, number.length() - 1); }
            String code = ed.getTokensCode();
            if (code == null || code.isEmpty()) return null;
            return "https://api.scryfall.com/cards/" + code + "/" + java.net.URLEncoder.encode(number, "UTF-8")
                    + "?format=image&version=normal" + (face.isEmpty() ? "" : "&face=" + face);
        } catch (Exception | LinkageError e) {
            return null;
        }
    }

    private static String picture(String name, String ownerSeat) {
        java.util.function.BiFunction<String, String, String> f = pictures;
        if (f == null || name == null || name.trim().isEmpty()) return null;
        try { String url = f.apply(name, ownerSeat); return url == null || url.trim().isEmpty() ? null : url; } catch (RuntimeException e) { return null; }
    }

    private Player youPlayer() { PlayerControllerHuman y = humanController(); return y == null ? null : y.getPlayer(); }

    /** The card's rules text; Forge's printed text when the live card has none (e.g. a card not yet fully loaded). */
    private static String text(Card c) {
        String t = c.getOracleText();
        if ((t == null || t.trim().isEmpty()) && c.getRules() != null) t = c.getRules().getOracleText();
        return t == null ? "" : t.replace("\\n", "\n");
    }

    /**
     * Dec 6: a card deep in a huge library may not have its abilities built yet (Forge builds them when the game needs
     * them). Showing it (a search list of 10,000 cards) must not build them all: its printed keywords are what it has.
     */
    private static Iterable<forge.game.keyword.KeywordInterface> shownKeywords(Card c) {
        if (!c.isChimeraDormant() || c.getRules() == null) return c.getKeywords();
        List<forge.game.keyword.KeywordInterface> printed = new ArrayList<>();
        for (String k : c.getRules().getMainPart().getKeywords()) {
            try { printed.add(forge.game.keyword.Keyword.getInstance(k)); } catch (RuntimeException ignored) { }
        }
        return printed;
    }

    /** Fields Arcana's table draws that the base card leaves at their defaults (audit, Nov 8). */
    private void cardDetails(JSONObject card, Card c) throws Exception {
        JSONArray colors = new JSONArray();
        if (c.isWhite()) colors.put("WHITE"); if (c.isBlue()) colors.put("BLUE"); if (c.isBlack()) colors.put("BLACK");
        if (c.isRed()) colors.put("RED"); if (c.isGreen()) colors.put("GREEN");
        card.put("colors", colors);
        JSONObject counters = new JSONObject();
        for (forge.game.card.CounterType t : c.getCounters().elementSet()) {
            String key = t instanceof forge.game.card.CounterEnumType e
                    ? (e == forge.game.card.CounterEnumType.P1P1 ? "PLUS_ONE_PLUS_ONE" : e == forge.game.card.CounterEnumType.M1M1 ? "MINUS_ONE_MINUS_ONE" : e.name())
                    : t.getName();
            counters.put(key, c.getCounters().count(t));
        }
        if (c.getChimeraStackCount() > 1) {   // a token stack: how many it is, as a badge with the card's counters
            counters.put("In stack", c.getChimeraStackCount());
            card.put("stackCount", c.getChimeraStackCount());
        }
        card.put("counters", counters);
        if (c.getAttachedTo() != null) card.put("attachedTo", cardId(c.getAttachedTo()));
        // Owner, Dec 5 ("it doesn't show attachments or anything on the combat screen"): what is on the card now,
        // not just what is printed. Keywords as Forge has them (granted ones too: Equipment's flying, an anthem's
        // haste), with their full titles ("Protection from red", "Ward {2}"); the Auras and Equipment attached; and
        // the base power/toughness, so the table can tell a buffed creature from a shrunk one.
        if (faceUpFor(c)) {
            try {
                java.util.LinkedHashSet<String> kw = new java.util.LinkedHashSet<>(), titles = new java.util.LinkedHashSet<>();
                for (forge.game.keyword.KeywordInterface ki : shownKeywords(c)) {
                    if (ki == null || ki.getKeyword() == null) continue;
                    if (ki.getKeyword() != forge.game.keyword.Keyword.UNDEFINED) kw.add(ki.getKeyword().name());
                    String title = ki.getTitle();
                    if (title != null && !title.trim().isEmpty() && titles.size() < 24) titles.add(title.trim());
                }
                card.put("keywords", new JSONArray(new ArrayList<>(kw))).put("keywordTitles", new JSONArray(new ArrayList<>(titles)));
            } catch (RuntimeException ignored) { } // a card mid-change: keep the empty lists
            JSONArray attached = new JSONArray();
            for (Card a : c.getAttachedCards()) attached.put(cardId(a));
            card.put("attachments", attached);
            if (c.isCreature()) card.put("basePower", c.getBasePower()).put("baseToughness", c.getBaseToughness());
        }
        if (c.getDamage() > 0) card.put("damage", c.getDamage());
        card.put("isToken", c.isToken()).put("isCommander", c.isCommander());
        if (c.isPhasedOut()) // shown, but not as a creature or land: nothing may count it as a blocker or as mana
            card.put("typeLine", "Phased out").put("cardTypes", new JSONArray()).put("power", JSONObject.NULL).put("toughness", JSONObject.NULL);
        if (faceUpFor(c)) try {
            Facts f = facts(c, youPlayer());
            if (!f.lines.isEmpty()) card.put("chimeraFacts", new JSONArray(f.lines));
            if (!f.tags.isEmpty()) card.put("chimeraTags", new JSONArray(f.tags));
            JSONArray more = added(c);
            if (more.length() > 0) card.put("chimeraAdded", more);
        } catch (RuntimeException ignored) { } // a card mid-change: its facts come with the next table
        String copy = copyKind(c);
        if (copy != null) card.put("chimeraCopy", copy);
        if (!c.isFaceDown() && !ownName(c).equals(c.getName())) card.put("chimeraOwnName", ownName(c));
        if (c.isFaceDown()) { // hidden unless Forge lets this player see its face: no name, text or cost
            card.put("isFaceDown", true);
            if (!faceUpFor(c)) card.put("name", "Face-down card").put("oracleText", "").put("manaCost", "")
                    .put("typeLine", c.isInZone(ZoneType.Battlefield) || c.isInZone(ZoneType.Stack) ? "Creature" : "Card");
            else { // Owner, Dec 21: a face-down card this player may look at (their own morph, Gonti) shows its real face
                forge.game.card.CardState face = c.getState(forge.card.CardStateName.Original);
                String real = face == null ? "" : face.getName();
                if (real != null && !real.isEmpty()) {
                    card.put("name", real).put("revealedName", real)
                            .put("oracleText", face.getOracleText() == null ? "" : face.getOracleText())
                            .put("manaCost", face.getManaCost() == null ? "" : face.getManaCost().getShortString())
                            .put("typeLine", "Face down · " + face.getType());
                }
            }
        }
    }

    /**
     * Owner, Dec 21 (audit of what reaches the screen): a player's counters and designations, all public. Only poison was
     * sent (and the app never showed it): energy, experience, rad, tickets..., the monarch, the initiative, the city's
     * blessing, the Ring's temptations and speed now reach every player. {"counters":{"Energy":3},"designations":[..],
     * "ringTempted":n,"speed":n}
     */
    private static JSONObject playerStatus(Game game, Player p) throws Exception {
        JSONObject counters = new JSONObject();
        try {
            for (com.google.common.collect.Multiset.Entry<forge.game.card.CounterType> e : p.getCounters().entrySet()) {
                if (e.getCount() <= 0 || e.getElement() == null) continue;
                String name = e.getElement().getName();
                if (name == null || name.isEmpty()) continue;
                name = name.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + name.substring(1).toLowerCase(java.util.Locale.ROOT);
                counters.put(name, e.getCount());
            }
        } catch (RuntimeException ignored) { }
        if (p.getPoisonCounters() > 0) counters.put("Poison", p.getPoisonCounters());
        JSONArray designations = new JSONArray();
        if (game.getMonarch() == p) designations.put("Monarch");
        if (game.getHasInitiative() == p) designations.put("Initiative");
        if (p.hasBlessing()) designations.put("City's blessing");
        // Owner, Dec 28 (display audit): public things about a player that nothing on the table said
        try {
            if (p.getControllingPlayer() != null && p.getControllingPlayer() != p) designations.put("Controlled by " + p.getControllingPlayer().getName());
            if (p.isUnlimitedHandSize()) designations.put("No maximum hand size");
            else if (p.getMaxHandSize() != 7) designations.put("Maximum hand size " + Math.max(0, p.getMaxHandSize()));
            for (forge.game.keyword.KeywordInterface k : p.getKeywords()) if (k != null && k.getKeyword() != forge.game.keyword.Keyword.UNDEFINED && k.getTitle() != null && !k.getTitle().trim().isEmpty()) designations.put(k.getTitle());
            for (Card a : p.getAttachedCards()) if (!a.isFaceDown()) designations.put("Enchanted by " + a.getName());
            if (p.getExtraTurnCount() > 0) designations.put(p.getExtraTurnCount() == 1 ? "Extra turn to come" : p.getExtraTurnCount() + " extra turns to come");
            if (p.getPreventNextDamageTotalShields() > 0) designations.put("Prevents the next " + p.getPreventNextDamageTotalShields() + " damage");
        } catch (RuntimeException ignored) { }
        return new JSONObject().put("counters", counters).put("designations", designations)
                .put("ringTempted", p.getNumRingTemptedYou()).put("speed", p.getSpeed());
    }

    /**
     * Owner, Dec 21 (audit of what reaches the screen): whether this view's player may see a face-down card's real face,
     * by Forge's own rule (CardView.canFaceDownBeShownTo). Arcana used "you control it": that hid cards a rule lets you
     * look at (Gonti, Lord of Luxury exiles an opponent's card face down for you) and showed you your own card that an
     * opponent's effect exiled face down. Your face-down creatures and spells, foretold and hideaway cards still show.
     */
    private boolean faceUpFor(Card c) {
        if (!c.isFaceDown()) return true;
        PlayerControllerHuman you = humanController();
        Player viewer = you == null ? null : you.getPlayer();
        if (viewer == null) return false;
        try { return c.getView().canFaceDownBeShownTo(viewer.getView()); }
        catch (RuntimeException e) { return c.getController() == viewer && c.isInZone(ZoneType.Battlefield); }
    }

    /** "warp", "flashback", "more than meets the eye": Forge's alternative-cost name as a player would say it. */
    static String altCostLabel(forge.game.spellability.AlternativeCost ac) {
        if (ac == forge.game.spellability.AlternativeCost.MTMtE) return "more than meets the eye";
        if (ac == forge.game.spellability.AlternativeCost.BeamMeUp) return "beam me up";
        return ac.name().replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(java.util.Locale.ROOT);
    }

    /** A spell or ability on Forge's stack, as an Arcana stack card (abilities aren't cards in Forge's stack zone). */
    private JSONObject stackItem(forge.game.spellability.SpellAbilityStackInstance si) throws Exception {
        Card src = si.getSourceCard();
        JSONObject item = si.isSpell() && src != null ? card(src, ZoneType.Stack)
                : new JSONObject().put("id", "st" + si.getId()).put("name", src == null ? "Ability" : src.getName())
                    .put("typeLine", si.isTrigger() ? "Triggered ability" : "Activated ability").put("cardTypes", new JSONArray())
                    .put("oracleText", (si.isTrigger() ? "Triggered ability: " : "Activated ability: ") + plain(si.getStackDescription()))
                    .put("stackText", plain(si.getStackDescription())).put("manaCost", "").put("manaValue", 0)
                    .put("zone", new JSONObject().put("zoneType", "Stack").put("ownerId", JSONObject.NULL));
        // Owner, Nov 9 (blank cards on the stack): an ability shows the picture of the card it comes from.
        if (!si.isSpell() && src != null && !item.has("imageUri")) {
            String img = src.isToken() ? chosenPicture(src.getName(), src.getOwner() == null ? null : playerId(src.getOwner())) : null;
            if (img == null && src.isToken()) img = tokenPicture(src);
            if (img == null) img = picture(src.getName(), src.getOwner() == null ? null : playerId(src.getOwner()));
            if (img != null) item.put("imageUri", img);
        }
        String controller = playerId(si.getActivatingPlayer());
        item.put("controllerId", controller).put("ownerId", controller);
        // Owner, Dec 2: how a spell was cast when not the ordinary way ("warp", "flashback"...), for the stack strip.
        try {
            SpellAbility cast = si.getSpellAbility();
            if (si.isSpell() && cast != null && cast.getAlternativeCost() != null)
                item.put("castProvenanceLabel", altCostLabel(cast.getAlternativeCost()));
            if (cast != null && (cast.isCopied() || si.isSpell() && src != null && src.isCopiedSpell())) // Twincast, Strionic Resonator
                item.put("castProvenanceLabel", item.optString("castProvenanceLabel", "").isEmpty() ? "copy" : item.optString("castProvenanceLabel") + ", copy");
        } catch (RuntimeException ignored) { }
        // Owner, Dec 28 (display audit): a modal spell shows the modes chosen, and X its value, not just the printed text
        try {
            SpellAbility cast = si.getSpellAbility();
            if (si.isSpell() && cast != null) {
                if (cast.getChosenList() != null && !cast.getChosenList().isEmpty()) item.put("stackText", plain(si.getStackDescription()));
                Integer x = cast.getXManaCostPaid();
                if (x != null && cast.getPayCosts() != null && cast.getPayCosts().getCostMana() != null && cast.getPayCosts().getCostMana().getAmountOfX() > 0)
                    item.put("castProvenanceLabel", item.optString("castProvenanceLabel", "").isEmpty() ? "X = " + x : item.optString("castProvenanceLabel") + ", X = " + x);
            }
        } catch (RuntimeException ignored) { }
        JSONArray targets = new JSONArray();
        List<Player> tPlayers = new ArrayList<>(); List<Card> tCards = new ArrayList<>(); List<SpellAbility> tSpells = new ArrayList<>();
        collectTargets(si, tPlayers, tCards, tSpells);
        for (Player p : tPlayers) targets.put(new JSONObject().put("playerId", playerId(p)).put("name", p.getName()));
        for (Card t : tCards) targets.put(new JSONObject().put("cardId", cardId(t)).put("name", t.getName()));
        // a spell or ability aimed at another one on the stack: named by the card it comes from (whose controller the
        // app checks), so "Pass to my turn" stops for a counterspell aimed at yours
        for (SpellAbility t : tSpells) {
            Card host = t.getHostCard();
            if (host != null) targets.put(new JSONObject().put("cardId", cardId(host)).put("name", host.getName()));
        }
        item.put("targets", targets);
        PlayerControllerHuman viewer = humanController();
        if (viewer != null && viewer.getPlayer() != null && hitsYours(si.getSpellAbility(), viewer.getPlayer())) item.put("chimeraHitsYou", true);
        return fill(item, "card");
    }

    // ---------------------------------------------------------------- naming

    private PlayerControllerHuman humanController() {
        Game game = match == null ? null : match.getGame();
        if (game == null) return null;
        if (left) return null;
        if (!seatIds.isEmpty()) { // seated game: this view's own seat (the host's, or a guest's)
            for (Player p : game.getRegisteredPlayers())
                if (me.equals(seatIds.get(p.getRegisteredPlayer()))) return p.getController() instanceof PlayerControllerHuman h ? h : null;
            return null;
        }
        for (Player p : game.getPlayers()) if (p.getController() instanceof PlayerControllerHuman h) return h;
        // A player who lost leaves game.getPlayers(); find them among everyone who started.
        for (Player p : game.getRegisteredPlayers()) if (p.getController() instanceof PlayerControllerHuman h) return h;
        StringBuilder who = new StringBuilder();
        for (Player p : game.getPlayers()) who.append(p.getName()).append('=').append(p.getController() == null ? "null" : p.getController().getClass().getSimpleName()).append(' ');
        System.err.println("no human controller: players [" + who + "] age " + game.getAge() + " over " + game.isGameOver());
        return null;
    }

    private String playerId(Player p) {
        if (p == null) return AI_ID;
        String id = seatIds.get(p.getRegisteredPlayer());
        return id != null ? id : p.getController() instanceof PlayerControllerHuman ? HUMAN_ID : AI_ID;
    }

    private static String cardId(Card c) { return "f" + c.getId(); }
    private static String cardId(int forgeId) { return "f" + forgeId; }
    private static String key(String type, String cardId, String abilityId) { return type + "|" + cardId + "|" + abilityId; }

    private static String zoneName(ZoneType z) {
        return switch (z) {
            case Library -> "Library"; case Hand -> "Hand"; case Battlefield -> "Battlefield"; case Graveyard -> "Graveyard";
            case Exile -> "Exile"; case Command -> "Command"; case Stack -> "Stack"; default -> z.name();
        };
    }

    private static String stepName(PhaseType p) {
        if (p == null) return "UNTAP";
        return switch (p.name()) {
            case "UNTAP" -> "UNTAP"; case "UPKEEP" -> "UPKEEP"; case "DRAW" -> "DRAW"; case "MAIN1" -> "PRECOMBAT_MAIN";
            case "COMBAT_BEGIN" -> "BEGIN_COMBAT"; case "COMBAT_DECLARE_ATTACKERS" -> "DECLARE_ATTACKERS";
            case "COMBAT_DECLARE_BLOCKERS" -> "DECLARE_BLOCKERS"; case "COMBAT_FIRST_STRIKE_DAMAGE" -> "FIRST_STRIKE_COMBAT_DAMAGE";
            case "COMBAT_DAMAGE" -> "COMBAT_DAMAGE"; case "COMBAT_END" -> "END_COMBAT"; case "MAIN2" -> "POSTCOMBAT_MAIN";
            case "END_OF_TURN" -> "END"; default -> "CLEANUP";
        };
    }

    private static String phaseName(PhaseType p) {
        String s = stepName(p);
        return switch (s) {
            case "UNTAP", "UPKEEP", "DRAW" -> "BEGINNING"; case "PRECOMBAT_MAIN" -> "PRECOMBAT_MAIN"; case "POSTCOMBAT_MAIN" -> "POSTCOMBAT_MAIN";
            case "END", "CLEANUP" -> "ENDING"; default -> "COMBAT";
        };
    }

    /** Every field Argentum's stateUpdate carries (neutral values), taken from a real Argentum message, so Arcana's parser finds them all. */
    private static final String ARGENTUM_DEFAULTS = "{\"card\":{\"classMaxLevel\":null,\"isLandscapeFace\":false,\"attackingTarget\":null,\"ownerId\":null,\"subtypes\":[],\"manaPaidCost\":null,\"perModeTargets\":[],\"wasBlightPaid\":false,\"id\":null,\"toughness\":0,\"backFacePower\":null,\"isAttacking\":false,\"counters\":{},\"controllerId\":null,\"isDashed\":false,\"saddleRequirement\":null,\"isBlitzed\":false,\"stackText\":null,\"chosenCardName\":null,\"deliriumInfo\":null,\"isExerted\":false,\"isWarped\":false,\"damage\":null,\"attachments\":[],\"isTransformed\":false,\"optionalCostLabel\":null,\"classLevel\":null,\"targets\":[],\"colors\":[],\"basePower\":0,\"playableFromExile\":false,\"castFaceIndex\":null,\"power\":0,\"faceDownMode\":null,\"chosenCreatureType\":null,\"isBlocking\":false,\"oracleText\":null,\"hexproofFromMonocolored\":false,\"isSaddled\":false,\"sacrificedCreatureTypes\":null,\"backFaceToughness\":null,\"protections\":[],\"copyOf\":null,\"abilityFlags\":[],\"hasSummoningSickness\":false,\"chosenModeDescriptions\":[],\"revealedName\":null,\"isSolved\":false,\"grantedSubtypes\":[],\"chosenCardType\":null,\"cardFaces\":[],\"grantedColors\":[],\"protectorId\":null,\"evoke\":null,\"activeEffects\":[],\"nonLegendaryCopy\":false,\"backFaceKeywords\":[],\"keywords\":[],\"cardTypes\":[],\"rulings\":[],\"damageDistribution\":null,\"isRingBearer\":false,\"isRoom\":false,\"isToken\":false,\"backFaceName\":null,\"zone\":{},\"blockingTarget\":null,\"chosenColor\":null,\"isPreparedSpell\":false,\"hexproofFromColors\":[],\"isFaceDown\":false,\"sourceZone\":null,\"copyOfImageUri\":null,\"grantedCardTypes\":[],\"morphCost\":null,\"impending\":null,\"name\":null,\"manaValue\":0,\"currentFace\":null,\"isMonstrous\":false,\"isPlotted\":false,\"backFaceOracleText\":null,\"castProvenanceLabel\":null,\"isCommander\":false,\"attachedTo\":null,\"bestow\":null,\"revealedImageUri\":null,\"imageUri\":null,\"isDoubleFaced\":false,\"isParadigm\":false,\"backFaceImageUri\":null,\"copyIndex\":null,\"abilityIdentity\":null,\"mutate\":null,\"typeLine\":null,\"isSuspected\":false,\"isSuspended\":false,\"isPhasedOut\":false,\"pairedWithId\":null,\"linkedExile\":[],\"isRenowned\":false,\"costSacrificeLabel\":null,\"legendaryByEffect\":false,\"copyTotal\":null,\"baseToughness\":0,\"thresholdInfo\":null,\"imageRotation\":0,\"backFaceIsLandscape\":false,\"isPrepared\":false,\"chosenX\":null,\"giftPromised\":false,\"sagaTotalChapters\":null,\"planeswalkerAbilities\":null,\"backFaceTypeLine\":null,\"chosenMode\":null,\"manaCost\":null,\"isTapped\":false,\"hexproofFromMulticolored\":false,\"triggeringEntityId\":null},\"player\":{\"experienceCounters\":0,\"poisonCounters\":0,\"landsPlayedThisTurn\":0,\"handSize\":0,\"exileSize\":0,\"manaPool\":{\"white\":0,\"blue\":0,\"black\":0,\"red\":0,\"green\":0,\"colorless\":0,\"restrictedMana\":[]},\"life\":0,\"speed\":0,\"manaPaymentColors\":{},\"graveyardSize\":0,\"energyCounters\":0,\"commanderDamage\":[],\"completedDungeons\":[],\"hasLost\":false,\"companionId\":null,\"playerId\":null,\"maxHandSize\":0,\"teamSharedTurns\":false,\"teamSharedLife\":false,\"dungeon\":null,\"librarySize\":0,\"name\":null,\"radCounters\":0,\"teamIndex\":null,\"activeEffects\":[]},\"state\":{\"gameLog\":[],\"youAreHijacking\":null,\"youAreHijackedBy\":null,\"combat\":null,\"currentStep\":null,\"isGameOver\":false,\"roundNumber\":0,\"priorityPlayerId\":null,\"dayNight\":null,\"currentPhase\":null,\"winnerId\":null,\"attackMode\":null,\"hotseat\":false,\"turnNumber\":0,\"activePlayerId\":null,\"viewingPlayerId\":null,\"activeYields\":[],\"voidActive\":false},\"top\":{\"stopOverrides\":null,\"pendingDecision\":null,\"priorityMode\":null,\"interactionEpoch\":null,\"legalActions\":[],\"opponentDecisionStatus\":null,\"type\":null,\"undoAvailable\":false,\"events\":[],\"nextStopPoint\":null,\"stateVersion\":0}}";
    private static JSONObject defaults;

    private static JSONObject defaults(String part) throws Exception {
        if (defaults == null) defaults = new JSONObject(ARGENTUM_DEFAULTS);
        return defaults.getJSONObject(part);
    }

    private static JSONObject fill(JSONObject target, String part) throws Exception {
        JSONObject d = defaults(part);
        java.util.Iterator<String> keys = d.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            if (!target.has(k)) target.put(k, d.isNull(k) ? JSONObject.NULL : d.get(k));
        }
        return target;
    }

    /** Exception with its root cause and first frames, for Arcana's diagnostic report. */
    static String describe(Throwable t) {
        Throwable root = t;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        StringBuilder b = new StringBuilder(t.toString());
        if (root != t) b.append(" | root cause: ").append(root);
        StackTraceElement[] st = root.getStackTrace();
        for (int i = 0; i < Math.min(4, st.length); i++) b.append(" | at ").append(st[i]);
        return b.toString();
    }

    private void error(String text) {
        try { sink.accept(new JSONObject().put("type", "error").put("code", "FORGE_HOST").put("message", text)); }
        catch (Exception ignored) { }
    }

    /**
     * Your move was refused (an illegal block, a pass while a question is open...): Argentum's code for that,
     * INVALID_ACTION. Arcana unlocks its block screen only for that code, so with FORGE_HOST a refused block left the
     * declare-blockers step with no way to answer it (owner, Nov 9 11:27: Aang and La, "frozen waiting for the AI").
     */
    private void reject(String text) {
        try { sink.accept(new JSONObject().put("type", "error").put("code", "INVALID_ACTION").put("message", plain(text))); }
        catch (Exception ignored) { }
    }

    /**
     * Forge telling you something (the AI's choice of a creature type or color, a reveal): shown as a note, not an
     * error (owner, Nov 9: "Offline AI picked Bear" arrived as an error). Arcana shows LINK_NOTE messages plainly.
     */
    /**
     * Owner, Dec 9: "pop up with a warning stating that the current action is too large to be effectively calculated and
     * will potentially crash the game". Forge's game thread waits here (StormGuard) when the battlefield passes what this
     * phone's memory holds. Choices, as the owner set them: go back (the causing player decides; only when there is an
     * undo point), continue (in warning wording, optionally without further warnings this game), or call the game (the
     * player who caused it wins, everyone else resigns). Each warning writes a report to the diagnostic log.
     * Games with other people: not yet (their vote comes with the online part); those keep the notes and the clean stop.
     */
    private forge.game.StormGuard.Choice stormWarning(Game game, int permanents, Player causer, boolean canGoBack) {
        try {
            PlayerControllerHuman you = humanController();
            int people = 0;
            for (Player p : game.getPlayers()) if (p.getController() instanceof PlayerControllerHuman) people++;
            stormReport(game, permanents, causer, (people > 1 || you == null ? "not asked (game with other people)" : "asked")
                    + "; undo: " + (canGoBack ? "can go back" : String.valueOf(game.getUndoManager().whyNot())));
            if (you == null || people > 1) return null;
            String who = causer == null ? "The player who caused it" : causer == you.getPlayer() ? "You" : causer.getName();
            String board = String.format(java.util.Locale.US, "%,d", permanents);
            List<String> labels = new ArrayList<>();
            List<forge.game.StormGuard.Choice> choices = new ArrayList<>();
            if (canGoBack) {
                labels.add("Go back to before it got this big (your last priority before it)");
                choices.add(forge.game.StormGuard.Choice.GO_BACK);
            }
            labels.add("⚠ Continue anyway: Forge may run out of memory and the game may end");
            choices.add(forge.game.StormGuard.Choice.CONTINUE);
            labels.add("⚠ Continue anyway, and don't warn again this game");
            choices.add(forge.game.StormGuard.Choice.CONTINUE_QUIETLY);
            labels.add("Call the game: it ends now. " + who + (who.equals("You") ? " win" : " wins")
                    + ", and every other player resigns");
            choices.add(forge.game.StormGuard.Choice.CALL_GAME);
            JSONObject d = decisionBase("ChooseOptionDecision", "⚠ This action is too large to calculate reliably and may crash"
                    + " the game (" + board + " permanents on the battlefield and growing).");
            JSONArray options = new JSONArray();
            for (String l : labels) options.put(l);
            d.put("options", options).put("canCancel", false).put("chimeraStormWarning", true);
            int i = ask(d, new java.util.HashMap<>()).optInt("optionIndex", -1);
            forge.game.StormGuard.Choice c = i >= 0 && i < choices.size() ? choices.get(i) : forge.game.StormGuard.Choice.CONTINUE;
            note("Storm warning: chose " + labels.get(choices.indexOf(c)));
            return c;
        } catch (Exception e) {
            System.err.println("storm warning failed: " + e);
            return null;
        }
    }

    /** The automatic report: what was on the battlefield and what was resolving, into the diagnostic log. */
    private void stormReport(Game game, int permanents, Player causer, String asked) {
        try {
            Map<String, Integer> counts = new java.util.TreeMap<>();
            for (Player p : game.getPlayers())
                for (forge.game.card.Card c : forge.game.ChimeraStacks.view(() -> p.getCardsIn(ZoneType.Battlefield)))
                    counts.merge(c.getName() + (c.isToken() ? " token" : ""), c.getChimeraStackCount(), Integer::sum);
            StringBuilder top = new StringBuilder();
            counts.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(8)
                    .forEach(e -> top.append(top.length() == 0 ? "" : ", ").append(e.getKey()).append(" ×").append(e.getValue()));
            forge.game.spellability.SpellAbility sa = game.getStack().getResolvingAbility();
            Runtime rt = Runtime.getRuntime();
            String line = String.format(java.util.Locale.US, "Storm report: %,d permanents (%s); resolving: %s; caused by %s;"
                            + " turn %d %s; memory %d of %d MB; %s; stacks: %s",
                    permanents, top, sa == null ? "nothing" : sa.getHostCard() == null ? sa.toString() : sa.getHostCard().getName(),
                    causer == null ? "?" : causer.getName(), game.getPhaseHandler().getTurn(), game.getPhaseHandler().getPhase(),
                    (rt.totalMemory() - rt.freeMemory()) >> 20, rt.maxMemory() >> 20, asked, forge.game.ChimeraStacks.summary(game));
            System.err.println(line);
            note(line);
        } catch (Exception e) { System.err.println("storm report failed: " + e); }
    }

    private void note(String text) {
        note(text, "");
    }
    /** For the diagnostic report only (Arcana logs WIFI_NOTE without showing it). */
    private void diag(String text, String asIs) {
        try { sink.accept(new JSONObject().put("type", "error").put("code", "WIFI_NOTE").put("message", plain(text) + asIs)); }
        catch (Exception ignored) { }
    }

    /**
     * Owner, Dec 15 (OnePlus, Android 11): three times in one turn the table sat still for 90 s until the app asked for
     * a refresh, which brought the open question (or your priority) at once. Forge was waiting on this person the
     * whole time. Once a second, while it waits on you: if no message for what it is asking has gone out for 2 s,
     * send it, and write down in the report that it was missing (so the next report tells whether this host never sent
     * it or the app didn't show it).
     */
    private long unshownSince, seenAskAt;
    private Object resentFor, seenAsk;
    private void checkShown(PlayerControllerHuman you, long now) {
        Decision d = pending;
        Input open = you.getInputQueue().getActualInput(you);
        Object asked = d != null ? d.id() : open;
        if (asked != seenAsk) { seenAsk = asked; seenAskAt = now; }
        // your move: the message for this input, or one sent about when it opened (Forge can swap an input for an
        // equal one, e.g. priority given back after an AI's action, without a new question)
        boolean shown = d != null ? d.id().equals(sentDecisionId)
                : inMulligan || open == null || open == sentForInput || open == lastPrompted || lastMoveSentAt >= seenAskAt - 1_500;
        if (shown || asked == resentFor) { unshownSince = 0; return; }
        if (unshownSince == 0) { unshownSince = now; return; }
        if (now - unshownSince < 2_000) return;
        unshownSince = 0;
        resentFor = asked;
        diag("Sent again what Forge is asking (" + (d != null ? d.json().optString("type") + " " + d.id() : inputClassName(open))
                + "): no message for it had gone out; last sent: " + lastSentWhat + ", " + (now - lastSentAt) / 1000 + " s ago", "");
        try { if (d != null) emitDecision(); else scheduleIn(0); } catch (Exception e) { scheduleIn(0); }
    }
    /** A note with a tail that is sent as it is (code names, e.g. busyIn), not through plain()'s card-text rewording. */
    private void note(String text, String asIs) {
        try { sink.accept(new JSONObject().put("type", "error").put("code", "LINK_NOTE").put("message", plain(text) + asIs)); }
        catch (Exception ignored) { }
    }

    /** Forge's combat rule messages, the way a player says them (and without Forge's object numbers). */
    private static final java.util.regex.Pattern OBJECT_NUMBER = java.util.regex.Pattern.compile(" \\(\\d+\\)");
    private static final java.util.regex.Pattern P_NOT_JUST = java.util.regex.Pattern.compile("^(.+?) cannot be blocked with (\\d+) creatures you've assigned\\.?$");
    private static final java.util.regex.Pattern P_MUST_BLOCK = java.util.regex.Pattern.compile("^(.+?) must block an attacker, but has not been assigned to block (any|the right ones)\\.?$");
    private static final java.util.regex.Pattern P_EACH_COMBAT = java.util.regex.Pattern.compile("^(.+?) must block each combat but was not assigned to block any attacker now\\.?$");
    private static final java.util.regex.Pattern P_STILL_BLOCK = java.util.regex.Pattern.compile("^(.+?) must still block (.+?)\\.?$");
    static String plain(String text) {
        String t = humanTypes(OBJECT_NUMBER.matcher(text).replaceAll("")).trim();
        java.util.regex.Matcher m;
        if ((m = P_NOT_JUST.matcher(t)).find())
            return m.group(1) + " can't be blocked by just " + m.group(2) + (m.group(2).equals("1") ? " creature" : " creatures")
                    + ". Choose more blockers, or none.";
        if ((m = P_MUST_BLOCK.matcher(t)).find())
            return m.group(1) + " must block if it can" + (m.group(2).equals("any") ? "" : ", and not just any attacker") + ". Assign it to block.";
        if ((m = P_EACH_COMBAT.matcher(t)).find())
            return m.group(1) + " must block each combat. Assign it to block.";
        if ((m = P_STILL_BLOCK.matcher(t)).find())
            return m.group(1) + " must block " + m.group(2) + ".";
        return wording(t);
    }

    private static final java.util.regex.Pattern W_SHUFFLE = java.util.regex.Pattern.compile("^Have (.+?) shuffle\\?$");
    private static final java.util.regex.Pattern W_PUT_CARD = java.util.regex.Pattern.compile("^Do you want to put that card to (.+?)\\?$");
    private static final java.util.regex.Pattern W_PUT_LIB = java.util.regex.Pattern.compile("^Put (.+?) to library\\?$");
    /** Owner, Nov 10: Forge's question texts that read oddly, said the way a player would. */
    static String wording(String t) {
        java.util.regex.Matcher m;
        if (t.equals("Cancel Choose?")) return "Stop choosing?";
        if ((m = W_SHUFFLE.matcher(t)).find()) return "Should " + m.group(1) + " shuffle their library?";
        if ((m = W_PUT_CARD.matcher(t)).find()) return "Put that card into " + m.group(1).toLowerCase() + "?";
        if (t.equals("Do you want to put the counter?")) return "Put the counter on it?";
        if ((m = W_PUT_LIB.matcher(t)).find()) return "Put " + m.group(1) + " into your library?";
        if (t.equals("Do you want to dig your library?")) return "Look at the top of your library?";
        return t.replace("Choose a opponent", "Choose an opponent").replace("[Explore] ", "Explore: ");
    }

    /**
     * Two-answer questions whose Forge wording doesn't say what Yes and No do (owner, Nov 10: "Put Swamp on the top of
     * library or graveyard?" answered Yes/No). Returns {prompt, first answer, second answer}; the first answer is "yes".
     */
    static String[] twoWay(String prompt, String yes, String no) {
        java.util.regex.Matcher m;
        if ((m = java.util.regex.Pattern.compile("^Put (.+?) on the top of library or graveyard\\?$").matcher(prompt)).find())
            return new String[]{"Surveil: keep " + m.group(1) + " on top of your library, or put it into your graveyard?", "Keep on top", "Graveyard"};
        if ((m = java.util.regex.Pattern.compile("^Put (.+?) on the top or bottom of your library\\?$").matcher(prompt)).find())
            return new String[]{"Scry: keep " + m.group(1) + " on top of your library, or put it on the bottom?", "Keep on top", "Bottom"};
        if ((m = java.util.regex.Pattern.compile("^Should (.+?) be added to the top or to the bottom of the library\\?$").matcher(prompt)).find())
            return new String[]{"Put " + m.group(1) + " on top of the library, or on the bottom?", "Top", "Bottom"};
        if ((m = java.util.regex.Pattern.compile("^(?:\\[Explore\\] |Explore: )Put (.+?) in your graveyard\\?$").matcher(prompt)).find())
            return new String[]{"Explore: put " + m.group(1) + " into your graveyard, or keep it on top of your library?", "Graveyard", "Keep on top"};
        return new String[]{prompt, yes, no};
    }

    /**
     * Owner, Nov 9: "Select 1 Permanent.Other(s) to sacrifice" -> "Select 1 other permanent to sacrifice". Forge's card
     * filters (Type.Property+Property) read as words; "(s)" becomes the right plural for the number in front.
     */
    private static final java.util.regex.Pattern HUMAN_TYPES = java.util.regex.Pattern.compile("(?:(\\d+) )?\\b([A-Z][a-zA-Z]*)((?:[.+][A-Za-z]+)+)(\\(s\\))?");
    static String humanTypes(String t) {
        java.util.regex.Matcher m = HUMAN_TYPES.matcher(t);
        // StringBuffer on purpose: Matcher.appendReplacement/appendTail(StringBuilder) only exist from Android 14, and
        // this runs on every prompt and log line (Android 13 phone, Nov 12: NoSuchMethodError, the game never started).
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String n = m.group(1), type = m.group(2), props = m.group(3), plural = m.group(4);
            if (!props.contains(".") && !props.startsWith("+")) { m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(m.group())); continue; }
            java.util.List<String> before = new ArrayList<>(), after = new ArrayList<>();
            for (String p : props.split("[.+]")) {
                if (p.isEmpty()) continue;
                switch (p) {
                    case "Other" -> before.add("other");
                    case "nonToken", "nonToken+YouCtrl" -> before.add("nontoken");
                    case "token" -> before.add("token");
                    case "YouCtrl" -> after.add("you control");
                    case "OppCtrl" -> after.add("an opponent controls");
                    case "YouOwn" -> after.add("you own");
                    case "untapped" -> before.add("untapped");
                    case "tapped" -> before.add("tapped");
                    case "attacking" -> before.add("attacking");
                    case "nonLand" -> before.add("nonland");
                    case "nonCreature" -> before.add("noncreature");
                    default -> before.add(p.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(java.util.Locale.ROOT));
                }
            }
            boolean many = plural != null && (n == null || !n.equals("1"));
            String noun = type.toLowerCase(java.util.Locale.ROOT) + (many ? (type.endsWith("y") ? "" : "s") : "");
            if (many && type.endsWith("y")) noun = noun.substring(0, noun.length() - 1) + "ies";
            String words = (n == null ? "" : n + " ") + String.join(" ", before) + (before.isEmpty() ? "" : " ") + noun
                    + (after.isEmpty() ? "" : " " + String.join(" ", after));
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(words));
        }
        m.appendTail(out);
        return out.toString().replaceAll("\\b1 ([A-Za-z ]+?)\\(s\\)", "1 $1").replace("(s)", "s").replace(" an other ", " another ").replace(" a other ", " another ");
    }

    // ---------------------------------------------------------------- player decisions (Argentum pendingDecision)

    /** An open question to the player. {@code onAnswer} applies it to a Forge input; null = a waiting GUI call takes it. */
    private record Decision(String id, JSONObject json, Map<String, Object> objects, java.util.function.Consumer<JSONObject> onAnswer) { }

    private volatile Decision pending;
    /** Guards "open a question" against "send a table that has none": see the end of emit(). */
    private final Object sendLock = new Object();
    // Buffered: a SynchronousQueue dropped an answer that arrived before Forge's thread reached take().
    private final java.util.concurrent.LinkedBlockingQueue<JSONObject> answers = new java.util.concurrent.LinkedBlockingQueue<>();
    private final java.util.concurrent.atomic.AtomicInteger decisionSeq = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.Set<String> noticed = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private JSONObject decisionBase(String type, String prompt) throws Exception {
        // a question asked while a spell or ability is carried out: say which of its parts it is for
        SpellAbility resolving = forge.game.ability.AbilityUtils.CHIMERA_RESOLVING.get();
        String part = resolving == null ? null : partNote(resolving);
        String p = prompt == null ? "" : prompt;
        if (part != null && !p.contains(part)) p = p + (p.isEmpty() ? "" : " · ") + part;
        return decisionBase(type, p, resolving);
    }

    private JSONObject decisionBase(String type, String prompt, SpellAbility forPart) throws Exception {
        if (resolvingSource() != null) askedDuring = match.getGame().getStack().peekAbility().getId();
        String id = "forge-d" + decisionSeq.incrementAndGet();
        JSONObject context = new JSONObject().put("phase", "RESOLUTION");
        int[] at = forPart == null ? null : partIndex(forPart);
        if (at != null) context.put("partIndex", at[0] + 1).put("partCount", at[1]).put("partText", plain(partText(forPart)));
        return new JSONObject().put("type", type).put("id", id).put("playerId", me).put("prompt", prompt == null ? "" : plain(prompt))
                .put("context", context);
    }

    /**
     * Owner, Dec 14 ("when there is a spell that has two actions it doesn't tell you what action is being taken when
     * asked for input"): which part of a spell or ability a question is for, as "Part 2 of 3: Destroy target
     * creature." Null when it has only one part.
     */
    static String partNote(SpellAbility sa) {
        int[] at = partIndex(sa);
        if (at == null) return null;
        String text = partText(sa);
        return "Part " + (at[0] + 1) + " of " + at[1] + (text.trim().isEmpty() ? "" : ": " + text.trim());
    }

    /** {index, count} of this part among its spell's parts that do something, or null for a single-part one. */
    static int[] partIndex(SpellAbility sa) {
        try {
            SpellAbility root = sa.getRootAbility();
            List<SpellAbility> parts = new ArrayList<>();
            for (SpellAbility x = root; x != null; x = x.getSubAbility())
                if (x.getApi() != null && x.getApi() != forge.game.ability.ApiType.DamageResolve && x.getApi() != forge.game.ability.ApiType.Cleanup) parts.add(x);
            if (parts.size() < 2) return null;
            int i = -1;
            for (int k = 0; k < parts.size(); k++) if (parts.get(k) == sa) i = k;
            return i < 0 ? null : new int[] { i, parts.size() };
        } catch (RuntimeException e) { return null; }
    }

    static String partText(SpellAbility sa) {
        try {
            String t = sa.getApi() == null ? sa.getDescription() : sa.getApi().getSpellEffect().chimeraPartText(sa);
            if (t == null) return "";
            if (sa.getHostCard() != null) t = t.replace("CARDNAME", sa.getHostCard().getName()).replace("NICKNAME", sa.getHostCard().getName());
            return compactList(t.replaceAll("\\s+", " ").trim(), 220);
        } catch (RuntimeException e) { return ""; }
    }

    /**
     * Owner, Dec 15 (screenshot: "Part 2 of 2: Rocco creates a token that's a copy of Gilded Goose, Food Token, Food
     * Token, ..." filling the whole screen): a long list of names is told as counts ("Food Token ×40, Clue Token ×31")
     * in the order they first come, and the text stops at max characters.
     */
    static String compactList(String t, int max) {
        String[] items = t.split(", ");
        if (items.length > 4) {
            String last = items[items.length - 1];
            String end = "";
            if (last.endsWith(".")) { end = "."; items[items.length - 1] = last.substring(0, last.length() - 1); }
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (int i = 1; i < items.length; i++) counts.merge(items[i], 1, Integer::sum);
            StringBuilder b = new StringBuilder(items[0]);
            for (Map.Entry<String, Integer> e : counts.entrySet())
                b.append(", ").append(e.getKey()).append(e.getValue() > 1 ? " \u00d7" + e.getValue() : "");
            t = b.append(end).toString();
        }
        return t.length() <= max ? t : t.substring(0, max - 1).trim() + "\u2026";
    }

    /** Shows the decision and, for GUI calls, blocks Forge's game thread until the player answers (as desktop Forge does). */
    private JSONObject ask(JSONObject json, Map<String, Object> objects) throws Exception {
        if (stopping) return leftAnswer(json); // the game is being shut down
        answers.clear();
        synchronized (sendLock) { pending = new Decision(json.getString("id"), json, objects, null); } // see emit(): never overtaken by an older table
        emitDecision();
        Thread waitingBefore = primary.waitingGameThread;
        primary.waitingGameThread = null;   // see gameTasks: the answer comes from the app's thread; nothing is handed here meanwhile
        try {
            JSONObject r = answers.take();
            if (r.optBoolean("skipRest") && json.has("chimeraSkipRest")) { // owner, Dec 5: this card's choices take the default this turn
                JSONObject skip = json.getJSONObject("chimeraSkipRest");
                skipRestSource.put(skip.getInt("cardId"), skip.getInt("turn"));
                defaultedPrompts.add("skip the rest of " + skip.optString("name") + "'s choices this turn");
                return leftAnswer(json);
            }
            return r.optBoolean("left") ? leftAnswer(json) : r;
        } finally { pending = null; primary.waitingGameThread = waitingBefore; }
    }

    /** The answer for a person who left mid-question: the minimum, the default split, "no". */
    private static JSONObject leftAnswer(JSONObject d) throws Exception {
        JSONObject r = new JSONObject();
        switch (d.optString("type")) {
            case "SelectCardsDecision" -> {
                JSONArray picks = new JSONArray(), opts = d.optJSONArray("options");
                for (int i = 0; opts != null && i < Math.min(d.optInt("minSelections"), opts.length()); i++) picks.put(opts.get(i));
                r.put("selectedCards", picks);
            }
            case "ChooseOptionDecision" -> r.put("optionIndex", 0);
            case "ChooseNumberDecision" -> r.put("number", d.optInt("minValue"));
            case "OrderObjectsDecision" -> r.put("orderedObjects", d.optJSONArray("objects"));
            case "AssignDamageDecision" -> r.put("assignments", d.optJSONObject("defaultAssignments"));
            case "DistributeDecision" -> {
                JSONObject split = new JSONObject(); JSONArray t = d.optJSONArray("targets");
                if (t != null && t.length() > 0) { for (int i = 0; i < t.length(); i++) split.put(t.getString(i), 0); split.put(t.getString(0), d.optInt("totalAmount")); }
                r.put("distribution", split);
            }
            default -> r.put("choice", false);
        }
        return r;
    }

    /**
     * Owner, Dec 13 (Lieutenant Commander Data: "{1}, Remove three counters from among creatures you control: Draw a
     * card" stopped the game): Forge has you tap creatures one counter at a time until enough are chosen. Arcana can't
     * show that yet, so it was answered automatically, fell short, and Forge waited for ever. Now it's asked one counter
     * at a time ("2 more"): each pick removes one counter from that creature (Forge asks which kind if it has several);
     * Cancel stops paying.
     */
    private void askRemoveCounter(forge.player.HumanCostDecision.InputSelectCardToRemoveCounter in, PlayerControllerHuman you) throws Exception {
        int need = field(in, "max") instanceof Integer n ? n : 1;
        forge.game.GameEntityCounterTable table = in.getCounterTable();
        int left = need - table.totalValues();
        if (left <= 0) { in.selectButtonOK(); return; }
        forge.game.card.CounterType type = field(in, "counterType") instanceof forge.game.card.CounterType t ? t : null;
        Map<String, Object> objects = new LinkedHashMap<>();
        JSONArray options = new JSONArray(); JSONObject info = new JSONObject();
        if (field(in, "validChoices") instanceof Iterable<?> it) for (Object o : it) {
            if (!(o instanceof Card c)) continue;
            int spare = 0;
            for (com.google.common.collect.Multiset.Entry<forge.game.card.CounterType> e : c.getCounters().entrySet())
                if ((type == null || e.getElement().equals(type)) && c.canRemoveCounters(e.getElement())) spare += Math.max(0, e.getCount() - table.get(null, c, e.getElement()));
            if (spare <= 0) continue;
            String id = cardId(c); objects.put(id, c); options.put(id); info.put(id, cardInfo(c));
        }
        if (options.length() == 0) { cancel(you); return; }   // not enough counters left: Forge's cancel (nothing is paid)
        String what = type == null ? "counter" : type.getName().toLowerCase(java.util.Locale.ROOT) + " counter";
        JSONObject d = decisionBase("SelectCardsDecision", "Remove a " + what + ": choose a creature (" + left + " more to remove)")
                .put("options", options).put("minSelections", 1).put("maxSelections", 1).put("cardInfo", info).put("canCancel", true);
        openForInput(d, objects, r -> {
            if (r.optString("type").equals("CancelDecisionResponse")) { cancel(you); return; }
            JSONArray ids = r.optJSONArray("selectedCards");
            if (ids != null && ids.length() > 0 && objects.get(ids.optString(0)) instanceof Card c) in.selectCard(c, null, null);
            try {
                if (need - table.totalValues() <= 0) in.selectButtonOK();
                else askRemoveCounter(in, you);
            } catch (Exception e) { error("Forge host problem: " + describe(e)); }
        });
    }

    private void openForInput(JSONObject json, Map<String, Object> objects, java.util.function.Consumer<JSONObject> onAnswer) throws Exception {
        synchronized (sendLock) { pending = new Decision(json.getString("id"), json, objects, onAnswer); }
        emitDecision();
    }

    private void emitDecision() throws Exception {
        Decision d = pending;
        Game game = match == null ? null : match.getGame();
        PlayerControllerHuman you = humanController();
        if (d == null || game == null || you == null) return;
        // Forge asks opening-hand questions (Leylines, Chancellors: "Choose cards to activate from opening hand") after
        // everyone has kept, before turn 1: the mulligan is over, so close Arcana's opening-hand screen first (soak 506).
        if (inMulligan) {
            inMulligan = false;
            sink.accept(new JSONObject().put("type", "mulliganComplete").put("finalHandSize", you.getPlayer().getCardsIn(ZoneType.Hand).size()));
        }
        JSONObject shown = fill(new JSONObject().put("type", "stateUpdate").put("state", state(game, you.getPlayer()))
                .put("legalActions", new JSONArray()).put("pendingDecision", d.json()).put("stateVersion", ++version)
                .put("interactive", true).put("interactionEpoch", "forge-" + version).put("priorityMode", "auto"), "top");
        // Dec 28: two threads can both be showing the question; the slower one must not bring it back after its answer
        synchronized (sendLock) { if (pending == d && !d.id().equals(answeredId)) sink.accept(shown); }
    }
    /** The last question answered; its Decision stays pending until Forge's thread has taken the answer. */
    private String answeredId;

    private void answer(JSONObject response) {
        Decision d = pending;
        if (d == null || !d.id().equals(response.optString("decisionId"))) {
            // Arcana cleared its question when you answered: show the one Forge is actually asking now, or the table
            reject("That question was already answered.");
            try { if (pending != null) emitDecision(); else scheduleSelf(); } catch (Exception ignored) { scheduleSelf(); }
            return;
        }
        synchronized (sendLock) { answeredId = d.id(); }
        if (d.onAnswer() == null) { answers.offer(response); return; }
        pending = null;
        try { d.onAnswer().accept(response); } catch (Exception e) { error("Forge host problem: " + describe(e)); }
    }

    private void notice(String kind, String text) {
        if (noticed.add(kind)) error(text);
    }

    /** Arcana id for a Forge object (cards and players), or null. */
    private String idOf(Object o) {
        if (o instanceof Card c) return cardId(c);
        if (o instanceof forge.game.card.CardView cv) return "f" + cv.getId();
        if (o instanceof Player p) return playerId(p);
        if (o instanceof forge.game.player.PlayerView pv) {
            Game g = match == null ? null : match.getGame();
            if (g != null) for (Player p : g.getPlayers()) if (p.getId() == pv.getId()) return playerId(p);
        }
        return null;
    }

    private String label(Object o) {
        if (o instanceof forge.game.player.PlayerView pv) return pv.getName();
        if (o instanceof Player p) return p.getName();
        if (o instanceof forge.game.card.CardView cv) return cv.getName();
        return String.valueOf(o);
    }

    private JSONObject cardInfo(Object o) throws Exception {
        // Owner, Nov 9: tap a card or ability name in a choice to see the card, so every entry carries its picture.
        if (o instanceof forge.game.spellability.SpellAbilityView v) {
            String host = v.getHostCard() == null ? "" : v.getHostCard().getName();
            return withPicture(new JSONObject().put("name", host.isEmpty() ? v.toString() : host).put("typeLine", "Ability").put("manaCost", "").put("text", plain(v.toString())), host);
        }
        if (o instanceof forge.game.replacement.ReplacementEffectView r) {
            String host = r.getHostCard() == null ? "" : r.getHostCard().getName();
            return withPicture(new JSONObject().put("name", host.isEmpty() ? r.getDescription() : host).put("typeLine", "Replacement effect").put("manaCost", "").put("text", plain(r.getDescription())), host);
        }
        String name = o instanceof Card c ? c.getName() : o instanceof forge.game.card.CardView cv ? cv.getName() : label(o);
        String type = o instanceof Card c ? c.getType().toString() : "";
        String cost = o instanceof Card c && c.getManaCost() != null ? c.getManaCost().getShortString() : "";
        JSONObject info = new JSONObject().put("name", name).put("typeLine", type).put("manaCost", cost);
        return o instanceof Card || o instanceof forge.game.card.CardView ? withPicture(info, name) : info;
    }

    private JSONObject withPicture(JSONObject info, String cardName) throws Exception {
        if (cardName == null || cardName.isEmpty()) return info;
        String img = picture(cardName, null);
        return img == null ? info : info.put("imageUri", img);
    }

    /** The card whose spell or ability is resolving right now, or null. */
    private volatile int askedDuring = -1; // the resolving ability that last asked this person to choose (see PlayLedger.resolved)
    private Card resolvingSource() {
        try {
            Game game = match == null ? null : match.getGame();
            if (game == null || game.getStack().isEmpty() || !game.getStack().isResolving()) return null;
            SpellAbility sa = game.getStack().peekAbility();
            return sa == null ? null : sa.getHostCard();
        } catch (RuntimeException e) { return null; }
    }

    private int turnNow() { Game g = match == null ? null : match.getGame(); return g == null ? -1 : g.getPhaseHandler().getTurn(); }

    /** Owner, Dec 5: this resolving card's choices were set to SKIP for the rest of the turn. */
    private boolean skipping(Card source) {
        Integer turn = source == null ? null : skipRestSource.get(source.getId());
        return turn != null && turn == turnNow();
    }

    /**
     * Owner, Dec 5: from a resolving card's second follow-up choice in a turn, offer "SKIP · REST OF TURN" (Cream of the
     * Crop asked 17 times in one combat). The answer then takes the default: the first cards listed, in the order given.
     */
    private void offerSkip(JSONObject d, Card source) throws Exception {
        if (source == null) return;
        int asked = followUps.merge(turnNow() + ":" + source.getId(), 1, Integer::sum);
        if (asked >= 2) d.put("chimeraSkipRest", new JSONObject().put("cardId", source.getId()).put("name", source.getName()).put("turn", turnNow()));
    }

    /** Pick min..max of the choices: cards via SelectCardsDecision, anything else (single pick) via ChooseOptionDecision. */
    private <T> List<T> choose(String prompt, int min, int max, List<T> choices) throws Exception {
        if (choices == null || choices.isEmpty()) return new ArrayList<>();
        prompt = withSource(prompt);
        // Forge passes -1 for "any number" (opening-hand actions such as Leyline Axe; phone, Nov 16: the picker read
        // "Choose -1–-1 card(s)" and Confirm could never light up). No minimum, no cap.
        if (max < 0) max = choices.size();
        if (min < 0) min = 0;
        max = Math.min(max, choices.size());
        min = Math.min(min, max);
        boolean cards = choices.stream().allMatch(c -> c instanceof Card || c instanceof forge.game.card.CardView);
        Map<String, Object> objects = new LinkedHashMap<>();
        Card source = resolvingSource();
        // Owner, Dec 5: a choice with only one possible answer (Cream of the Crop looking at 1 card: "choose 1 of 1") is
        // not asked; and a card set to SKIP takes the default (the first cards listed) for the rest of the turn.
        if (cards && min == choices.size()) {
            defaultedPrompts.add("only possible answer: " + prompt);
            return new ArrayList<>(choices);
        }
        if (cards && skipping(source)) {
            defaultedPrompts.add("skipped (" + source.getName() + "): " + prompt);
            return new ArrayList<>(choices.subList(0, min));
        }
        if (cards) {
            JSONObject d = decisionBase("SelectCardsDecision", prompt);
            offerSkip(d, source);
            JSONArray options = new JSONArray(); JSONObject info = new JSONObject();
            for (T c : choices) { String id = idOf(c); objects.put(id, c); options.put(id); info.put(id, cardInfo(c)); }
            d.put("options", options).put("minSelections", min).put("maxSelections", max).put("cardInfo", info);
            JSONArray picked = ask(d, objects).optJSONArray("selectedCards");
            List<T> out = new ArrayList<>();
            if (picked != null) for (int i = 0; i < picked.length(); i++) {
                @SuppressWarnings("unchecked") T t = (T) objects.get(picked.getString(i));
                if (t != null) out.add(t);
            }
            return out;
        }
        if (max <= 1) {
            JSONObject d = decisionBase("ChooseOptionDecision", prompt);
            JSONArray options = new JSONArray();
            for (T c : choices) options.put(label(c));
            d.put("options", options).put("canCancel", min == 0);
            int index = ask(d, objects).optInt("optionIndex", -1);
            return index >= 0 && index < choices.size() ? new ArrayList<>(new ArrayList<>(java.util.Arrays.asList(choices.get(index)))) : new ArrayList<>();
        }
        // Several non-card choices (colours, creature types, modes, players): a card picker with one named tile each.
        JSONObject d = decisionBase("SelectCardsDecision", prompt);
        JSONArray options = new JSONArray(); JSONObject info = new JSONObject();
        int n = 0;
        for (T c : choices) {
            String id = "o" + (n++);
            objects.put(id, c); options.put(id);
            info.put(id, new JSONObject().put("name", label(c)).put("typeLine", "Choice").put("manaCost", ""));
        }
        d.put("options", options).put("minSelections", min).put("maxSelections", max).put("cardInfo", info);
        JSONArray picked = ask(d, objects).optJSONArray("selectedCards");
        List<T> out = new ArrayList<>();
        if (picked != null) for (int i = 0; i < picked.length(); i++) {
            @SuppressWarnings("unchecked") T t = (T) objects.get(picked.optString(i));
            if (t != null && !out.contains(t)) out.add(t);
        }
        for (T c : choices) { if (out.size() >= min) break; if (!out.contains(c)) out.add(c); } // never fewer than Forge requires
        return out;
    }

    /** Forge's dual-list prompt: pure ordering (OrderObjectsDecision) or "move some of these" (SelectCardsDecision). */
    private List<?> order(String prompt, List<?> source, List<?> dest, int remMin, int remMax) throws Exception {
        // Forge's -1 means unbounded here too: any number may stay behind, down to none.
        if (remMin < 0) remMin = 0;
        if (remMax < 0) remMax = source == null ? 0 : source.size();
        boolean cardItems = source != null && source.stream().allMatch(o -> o instanceof Card || o instanceof forge.game.card.CardView);
        // Everything ends up in the result (remMin == remMax == 0), or non-card items (replacement effects, abilities)
        // where moving all of them is always allowed (remMin == 0): only the order is the player's.
        if (remMin == 0 && (remMax == 0 || !cardItems)) {
            List<Object> items = new ArrayList<>();
            if (dest != null) items.addAll(dest); // already placed (e.g. Forge's "reorder" form passes them here)
            if (source != null) items.addAll(source);
            if (items.size() <= 1) return items;
            Card from = resolvingSource();
            if (cardItems && skipping(from)) { defaultedPrompts.add("skipped (" + from.getName() + "): " + prompt); return items; }
            Map<String, Object> objects = new LinkedHashMap<>();
            JSONArray ids = new JSONArray(); JSONObject info = new JSONObject();
            int n = 0;
            for (Object o : items) {
                String id = idOf(o);
                if (id == null || objects.containsKey(id)) id = "o" + (n++) + "-" + (o instanceof forge.game.spellability.SpellAbilityView v ? v.getId() : 0);
                objects.put(id, o); ids.put(id); info.put(id, cardInfo(o));
            }
            JSONObject d = decisionBase("OrderObjectsDecision", prompt).put("objects", ids).put("cardInfo", info).put("orderingTitle", prompt);
            if (cardItems) offerSkip(d, from);
            JSONArray ordered = ask(d, objects).optJSONArray("orderedObjects");
            List<Object> out = new ArrayList<>();
            if (ordered != null) for (int i = 0; i < ordered.length(); i++) { Object o = objects.get(ordered.optString(i)); if (o != null && !out.contains(o)) out.add(o); }
            for (Object o : items) if (!out.contains(o)) out.add(o); // never drop anything
            return out;
        }
        if (source == null) return new ArrayList<>();
        // Choose which cards move: between (size - remMax) and (size - remMin) of them.
        int min = Math.max(0, source.size() - remMax), max = Math.max(min, source.size() - remMin);
        return choose(prompt, min, max, source);
    }

    /**
     * Forge's combat damage division (multi-block, trample) as Argentum's AssignDamageDecision. Forge decides when it's
     * asked and resolves the damage; the bridge only transports. Minimums: lethal to each blocker before the defending
     * player when trampling (CR 702.19c); blockers alone may be divided freely (CR 510.1c-d, Foundations rules).
     * Returns Forge's shape: blocker CardView -> amount, defender under the null key.
     */
    /** Divided damage, counters, shields, mana: Arcana's DistributeDecision. Forge re-checks the split and asks again if it's short. */
    private Map<Object, Integer> assignGenericAmount(forge.game.card.CardView source, Map<?, ?> targets, int amount,
            boolean atLeastOne, String label) throws Exception {
        Map<String, Object> byId = new LinkedHashMap<>();
        JSONArray ids = new JSONArray();
        JSONObject caps = new JSONObject();
        for (Map.Entry<?, ?> e : targets.entrySet()) {
            String id = idOf(e.getKey());
            // Dec 28 (soak 306): mana "in any combination of colors" is divided between colors, which have no table id
            if (id == null) id = "mana:" + (e.getKey() instanceof forge.card.MagicColor.Color color ? color.getTranslatedName() : label(e.getKey()));
            byId.put(id, e.getKey()); ids.put(id);
            caps.put(id, e.getValue() instanceof Integer cap ? Math.min(cap, amount) : amount);
        }
        String name = source == null ? "this effect" : source.getName();
        while (true) {
            JSONObject d = decisionBase("DistributeDecision", "Divide " + amount + " " + (label == null ? "" : label) + " from " + name)
                    .put("targets", ids).put("totalAmount", amount).put("minPerTarget", atLeastOne ? 1 : 0).put("maxPerTarget", caps);
            JSONObject chosen = ask(d, new java.util.HashMap<>()).optJSONObject("distribution");
            Map<Object, Integer> out = new LinkedHashMap<>();
            int total = 0; boolean ok = chosen != null;
            if (chosen != null) for (String id : keys(chosen)) {
                int n = chosen.optInt(id, -1);
                if (n < 0 || !byId.containsKey(id) || n > caps.optInt(id, amount)) { ok = false; break; }
                out.put(byId.get(id), n); total += n;
            }
            if (ok && total == amount) { for (Object t : byId.values()) out.putIfAbsent(t, 0); return out; }
            notice("distribute-invalid", "That split doesn't add up to " + amount + "; choose again.");
        }
    }

    private Map<forge.game.card.CardView, Integer> assignCombatDamage(forge.game.card.CardView attackerView, List<?> blockerViews,
            int damage, Object defenderView, boolean overrideOrder) throws Exception {
        // Forge asks even when a zero-power Wall blocks several attackers. There is no damage to divide.
        if (damage == 0) return java.util.Collections.emptyMap();
        Game game = match.getGame();
        Card attacker = game.findByView(attackerView);
        boolean trample = attacker != null && attacker.hasKeyword(forge.game.keyword.Keyword.TRAMPLE);
        boolean deathtouch = attacker != null && attacker.hasKeyword(forge.game.keyword.Keyword.DEATHTOUCH);
        // overrideOrder is Forge's "divide freely" (current rules, no damage order); it doesn't open the defender.
        // Only trample, or the "divided as you choose among defending player" ability, lets damage reach them.
        boolean freeToPlayer = attacker != null && attacker.hasKeyword("You may assign CARDNAME's combat damage divided as you choose among "
                + "defending player and/or any number of creatures they control.");
        String defenderId = defenderView != null && (trample || freeToPlayer) ? idOf(defenderView) : null;
        Map<String, forge.game.card.CardView> blockers = new LinkedHashMap<>();
        JSONArray ordered = new JSONArray();
        JSONObject minimum = new JSONObject(), defaults = new JSONObject();
        int left = damage;
        Map<String, Integer> lethalOf = new LinkedHashMap<>();
        for (Object o : blockerViews) {
            forge.game.card.CardView v = (forge.game.card.CardView) o;
            String id = "f" + v.getId();
            blockers.put(id, v); ordered.put(id);
            Card b = game.findByView(v);
            int lethal = b == null ? 1 : deathtouch ? 1 : Math.max(0, b.getLethalDamage());
            lethalOf.put(id, lethal);
            minimum.put(id, 0); // a floor only applies if damage goes to the player (CR 702.19c), checked below
            int give = Math.min(lethal, left); defaults.put(id, give); left -= give;
        }
        if (left > 0) {
            if (defenderId != null) defaults.put(defenderId, left);
            else if (!blockers.isEmpty()) { String first = blockers.keySet().iterator().next(); defaults.put(first, defaults.getInt(first) + left); }
        }
        if (defenderId != null) minimum.put(defenderId, 0);
        String name = attacker == null ? attackerView.getName() : attacker.getName();
        while (true) {
            JSONObject d = decisionBase("AssignDamageDecision", "Assign " + damage + " combat damage from " + name)
                    .put("attackerId", "f" + attackerView.getId()).put("availablePower", damage).put("orderedTargets", ordered)
                    .put("defenderId", defenderId == null ? JSONObject.NULL : defenderId).put("minimumAssignments", minimum)
                    .put("defaultAssignments", defaults).put("hasTrample", trample).put("hasDeathtouch", deathtouch);
            d.getJSONObject("context").put("phase", "COMBAT").put("sourceId", "f" + attackerView.getId()).put("sourceName", name);
            JSONObject chosen = ask(d, new java.util.HashMap<>()).optJSONObject("assignments");
            Map<forge.game.card.CardView, Integer> out = new java.util.HashMap<>(); // HashMap: Forge keys the defender as null
            int total = 0; boolean ok = chosen != null;
            if (chosen != null) for (String id : keys(chosen)) {
                int n = chosen.optInt(id, -1);
                if (n < 0) { ok = false; break; }
                if (blockers.containsKey(id)) { out.put(blockers.get(id), n); total += n; }
                else if (id.equals(defenderId)) { if (n > 0) out.put(null, n); total += n; }
                else if (n != 0) { ok = false; break; } // an unknown id with 0 (e.g. a stale editor entry) is harmless
            }
            String why = !ok ? "unknown target in " + chosen : total != damage ? "the split adds up to " + total + ", not " + damage : null;
            if (why == null && out.getOrDefault(null, 0) > 0) // trample: the player gets damage only once every blocker has lethal
                for (String id : blockers.keySet())
                    if (out.getOrDefault(blockers.get(id), 0) < lethalOf.get(id)) { why = "damage can reach the player only after each blocker has lethal damage (" + lethalOf.get(id) + " for " + blockers.get(id).getName() + ")"; break; }
            if (why == null) return out;
            error("That damage split can't be used: " + why + ". Try again.");
        }
    }

    // ---------------------------------------------------------------- test hooks (headless proof only)

    private volatile String startBoardForTest;
    // Snapshot permissions while building a hand. A queued table may outlive a temporary reveal.
    interface HandProbe { void capture(String seat, Player viewer, String ownerId, Player holder, JSONArray ids); }
    volatile HandProbe handProbeForTest;
    JSONObject stateForTest(Player viewer) throws Exception { return state(gameForTest(), viewer); }

    /**
     * Test-only: the board to start from, as a Forge GameState script. Applied by Forge's own puzzle-mode start hook
     * (HostedMatch.setStartGameHook), on Forge's game thread, before the first turn.
     */
    public void setStartBoardForTest(String script) { startBoardForTest = script; }

    /**
     * Arcana's tutorial lessons (owner, Nov 10: "update the tutorial to work with the current version"): the lesson's
     * board, applied the same way, and the opening hand is kept for you (the board already chose your hand).
     */
    public void setPracticeBoard(String script) { startBoardForTest = script; practiceBoard = script != null; }
    private volatile boolean practiceBoard;

    private void applyStartBoard(HostedMatch m) {
        String script = startBoardForTest;
        if (script == null) return;
        class Setup extends forge.game.GameState { void run(Game g) { applyGameOnThread(g); } }
        m.setStartGameHook(() -> {
            Setup gs = new Setup();
            gs.parse(java.util.Arrays.asList(script.split("\n")));
            try { gs.run(m.getGame()); }
            catch (Throwable t) { System.err.println("start board failed: " + describe(t)); t.printStackTrace(); throw t; }
        });
    }

    /** Test-only: Forge's in-game GUI for this game, to call prompt shapes directly. */
    public IGuiGame guiForTest() { return guiGame(); }
    public List<Object> playerViewsForTest() { List<Object> l = new ArrayList<>(); for (Player p : match.getGame().getPlayers()) l.add(p.getView()); return l; }

    /** Test-only: Forge view of a battlefield card by Arcana id. */
    public forge.game.card.CardView viewForTest(String cardId) {
        for (Card c : match.getGame().getCardsIn(ZoneType.Battlefield)) if (cardId(c).equals(cardId)) return c.getView();
        return null;
    }

    private boolean askYesNo(String prompt, String yes, String no) throws Exception {
        String[] said = twoWay(prompt == null ? "" : prompt, yes == null ? "Yes" : yes, no == null ? "No" : no);
        JSONObject d = decisionBase("YesNoDecision", said[0]).put("yesText", said[1]).put("noText", said[2]);
        return ask(d, new java.util.HashMap<>()).optBoolean("choice");
    }

    /** The spell or ability you last chose to cast or activate (for its X). */
    private volatile SpellAbility castingNow;

    /**
     * Owner, Nov 10: "When it asks you to pick for x, I'd like it to limit to how much mana you can produce." For the X of
     * the spell or ability you're casting, the largest X is what your untapped sources and pool can pay after the rest of
     * the cost. Other numbers (and X paid some other way than mana) keep Forge's limit.
     */
    private int capX(String prompt, int min, int max) {
        try {
            SpellAbility sa = castingNow;
            if (sa == null || prompt == null || sa.getHostCard() == null || !prompt.contains(sa.getHostCard().getName())) return max;
            if (sa.getPayCosts() == null || sa.getPayCosts().getCostMana() == null) return max;
            forge.card.mana.ManaCost cost = sa.getPayCosts().getTotalMana();
            int xs = cost.countX();
            if (xs <= 0) return max;
            Player p = sa.getActivatingPlayer() != null ? sa.getActivatingPlayer() : humanController().getPlayer();
            // Owner, Nov 10: "Can it be configured for all available mana sources?" Forge's own payment check decides each
            // X (every source it can use: lands, rocks, creatures, Treasures and other sacrifice-for-mana, the pool, cost
            // reductions, commander tax); the largest payable X is found by halving the range.
            int estimate = forge.ai.ComputerUtilMana.getAvailableManaEstimate(p, true);
            int hi = Math.min(max, Math.max(min, (estimate + 20) / xs)), lo = min;
            Integer before = sa.getXManaCostPaid();
            try {
                if (!payableWithX(sa, p, lo)) lo = min; // even the smallest X: leave it to Forge
                else while (lo < hi) { int mid = (lo + hi + 1) / 2; if (payableWithX(sa, p, mid)) lo = mid; else hi = mid - 1; }
            } finally { sa.setXManaCostPaid(before); }
            // Paid without mana, which Forge's check doesn't count: each untapped creature (convoke) or artifact
            // (improvise) pays one, and delve exiles graveyard cards for generic mana.
            Card host = sa.getHostCard();
            int extra = 0;
            boolean convoke = host.hasKeyword(forge.game.keyword.Keyword.CONVOKE), improvise = host.hasKeyword(forge.game.keyword.Keyword.IMPROVISE);
            for (Card c : p.getCardsIn(ZoneType.Battlefield)) {
                if (c.isTapped()) continue;
                if ((convoke && c.isCreature()) || (improvise && c.isArtifact() && !c.isCreature())) extra++;
            }
            if (host.hasKeyword(forge.game.keyword.Keyword.DELVE)) extra += p.getCardsIn(ZoneType.Graveyard).size();
            return Math.min(max, Math.max(min, lo + extra / xs));
        } catch (RuntimeException e) {
            return max;
        }
    }

    /**
     * Owner, Dec 26 (Hatchery Sliver: "Choose Amount for Replicate: {1}{G}", 0 to 2,147,483,647, then "Not enough mana"
     * and the whole spell cancelled): how many times this additional cost can be paid on top of the spell, by the same
     * check that decides whether a spell can be cast. For costs without mana, or X, Forge's own limit stays.
     */
    private int mostPayable(PlayerControllerHuman who, SpellAbility sa, forge.game.cost.Cost extra, int max) {
        try {
            if (max <= 0 || extra == null || !extra.hasManaCost() || sa.getPayCosts() == null) return max;
            forge.card.mana.ManaCost mana = extra.getTotalMana();
            if (mana == null || mana.countX() > 0 || mana.getCMC() <= 0) return max;
            Player p = who.getPlayer();
            if (asksWhilePricing(sa) || !payableWith(who, sa, p, extra, 0)) {
                // Convoke, improvise and the like can't be priced without asking: a generous count instead
                int helpers = 20 + forge.ai.ComputerUtilMana.getAvailableManaEstimate(p, true) + p.getManaPool().totalMana()
                        + p.getCardsIn(ZoneType.Battlefield).size() + p.getCardsIn(ZoneType.Graveyard).size();
                return Math.min(max, Math.max(1, helpers / mana.getCMC()));
            }
            int lo = 0, hi = 1;
            while (hi <= max && hi <= 1024 && payableWith(who, sa, p, extra, hi)) { lo = hi; hi *= 2; }
            hi = Math.min(hi - 1, max);
            while (lo < hi) { int mid = (lo + hi + 1) / 2; if (payableWith(who, sa, p, extra, mid)) lo = mid; else hi = mid - 1; }
            if (lo < max) diag("Additional cost " + extra.toSimpleString() + " for " + sa.getHostCard().getName() + ": your mana pays for " + lo, "");
            return lo;
        } catch (RuntimeException e) { return max; } // could not check: ask as Forge does
    }

    private static boolean payableWith(PlayerControllerHuman who, SpellAbility sa, Player p, forge.game.cost.Cost extra, int times) {
        forge.game.cost.Cost cost = sa.getPayCosts().copy();
        for (int i = 0; i < times; i++) cost.add(extra);
        SpellAbility priced = sa.copyWithDefinedCost(cost);
        priced.setActivatingPlayer(p);
        Input before = who.getInputQueue().getInput();
        PRICING.set(true);
        try { return forge.ai.ComputerUtilMana.canPayManaCost(priced, p, 0, false) || payableWithPhyrexianLife(priced, p); }
        catch (AskedWhilePricing asked) {
            Input stale = who.getInputQueue().getInput();
            if (stale != null && stale != before) who.getInputQueue().removeInput(stale);
            return times <= 1; // Forge would ask while paying: let it, once
        } finally { PRICING.set(false); }
    }

    private boolean payableWithX(SpellAbility sa, Player p, int x) {
        sa.setXManaCostPaid(x);
        PRICING.set(true);
        try { return forge.ai.ComputerUtilMana.canPayManaCost(sa, p, 0, false); }
        catch (AskedWhilePricing asked) { return true; } // Forge would ask while paying: let it
        finally { PRICING.set(false); }
    }

    private int askNumber(String prompt, int min, int max) throws Exception {
        if (min >= max) return min;
        JSONObject d = decisionBase("ChooseNumberDecision", prompt).put("minValue", min).put("maxValue", max);
        int n = Math.max(min, Math.min(max, ask(d, new java.util.HashMap<>()).optInt("number", min)));
        diag("Chose " + n + " (" + min + " to " + max + "): " + prompt, "");
        return n;
    }

    /** Forge's synchronous questions (called on Forge's game thread). Returns NOT_HANDLED when the name isn't a question. */
    private static final Object NOT_HANDLED = new Object();

    private Object question(String name, Object[] a) throws Exception {
        switch (name) {
            case "confirm": {
                List<?> opts = a.length > 3 && a[3] instanceof List<?> l && l.size() > 1 ? l : null;
                return askYesNo((String) a[1], opts == null ? "Yes" : String.valueOf(opts.get(0)), opts == null ? "No" : String.valueOf(opts.get(1)));
            }
            case "showConfirmDialog":
                return askYesNo((String) a[0], a.length >= 4 ? (String) a[2] : "Yes", a.length >= 4 ? (String) a[3] : "No");
            case "getChoices": return choose((String) a[0], (Integer) a[1], (Integer) a[2], (List<?>) a[3]);
            case "one": { List<?> r = choose((String) a[0], 1, 1, (List<?>) a[1]); return r.isEmpty() ? null : r.get(0); }
            case "oneOrNone": { List<?> r = choose((String) a[0], 0, 1, (List<?>) a[1]); return r.isEmpty() ? null : r.get(0); }
            case "many": {
                boolean range = a.length > 4 && a[2] instanceof Integer && a[3] instanceof Integer;
                int min = (Integer) a[2], max = range ? (Integer) a[3] : min;
                return choose((String) a[0], min, max, (List<?>) a[range ? 4 : 3]);
            }
            case "chooseSingleEntityForEffect": {
                List<?> r = choose((String) a[0], Boolean.TRUE.equals(a[3]) ? 0 : 1, 1, (List<?>) a[1]);
                return r.isEmpty() ? null : r.get(0);
            }
            case "chooseEntitiesForEffect": return choose((String) a[0], (Integer) a[2], (Integer) a[3], (List<?>) a[1]);
            case "getInteger": return askNumber((String) a[0], (Integer) a[1], capX((String) a[0], (Integer) a[1], (Integer) a[2]));
            case "showOptionDialog": { // (message, title, icon, options, default) → chosen index (from Goose's PR #19)
                List<?> opts = a.length > 3 && a[3] instanceof List<?> l ? l : new ArrayList<>();
                if (opts.size() < 2) return a.length > 4 ? a[4] : 0;
                JSONObject d = decisionBase("ChooseOptionDecision", String.valueOf(a[0]));
                JSONArray options = new JSONArray(); for (Object o : opts) options.put(String.valueOf(o));
                d.put("options", options).put("canCancel", false);
                int i = ask(d, new java.util.HashMap<>()).optInt("optionIndex", -1);
                return i >= 0 && i < opts.size() ? i : (a.length > 4 ? a[4] : 0);
            }
            case "showInputDialog": { // (message, title, icon, initial, options...) → with options, a real choice
                List<?> opts = a.length > 4 && a[4] instanceof List<?> l ? l : new ArrayList<>();
                if (opts.isEmpty()) { notice("gui-free-text", "Forge asked for typed text (" + a[0] + "); Arcana can't show that yet, so its suggested text was used."); return a.length > 3 ? a[3] : null; }
                JSONObject d = decisionBase("ChooseOptionDecision", String.valueOf(a[0]));
                JSONArray options = new JSONArray(); for (Object o : opts) options.put(String.valueOf(o));
                d.put("options", options).put("canCancel", false);
                int i = ask(d, new java.util.HashMap<>()).optInt("optionIndex", -1);
                return String.valueOf(opts.get(i >= 0 && i < opts.size() ? i : 0));
            }
            case "assignGenericAmount": return assignGenericAmount((forge.game.card.CardView) a[0], (Map<?, ?>) a[1], (Integer) a[2], (Boolean) a[3], (String) a[4]);
            case "assignCombatDamage": return assignCombatDamage((forge.game.card.CardView) a[0], (List<?>) a[1], (Integer) a[2], a[3], (Boolean) a[4]);
            case "order": {
                // (title, top, source, card) | (title, top, remMin, remMax, source, dest, card, sideboard[, remember])
                boolean full = a.length >= 8;
                List<?> source = (List<?>) (full ? a[4] : a[2]);
                int remMin = full ? (Integer) a[2] : 0, remMax = full ? (Integer) a[3] : 0;
                List<Object> result = new ArrayList<>(order((String) a[0], source, full ? (List<?>) a[5] : null, remMin, remMax));
                return a.length >= 9 ? new IGuiGame.OrderResult<>(result, false) : result;
            }
            default: return NOT_HANDLED;
        }
    }

    // ---------------------------------------------------------------- Forge inputs that are decisions

    /** Turns the live Forge input into an Arcana decision. Returns false if the input isn't a decision type. */
    private boolean decisionForInput(Input input, PlayerControllerHuman you, Game game) throws Exception {
        String kind = inputClassName(input);
        if (kind.equals("InputSelectTargets")) {
            SpellAbility sa = (SpellAbility) field(input, "sa");
            forge.game.spellability.TargetRestrictions tgt = (forge.game.spellability.TargetRestrictions) field(input, "tgt");
            Map<String, Object> objects = new LinkedHashMap<>();
            JSONArray legal = new JSONArray();
            for (Player p : game.getPlayers()) if (sa.canTarget(p)) { objects.put(playerId(p), p); legal.put(playerId(p)); }
            // Dec 6: a 10,000-card library made every targeting prompt test each library card; skip libraries unless
            // the spell can target there
            boolean libraries = tgt == null || tgt.getZone() == null || tgt.getZone().contains(ZoneType.Library);
            for (Card c : game.getCardsInGame()) {
                if (!libraries && c.isInZone(ZoneType.Library)) continue;
                if (sa.canTarget(c)) { objects.put(cardId(c), c); legal.put(cardId(c)); }
            }
            int min = tgt == null ? 1 : tgt.getMinTargets(sa.getHostCard(), sa), max = tgt == null ? 1 : tgt.getMaxTargets(sa.getHostCard(), sa);
            // which part: its own targeting prompt says best what this target is for ("any target (2 damage)")
            int[] at = partIndex(sa);
            Object ui = tgt == null ? null : field(tgt, "uiPrompt");
            String part = at == null ? null : "Part " + (at[0] + 1) + " of " + at[1] + ": "
                    + (ui != null && !String.valueOf(ui).trim().isEmpty() ? String.valueOf(ui).trim() : partText(sa));
            JSONObject d = decisionBase("ChooseTargetsDecision", "Choose targets for " + sa.getHostCard().getName() + (part == null ? "" : " · " + part), sa)
                    .put("targetRequirements", new JSONArray().put(new JSONObject().put("index", 0)
                            .put("description", tgt == null || field(tgt, "uiPrompt") == null ? "target" : String.valueOf(field(tgt, "uiPrompt"))).put("minTargets", min).put("maxTargets", max)))
                    .put("legalTargets", new JSONObject().put("0", legal)).put("canCancel", true);
            d.getJSONObject("context").put("phase", "CASTING").put("sourceId", cardId(sa.getHostCard())).put("sourceName", sa.getHostCard().getName());
            openForInput(d, objects, r -> {
                JSONObject sel = r.optJSONObject("selectedTargets");
                JSONArray ids = sel == null ? null : sel.optJSONArray("0");
                if (ids == null || ids.length() == 0) { cancel(you); return; }
                for (int i = 0; i < ids.length(); i++) {
                    Object o = objects.get(ids.optString(i));
                    if (o instanceof Card c) input.selectCard(c, null, null);
                    else if (o instanceof Player p) input.selectPlayer(p, null);
                }
                input.selectButtonOK(); // same input; ignored by Forge if picking already finished it
            });
            return true;
        }
        if (input instanceof forge.player.HumanCostDecision.InputSelectCardToRemoveCounter rc) { askRemoveCounter(rc, you); return true; }
        if (kind.equals("InputSelectEntitiesFromList") || kind.equals("InputSelectCardsFromList")) {
            Object choices = field(input, "validChoices");
            int min = field(input, "min") instanceof Integer n ? n : 0, max = field(input, "max") instanceof Integer n ? n : 1;
            Map<String, Object> objects = new LinkedHashMap<>();
            JSONArray options = new JSONArray(); JSONObject info = new JSONObject();
            if (choices instanceof Iterable<?> it) for (Object o : it) { String id = idOf(o); if (id != null) { objects.put(id, o); options.put(id); info.put(id, cardInfo(o)); } }
            String prompt = field(input, "message") instanceof String m ? m : "Choose";
            if (prompt.contains("%d")) prompt = prompt.replace("%d", String.valueOf(min == max ? min : max)); // Forge formats it on display
            // owner, Dec 28: Ultron's token copy looks like the card it copies, but returning it loses it
            if (prompt.startsWith("Return ") && prompt.toLowerCase(java.util.Locale.ROOT).contains(" to hand")
                    && objects.values().stream().anyMatch(o -> o instanceof Card c && c.isToken())) prompt += " \u00b7 A token won't reach your hand: it leaves the game.";
            JSONObject d = decisionBase("SelectCardsDecision", prompt).put("options", options)
                    .put("minSelections", Math.min(min, options.length())).put("maxSelections", Math.min(max, options.length())).put("cardInfo", info);
            boolean cancellable = Boolean.TRUE.equals(field(input, "allowCancel"));
            if (cancellable) d.put("canCancel", true);
            openForInput(d, objects, r -> {
                if (cancellable && r.optString("type").equals("CancelDecisionResponse")) { cancel(you); return; }
                JSONArray ids = r.optJSONArray("selectedCards");
                if (ids != null) for (int i = 0; i < ids.length(); i++) {
                    Object o = objects.get(ids.optString(i));
                    if (o instanceof Card c) input.selectCard(c, null, null);
                    else if (o instanceof Player p) input.selectPlayer(p, null);
                }
                input.selectButtonOK(); // same input; ignored by Forge if picking already finished it
            });
            return true;
        }
        if (kind.equals("InputSelectCardsForConvokeOrImprovise")) {
            Object choices = field(input, "availableCards");
            Integer cap = field(input, "maxSelectable") instanceof Integer n ? n : null;
            Map<String, Object> objects = new LinkedHashMap<>();
            JSONArray options = new JSONArray(); JSONObject info = new JSONObject();
            if (choices instanceof Iterable<?> it) for (Object o : it) if (o instanceof Card c) { String id = cardId(c); objects.put(id, c); options.put(id); info.put(id, cardInfo(c)); }
            String what = field(input, "description") instanceof String w && !w.trim().isEmpty() ? w : "Convoke";
            JSONObject d = decisionBase("SelectCardsDecision", what + ": choose what to tap to help pay (none: pay with mana)").put("options", options)
                    .put("minSelections", 0).put("maxSelections", cap == null ? options.length() : Math.min(cap, options.length())).put("cardInfo", info);
            openForInput(d, objects, r -> {
                JSONArray ids = r.optJSONArray("selectedCards");
                if (ids != null) for (int i = 0; i < ids.length(); i++) if (objects.get(ids.optString(i)) instanceof Card c) input.selectCard(c, null, null);
                input.selectButtonOK();
            });
            return true;
        }
        if (kind.equals("InputConfirm")) {
            String prompt = field(input, "message") instanceof String m ? m : "Confirm";
            // Forge's own answer names ("Library" / "Graveyard", "Top" / "Bottom"); they were read from a field that
            // doesn't exist, so every such question showed Yes / No (owner, Nov 10).
            String yes = field(input, "yesButtonText") instanceof String y && !y.trim().isEmpty() ? y : "Yes";
            String no = field(input, "noButtonText") instanceof String n && !n.trim().isEmpty() ? n : "No";
            String[] said = twoWay(prompt, yes, no); prompt = said[0]; yes = said[1]; no = said[2];
            // CR 903.9a: Forge's prompt is the rule's full text; say it the way a player would (owner, Nov 8)
            java.util.regex.Matcher cz = java.util.regex.Pattern.compile("^(.+?): If a commander is in a graveyard or in exile").matcher(prompt);
            if (cz.find()) { prompt = "Return " + cz.group(1) + " to the command zone?"; yes = "Command zone"; no = "Leave it"; }
            JSONObject d = decisionBase("YesNoDecision", prompt).put("yesText", yes).put("noText", no);
            // "Use triggered ability of Burgeoning?": Forge's own "always yes" for this card's trigger. Arcana's button
            // only remembered the exact prompt for the current turn, and the prompt names the land that triggered it,
            // so it never matched again (owner, Nov 11: Burgeoning asked on every opponent's land, on several cards).
            String always = field(input, "sa") instanceof forge.game.trigger.WrappedAbility w && w.getTrigger() != null
                    ? w.yieldKey() : null;
            if (always != null) {
                d.put("alwaysAvailable", true);
                Card host = ((forge.game.trigger.WrappedAbility) field(input, "sa")).getHostCard();
                if (host != null) d.getJSONObject("context").put("sourceId", cardId(host)).put("sourceName", host.getName());
            }
            openForInput(d, new java.util.HashMap<>(), r -> {
                // Remembered here, not in Forge's yield store: that store keys by its tier settings (and can persist
                // across games), so a plain "accept" there was never read back (scenario N, Nov 11).
                if (always != null && r.optBoolean("always")) {
                    Card h = ((forge.game.trigger.WrappedAbility) field(input, "sa")).getHostCard();
                    String who = h != null ? h.getName() : "a card";
                    if (r.optBoolean("choice")) { alwaysAccept.add(always); alwaysDecline.remove(always); alwaysNames.put(always, who + " (always yes)"); }
                    else { alwaysDecline.add(always); alwaysAccept.remove(always); alwaysNames.put(always, who + " (always no)"); }
                }
                if (r.optBoolean("choice")) ok(you); else cancel(you);
            });
            return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- combat (Argentum DeclareAttackers / DeclareBlockers)

    private JSONObject attackAction(Input input, Player me) throws Exception {
        forge.game.combat.Combat combat = (forge.game.combat.Combat) field(input, "combat");
        JSONArray valid = new JSONArray(), generic = new JSONArray();
        JSONObject byAttacker = new JSONObject();
        for (forge.game.GameEntity d : combat.getDefenders()) generic.put(idOf(d) != null ? idOf(d) : cardId((Card) d));
        for (Card c : me.getCreaturesInPlay()) {
            JSONArray targets = new JSONArray();
            for (forge.game.GameEntity d : combat.getDefenders()) if (forge.game.combat.CombatUtil.canAttack(c, d)) targets.put(d instanceof Card dc ? cardId(dc) : idOf(d));
            if (targets.length() > 0) { valid.put(cardId(c)); byAttacker.put(cardId(c), targets); }
        }
        // Creatures that must attack ("attacks each combat if able", goad): Forge rejects any declaration without them
        // (owner, Nov 9 23:22: "Pass to my turn" declared no attack and Forge said "Attack declaration invalid" forever).
        JSONArray mandatory = new JSONArray();
        try {
            forge.game.combat.AttackConstraints constraints = new forge.game.combat.AttackConstraints(combat);
            Map<Card, forge.game.GameEntity> legal = constraints.getLegalAttackers().getLeft();
            for (Map.Entry<Card, forge.game.combat.AttackRequirement> r : constraints.getRequirements().entrySet()) {
                if (r.getValue() != null && r.getValue().hasRequirement() && legal.containsKey(r.getKey()) && byAttacker.has(cardId(r.getKey())))
                    mandatory.put(cardId(r.getKey()));
            }
        } catch (RuntimeException ignored) { } // the declaration board still works; Forge reports a bad declaration
        return action("DeclareAttackers", "Declare attackers", new JSONObject().put("type", "DeclareAttackers").put("playerId", this.me).put("attackers", new JSONObject()))
                .put("validAttackers", valid).put("mandatoryAttackers", mandatory).put("attackTargetsByAttacker", byAttacker).put("validAttackTargets", generic);
    }

    private JSONObject blockAction(Input input, Player me) throws Exception {
        forge.game.combat.Combat combat = (forge.game.combat.Combat) field(input, "combat");
        JSONArray valid = new JSONArray();
        JSONObject maxBlocks = new JSONObject();
        // Arcana truncates the chosen attackers to this count before submitting the block.
        // Mirror CombatUtil.canBlockMoreCreatures. Forge still validates the entire declaration.
        int attackers = combat.getAttackers().size();
        for (Card c : me.getCreaturesInPlay()) {
            if (!forge.game.combat.CombatUtil.canBlock(c, combat)) continue;
            String id = cardId(c);
            valid.put(id);
            maxBlocks.put(id, c.canBlockAny() ? attackers : Math.min(attackers, 1 + c.canBlockAdditional()));
        }
        return action("DeclareBlockers", "Declare blockers", new JSONObject().put("type", "DeclareBlockers").put("playerId", this.me).put("blockers", new JSONObject()))
                .put("validBlockers", valid).put("blockerMaxBlockCounts", maxBlocks).put("mandatoryBlockerAssignments", new JSONObject());
    }

    private void declareCombat(PlayerControllerHuman you, JSONObject action) throws Exception {
        Input input = you.getInputQueue().getActualInput(you);
        forge.game.combat.Combat combat = input == null ? null : (forge.game.combat.Combat) field(input, "combat");
        Game game = match.getGame();
        if (combat == null) { reject("It's not time to declare that."); scheduleEmit(); return; }
        Map<String, Object> entities = new LinkedHashMap<>();
        for (Player p : game.getPlayers()) entities.put(playerId(p), p);
        for (Card c : game.getCardsIn(ZoneType.Battlefield)) entities.put(cardId(c), c);
        // Each declaration replaces the last: Forge keeps a rejected declaration's creatures in its combat, so a block it
        // refused (Szarekh needs more blockers) stayed and every later try, even "no blocks", failed again (soak 213).
        Player mine = you.getPlayer();
        if (action.optString("type").equals("DeclareAttackers")) {
            for (Card c : new ArrayList<>(combat.getAttackers())) if (c.getController() == mine) combat.removeFromCombat(c);
        } else {
            for (Card c : new ArrayList<>(combat.getAllBlockers())) if (c.getController() == mine) combat.undoBlockingAssignment(c);
        }
        if (action.optString("type").equals("DeclareAttackers")) {
            JSONObject attackers = action.optJSONObject("attackers");
            if (attackers != null) for (String a : devCanonical(keys(attackers), entities))
                if (entities.get(a) instanceof Card c && entities.get(attackers.getString(a)) instanceof forge.game.GameEntity d) combat.addAttacker(c, d);
        } else {
            JSONObject blockers = action.optJSONObject("blockers");
            if (blockers != null) for (String b : devCanonical(keys(blockers), entities)) {
                JSONArray list = blockers.getJSONArray(b);
                for (int i = 0; i < list.length(); i++)
                    if (entities.get(b) instanceof Card blocker && entities.get(list.getString(i)) instanceof Card attacker) combat.addBlocker(attacker, blocker);
            }
        }
        ok(you);
        scheduleEmit(); // if Forge rejected the declaration (rules), the input stays and is offered again
    }

    // ---------------------------------------------------------------- Forge GUI stand-ins

    /** Forge's in-game GUI. Prompts and input changes trigger a state update; questions get a logged default. */
    /**
     * Token stacks (engine patch, when present): what Forge asks the screen (skip this phase? which buttons?) reads the
     * board as shown, each stack as its face; rules it calls into still see every card.
     */
    private static java.lang.reflect.InvocationHandler shownBoard(java.lang.reflect.InvocationHandler h) {
        return (proxy, m, args) -> {
            final Throwable[] failed = new Throwable[1];
            final Object out = forge.game.ChimeraStacks.view(() -> {
                try {
                    return h.invoke(proxy, m, args);
                } catch (Throwable t) {
                    failed[0] = t;
                    return null;
                }
            });
            if (failed[0] != null) throw failed[0];
            return out;
        };
    }

    private IGuiGame guiGame() {
        Object[] gameView = new Object[1];
        return (IGuiGame) Proxy.newProxyInstance(IGuiGame.class.getClassLoader(), new Class<?>[]{IGuiGame.class}, shownBoard((proxy, m, args) -> {
            String name = m.getName();
            switch (name) {
                case "setGameView": gameView[0] = args[0]; return null;
                case "getGameView": return gameView[0];
                case "showPromptMessage": case "updateButtons": case "finishGame": case "afterGameEnd": scheduleEmit(); return null;
                // Forge's messages to the player (e.g. why a block or attack was rejected): show them, don't drop them.
                case "message": case "showErrorDialog":
                    if (args != null && args.length > 0 && args[0] != null) {
                        PlayerControllerHuman y = humanController();
                        String kind = y == null ? "" : inputClassName(y.getInputQueue().getActualInput(y));
                        // while you're declaring attackers or blockers, Forge's message is why your declaration was refused
                        if (kind.equals("InputBlock") || kind.equals("InputAttack")) reject(String.valueOf(args[0]));
                        else if (name.equals("message")) note(String.valueOf(args[0])); // e.g. "Offline AI picked Bear": news, not a problem
                        else error(String.valueOf(args[0]));
                    }
                    scheduleEmit(); return null;
                // Owner, Dec 20 (look at / reveal: Peek, Gitaxian Probe, a tutor's "reveal it"...): Forge shows this
                // player cards with a message that needs no answer. It was dropped; now it goes to this view only.
                case "reveal": revealed(args); return null;
                case "isUiSetToSkipPhase": return skipPhase(args[0], (PhaseType) args[1]);
                case "canPickStackTargets": return false; // a capability query, not a question: Forge then lists stack targets
                case "getAbilityToPlay": { // Forge asks which of the card's abilities: the one the player chose
                    List<?> views = (List<?>) args[1];
                    for (Object v : views) if (v instanceof forge.game.spellability.SpellAbilityView sv && sv.getId() == chosenAbilityId) return v;
                    return views.isEmpty() ? null : views.get(0);
                }
                case "awaitInput":
                    if (PRICING.get()) throw new AskedWhilePricing(); // a question during a cost check: see affordable()
                    if (current != null && current.stopping) return null; // shut down: nothing to wait for (owner, Nov 21)
                    awaitOnGameThread((CountDownLatch) args[0]); return null; // Forge's "wait for the player
                case "isNetGame": case "isGamePaused": case "isSelecting": case "isLibgdxPort": return false;
                case "equals": return proxy == args[0];
                case "hashCode": return System.identityHashCode(proxy);
                case "toString": return "ArcanaForgeGui";
                default: break;
            }
            if (m.getReturnType() == void.class) {
                // Owner, Dec 20: a reveal was dropped here unnoticed (Peek showed nothing). A message that carries cards
                // and isn't a screen refresh is something Arcana should show: say so, and make the soak test fail on it.
                if (!DISPLAY_ONLY.contains(name) && carriesCards(args)) {
                    notice("gui-" + name, "Forge showed you something Arcana can't display yet (" + name + ").");
                    defaultedPrompts.add("dropped " + name);
                }
                return null;
            }
            if (PRICING.get()) throw new AskedWhilePricing();
            Object asked = question(name, args == null ? new Object[0] : args);
            if (asked != NOT_HANDLED) return asked;
            notice("gui-" + name, "Forge asked something Arcana can't show yet (" + name + "); Forge's default was used.");
            return defaultAnswer(m, args);
        }));
    }

    /**
     * Forge's no-answer screen calls that only refresh or highlight what the board already shows (Arcana redraws from the
     * state it sends). Anything else that carries cards is information for the player: see guiGame().
     */
    static final java.util.Set<String> DISPLAY_ONLY = java.util.Collections.unmodifiableSet(new java.util.HashSet<>(java.util.Arrays.asList(
            "setCard", "updateCard", "updateCards", "updateCardsNetSafe", "refreshCardDetails", "refreshField", "setPanelSelection",
            "setSelection", "showAffectedCards", "hideAffectedCards", "showRevealedCards", "hideRevealedCards", "updateZones",
            "updateStack", "notifyStackAddition", "notifyStackRemoval", "showCombat", "openZones", "showFlipOntoBattlefield",
            "endFlipOntoBattlefield", "handleLandPlayed", "updateDependencies", "onSnapshotRestored", "applyDelta",
            "handleGameEvent", "handleGameEvents", "updatePhase", "updateTurn", "updateLives", "updateManaPool", "updateShards",
            "updatePlayerControl", "setCurrentPlayer", "setGameView", "showManaPool", "hideManaPool")));

    /** Whether a call's arguments include cards (a card, or a list/collection/map of them). */
    static boolean carriesCards(Object[] args) {
        if (args == null) return false;
        for (Object a : args) {
            if (a instanceof forge.game.card.CardView) return true;
            Iterable<?> it = a instanceof java.util.Map<?, ?> map ? map.values() : a instanceof Iterable<?> i ? i : null;
            if (it != null) for (Object o : it) { if (o instanceof forge.game.card.CardView) return true; break; }
        }
        return false;
    }

    private Object lastRevealSource;
    private final java.util.Set<String> lastRevealIds = new java.util.HashSet<>();

    /** Every reveal sent to the app, for tests: "message: card, card". */
    public final List<String> revealsForTest = java.util.Collections.synchronizedList(new ArrayList<>());

    /**
     * Forge's reveal(message, items) for this view's player: {"type":"chimeraRevealCards","title":..,"cards":[card..]}.
     * Forge shows the cards to this player while it runs (tempShowCards), so their faces go out; anything that isn't a card
     * (a word, a number) goes in "items". Nothing is waited on: the game goes on and Arcana shows the cards in a window.
     */
    private void revealed(Object[] args) {
        try {
            String title = args.length > 0 && args[0] != null ? String.valueOf(args[0]).trim() : "Revealed";
            List<?> items = args.length > 1 && args[1] instanceof List<?> l ? l : java.util.Collections.emptyList();
            Game game = match == null ? null : match.getGame();
            title = revealTitle(title, game);
            JSONArray cards = new JSONArray(), other = new JSONArray();
            List<String> names = new ArrayList<>();
            for (Object o : items) {
                Card c = o instanceof forge.game.card.CardView v && game != null ? game.findById(v.getId()) : o instanceof Card k ? k : null;
                if (c != null) {
                    cards.put(card(c, c.getZone() == null ? null : c.getZone().getZoneType()));
                    names.add(c.isFaceDown() ? "a face-down card" : c.getName());
                } else if (o != null) {
                    other.put(String.valueOf(o)); names.add(String.valueOf(o));
                }
            }
            // Owner, Dec 21: Cultivate showed the Mountains from the library, then again on their way to the hand. One window per
            // spell: cards this same resolving spell or ability already showed are not shown twice.
            Object resolving = null;
            try { resolving = game == null ? null : game.getStack().getResolvingAbility(); } catch (RuntimeException ignored) { }
            java.util.Set<String> ids = new java.util.HashSet<>();
            for (int i = 0; i < cards.length(); i++) ids.add(cards.getJSONObject(i).optString("id"));
            if (resolving == null || resolving != lastRevealSource) { lastRevealSource = resolving; lastRevealIds.clear(); }
            else if (!ids.isEmpty() && other.length() == 0 && lastRevealIds.containsAll(ids)) return;
            lastRevealIds.addAll(ids);
            revealsForTest.add(title + ": " + String.join(", ", names));
            if (System.getenv("CHIMERA_REVEAL_LOG") != null) { StringBuilder st = new StringBuilder(); for (StackTraceElement e : new Throwable().getStackTrace()) { String k = e.getClassName(); if (k.startsWith("forge.game") && !k.contains("PlayerController")) { st.append(k.substring(k.lastIndexOf('.') + 1)).append(':').append(e.getLineNumber()).append(' '); if (st.length() > 160) break; } } System.out.println("REVEALLOG " + title + " :: " + names + " :: " + st); }
            sink.accept(new JSONObject().put("type", "chimeraRevealCards").put("title", title).put("cards", cards).put("items", other));
        } catch (Exception e) {
            error("Forge showed you some cards but Arcana couldn't display them: " + describe(e));
        }
    }

    /**
     * Owner, Dec 21 ("odd descriptions"): Forge's generic "Looking at cards in AI · Bello's library" (also
     * "Gamble - Looking at cards in your library") says neither what showed the cards nor that they were revealed.
     * Becomes "AI · Bello's library · Cultivate" (shown as "Revealed · AI · Bello's library · Cultivate"): the zone Forge
     * named, then the spell or ability doing it.
     */
    static String revealTitle(String title, Game game) {
        final String look = "Looking at cards in ";
        int at = title.indexOf(look);
        if (at < 0) return title;
        String where = title.substring(at + look.length()).trim(), source = title.substring(0, at).trim();
        if (source.endsWith("-")) source = source.substring(0, source.length() - 1).trim();
        if (source.isEmpty() && game != null) {
            try {
                SpellAbility sa = game.getStack().getResolvingAbility();
                Card host = sa == null ? null : sa.getHostCard();
                if (host != null && !host.isFaceDown()) source = host.getName();
            } catch (RuntimeException ignored) { }
        }
        if (where.isEmpty()) where = "Hidden zone";
        else if (where.startsWith("your ")) where = "Your " + where.substring(5);
        return where + (source.isEmpty() ? "" : " \u00b7 " + source); // the app titles it "Revealed · ..."
    }

    /** Stop only where Arcana normally stops: main phases and combat declarations. */
    /** Something you could do right now besides mana: an instant, a flash card or an ability you can afford. */
    private boolean canActNow(Player me) {
        try {
            for (Card c : playSources(me))
                    for (SpellAbility sa : c.getAllPossibleAbilities(me, true))
                        if (!sa.isManaAbility() && !sa.isLandAbility() && affordable(sa, me) && hasLegalTargets(sa)) return true;
        } catch (RuntimeException ignored) { } // a rules edge case shouldn't stop the game: just don't add the stop
        return false;
    }

    /** Owner, Nov 9: the auto-pass stops set on the phone's phase bar ("mine:MAIN 1", "opp:END", ...); this phone's seat only. */
    public static volatile java.util.function.Supplier<java.util.Set<String>> phaseStops = java.util.Set::of;

    private static String stopGroup(PhaseType phase) {
        return switch (phase) {
            case UPKEEP -> "BEGIN";
            case MAIN1 -> "MAIN 1";
            case COMBAT_BEGIN -> "COMBAT";
            case MAIN2 -> "MAIN 2";
            case END_OF_TURN -> "END";
            default -> null;
        };
    }

    private boolean skipPhase(Object turnPlayer, PhaseType phase) {
        boolean yourTurn = false;
        PlayerControllerHuman you = humanController();
        if (you != null && turnPlayer instanceof forge.game.player.PlayerView pv) yourTurn = pv.getId() == you.getPlayer().getId();
        String group = stopGroup(phase);
        if (group != null && this == primary) {
            try { if (phaseStops.get().contains((yourTurn ? "mine:" : "opp:") + group)) return false; } catch (RuntimeException ignored) { }
        }
        if (!yourTurn) { // AI turns: stop after blocks (and for anything on the stack), and at their end step if you can act
            if (phase == PhaseType.COMBAT_DECLARE_BLOCKERS) return false;
            if (phase == PhaseType.END_OF_TURN && you != null && canActNow(you.getPlayer())) return false;
            return true;
        }
        return phase != PhaseType.MAIN1 && phase != PhaseType.MAIN2
                && phase != PhaseType.COMBAT_DECLARE_ATTACKERS && phase != PhaseType.COMBAT_DECLARE_BLOCKERS;
    }

    /** Milestone 1 placeholder for questions the player should answer (logged in {@link #defaultedPrompts}). */
    private Object defaultAnswer(Method m, Object[] args) {
        String name = m.getName();
        defaultedPrompts.add(name + (args != null && args.length > 0 && args[0] instanceof String s ? ": " + s : ""));
        Class<?> rt = m.getReturnType();
        if (name.equals("getChoices") || name.equals("many")) {
            List<?> choices = firstList(args);
            int min = firstInt(args);
            return choices == null ? new ArrayList<>() : new ArrayList<>(choices.subList(0, Math.min(Math.max(min, 0), choices.size())));
        }
        if (name.equals("one") || name.equals("chooseSingleEntityForEffect")) {
            List<?> choices = firstList(args);
            return choices == null || choices.isEmpty() ? null : choices.get(0);
        }
        if (name.equals("getInteger")) return firstInt(args);
        // Keep everything where it is rather than lose cards: an empty list here would drop them.
        if (name.equals("manipulateCardList")) { List<Object> keep = new ArrayList<>(); for (Object c : (Iterable<?>) args[1]) keep.add(c); return keep; }
        if (name.equals("insertInList")) { List<Object> l = new ArrayList<>((List<?>) args[2]); l.add(args[1]); return l; }
        if (name.equals("sideboard")) return null; // Forge keeps the main deck unchanged
        if (name.equals("showInputDialog")) return args[3];
        if (name.equals("showOptionDialog")) return args[4];
        if (rt == boolean.class || rt == Boolean.class) return true;
        if (rt == int.class || rt == Integer.class) return 0;
        if (rt.isEnum()) return rt.getEnumConstants()[0];
        if (List.class.isAssignableFrom(rt)) return new ArrayList<>();
        if (Map.class.isAssignableFrom(rt)) return new LinkedHashMap<>();
        return null;
    }

    private static List<?> firstList(Object[] args) {
        if (args != null) for (Object a : args) if (a instanceof List<?> l) return l;
        return null;
    }

    private static int firstInt(Object[] args) {
        if (args != null) for (Object a : args) if (a instanceof Integer i) return i;
        return 0;
    }

    /** Forge's app-level GUI: a single "UI thread" executor, no images, no sound. */
    private static IGuiBase guiBase(String assetsDir) {
        return (IGuiBase) Proxy.newProxyInstance(IGuiBase.class.getClassLoader(), new Class<?>[]{IGuiBase.class}, (proxy, m, args) -> {
            switch (m.getName()) {
                case "isRunningOnDesktop": return true;
                case "isLibgdxPort": return false;
                case "getCurrentVersion": return "chimera";
                case "getUserAgent": return "ArcanaChimera";
                case "getAssetsDir": return assetsDir;
                case "isGuiThread": return Thread.currentThread() == edtThread;
                case "invokeInEdtNow": ((Runnable) args[0]).run(); return null;
                case "invokeInEdtLater": edt.submit((Runnable) args[0]); return null;
                case "invokeInEdtAndWait": {
                    Runnable r = (Runnable) args[0];
                    if (Thread.currentThread() == edtThread) { r.run(); return null; }
                    CountDownLatch done = new CountDownLatch(1);
                    edt.submit(() -> { try { r.run(); } finally { done.countDown(); } });
                    done.await();
                    return null;
                }
                case "runBackgroundTask": new Thread((Runnable) args[1], "forge-bg").start(); return null;
                case "hostMatch": return new HostedMatch();
                case "getNewGuiGame": return current.guiGame();
                case "hasNetGame": return false;
                case "getScreenScale": return 1f;
                case "getAvatarCount": case "getSleevesCount": return 1;
                case "encodeSymbols": return args[0];
                case "equals": return proxy == args[0];
                case "hashCode": return System.identityHashCode(proxy);
                case "toString": return "ArcanaForgeGuiBase";
                default: break;
            }
            Class<?> rt = m.getReturnType();
            if (rt == void.class) return null;
            if (rt == boolean.class) return false;
            if (rt == int.class) return 0;
            if (rt == float.class) return 0f;
            return null;
        });
    }

    public void shutdown() {
        // Owner, Nov 21: a finished or abandoned game used to stay in memory for good. Its game thread sat waiting for
        // a move nobody would make, keeping the whole game alive (25-35 MB each in the soak test; the phone reached
        // its 512 MB limit after an evening of games). End it the way Forge's own "leave the game" does, and answer
        // anything still asked with the "left" answer, so the game thread finishes and the game can be freed.
        for (ArcanaForgeHost v : views) v.stopping = true;
        stopping = true;
        HostedMatch m = match;
        Game game = m == null ? null : m.getGame();
        if (game != null && !game.isGameOver()) {
            try {
                game.getAction().invoke(() -> {
                    game.setGameOver(forge.game.GameEndReason.AllHumansLost);
                    DrawOfferCoordinator.releaseInputQueues(game);
                });
            } catch (RuntimeException ignored) { } // already ending
        }
        for (ArcanaForgeHost v : new ArrayList<>(views)) v.releaseGameThread();
        releaseGameThread();
        for (ArcanaForgeHost v : views) v.emitter.shutdownNow(); // the shared Forge UI thread stays for the next game
        emitter.shutdownNow();
    }

    /** Unblocks Forge's game thread if it waits on this player: a question gets the "left" answer, input is cleared. */
    private void releaseGameThread() {
        try { answers.offer(new JSONObject().put("left", true)); } catch (Exception ignored) { } // Android's org.json declares JSONException
        PlayerControllerHuman pch = humanController();
        if (pch != null) try { pch.getInputQueue().clearInputs(); } catch (RuntimeException ignored) { }
    }

    /** Set by shutdown(): nothing more is asked of the player and nothing waits for them. */
    private volatile boolean stopping;
}
