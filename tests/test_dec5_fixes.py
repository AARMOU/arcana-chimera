"""Owner, Dec 5: NO · ALWAYS, SKIP · REST OF TURN, only-possible answers, the log speed-up, banners/recap off, report."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
OVERLAY = ROOT / "arcana-overlay/app/src/main/java/com/arcanatable"
HOST = ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java"


class Dec5Tests(unittest.TestCase):
    def test_build_runs_patch_after_dec2(self):
        build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")
        self.assertLess(build.index("patch_dec2_fixes.py"), build.index("patch_dec5_fixes.py"))
        self.assertIn('buildConfigField("String", "CHIMERA_BUILD"', build)

    def test_host_declines_always_no_triggers(self):
        host = HOST.read_text(encoding="utf-8")
        self.assertIn("alwaysDecline.contains(w.yieldKey())) {\n                lastPrompted = input; cancel(you); return;", host)
        self.assertIn('case "chimeraForgetAlways" ->', host)
        self.assertIn('.put("chimeraAlways",', host)

    def test_host_skip_rest_and_only_possible_answer(self):
        host = HOST.read_text(encoding="utf-8")
        self.assertIn('if (r.optBoolean("skipRest") && json.has("chimeraSkipRest"))', host)
        self.assertIn("if (cards && min == choices.size()) {", host)
        self.assertIn("if (asked >= 2) d.put(\"chimeraSkipRest\"", host)

    def test_game_log_text_is_made_once_per_entry(self):
        host = HOST.read_text(encoding="utf-8")
        self.assertIn("details.put(cachedLog(d)[1]);", host)
        self.assertNotIn("details.put(tidy(plain(d.message())));", host)
        self.assertIn('.put("legal", legalMs).put("state", stateMs).put("log", lastLogMs)', host)

    def test_auto_pay_holds_back_sacrifice_mana(self):
        host = HOST.read_text(encoding="utf-8")
        self.assertIn("if (costsLife(ma) || sacrificesOther(ma)) out.add(ma);", host)
        self.assertIn('ma.getRestrictions().setLimitToCheck("0");', host)
        self.assertIn('"Pay, the game picks"', host)

    def test_mana_pips_centre_their_letters(self):
        build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")
        self.assertLess(build.index("patch_dec5_fixes.py"), build.index("patch_mana_pip_center.py"))
        precon = (OVERLAY / "ChimeraPreconTree.kt").read_text(encoding="utf-8")
        self.assertIn("style = chimeraPipTextStyle", precon)

    def test_card_marks_everywhere(self):
        build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")
        self.assertLess(build.index("patch_mana_pip_center.py"), build.index("patch_card_marks.py"))
        host = HOST.read_text(encoding="utf-8")
        self.assertIn('card.put("attachments", attached);', host)
        self.assertIn('.put("keywordTitles",', host)
        marks = (OVERLAY / "ChimeraCardMarks.kt").read_text(encoding="utf-8")
        self.assertIn("fun BoxScope.ChimeraCardMarkings(", marks)
        for f in ("ChimeraXp.kt", "ChimeraTerminal.kt", "ChimeraSkins.kt", "ChimeraChoice.kt"):
            self.assertIn("ChimeraCardMarks.", (OVERLAY / f).read_text(encoding="utf-8"), f)

    def test_every_overlay_file_is_copied_into_the_build(self):
        # Dec 5: ChimeraCardMarks/ChimeraRulebreaker were left out of the copy list and Build 149 didn't compile.
        build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")
        for f in OVERLAY.glob("*.kt"):
            self.assertRegex(build, r"\b%s\b" % f.stem, f.name)

    def test_game_over_lists_losers(self):
        self.assertIn('.put("losers", losers(game))', HOST.read_text(encoding="utf-8"))

    def test_hand_menu_offers_ask_again(self):
        hand = (OVERLAY / "ChimeraHand.kt").read_text(encoding="utf-8")
        self.assertIn("ChimeraAlwaysMenu(close)", hand)
        assist = (OVERLAY / "ChimeraTableAssist.kt").read_text(encoding="utf-8")
        self.assertIn('ChimeraAlways.send?.invoke("chimeraForgetAlways"', assist)


if __name__ == "__main__":
    unittest.main()
