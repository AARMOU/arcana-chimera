"""Owner, Dec 2: warp casts, concise stack strip, detailed game log, clocks, home build number, opening-hand swipe."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
OVERLAY = ROOT / "arcana-overlay/app/src/main/java/com/arcanatable"
HOST = ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java"


class Dec2Tests(unittest.TestCase):
    def test_build_copies_overlay_and_runs_patch_last(self):
        build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")
        self.assertIn("ChimeraBoardFit ChimeraStackStrip", build)
        self.assertLess(build.index("patch_quick_studio.py"), build.index("patch_dec2_fixes.py"))

    def test_every_cast_option_has_its_own_id(self):
        host = HOST.read_text(encoding="utf-8")
        self.assertIn('String abilityId = "sa" + sa.getId();', host)
        self.assertIn('offered.putIfAbsent(key(type, cardId, ""), sa);', host)  # an id-less action = the ordinary cast
        self.assertIn('label = c.getName() + " — "', host)  # "Starfield Vocalist — Warp {1}{U}"

    def test_stack_items_say_how_they_were_cast(self):
        host = HOST.read_text(encoding="utf-8")
        self.assertIn('item.put("castProvenanceLabel", altCostLabel(', host)

    def test_detailed_log_has_one_writer_per_game(self):
        host = HOST.read_text(encoding="utf-8")
        self.assertIn("ChimeraLog.attach(game);", host)
        self.assertIn("if (LINES.containsKey(game)) return;", host)

    def test_opening_hand_swipe_follows_the_new_hand(self):
        assist = (OVERLAY / "ChimeraTableAssist.kt").read_text(encoding="utf-8")
        self.assertIn("pointerInput(pos, n)", assist)  # Dec 29: not the step, which restarted a swipe

    def test_strip_overlay_exists(self):
        strip = (OVERLAY / "ChimeraStackStrip.kt").read_text(encoding="utf-8")
        self.assertIn("internal fun ChimeraStackStripLine(", strip)
        self.assertIn("internal fun ChimeraStackCardDialog(", strip)


if __name__ == "__main__":
    unittest.main()
