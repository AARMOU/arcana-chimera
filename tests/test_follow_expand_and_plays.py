"""Fast tests for the owner's Nov 29 pair: played-card events from Forge, and the table view opening the active board."""
import importlib.util
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HOST = ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java"
SOAK = ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/SoakTest.java"
ASSIST = ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraTableAssist.kt"


def load_patch():
    spec = importlib.util.spec_from_file_location("patch_follow_expand", ROOT / "scripts/patch_follow_expand.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class PlayedCardEventsTests(unittest.TestCase):
    def test_host_sends_argentum_shaped_events(self):
        host = HOST.read_text(encoding="utf-8")
        self.assertNotIn('.put("events", new JSONArray())', host)  # the old always-empty list
        self.assertIn('update.put("events", plays);', host)
        self.assertIn("unsendPlays(plays)", host)
        self.assertIn("game.subscribeToEvents(new PlayLedger(game));", host)
        for kind in ('"spellCast"', '"permanentEntered"', '"abilityTriggered"', '"abilityActivated"',
                     '"creatureAttacked"', '"creatureDied"', '"lifeChanged"'):
            self.assertIn(kind, host)
        for field in ('"spellId"', '"spellName"', '"cardId"', '"cardName"', '"sourceId"', '"sourceName"', '"abilityDescription"', '"isYours"'):
            self.assertIn(field, host)
        self.assertIn('"Face-down spell"', host)  # a face-down spell's name stays hidden

    def test_soak_checks_the_plays(self):
        soak = SOAK.read_text(encoding="utf-8")
        self.assertIn('"FAIL PLAYS no opponent spell reported in "', soak)
        self.assertIn('"FAIL PLAYS no land play reported in "', soak)


class FollowExpandTests(unittest.TestCase):
    def test_build_runs_it_after_table_assist(self):
        build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")
        self.assertIn('scripts/patch_follow_expand.py" "$APP"', build)
        self.assertLess(build.index("patch_table_assist.py"), build.index("patch_follow_expand.py"))

    def test_overlay_has_the_jump_window(self):
        self.assertIn("fun justJumped(", ASSIST.read_text(encoding="utf-8"))

    def test_patch_is_fail_closed(self):
        patch = load_patch()
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "src/main/java/com/arcanatable"
            src.mkdir(parents=True)
            (src / "ChimeraTableAssist.kt").write_text(ASSIST.read_text(encoding="utf-8"), encoding="utf-8")
            (src / "TableBoardViews.kt").write_text("nothing here", encoding="utf-8")
            (src / "TableMainLayout.kt").write_text("nothing here", encoding="utf-8")
            with self.assertRaises(ValueError):
                patch.patch(Path(tmp))
            self.assertEqual((src / "TableMainLayout.kt").read_text(encoding="utf-8"), "nothing here")

    def test_patch_applies_to_anchors(self):
        patch = load_patch()
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "src/main/java/com/arcanatable"
            src.mkdir(parents=True)
            (src / "ChimeraTableAssist.kt").write_text(ASSIST.read_text(encoding="utf-8"), encoding="utf-8")
            for name, edits in patch.EDITS.items():
                (src / name).write_text("// head\n" + "".join(old for old, _ in edits), encoding="utf-8")
            patch.patch(Path(tmp))
            views = (src / "TableBoardViews.kt").read_text(encoding="utf-8")
            self.assertIn("LaunchedEffect(chimeraAutoExpand, turnNumber)", views)
            layout = (src / "TableMainLayout.kt").read_text(encoding="utf-8")
            self.assertIn("chimeraAutoExpand = if (chimeraExpanded.isEmpty()) null else index in chimeraExpanded", layout)
            self.assertIn("!ChimeraFollow.justJumped()", layout)
            with self.assertRaises(ValueError):  # not twice
                patch.patch(Path(tmp))


if __name__ == "__main__":
    unittest.main()
