package org.arcanachimera.forgehost;

import forge.game.Game;
import forge.game.GameActionUtil;
import forge.game.ability.AbilityKey;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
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
 * Owner, Dec 12 (the Sliver AI's slow turns): patch_forge_stack_statics_speed.py skips Forge's two passes over every static
 * ability when it works out a spell's options on the stack, unless some static that reaches the stack could apply to
 * that spell. This checks the skip against the passes for every card in Forge that has such a static (about 100:
 * Hatchery Sliver, The First Sliver, ...), each on your side and on an opponent's, against a hand of varied spells in
 * both players' hands. Run with -Dchimera.checkStatics=true: every skipped spell is then also worked out the slow way
 * and must get the same options; any difference fails and names the cards.
 * Dec 29: also every card whose static reaches cards in hand, and hands with double-faced, morph, bestow and prototype cards.
 * Usage: StackStaticsAudit forgeGuiDir
 */
public final class StackStaticsAudit {
    static final String[] HAND = {
            "Lightning Bolt", "Counterspell", "Divination", "Grizzly Bears", "Muscle Sliver", "History of Benalia",
            "Llanowar Elves", "Sol Ring", "Pacifism", "Rancor", "Lightning Helix", "Merfolk Looter", "Academic Probation",
            "Atraxa, Praetors' Voice", "Ugin's Conjurant", "Fireball", "Brainstorm", "Murderous Rider", "Fire // Ice",
            "Faithless Looting", "Mulldrifter", "Cultivate", "Wrath of God", "Opt", "Sliver Queen", "Emrakul, the Aeons Torn",
            "Omen of the Sea", "Eladamri's Call", "Ocelot Pride", "Kiki-Jiki, Mirror Breaker",
            // Dec 29: cards judged on a copy showing another face (patch_forge_board_look_speed.py)
            "Ishgard, the Holy See", "Valki, God of Lies", "Shatterskull Smashing", "Phyrexian Fleshgorger", "Exalted Angel", "Boon Satyr",
            "Brazen Borrower", "Bonecrusher Giant", "Commit // Memory", "Dryad Arbor"};

    public static void main(String[] args) throws Exception {
        boolean bench = args.length > 1 && args[1].equals("bench");
        if (!bench && !forge.game.staticability.StaticAbilitySources.CHECK) throw new IllegalStateException("run with -Dchimera.checkStatics=true");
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
        Game game = host.gameForTest();
        Player[] sides = new Player[2];   // you, an opponent
        for (Player q : game.getPlayers()) if (q.getController().isAI()) sides[1] = q; else sides[0] = q;
        if (bench) { bench(game, args.length > 2 ? args[2] : null); System.exit(0); }
        List<String> failures = new ArrayList<>();
        int[] n = new int[6];   // cards with statics reaching the stack, spells checked, of them skipped, named cards, their skips
        CountDownLatch done = new CountDownLatch(1);
        game.getAction().invoke(() -> { try {
            Player you = sides[0], opp = sides[1];
            for (Player p : new Player[] { you, opp })
                for (String name : HAND) put(game, p, name, ZoneType.Hand);
            for (PaperCard pc : forge.model.FModel.getMagicDb().getCommonCards().getUniqueCards()) {
                if (Boolean.getBoolean("audit.namedOnly") || !reachesStackText(pc)) continue;
                for (Player owner : new Player[] { you, opp }) {
                    Card r;
                    try { r = put(game, owner, pc.getName(), ZoneType.Battlefield); }
                    catch (RuntimeException e) { failures.add(pc.getName() + ": " + e); continue; }
                    if (owner == you) n[0]++;
                    game.getAction().checkStaticAbilities(false);
                    for (Player p : new Player[] { you, opp }) {
                        for (Card c : new ArrayList<>(p.getCardsIn(ZoneType.Hand))) {
                            for (SpellAbility sa : new ArrayList<>(c.getSpells())) {
                                sa.setActivatingPlayer(p);
                                n[1]++;
                                long skippedBefore = forge.game.GameActionUtil.chimeraStackSkips();
                                try { GameActionUtil.getAlternativeCosts(sa, p, false); }
                                catch (RuntimeException e) { failures.add(pc.getName() + (owner == you ? " (yours)" : " (an opponent's)") + " vs " + c.getName() + ": " + e.getMessage()); }
                                if (GameActionUtil.chimeraStackSkips() > skippedBefore) n[2]++;
                                try { GameActionUtil.getOptionalCostValues(sa); }
                                catch (RuntimeException e) { failures.add(pc.getName() + (owner == you ? " (yours)" : " (an opponent's)") + " optional costs of " + c.getName() + ": " + e.getMessage()); }
                            }
                        }
                    }
                    owner.getZone(ZoneType.Battlefield).remove(r);
                    game.getAction().checkStaticAbilities(false);
                }
            }
            // Dec 13: statics that name what they affect (Self, Enchanted, Equipped, AttachedBy Self) on your battlefield,
            // attached to a creature when they attach; the same card in your hand is cast too (its own "Self").
            // the passes only run while something gives spells an ability on the stack (as in the owner's games)
            Card hatchery = forge.game.card.CardFactory.getCard(forge.model.FModel.getMagicDb().getCommonCards().getCard("Hatchery Sliver"), opp, game);
            opp.getZone(ZoneType.Battlefield).add(hatchery);
            int step = Integer.getInteger("audit.definedEvery", 1);
            int k = 0;
            for (PaperCard pc : forge.model.FModel.getMagicDb().getCommonCards().getUniqueCards()) {
                if (!definedText(pc) || (k++ % step) != 0) continue;
                Card bears = null, r = null, inHand = null;
                try {
                    bears = forge.game.card.CardFactory.getCard(forge.model.FModel.getMagicDb().getCommonCards().getCard("Grizzly Bears"), you, game);
                    you.getZone(ZoneType.Battlefield).add(bears);
                    // placed directly: "as this enters, choose ..." would wait for an answer, and doesn't matter here
                    r = forge.game.card.CardFactory.getCard(forge.model.FModel.getMagicDb().getCommonCards().getCard(pc.getName()), you, game);
                    you.getZone(ZoneType.Battlefield).add(r);
                    r.setSickness(false);
                    // not when the card has its own replacement effects ("as this becomes attached, name a card" would wait)
                    // (reconfigure creatures can't be attached without their ability: they stay unattached)
                    if ((r.isEquipment() || r.isAura()) && r.getReplacementEffects().isEmpty()) {
                        try { r.attachToEntity(bears, null, true); } catch (RuntimeException e) { n[5]++; }
                    }
                    inHand = put(game, you, pc.getName(), ZoneType.Hand);
                } catch (RuntimeException e) { failures.add(pc.getName() + " (named): " + e); }
                n[3]++;
                if (n[3] % 250 == 0) System.out.println("STACK STATICS progress: " + n[3] + " named cards, " + n[4] + " skips");
                try { game.getAction().checkStaticAbilities(false); } catch (RuntimeException e) { failures.add(pc.getName() + " statics: " + e); }
                if (n[3] == 1 || Boolean.getBoolean("audit.dump")) {   // what counts as reaching (none should, for most spells)
                    for (Card c : game.getCardsInGame()) for (forge.game.staticability.StaticAbility st : c.getStaticAbilities())
                        if (st.checkMode(forge.game.staticability.StaticAbilityMode.Continuous) && st.zonesCheck()
                                && (st.hasParam("AffectedDefined") || (st.hasParam("AffectedZone") && st.getParam("AffectedZone").contains("Stack"))))
                            System.out.println("STACK STATICS dump: " + c.getName() + " in " + c.getZone() + ": " + st.getParam("AffectedDefined") + " / " + st.getParam("AffectedZone") + " / " + st.getParam("Affected"));
                }
                for (Card c : new ArrayList<>(you.getCardsIn(ZoneType.Hand))) {
                    for (SpellAbility sa : new ArrayList<>(c.getSpells())) {
                        sa.setActivatingPlayer(you);
                        n[1]++;
                        long skippedBefore = forge.game.GameActionUtil.chimeraStackSkips();
                        try { GameActionUtil.getAlternativeCosts(sa, you, false); }
                        catch (RuntimeException e) { failures.add(pc.getName() + " (named) vs " + c.getName() + ": " + e.getMessage()); }
                        if (GameActionUtil.chimeraStackSkips() > skippedBefore) { n[2]++; n[4]++; }
                    }
                }
                for (Card c : new Card[] { r, bears }) if (c != null && c.getZone() != null) c.getZone().remove(c);
                if (inHand != null) you.getZone(ZoneType.Hand).remove(inHand);
                try { game.getAction().checkStaticAbilities(false); } catch (RuntimeException ignored) { }
            }
        } catch (Throwable t) { failures.add("audit error: " + t); t.printStackTrace(); } finally { done.countDown(); } });
        done.await(90, TimeUnit.MINUTES);
        System.out.println("STACK STATICS AUDIT named: " + n[3] + " cards whose statics name what they affect (" + n[5] + " not attachable directly); " + n[4] + " spell checks skipped and matched");
        System.out.println("STACK STATICS AUDIT: " + n[0] + " cards with statics that reach the stack, " + n[1] + " spell checks, "
                + n[2] + " of them skipped the passes and matched the slow way");
        System.out.println("STACK STATICS AUDIT looks: " + GameActionUtil.chimeraLookSkips() + " passes for another face or a plain keyword skipped and matched");
        failures.forEach(f -> System.out.println("STACK STATICS FAIL " + f));
        boolean pass = failures.isEmpty() && n[0] >= 50 && n[2] > n[1] / 4 && n[3] >= 100 && n[4] > 0 && GameActionUtil.chimeraLookSkips() > 0;
        System.out.println("STACK STATICS RESULT " + (pass ? "PASS" : "FAIL"));
        System.exit(pass ? 0 : 1);
    }

    /**
     * Dev timing ("bench" [deck file]): the Sliver deck's creatures and artifacts in play for one player, 7 spells in each
     * hand, then each player's castable-options scan (what the AI does at every priority) 20 times.
     */
    static void bench(Game game, String deckFile) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        game.getAction().invoke(() -> { try {
            List<Player> ps = new ArrayList<>(game.getPlayers());
            Player sl = ps.get(1);
            for (String line : java.nio.file.Files.readAllLines(java.nio.file.Path.of(deckFile))) {
                var m = java.util.regex.Pattern.compile("(\\d+) (.+)").matcher(line.trim());
                if (!m.matches()) continue;
                PaperCard pc = forge.model.FModel.getMagicDb().getCommonCards().getCard(m.group(2));
                if (pc == null || pc.getRules().getType().isLand() || pc.getRules().getType().isInstant() || pc.getRules().getType().isSorcery()) continue;
                put(game, sl, m.group(2), ZoneType.Battlefield);
            }
            for (Player p : ps) for (int i = 0; i < 7; i++) put(game, p, HAND[(i * 3 + ps.indexOf(p)) % HAND.length], ZoneType.Hand);
            game.getAction().checkStaticAbilities(false);
            System.out.println("BENCH board: " + game.getCardsIn(ZoneType.Battlefield).size() + " permanents: "
                    + new java.util.TreeMap<>(game.getCardsIn(ZoneType.Battlefield).stream().collect(java.util.stream.Collectors.groupingBy(c -> c.getName() + "@" + c.getController().getName(), java.util.stream.Collectors.counting()))));
            for (Player p : ps) {
                List<String> opts = new ArrayList<>();
                for (SpellAbility sa : forge.ai.ComputerUtilAbility.getSpellAbilities(p.getCardsIn(ZoneType.Hand), p)) opts.add(sa.toString());
                java.util.Collections.sort(opts);
                System.out.println("BENCH options " + p.getName() + ": " + opts);
            }
            for (int round = 0; round < 1; round++) {
                long t0 = System.nanoTime();
                int found = 0;
                for (int k = 0; k < 20; k++) for (Player p : ps)
                    found += forge.ai.ComputerUtilAbility.getSpellAbilities(p.getCardsIn(ZoneType.Hand), p).size();
                System.out.printf("BENCH round %d: %.0f ms for 20 scans of every hand (%d options)%n", round, (System.nanoTime() - t0) / 1e6, found);
            }
        } catch (Throwable t) { t.printStackTrace(); } finally { done.countDown(); } });
        done.await(30, TimeUnit.MINUTES);
    }

    /** A static with an AffectedZone that names the stack, from the card's script text. */
    static boolean reachesStackText(PaperCard pc) {
        for (forge.card.ICardFace face : new forge.card.ICardFace[] { pc.getRules().getMainPart(), pc.getRules().getOtherPart() }) {
            if (face == null) continue;
            for (String st : face.getStaticAbilities()) if (st.matches(".*AffectedZone\\$ [^|]*(Stack|Hand).*")) return true;
        }
        return false;
    }

    static final java.util.regex.Pattern NAMED = java.util.regex.Pattern.compile(".*Mode\\$ Continuous.*AffectedDefined\\$ (Self|Enchanted|Equipped|AttachedBy Self) *(\\|.*)?");

    static boolean definedText(PaperCard pc) {
        for (forge.card.ICardFace face : new forge.card.ICardFace[] { pc.getRules().getMainPart(), pc.getRules().getOtherPart() }) {
            if (face == null) continue;
            for (String st : face.getStaticAbilities()) if (NAMED.matcher(st).matches()) return true;
        }
        return false;
    }

    static Card put(Game game, Player p, String name, ZoneType zone) {
        Card c = forge.game.card.CardFactory.getCard(forge.model.FModel.getMagicDb().getCommonCards().getCard(name), p, game);
        if (zone == ZoneType.Hand) { p.getZone(ZoneType.Hand).add(c); return c; }
        Card moved = game.getAction().moveTo(zone, c, null, AbilityKey.newMap());
        moved.setSickness(false);
        return moved;
    }
}
