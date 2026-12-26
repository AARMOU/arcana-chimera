package org.arcanachimera.forgehost;

import forge.ai.ComputerUtil;
import forge.game.ChimeraStacks;
import forge.game.Game;
import forge.game.ability.AbilityKey;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardFactory;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.player.Player;
import forge.game.staticability.StaticAbilitySources;
import forge.game.trigger.Trigger;
import forge.game.trigger.WrappedAbility;
import forge.game.undo.UndoManager;
import forge.game.zone.ZoneType;
import forge.model.FModel;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

/** Targeted JVM regression checks. Only exercised by the desktop proof. */
public final class LazyBoardProof {
    private static int checks;

    private static void require(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
        checks++;
    }

    private static Card put(Player owner, String name) {
        Game g = owner.getGame();
        Card c = CardFactory.getCard(FModel.getMagicDb().getCommonCards().getCard(name), owner, g);
        c = g.getAction().moveTo(ZoneType.Battlefield, c, null, AbilityKey.newMap());
        c.setSickness(false);
        return c;
    }

    private static void combatChecks(Game g, Player me, Player them) {
        Card blocker = put(me, "Grizzly Bears");
        Card first = put(them, "Grizzly Bears");
        Combat combat = new Combat(them);
        combat.addAttacker(first, me);
        for (int i = 0; i < 8; i++) combat.addAttacker(put(them, "Grizzly Bears"), me);
        Card other = combat.getAttackers().get(1);
        CombatUtil.BlockSearch search = new CombatUtil.BlockSearch(combat);
        require(CombatUtil.canBlock(first, blocker, combat, search), "plain block");
        blocker.addMustBlockCard(91L, other);
        require(!CombatUtil.canBlock(first, blocker, combat, search), "specific forced block");
        blocker.removeMustBlockCards(91L);
        require(CombatUtil.canBlock(first, blocker, combat, search), "removed requirement");
        combat.addBlocker(first, blocker);
        require(!CombatUtil.canBlock(first, blocker, combat, search), "already blocking");
        combat.removeBlockAssignment(first, blocker);

        for (String keyword : List.of("All creatures able to block CARDNAME do so.",
                "CARDNAME must be blocked if able.",
                "CARDNAME must be blocked by exactly one creature if able.",
                "CARDNAME must be blocked by two or more creatures if able.",
                "MustBeBlockedBy Creature", "MustBeBlockedByAll:Creature")) {
            Card lure = put(them, "Grizzly Bears");
            lure.addIntrinsicKeyword(keyword);
            Combat test = new Combat(them);
            test.addAttacker(first, me);
            test.addAttacker(lure, me);
            boolean reference = CombatUtil.canBlock(first, blocker, test);
            require(!reference, "fixture did not force a block: " + keyword);
            require(CombatUtil.canBlock(first, blocker, test, new CombatUtil.BlockSearch(test)) == reference, keyword);
            require(CombatUtil.canBlock(first, blocker, test, search) == reference, "a different combat");
        }
        other.addHiddenExtrinsicKeywords(g.getNextTimestamp(), 1L, List.of("All creatures able to block CARDNAME do so."));
        require(!CombatUtil.canBlock(first, blocker, combat, search), "changed timestamp");
        require(!CombatUtil.canBlock(first, blocker, combat, new CombatUtil.BlockSearch(combat)), "hidden lure");
        System.out.println("LAZY combat OK");
    }

    private static void preventionChecks(Game g, Player me, Player them) {
        Card patient = put(me, "Grizzly Bears");
        Card target = put(them, "Grizzly Bears");
        ChimeraStacks.leadersOnly(() -> {
            StaticAbilitySources.begin(g);
            try {
                require(ComputerUtil.possibleDamagePrevention(patient) == 0, "no healer");
                require(StaticAbilitySources.keywordSources(me).noPrevention(), "empty source survey");
                require(ComputerUtil.possibleDamagePrevention(patient) == 0, "repeat scan");
                require(!StaticAbilitySources.keywordSources(them).noPrevention(), "controller isolation");
                Object paused = StaticAbilitySources.suspend();
                Card healer = put(me, "Samite Healer");
                for (var a : healer.getSpellAbilities()) a.setActivatingPlayer(me);
                StaticAbilitySources.resume(paused);
                require(!StaticAbilitySources.keywordSources(me).noPrevention(), "resume invalidation");
                int withHealer = ComputerUtil.possibleDamagePrevention(patient);
                require(withHealer > 0, "live protection");
                require(!StaticAbilitySources.keywordSources(me).noPrevention(), "positive results stay live");
                healer.setTapped(true);
                require(ComputerUtil.possibleDamagePrevention(patient) == 0, "tap cost");
                healer.setTapped(false);
                require(ComputerUtil.possibleDamagePrevention(patient) == withHealer, "untap");
                require(ComputerUtil.possibleDamagePrevention(target) == 0, "other controller");
                g.getNextTimestamp();
                require(!StaticAbilitySources.keywordSources(them).noPrevention(), "stamp invalidation");
            } finally {
                StaticAbilitySources.end(g);
            }
            require(StaticAbilitySources.keywordSources(me) == null, "end of scope");
        });
        System.out.println("LAZY prevention OK");
    }

