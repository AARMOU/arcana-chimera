#!/usr/bin/env python3
"""Chimera-only: the owner's Dec 5 list (overlay additions: ChimeraAlways in ChimeraTableAssist.kt).

* NO · ALWAYS THIS GAME next to YES · ALWAYS on an optional trigger's question: Forge's bridge then declines that
  card's trigger without asking for the rest of the game. The hand's ⋮ menu lists the triggers set to always and can
  ask about them again.
* SKIP · REST OF TURN on a card's repeated follow-up choices (Cream of the Crop asked "choose cards to put on top" 17
  times in one combat): the bridge answers that card's choices with the default for the rest of the turn.
* Ability and trigger banners and the AI turn recap are off by default (switches in Studio options > Game; the
  reset-to-defaults button follows).
* The diagnostic report names the Chimera build (branch, commit, date) beside the Arcana base version, which
  test APKs leave at the donor's "build 142".

Run after patch_dec2_fixes.py. Fail-closed: every anchor must match exactly once; nothing is written unless all
match. Apply to an ephemeral staged Arcana donor, NEVER to arcana_table.
"""
from pathlib import Path
import sys

MARK = "chimeraForgetAlways-wired"

EDITS = {
    "TableArgentum.kt": [
        ('                ChimeraFollow.defenderIds = incoming.optJSONObject("state")?.optJSONArray("chimeraDefenders")\n',
         '                ChimeraAlways.update(incoming.optJSONObject("state")?.optJSONArray("chimeraAlways")) // owner, Dec 5\n'
         '                if (ChimeraAlways.send == null) ChimeraAlways.send = { t, j -> argentumSocket.send(t, j) } // chimeraForgetAlways-wired\n'
         '                ChimeraFollow.defenderIds = incoming.optJSONObject("state")?.optJSONArray("chimeraDefenders")\n'),
    ],
    "TableOverlays.kt": [
        # NO · ALWAYS beside NO on an optional trigger's question
        ('                if (kind == "YesNoDecision") StudioTextButton("TableOverlays.TextButton.32", "Dialogs and overlays", onClick = { submitArgentumDecision(JSONObject().put("type", "YesNoResponse").put("choice", false)) }) { StudioText("TableOverlays.Text.76", "Dialogs and overlays", true, decision.decisionDisplayText("noText", "NO")) }\n',
         '                if (kind == "YesNoDecision") Column(horizontalAlignment = Alignment.End) {\n'
         '                    StudioTextButton("TableOverlays.TextButton.32", "Dialogs and overlays", onClick = { submitArgentumDecision(JSONObject().put("type", "YesNoResponse").put("choice", false)) }) { StudioText("TableOverlays.Text.76", "Dialogs and overlays", true, decision.decisionDisplayText("noText", "NO")) }\n'
         '                    // Chimera (owner, Dec 5): NO to all of this card\'s trigger for the rest of the game.\n'
         '                    if (decision.optBoolean("alwaysAvailable")) StudioTextButton("TableOverlays.TextButton.C51", "Dialogs and overlays", onClick = {\n'
         '                        recordDiagnostic("Always no for this card\'s trigger: ${decision.optString("prompt").lineSequence().first()}", DiagnosticCategory.ACTION)\n'
         '                        submitArgentumDecision(JSONObject().put("type", "YesNoResponse").put("choice", false).put("always", true))\n'
         '                    }) { StudioText("TableOverlays.Text.C51", "Dialogs and overlays", true, "${decision.decisionDisplayText("noText", "NO").uppercase()} · ALWAYS THIS GAME", fontSize = 12.sp) }\n'
         '                }\n'),
        # SKIP · REST OF TURN on a card's repeated follow-up choices
        ('                // Every decision can be set aside to look at the board; the status strip brings it back.\n',
         '                // Chimera (owner, Dec 5): the same card asking again and again this turn: take the default for the rest of the turn.\n'
         '                decision.optJSONObject("chimeraSkipRest")?.let { skip ->\n'
         '                    StudioTextButton("TableOverlays.TextButton.C52", "Dialogs and overlays", onClick = {\n'
         '                        recordDiagnostic("Skip the rest of ${skip.optString("name")}\'s choices this turn", DiagnosticCategory.ACTION)\n'
         '                        val type = when (kind) { "OrderObjectsDecision" -> "OrderedResponse"; else -> "CardsSelectedResponse" }\n'
         '                        submitArgentumDecision(JSONObject().put("type", type).put("skipRest", true))\n'
         '                    }) { StudioText("TableOverlays.Text.C52", "Dialogs and overlays", true, "SKIP ${skip.optString("name").uppercase()} · REST OF TURN", fontSize = 12.sp) }\n'
         '                }\n'
         '                // Every decision can be set aside to look at the board; the status strip brings it back.\n'),
    ],
    "TableController.kt": [
        ('    var showAbilityBanners by run { mutableStateOf(optionPrefs.getBoolean("adjust_ability_banners", true)) }\n',
         '    var showAbilityBanners by run { mutableStateOf(optionPrefs.getBoolean("adjust_ability_banners", false)) } // Chimera (owner, Dec 5): off by default\n'),
        ('    var showAiRecap by run { mutableStateOf(optionPrefs.getBoolean("adjust_ai_recap", true)) }\n',
         '    var showAiRecap by run { mutableStateOf(optionPrefs.getBoolean("adjust_ai_recap", false)) } // Chimera (owner, Dec 5): off by default\n'),
    ],
    "TableOverlaysB.kt": [
        ("showAbilityBanners = true; showStackPile = true; showAiRecap = true;",
         "showAbilityBanners = false; showStackPile = true; showAiRecap = false;"),
        ('.putBoolean("adjust_ability_banners", true).putBoolean("adjust_stack_pile", true).putBoolean("adjust_ai_recap", true)',
         '.putBoolean("adjust_ability_banners", false).putBoolean("adjust_stack_pile", true).putBoolean("adjust_ai_recap", false)'),
    ],
    "TableDiagnostics.kt": [
        ('    appendLine("App version: ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")\n',
         '    // Chimera (owner, Dec 5): test APKs keep the donor\'s "build 142"; name the Chimera build it really is.\n'
         '    appendLine("App version: Chimera ${BuildConfig.CHIMERA_BUILD} · Arcana base ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")\n'),
    ],
}


def patch(app: Path) -> None:
    src = app / "src/main/java/com/arcanatable"
    out = {}
    for name, edits in EDITS.items():
        f = src / name
        text = out.get(name, f.read_text(encoding="utf-8"))
        if MARK in text:
            raise RuntimeError("Dec 5 patch already applied")
        for old, new in edits:
            n = text.count(old)
            if n != 1:
                raise RuntimeError(f"Dec 5 anchor in {name} matched {n} times: {old[:70]!r}")
            text = text.replace(old, new)
        out[name] = text
    for name, text in out.items():
        (src / name).write_text(text, encoding="utf-8")
    print("Dec 5: NO · ALWAYS, SKIP · REST OF TURN, banners and recap off by default, Chimera build in the report")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: patch_dec5_fixes.py STAGED_ANDROID_APP")
    patch(Path(sys.argv[1]))
