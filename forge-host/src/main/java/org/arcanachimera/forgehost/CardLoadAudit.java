package org.arcanachimera.forgehost;

import forge.StaticData;
import forge.card.CardDb;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.BiFunction;
import java.util.stream.Stream;

/**
 * Owner, Dec 29 (AI waits "most often in CardDb.addFromSetByName"): cards are loaded when first needed, each by going
 * through every edition. Looks up every card, face, token and rebalanced name in each way the game does, twice: the
 * second time must be answered from what is loaded.
 * Usage: CardLoadAudit forgeGuiDir
 */
public final class CardLoadAudit {
    public static void main(String[] args) throws Exception {
        ArcanaForgeHost.lazyCards = true;
        ArcanaForgeHost.initForge(args[0], new ArcanaForgeHost(new LinkedBlockingQueue<JSONObject>()::offer));
        TreeSet<String> names = new TreeSet<>();
        for (String folder : new String[] { "res/cardsfolder", "res/tokenscripts" }) try (Stream<Path> files = Files.walk(Path.of(args[0], folder))) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".txt"))::iterator) {
                String whole = "";
                for (String l : Files.readAllLines(p, StandardCharsets.UTF_8)) if (l.startsWith("Name:")) { names.add(l.substring(5).trim()); whole += (whole.isEmpty() ? "" : " // ") + l.substring(5).trim(); }
                if (whole.contains(" // ")) names.add(whole);
            }
        }
        CardDb db = StaticData.instance().getCommonCards();
        Map<String, BiFunction<CardDb, String, Object>> ways = new LinkedHashMap<>();
        ways.put("rules", (d, n) -> d.getRules(n, false));
        ways.put("rules, any face", (d, n) -> d.getRules(n, true));
        ways.put("face", CardDb::getFaceByName);
        ways.put("printings", CardDb::getAllCards);
        ways.put("printings, no other names", CardDb::getAllCardsNoAlt);
        ways.put("one printing", CardDb::getUniqueByName);
        ways.put("one printing, no other names", CardDb::getUniqueByNameNoAlt);
        ways.put("card", CardDb::getCard);
        ways.put("creature name", CardDb::isNonLegendaryCreatureName);
        // a card without a printing of its own (an effect, some tokens) looks among the variant cards first
        CardDb variants = StaticData.instance().getVariantCards();
        ways.put("variant card", (d, n) -> variants.getCard(n));
        ways.put("variant printings", (d, n) -> variants.getAllCards(n));
        int bad = 0;
        long slowest = 0, answers = 0;   // the same number before and after a change: the same answers
        Map<String, Integer> perWay = new LinkedHashMap<>();
        for (String n : names) {
            for (int round = 0; round < 2; round++) for (var w : ways.entrySet()) {
                long before = CardDb.CHIMERA_LOADS.get(), t = System.nanoTime();
                try {
                    Object got = w.getValue().apply(db, n);
                    String text = got == null ? "" : got instanceof forge.card.CardRules r ? r.getName() : got instanceof forge.card.ICardFace f ? f.getName() : got.toString();
                    answers = answers * 1_000_003 + text.hashCode();
                } catch (RuntimeException e) { if (round == 0) System.out.println("LOAD " + n + " by " + w.getKey() + ": " + e); }
                if (round == 1 && CardDb.CHIMERA_LOADS.get() != before) {
                    bad++;
                    slowest = Math.max(slowest, System.nanoTime() - t);
                    if (perWay.merge(w.getKey(), 1, Integer::sum) <= 12) System.out.println("LOAD again: " + n + " by " + w.getKey());
                }
            }
        }
        System.out.println("LOAD RESULT " + (bad == 0 ? "PASS " : "FAIL ") + names.size() + " names, " + bad + " lookups load again " + perWay + ", slowest " + slowest / 1000 + " us, answers " + Long.toHexString(answers));
        System.exit(bad == 0 ? 0 : 1);
    }
}
