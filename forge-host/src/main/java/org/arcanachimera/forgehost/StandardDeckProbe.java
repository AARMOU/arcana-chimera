package org.arcanachimera.forgehost;

import forge.deck.Deck;
import forge.deck.DeckFormat;
import forge.deck.DeckSection;
import forge.game.GameFormat;
import forge.item.PaperCard;
import forge.model.FModel;

import java.util.Map;
import java.util.TreeMap;

/**
 * Owner, Dec 19 (Standard, best-of-1, against random legal AI decks): builds N of the AI's random Standard decks the
 * way the host does (ArcanaForgeHost.standardAiDeck) and checks each against Forge's own Standard rules (sets, bans,
 * 60 cards, 4 copies). Prints STANDARDDECK lines; exits 1 if any deck is illegal or takes too long to build.
 * Usage: StandardDeckProbe FORGE_RES_DIR [count] [file to write the first deck to, "N Card" lines, for SoakTest] [format]
 * (format: Standard, Pioneer, Modern, Legacy, Vintage or Pauper; default Standard)
 */
public final class StandardDeckProbe {
    public static void main(String[] args) throws Exception {
        int n = args.length > 1 ? Integer.parseInt(args[1]) : 30;
        long t0 = System.currentTimeMillis();
        ArcanaForgeHost.initForge(args[0], null);
        System.out.println("STANDARDDECK Forge loaded in " + (System.currentTimeMillis() - t0) + " ms");
        String formatName = args.length > 3 ? args[3] : "Standard";
        GameFormat standard = FModel.getFormats().get(formatName);
        int bad = 0, archetypes = 0;
        long slowest = 0;
        Map<String, Integer> names = new TreeMap<>();
        for (int i = 0; i < n; i++) {
            long t = System.currentTimeMillis();
            ArcanaForgeHost.GeneratedDeck g = ArcanaForgeHost.formatAiDeck(formatName, new java.util.Random(1000 + i));
            long ms = System.currentTimeMillis() - t;
            slowest = Math.max(slowest, ms);
            Deck d = g.deck();
            String formatProblem = standard.getDeckConformanceProblem(d);
            String sizeProblem = DeckFormat.Constructed.getDeckConformanceProblem(d);
            int cards = d.get(DeckSection.Main).countAll(), lands = 0;
            for (Map.Entry<PaperCard, Integer> e : d.get(DeckSection.Main)) {
                if (e.getKey().getRules().getType().isLand()) lands += e.getValue();
            }
            boolean ok = formatProblem == null && sizeProblem == null && cards >= 60 && lands >= 20 && lands <= 28;
            if (!ok) bad++;
            if (g.archetype()) archetypes++;
            names.merge(g.name(), 1, Integer::sum);
            if (i == 0 && args.length > 2) {
                StringBuilder out = new StringBuilder();
                for (Map.Entry<PaperCard, Integer> e : d.get(DeckSection.Main)) out.append(e.getValue()).append(' ').append(e.getKey().getName()).append('\n');
                java.nio.file.Files.writeString(java.nio.file.Path.of(args[2]), out.toString());
            }
            System.out.println("STANDARDDECK " + (ok ? "ok  " : "BAD ") + g.name() + " | " + cards + " cards, " + lands
                    + " lands, " + ms + " ms" + (g.archetype() ? "" : " (color deck)")
                    + (formatProblem != null ? " | " + formatName + ": " + formatProblem : "")
                    + (sizeProblem != null ? " | deck: " + sizeProblem : ""));
        }
        System.out.println("STANDARDDECK " + names.size() + " different decks in " + n + ": " + names);
        boolean pass = bad == 0 && slowest < 15000;
        System.out.println("STANDARDDECK RESULT " + (pass ? "PASS" : "FAIL") + ": " + formatName + ", " + (n - bad) + " of " + n + " legal ("
                + archetypes + " from Forge's " + formatName + " archetypes), slowest " + slowest + " ms");
        System.exit(pass ? 0 : 1);
    }
}
