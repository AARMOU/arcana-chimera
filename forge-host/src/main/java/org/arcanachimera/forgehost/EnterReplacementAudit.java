package org.arcanachimera.forgehost;

import forge.game.Game;
import forge.game.ability.AbilityKey;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Owner, Dec 12 ("Cheaper": each token entering costs less): patch_forge_token_entry_speed.py lets a card entering the
 * battlefield use the replacement survey's findings for the first layer that has any, instead of working the same
 * thing out again. This puts every card in Forge with a replacement effect for things moving (about 1,700: "enters
 * tapped", "enters with counters", "if a token would be created", Rest in Peace, ...) onto the battlefield, on one side
 * and then the other, and moves varied cards in (a token, a Treasure, a creature, an artifact, an enchantment, a land).
 * Run with -Dchimera.checkStatics=true: each reuse is then also worked out the old way and must find the same effects.
 * Usage: EnterReplacementAudit forgeGuiDir
 */
public final class EnterReplacementAudit {
    static final String[] ENTERING = { "Grizzly Bears", "Sol Ring", "Pacifism", "Forest", "Llanowar Elves", "Wall of Omens" };

    public static void main(String[] args) throws Exception {
        if (!forge.game.staticability.StaticAbilitySources.CHECK) throw new IllegalStateException("run with -Dchimera.checkStatics=true");
        LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        ArcanaForgeHost host = new ArcanaForgeHost(inbox::offer);
        ArcanaForgeHost.initForge(args[0], host);
        Map<String, Integer> deck = new LinkedHashMap<>(); deck.put("Plains", 60);
        new Thread(() -> { try { host.startGame(deck, deck); } catch (Exception e) { e.printStackTrace(); } }, "audit-start").start();
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(5);
        while (host.gameForTest() == null && System.nanoTime() < deadline) Thread.sleep(200);
        while (System.nanoTime() < deadline) {
            JSONObject m = inbox.poll(5, TimeUnit.SECONDS);
            if (m == null) continue;
            if (m.optString("type").equals("mulliganDecision")) { host.handle(new JSONObject().put("type", "keepHand")); continue; }
            if (m.optString("type").equals("stateUpdate") && m.optBoolean("interactive")) break;
        }
        // replacement effects may ask questions: the AI answers for both sides. Forge upgrade (Dec 19): the game itself
        // stays paused on your move; letting the AI play your seat ran AI turns alongside the audit (a race on the view
        // tracker, ConcurrentModificationException; with 2.0.16 the game loop happened to stop early instead)
        host.aiAnswersHostSeatForTest();
        Game game = host.gameForTest();
        List<String> failures = new ArrayList<>();
        int[] n = new int[3];   // cards, entries, entries that reused the survey
        CountDownLatch done = new CountDownLatch(1);
        game.getAction().invoke(() -> { try {
            List<Player> ps = new ArrayList<>(game.getPlayers());
            forge.item.PaperToken treasure = forge.model.FModel.getMagicDb().getAllTokens().getToken("c_a_treasure_sac");
            forge.item.PaperToken cat = forge.model.FModel.getMagicDb().getAllTokens().getToken("w_1_1_cat");
            for (PaperCard pc : forge.model.FModel.getMagicDb().getCommonCards().getUniqueCards()) {
                if (!movesText(pc)) continue;
                n[0]++;
                for (Player owner : ps) {
                    Player other = ps.get(0) == owner ? ps.get(1) : ps.get(0);
                    String who = pc.getName() + (owner == ps.get(0) ? " (first player's)" : " (second player's)");
                    try {
                        enter(game, owner, forge.game.card.CardFactory.getCard(pc, owner, game), n);   // its own "enters ..." effects too
                        for (Player mover : new Player[] { owner, other }) {
                            for (String name : ENTERING) { enter(game, mover, forge.game.card.CardFactory.getCard(card(name), mover, game), n); }
                            enter(game, mover, forge.game.card.CardFactory.getCard(treasure, mover, game), n);
                            enter(game, mover, forge.game.card.CardFactory.getCard(cat, mover, game), n);
                        }
                    } catch (Throwable e) {
                        String msg = String.valueOf(e.getMessage());
                        if (msg.startsWith("Chimera replacement survey check")) failures.add(who + ": " + msg);
                        else if (n[0] < 5 || e instanceof IllegalStateException) System.out.println("ENTER AUDIT note " + who + ": " + e);
                    }
                    for (Player p : ps) for (ZoneType z : new ZoneType[] { ZoneType.Battlefield, ZoneType.Hand, ZoneType.Graveyard, ZoneType.Exile })
                        for (Card c : new ArrayList<>(p.getCardsIn(z))) p.getZone(z).remove(c);
                    game.getAction().checkStaticAbilities(false);
                }
            }
        } catch (Throwable t) { failures.add("audit error: " + t); t.printStackTrace(); } finally { done.countDown(); } });
        done.await(60, TimeUnit.MINUTES);
        System.out.println("ENTER AUDIT: " + n[0] + " cards with replacement effects for moving, " + n[1] + " cards entering, "
                + n[2] + " of them used the survey and matched the old way");
        failures.forEach(f -> System.out.println("ENTER AUDIT FAIL " + f));
        boolean pass = failures.isEmpty() && n[0] >= 500 && n[2] >= 500;
        System.out.println("ENTER AUDIT RESULT " + (pass ? "PASS" : "FAIL"));
        System.exit(pass ? 0 : 1);
    }

    static PaperCard card(String name) { return forge.model.FModel.getMagicDb().getCommonCards().getCard(name); }

    static void enter(Game game, Player p, Card c, int[] n) {
        long before = forge.game.replacement.ReplacementHandler.chimeraSurveyReuses();
        put(game, p, c);
        n[1]++;
        if (forge.game.replacement.ReplacementHandler.chimeraSurveyReuses() > before) n[2]++;
    }

    static void put(Game game, Player p, Card c) {
        if (!c.isToken()) p.getZone(ZoneType.Hand).add(c);   // a card comes from somewhere (here: its owner's hand)
        Card moved = game.getAction().moveTo(ZoneType.Battlefield, c, null, AbilityKey.newMap());
        if (moved != null) moved.setSickness(false);
    }

    /** A replacement effect for something moving (Mode$ Moved), from the card's script text. */
    static boolean movesText(PaperCard pc) {
        for (forge.card.ICardFace face : new forge.card.ICardFace[] { pc.getRules().getMainPart(), pc.getRules().getOtherPart() }) {
            if (face == null) continue;
            for (String r : face.getReplacements()) if (r.contains("Event$ Moved")) return true;
        }
        return false;
    }
}
