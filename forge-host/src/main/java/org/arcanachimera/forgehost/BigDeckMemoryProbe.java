package org.arcanachimera.forgehost;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.management.ObjectName;
import org.json.JSONObject;

/**
 * Owner, Dec 5 (a 10,188-card Whtz deck: 6 minutes to start, then Forge's process ran out of its 512 MB): what does
 * Forge keep for a huge library? A four-player game where seat 1 plays Whtz, the Bibliophile with [size] cards
 * (real, different cards plus basics, like the owner's deck): start time, memory after GC, and the biggest kinds of
 * objects. Report only. Usage: BigDeckMemoryProbe FORGE_GUI_DIR [size]
 */
public final class BigDeckMemoryProbe {
    private static long usedMbAfterGc() {
        for (int i = 0; i < 3; i++) { System.gc(); try { Thread.sleep(200); } catch (InterruptedException ignored) { } }
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
    }

    private static void histogram(String title, int rows) {
        System.out.println("---- BIGMEM " + title + ": biggest kinds of objects ----");
        try {
            Object out = ManagementFactory.getPlatformMBeanServer().invoke(
                new ObjectName("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram",
                new Object[] { new String[0] }, new String[] { String[].class.getName() });
            String[] lines = String.valueOf(out).split("\n");
            for (int i = 0; i < Math.min(lines.length, rows + 3); i++) System.out.println("BIGMEM " + lines[i]);
        } catch (Exception e) {
            System.out.println("BIGMEM (histogram unavailable: " + e + ")");
        }
    }

    /** Up to [n] different real card names from Forge's card scripts (front faces; no tokens, no Un-cards). */
    static List<String> realNames(String assetsDir, int n) throws Exception {
        List<String> names = new ArrayList<>();
        File root = new File(assetsDir, "res/cardsfolder");
        File[] dirs = root.listFiles(File::isDirectory);
        if (dirs == null) return names;
        Arrays.sort(dirs);
        outer:
        for (File d : dirs) {
            File[] files = d.listFiles((x, name) -> name.endsWith(".txt"));
            if (files == null) continue;
            Arrays.sort(files);
            for (File f : files) {
                String name = null, types = "";
                boolean skip = false;
                for (String line : Files.readAllLines(f.toPath())) {
                    if (name == null && line.startsWith("Name:")) name = line.substring(5).trim();
                    if (types.isEmpty() && line.startsWith("Types:")) types = line;
                    if (line.startsWith("ALTERNATE")) break;
                    if (line.contains("Variant:") || line.startsWith("SetInfo:") && line.contains("UNF")) skip = true;
                }
                if (name == null || skip || types.contains("Token") || types.contains("Basic") || types.contains("Conspiracy")
                        || types.contains("Scheme") || types.contains("Plane ") || types.contains("Phenomenon") || types.contains("Vanguard")) continue;
                names.add(name);
                if (names.size() >= n) break outer;
            }
        }
        return names;
    }

    public static void main(String[] args) throws Exception {
        String assetsDir = args.length > 0 ? args[0] : "../forge-gui/";
        int size = args.length > 1 ? Integer.parseInt(args[1]) : 10_000;
        long max = Runtime.getRuntime().maxMemory() / (1024 * 1024);
        ArcanaForgeHost.lazyCards = true; // as on the phone
        LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        ArcanaForgeHost host = new ArcanaForgeHost(inbox::offer);
        ArcanaForgeHost.initForge(assetsDir, host);
        System.out.println("BIGMEM heap limit " + max + " MB · Forge loaded · in use after GC: " + usedMbAfterGc() + " MB");

        List<String> distinct = realNames(assetsDir, size * 6 / 10);
        List<String> deck = new ArrayList<>(distinct);
        String[] basics = { "Plains", "Island", "Swamp", "Mountain", "Forest" };
        for (int i = 0; deck.size() < size - 1; i++) deck.add(basics[i % 5]);
        List<String> normal = new ArrayList<>();
        for (int i = 0; i < 99; i++) normal.add(i % 3 == 0 ? "Forest" : i % 3 == 1 ? "Llanowar Elves" : "Giant Growth");
        List<ArcanaForgeHost.Seat> seats = new ArrayList<>();
        seats.add(new ArcanaForgeHost.Seat("Human", deck, "Whtz, the Bibliophile"));
        for (int i = 1; i < 4; i++) seats.add(new ArcanaForgeHost.Seat("AI " + i, normal, "Ghalta, Primal Hunger"));
        System.out.println("BIGMEM deck: " + deck.size() + " cards (" + distinct.size() + " different + basics) + Whtz");
        long t0 = System.nanoTime();
        host.prepare(seats, () -> assetsDir);
        host.handle(new JSONObject().put("type", "createQuickGameLobby"));
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(12);
        int states = 0;
        long firstState = -1;
        while (System.nanoTime() < deadline && states < 3
                && (firstState < 0 || TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0) < firstState + 20_000)) {
            JSONObject m = inbox.poll(4, TimeUnit.SECONDS);
            if (m == null) continue;
            String type = m.optString("type");
            if ("mulliganDecision".equals(type)) host.handle(new JSONObject().put("type", "keepHand"));
            if ("stateUpdate".equals(type)) { states++; if (firstState < 0) firstState = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0); }
            if ("error".equals(type)) System.out.println("BIGMEM game message: " + m.optString("message").substring(0, Math.min(200, m.optString("message").length())));
        }
        System.out.println("BIGMEM RESULT size " + size + " · first table after " + firstState + " ms · in use after GC: " + usedMbAfterGc() + " MB of " + max + " MB");
        histogram("game with a " + size + "-card deck", 40);
        host.shutdown();
        System.exit(0);
    }
}
