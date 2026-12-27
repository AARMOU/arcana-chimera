package org.arcanachimera.forgehost;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;

import org.json.JSONObject;

/**
 * Owner, Dec 13: Treasures showed as Dinosaurs. Every token printing Forge knows (each set's [tokens] list) must get a
 * picture link to that exact printing on Scryfall, on the right face: Forge marks a token printed on the back of a
 * double-sided token with "☇", and the link must then ask for the back.
 *
 * Usage: TokenPictureAudit forgeGuiDir
 */
public final class TokenPictureAudit {
    public static void main(String[] args) throws Exception {
        LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        ArcanaForgeHost host = new ArcanaForgeHost(inbox::offer);
        ArcanaForgeHost.initForge(args[0], host);
        List<String> failures = new ArrayList<>();
        int printings = 0, treasures = 0, backs = 0, sets = 0;
        for (forge.card.CardEdition ed : forge.StaticData.instance().getEditions()) {
            if (ed.getType() == forge.card.CardEdition.Type.CUSTOM_SET || ed.getTokens().isEmpty()) continue;
            sets++;
            for (Map.Entry<String, forge.card.CardEdition.EditionEntry> e : ed.getTokens().entries()) {
                String number = e.getValue().collectorNumber();
                if (number == null || number.isEmpty()) continue;
                printings++;
                String key = forge.ImageKeys.getTokenKey(e.getKey() + "|" + ed.getCode() + "|" + number + "|1");
                String url = ArcanaForgeHost.tokenPictureFor(key);
                boolean back = number.endsWith("☇");
                String plain = back ? number.substring(0, number.length() - 1) : number;
                String want = "https://api.scryfall.com/cards/" + ed.getTokensCode() + "/" + java.net.URLEncoder.encode(plain, "UTF-8") + "?format=image&version=normal";
                if (back) { want += "&face=back"; backs++; }
                if (e.getKey().equals("c_a_treasure_sac")) treasures++;
                if (!want.equals(url)) failures.add(ed.getCode() + " " + e.getKey() + " #" + number + ": " + url + " (want " + want + ")");
                // the printing Forge has no number for: the set's first numbered one
                String noNumber = ArcanaForgeHost.tokenPictureFor(forge.ImageKeys.getTokenKey(e.getKey() + "|" + ed.getCode()));
                if (noNumber == null || !noNumber.startsWith("https://api.scryfall.com/cards/" + ed.getTokensCode() + "/"))
                    failures.add(ed.getCode() + " " + e.getKey() + " without a number: " + noNumber);
            }
        }
        // not Forge printings: no link (the lookup by name then)
        if (ArcanaForgeHost.tokenPictureFor(forge.ImageKeys.getTokenKey("c_a_treasure_sac")) != null) failures.add("token with no set got a link");
        if (ArcanaForgeHost.tokenPictureFor("Grizzly Bears|M10") != null) failures.add("a card got a token link");
        System.out.println("TOKEN PICTURES " + sets + " sets, " + printings + " printings (" + treasures + " Treasures, " + backs + " back faces)");
        System.out.println("TOKEN PICTURES example Treasure XLN #7: " + ArcanaForgeHost.tokenPictureFor(forge.ImageKeys.getTokenKey("c_a_treasure_sac|XLN|7|1")));
        failures.stream().limit(20).forEach(f -> System.out.println("TOKEN PICTURES FAIL " + f));
        System.out.println("TOKEN PICTURES RESULT " + (failures.isEmpty() && printings > 1000 && treasures > 20 ? "PASS" : "FAIL (" + failures.size() + ")"));
        System.exit(failures.isEmpty() ? 0 : 1);
    }
}