    private static void undoChecks(Game g, Player me) {
        Card inn = put(me, "Prosperous Innkeeper");
        Card haliya = put(me, "Haliya, Guided by Light");
        Trigger gain = null, second = null;
        for (Trigger t : inn.getTriggers()) if (t.ensureAbility().getApi() == ApiType.GainLife) gain = t;
        for (Trigger t : haliya.getTriggers()) if (t.ensureAbility().getApi() == ApiType.GainLife) second = t;
        require(gain != null && second != null && gain != second, "missing trigger");
        require(g.getStack().isEmpty(), "empty stack");
        for (int i = 0; i < 5; i++) {
            Trigger active = i % 2 == 0 ? gain : second;
            var a = active.ensureAbility().copy(active.getHostCard(), me, false, true);
            a.setActivatingPlayer(me);
            g.getStack().add(new WrappedAbility(active, a, null));
        }
        UndoManager undo = g.getUndoManager();
        undo.setMode(UndoManager.Mode.FREE);
        undo.barrier("test");
        int original = me.getLife();
        undo.checkpoint(g, me);
        require(undo.hasLatest() && undo.depth() == 0, "first capture");
        // Isolate the undo boundary. StormProbe separately resolves the real trigger sequence.
        for (int i = 1; i <= 4; i++) {
            undo.chimeraAutoLifePass(g, me, () -> true);
            g.getStack().remove(g.getStack().peek());
            me.gainLife(1, i % 2 != 0 ? inn : haliya, null);
            undo.checkpoint(g, me);
            require(undo.depth() == (i == 4 ? 1 : 0), "unexpected checkpoint at " + i);
        }
        require(me.getLife() == original + 4 && g.getStack().size() == 1, "last capture");
        require(undo.undo(g), "undo group");
        require(me.getLife() == original && g.getStack().size() == 5, "restored life and stack");
        undo.checkpoint(g, me);
        boolean[] enabled = {true};
        undo.chimeraAutoLifePass(g, me, () -> enabled[0]);
        enabled[0] = false;
        g.getStack().remove(g.getStack().peek());
        undo.checkpoint(g, me);
        require(undo.depth() == 1, "yield toggle");
        undo.chimeraAutoLifePass(g, me, () -> true);
        undo.barrier("test barrier");
        g.getStack().remove(g.getStack().peek());
        undo.checkpoint(g, me);
        require(undo.hasLatest() && undo.depth() == 0, "barrier reset");
        undo.setMode(UndoManager.Mode.SINGLE_STEP);
        undo.checkpoint(g, me);
        undo.chimeraAutoLifePass(g, me, () -> true);
        g.getStack().remove(g.getStack().peek());
        undo.checkpoint(g, me);
        require(undo.depth() == 1, "single step must keep its checkpoint");
        System.out.println("LAZY undo OK");
    }

    public static void main(String[] args) throws Exception {
        forge.util.MyRandom.setRandom(new Random(1));
        var inbox = new LinkedBlockingQueue<JSONObject>();
        var host = new ArcanaForgeHost(inbox::offer);
        ArcanaForgeHost.initForge(args[0], host);
        Map<String, Integer> deck = Collections.singletonMap("Plains", 60);
        new Thread(() -> {
            try { host.startGame(deck, deck); }
            catch (Exception e) { e.printStackTrace(); System.exit(2); }
        }, "lazy-start").start();
        while (true) {
            var event = inbox.poll(90, TimeUnit.SECONDS);
            if (event == null) throw new AssertionError("timed out");
            if (event.optString("type").equals("mulliganDecision"))
                host.handle(new JSONObject().put("type", "keepHand"));
            if (event.optString("type").equals("stateUpdate") && event.optBoolean("interactive")) break;
        }
        Game g = host.gameForTest();
        var done = new CompletableFuture<Void>();
        g.getAction().invoke(() -> {
            try {
                Player me = null, them = null;
                for (Player p : g.getPlayers()) if (p.getController().isAI()) them = p; else me = p;
                require(g.getPhaseHandler().isPlayerTurn(me), "start on human turn");
                preventionChecks(g, me, them);
                combatChecks(g, me, them);
                undoChecks(g, me);
                System.out.println("LAZY PASS " + checks + " checks");
                done.complete(null);
            } catch (Throwable t) { done.completeExceptionally(t); }
        });
        try {
            done.get(90, TimeUnit.SECONDS);
            System.exit(0);
        } catch (Exception e) {
            e.printStackTrace();
            System.exit(1);
        }
    }
}
