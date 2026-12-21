package org.arcanachimera.forgehost;

import forge.game.Game;
import forge.game.player.Player;
import forge.game.zone.ZoneType;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Owner, Dec 5 (Rulebreaker): "Whtz allows any size deck ... Arcana currently doesn't allow decks over 100 cards."
 * A Whtz, the Bibliophile deck of 250 (249 + the commander) goes through the real host into a Forge Commander game
 * with every card: the game starts, and the deck's cards are all in its library and hand.
 */
public final class BigDeckProof {
    private static final String WHTZ = "Whtz, the Bibliophile";

    public static void main(String[] args) throws Exception {
        String assetsDir = args.length > 0 ? args[0] : "../forge-gui/";
        String result = play(assetsDir);
        System.out.println("BIGDECK RESULT " + result);
        System.exit(result.startsWith("PASS") ? 0 : 1);
    }

    private static String play(String assetsDir) throws Exception {
        List<String> big = new ArrayList<>(), normal = new ArrayList<>();
        String[] basics = { "Island", "Swamp", "Forest", "Plains", "Mountain" };
        for (int i = 0; i < 249; i++) big.add(basics[i % basics.length]);
        for (int i = 0; i < 99; i++) normal.add("Forest");
        List<ArcanaForgeHost.Seat> seats = new ArrayList<>();
        seats.add(new ArcanaForgeHost.Seat("Host", big, WHTZ));
        seats.add(new ArcanaForgeHost.Seat("AI", normal, "Ghalta, Primal Hunger"));
        java.util.function.Supplier<java.util.Set<String>> stopsBefore = ArcanaForgeHost.phaseStops;
        ArcanaForgeHost.phaseStops = java.util.Set::of;
        ArcanaForgeHost[] ref = new ArcanaForgeHost[1];
        String[] error = { "" };
        ArcanaForgeHost host = new ArcanaForgeHost(m -> {
            if (m.optString("type").equals("error")) error[0] = m.optString("message");
            if (m.optString("type").equals("mulliganDecision") && ref[0] != null)
                new Thread(() -> { try { ref[0].handle(new JSONObject().put("type", "keepHand")); } catch (Exception ignored) { } }).start();
        });
        ref[0] = host;
        host.aiStrength = ArcanaForgeHost.AiStrength.OFF;
        try {
            host.prepare(seats, () -> assetsDir);
            host.handle(new JSONObject().put("type", "createQuickGameLobby"));
            long deadline = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
                Game game = host.gameForTest();
                if (game == null || game.getPhaseHandler().getTurn() < 1) continue;
                Player you = null;
                for (Player p : game.getRegisteredPlayers())
                    for (forge.game.card.Card c : p.getCommanders()) if (WHTZ.equals(c.getName())) you = p;
                if (you == null) return "FAIL: no player has Whtz as commander";
                int cards = you.getCardsIn(ZoneType.Library).size() + you.getCardsIn(ZoneType.Hand).size()
                        + you.getCardsIn(ZoneType.Battlefield).size() + you.getCardsIn(ZoneType.Graveyard).size();
                if (cards < 249) return "FAIL: only " + cards + " of the 249 cards reached the game" + (error[0].isEmpty() ? "" : " (" + error[0] + ")");
                return "PASS: Whtz, the Bibliophile with a 250-card deck: game started on turn " + game.getPhaseHandler().getTurn()
                        + " with all 249 cards (library " + you.getCardsIn(ZoneType.Library).size() + ", hand " + you.getCardsIn(ZoneType.Hand).size() + ")";
            }
            return "FAIL: the game didn't start" + (error[0].isEmpty() ? "" : " (" + error[0] + ")");
        } finally {
            ArcanaForgeHost.phaseStops = stopsBefore;
            host.shutdown();
        }
    }
}
