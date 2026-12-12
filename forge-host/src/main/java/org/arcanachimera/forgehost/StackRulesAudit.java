package org.arcanachimera.forgehost;

import forge.game.Game;
import forge.game.ability.AbilityKey;
import forge.game.card.Card;
import forge.game.card.CardCopyService;
import forge.game.card.CardZoneTable;
import forge.game.player.Player;
import forge.game.replacement.ReplacementEffect;
import forge.game.replacement.ReplacementType;
import forge.game.trigger.Trigger;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Token-stacks test branch (owner, Dec 12: "are there any other instances where a bug would prevent the stack
 * forming?"). Runs every card in Forge's database through the stacking rules and checks them against Forge's own tests:
 *
 * - for every trigger that ChimeraStacks.couldSee says can't fire for a token entering, Forge's own performTest for a
 *   real 1/1 Cat token entering the battlefield must agree (with the card on your side and on an opponent's);
 * - for every replacement effect that ChimeraStacks.couldApply says can't change how a token enters, Forge's own
 *   canReplace must agree.
 *
 * A disagreement is a rule that would stack tokens a card could tell apart: the proof fails and names the card.
 * Over-blocking (a trigger that keeps stacks apart though Forge's test says it can't fire) is counted and listed, so
 * a bug like Rocco's (Dec 12: "when this enters, if you cast it" kept every token in the game from stacking) shows up
 * here before it shows up in a game.
 * Usage: StackRulesAudit forgeGuiDir [maxOverBlockingToList]
 */
public final class StackRulesAudit {
    public static void main(String[] args) throws Exception {
        LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        ArcanaForgeHost host = new ArcanaForgeHost(inbox::offer);
        ArcanaForgeHost.initForge(args[0], host);
        int listMax = args.length > 1 ? Integer.parseInt(args[1]) : 40;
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
        Game game = host.gameForTest();
        List<String> unsafe = new ArrayList<>(), errors = new ArrayList<>();
        Map<String, Integer> overBlocking = new TreeMap<>();
        int[] n = new int[4];   // cards, triggers judged unseeing, replacements judged not applying, over-blocking
        CountDownLatch done = new CountDownLatch(1);
        game.getAction().invoke(() -> { try {
            Player you = null, opp = null;
            for (Player q : game.getPlayers()) if (q.getController().isAI()) opp = q; else you = q;
            forge.item.PaperToken cat = forge.model.FModel.getMagicDb().getAllTokens().getToken("w_1_1_cat");
            Card tok = forge.game.card.CardFactory.getCard(cat, you, game);
            tok.setGameTimestamp(game.getNextTimestamp());
            tok = game.getAction().moveTo(ZoneType.Battlefield, tok, null, AbilityKey.newMap());
            Card lki = CardCopyService.getLKICopy(tok);
            for (PaperCard pc : forge.model.FModel.getMagicDb().getCommonCards().getUniqueCards()) {
                if (!mayMatter(pc)) continue;
                for (Player owner : new Player[] { you, opp }) {
                    Card c;
                    try { c = forge.game.card.CardFactory.getCard(pc, owner, game); }
                    catch (RuntimeException e) { errors.add(pc.getName() + ": " + e); continue; }
                    if (owner == you) n[0]++;
                    String who = pc.getName() + (owner == you ? " (yours)" : " (an opponent's)");
                    for (Trigger t : c.getTriggers()) {
                        String mode = t.getMode().name();
                        if (!(mode.contains("ChangesZone") || mode.contains("Token"))) continue;
                        boolean said = forge.game.ChimeraStacks.couldSee(t, tok);
                        Boolean real = forgeSays(t, tok, lki, errors, who);
                        if (real == null) {
                            if (!said) unsafe.add(who + " trigger " + mode + ": judged unable to see a token, and Forge's own test could not be asked");
                            continue;
                        }
                        if (!said) n[1]++;
                        if (!said && real) unsafe.add(who + " trigger " + mode + ": " + t.getParamOrDefault("ValidCard", t.getParamOrDefault("ValidCards", "")));
                        if (said && !real && entersBattlefield(t)) { n[3]++; overBlocking.merge(mode + " " + t.getParamOrDefault("ValidCard", t.getParamOrDefault("ValidCards", "")) + "  e.g. " + pc.getName(), 1, Integer::sum); }
                    }
                    for (ReplacementEffect re : c.getReplacementEffects()) {
                        if (re.getMode() != ReplacementType.Moved) continue;
                        boolean said = forge.game.ChimeraStacks.couldApply(re, tok);
                        if (said) continue;
                        n[2]++;
                        Map<AbilityKey, Object> rp = AbilityKey.mapFromAffected(tok);
                        rp.put(AbilityKey.CardLKI, lki);
                        rp.put(AbilityKey.Cause, null);
                        rp.put(AbilityKey.Origin, null);
                        rp.put(AbilityKey.Destination, ZoneType.Battlefield);
                        rp.put(AbilityKey.EffectOnly, true);
                        rp.put(AbilityKey.CounterTable, new forge.game.GameEntityCounterTable());
                        try { if (re.canReplace(rp)) unsafe.add(who + " replacement Moved: " + re.getParamOrDefault("ValidCard", "")); }
                        catch (RuntimeException e) { unsafe.add(who + " replacement Moved: judged not to apply, and Forge's own test could not be asked (" + e + ")"); }
                    }
                }
            }
        } catch (Throwable e) { e.printStackTrace(); errors.add("audit stopped: " + e); } finally { done.countDown(); } });
        done.await(60, TimeUnit.MINUTES);
        System.out.println("STACKAUDIT cards " + n[0] + " · triggers judged unable to see a token " + n[1]
                + " · replacements judged unable to apply " + n[2] + " · triggers still keeping stacks apart though Forge says they can't fire " + n[3]);
        overBlocking.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(listMax)
                .forEach(e -> System.out.println("STACKAUDIT over-blocking " + e.getValue() + "x " + e.getKey()));
        errors.stream().limit(20).forEach(e -> System.out.println("STACKAUDIT could not check " + e));
        unsafe.forEach(u -> System.out.println("STACKAUDIT UNSAFE " + u));
        System.out.println("STACKAUDIT RESULT " + (unsafe.isEmpty() && n[0] > 5000 ? "PASS" : "FAIL") + " (" + unsafe.size() + " unsafe, " + errors.size() + " not checked)");
        System.exit(unsafe.isEmpty() && n[0] > 5000 ? 0 : 1);
    }

    /** Cards whose script has a trigger or replacement the stacking rules look at (the rest can't matter). */
    private static boolean mayMatter(PaperCard pc) {
        for (forge.card.ICardFace f : pc.getRules().getAllFaces()) {
            if (f == null) continue;
            for (String t : f.getTriggers()) if (t.contains("ChangesZone") || t.contains("Token")) return true;
            for (String r : f.getReplacements()) if (r.contains("Moved")) return true;
        }
        return false;
    }

    private static boolean entersBattlefield(Trigger t) {
        String to = t.getParamOrDefault("Destination", "");
        return to.isEmpty() || to.contains("Battlefield") || to.equals("Any");
    }

    /** Forge's own test for this trigger and a token entering the battlefield (null: it couldn't be asked). */
    private static Boolean forgeSays(Trigger t, Card tok, Card lki, List<String> errors, String who) {
        try {
            Map<AbilityKey, Object> rp = AbilityKey.mapFromCard(tok);
            rp.put(AbilityKey.CardLKI, lki);
            rp.put(AbilityKey.Cause, null);
            rp.put(AbilityKey.Origin, null);
            rp.put(AbilityKey.Destination, ZoneType.Battlefield.name());
            String mode = t.getMode().name();
            if (mode.equals("ChangesZoneAll")) {
                CardZoneTable table = new CardZoneTable();
                table.put(ZoneType.None, ZoneType.Battlefield, tok);
                rp = AbilityKey.newMap();
                rp.put(AbilityKey.Cards, table);
            } else if (mode.equals("TokenCreatedOnce")) {
                rp.put(AbilityKey.Cards, new forge.game.card.CardCollection(tok));
                rp.put(AbilityKey.Player, tok.getController());
            } else if (mode.startsWith("Token")) {
                rp.put(AbilityKey.Player, tok.getController());
            } else if (!mode.equals("ChangesZone")) {
                return null;
            }
            return t.performTest(rp);
        } catch (RuntimeException e) {
            errors.add(who + " " + t.getMode() + ": " + e);
            return null;
        }
    }
}
