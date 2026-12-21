package org.arcanachimera.forgehost;

import forge.StaticData;
import forge.card.CardRules;
import forge.card.ColorSet;
import forge.card.ICardFace;
import forge.item.PaperCard;
import forge.model.FModel;
import org.json.JSONObject;

import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Writes Forge's cards that Arcana's own card library lacks, in Arcana's library-line shape, so Arcana's deck import,
 * deck editor search, deck checks and card details know every card Forge can play (owner, Nov 8: "severely hobbled
 * by the Argentum restrictions"). Read only by Arcana's catalog (DeckSupport) and picture lookup, never by Argentum's
 * engine, so the lines carry no Argentum card script. Run at APK build time; nothing is committed.
 *
 * Usage: ForgeCatalogExport <forge-gui dir> <out dir> <arcana index.tsv>...
 * Writes <out>/forge-cards.jsonl and <out>/forge-cards.index.tsv (name, then "card" or "basic").
 */
public final class ForgeCatalogExport {
    public static void main(String[] args) throws Exception {
        ArcanaForgeHost.lazyCards = false;
        ArcanaForgeHost.initForge(args[0], null);
        Path out = Path.of(args[1]);
        Set<String> known = new HashSet<>();
        java.util.Map<String, String> images = new java.util.HashMap<>(); // name -> Scryfall picture (scryfall_images.py)
        for (int i = 2; i < args.length; i++) {
            if (args[i].startsWith("images=")) {
                Path f = Path.of(args[i].substring(7));
                if (Files.exists(f)) for (String line : Files.readAllLines(f)) {
                    String[] kv = line.split("\t", 2);
                    if (kv.length == 2) images.putIfAbsent(kv[0].toLowerCase(Locale.ROOT), kv[1].trim());
                }
                continue;
            }
            for (String line : Files.readAllLines(Path.of(args[i]))) {
                String name = line.split("\t", 2)[0].trim();
                if (!name.isEmpty()) { known.add(name.toLowerCase(Locale.ROOT)); known.add(front(name).toLowerCase(Locale.ROOT)); }
            }
        }
        int pictured = 0;
        Predicate<PaperCard> commanderLegal = null;
        try { commanderLegal = FModel.getFormats().get("Commander").getFilterRules(); } catch (Exception ignored) { }

        int written = 0, skipped = 0;
        Set<String> seen = new HashSet<>();
        try (BufferedWriter jsonl = Files.newBufferedWriter(out.resolve("forge-cards.jsonl"));
             BufferedWriter index = Files.newBufferedWriter(out.resolve("forge-cards.index.tsv"))) {
            for (PaperCard pc : StaticData.instance().getCommonCards().getUniqueCards()) {
                String name = pc.getName();
                String key = name.toLowerCase(Locale.ROOT);
                if (known.contains(key) || known.contains(front(name).toLowerCase(Locale.ROOT)) || !seen.add(key)) { skipped++; continue; }
                CardRules rules = pc.getRules();
                ICardFace main = rules.getMainPart();
                StringBuilder b = new StringBuilder("{\"name\":").append(JSONObject.quote(name)); // name first: Arcana's picture lookup expects it
                b.append(",\"manaCost\":").append(JSONObject.quote(cost(main.getManaCost() == null ? "" : main.getManaCost().toString())));
                b.append(",\"typeLine\":").append(JSONObject.quote(typeLine(rules)));
                b.append(",\"oracleText\":").append(JSONObject.quote(rules.getOracleText() == null ? "" : rules.getOracleText().replace("\\n", "\n")));
                if (main.getPower() != null && main.getToughness() != null)
                    b.append(",\"creatureStats\":{\"power\":").append(stat(main.getPower())).append(",\"toughness\":").append(stat(main.getToughness())).append('}');
                if (pc.getEdition() != null) b.append(",\"setCode\":").append(JSONObject.quote(pc.getEdition()));
                String img = images.get(key);
                if (img == null) img = images.get(front(name).toLowerCase(Locale.ROOT));
                b.append(",\"metadata\":{\"collectorNumber\":").append(JSONObject.quote(String.valueOf(pc.getCollectorNumber())))
                        .append(",\"rarity\":\"").append(rarity(pc)).append('"');
                // Arcana's picture lookup reads "imageUri" from the card's metadata block (CardImages.bundledImage)
                if (img != null) { b.append(",\"imageUri\":").append(JSONObject.quote(img)); pictured++; }
                b.append('}');
                if (commanderLegal != null) b.append(",\"legalFormats\":[").append(commanderLegal.test(pc) ? "\"COMMANDER\"" : "").append(']');
                b.append(",\"colorIdentityOverride\":[").append(colors(rules.getColorIdentity())).append(']');
                if (rules.getOtherPart() != null && rules.getOtherPart().getName() != null)
                    b.append(",\"backFace\":{\"name\":").append(JSONObject.quote(rules.getOtherPart().getName())).append('}');
                b.append(",\"source\":\"forge\"}");
                jsonl.write(b.toString()); jsonl.newLine();
                index.write(name + "\t" + (rules.getType().isBasicLand() ? "basic" : "card")); index.newLine();
                written++;
            }
        }
        // Owner, Dec 19 (60-card formats): which formats each card is legal in by Forge's own rules (sets, bans,
        // rarities), for the app's deck checks (ChimeraFormats). formats-legal.tsv: name, format letters
        // (S Standard, P Pioneer, H Historic, M Modern, L Legacy, V Vintage, U Pauper), copy limit (4, 1 when restricted in
        // Vintage, "any" or a number when the card says so). Basic lands are left out (always legal, any number).
        // Both the full name and the front face of a two-faced card are listed.
        int standardLegal = 0;
        try {
            String[][] formats = {{"S", "Standard"}, {"P", "Pioneer"}, {"H", "Historic"}, {"M", "Modern"}, {"L", "Legacy"}, {"V", "Vintage"}, {"U", "Pauper"}};
            java.util.List<Predicate<PaperCard>> rules = new java.util.ArrayList<>();
            for (String[] f : formats) rules.add(FModel.getFormats().get(f[1]).getFilterRules());
            java.util.Set<String> restricted = new HashSet<>(FModel.getFormats().get("Vintage").getRestrictedCards());
            java.util.TreeMap<String, String> rows = new java.util.TreeMap<>();
            for (PaperCard pc : StaticData.instance().getCommonCards().getUniqueCards()) {
                if (pc.getRules().getType().isBasicLand()) continue;
                StringBuilder letters = new StringBuilder();
                for (int i = 0; i < formats.length; i++) if (rules.get(i).test(pc)) letters.append(formats[i][0]);
                if (letters.length() == 0) continue;
                if (letters.indexOf("S") >= 0) standardLegal++;
                Integer specific = forge.deck.DeckFormat.canHaveSpecificNumberInDeck(pc);
                String limit = forge.deck.DeckFormat.canHaveAnyNumberOf(pc) ? "any" : specific != null ? String.valueOf(specific) : "4";
                String row = letters + "\t" + limit + (restricted.contains(pc.getName()) ? "\tvintage-restricted" : "");
                rows.put(pc.getName(), row);
                rows.putIfAbsent(front(pc.getName()), row);
            }
            java.util.List<String> lines = new java.util.ArrayList<>();
            for (java.util.Map.Entry<String, String> e : rows.entrySet()) lines.add(e.getKey() + "\t" + e.getValue());
            Files.write(out.resolve("formats-legal.tsv"), lines);
        } catch (Exception e) {
            System.out.println("FORGE CATALOG: no format list: " + e);
        }
        // Owner, Dec 19 (power level): Forge's Commander bracket lists, for the app's ChimeraBracket (deck builder and
        // online rooms). commander-bracket.tsv: "G name" Game Changer, "D name" mass land denial, "T name" extra turn,
        // "C name" chained extra turn, "late|early A B" a two-card combo. Same files CommanderBracketCalculator reads.
        int bracketRows = 0;
        try {
            java.util.List<String> lines = new java.util.ArrayList<>();
            String[][] lists = {
                {"G", forge.localinstance.properties.ForgeConstants.COMMANDER_BRACKET_GAMECHANGERS_FILE},
                {"D", forge.localinstance.properties.ForgeConstants.COMMANDER_BRACKET_MASS_LAND_DENIAL_FILE},
                {"T", forge.localinstance.properties.ForgeConstants.COMMANDER_BRACKET_EXTRA_TURNS_FILE},
                {"C", forge.localinstance.properties.ForgeConstants.COMMANDER_BRACKET_CHAINED_EXTRA_TURNS_FILE}};
            for (String[] list : lists) {
                for (String line : forge.util.FileUtil.readFile(list[1])) {
                    String name = bracketLine(line);
                    if (!name.isEmpty()) lines.add(list[0] + "\t" + name);
                }
            }
            for (String line : forge.util.FileUtil.readFile(forge.localinstance.properties.ForgeConstants.COMMANDER_BRACKET_COMBOS_FILE)) {
                String[] parts = bracketLine(line).split("\\s*\\|\\s*");
                if (parts.length >= 3) lines.add(parts[0].trim().toLowerCase(java.util.Locale.ROOT).replace("_game", "") + "\t" + parts[1].trim() + "\t" + parts[2].trim());
            }
            bracketRows = lines.size();
            Files.write(out.resolve("commander-bracket.tsv"), lines);
        } catch (Exception e) {
            System.out.println("FORGE CATALOG: no bracket lists: " + e);
        }
        System.out.println("FORGE CATALOG: " + bracketRows + " Commander bracket rows");
        System.out.println("FORGE CATALOG: " + standardLegal + " Standard-legal card names");
        System.out.println("FORGE CATALOG: " + written + " Forge cards added to Arcana's library (" + skipped + " already in it), "
                + pictured + " with pictures (" + images.size() + " Scryfall names)");
    }

    private static String bracketLine(String line) { int i = line.indexOf('#'); return (i < 0 ? line : line.substring(0, i)).trim(); }

    private static String front(String name) { int i = name.indexOf(" // "); return i < 0 ? name : name.substring(0, i); }

    /** Forge's "2 G G" or "{2}{G}{G}" → Arcana's "{2}{G}{G}". */
    static String cost(String forge) {
        String s = forge.trim();
        if (s.isEmpty() || s.equals("no cost")) return "";
        if (s.contains("{")) return s.replace(" ", "");
        StringBuilder b = new StringBuilder();
        for (String part : s.split("\\s+")) if (!part.isEmpty()) b.append('{').append(part).append('}');
        return b.toString();
    }

    private static String typeLine(CardRules rules) {
        String t = rules.getMainPart().getType().toString().replace(" - ", " — ");
        if (rules.getOtherPart() != null && rules.getOtherPart().getType() != null)
            t += " // " + rules.getOtherPart().getType().toString().replace(" - ", " — ");
        return t;
    }

    private static String stat(String v) { return v.matches("-?\\d+") ? v : JSONObject.quote(v); }

    private static String rarity(PaperCard pc) {
        String r = pc.getRarity() == null ? "COMMON" : pc.getRarity().name();
        return switch (r) {
            case "MythicRare", "MYTHIC_RARE", "Mythic" -> "MYTHIC";
            case "Rare", "RARE" -> "RARE";
            case "Uncommon", "UNCOMMON" -> "UNCOMMON";
            default -> "COMMON";
        };
    }

    private static String colors(ColorSet c) {
        StringBuilder b = new StringBuilder();
        if (c.hasWhite()) b.append("\"WHITE\",");
        if (c.hasBlue()) b.append("\"BLUE\",");
        if (c.hasBlack()) b.append("\"BLACK\",");
        if (c.hasRed()) b.append("\"RED\",");
        if (c.hasGreen()) b.append("\"GREEN\",");
        return b.length() == 0 ? "" : b.substring(0, b.length() - 1);
    }
}
