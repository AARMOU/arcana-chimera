"""Fast tests for Quick Studio during games with other people (owner, Nov 29)."""
import importlib.util
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OVERLAY = ROOT / "arcana-overlay/app/src/main/java/com/arcanatable"


def load_patch():
    spec = importlib.util.spec_from_file_location("patch_quick_studio", ROOT / "scripts/patch_quick_studio.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class QuickStudioTests(unittest.TestCase):
    def test_build_copies_and_patches(self):
        build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")
        self.assertIn("ChimeraTableAssist ChimeraQuickStudio; do", build)
        self.assertIn('scripts/patch_quick_studio.py" "$APP"', build)
        self.assertLess(build.index("patch_table_assist.py"), build.index("patch_quick_studio.py"))

    def test_panel_contents(self):
        panel = (OVERLAY / "ChimeraQuickStudio.kt").read_text(encoding="utf-8")
        for piece in ("SCREEN_PIECES.forEach", "studio.quickChange", "ChimeraDrawer.set", "turnLabel = mode", "look.write"):
            self.assertIn(piece, panel)
        self.assertIn("if (needsYou && !wasNeeded)", panel)  # closes when the game needs you

    def test_patch_is_fail_closed(self):
        patch = load_patch()
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "src/main/java/com/arcanatable"
            src.mkdir(parents=True)
            (src / "StudioControls.kt").write_text("nothing here", encoding="utf-8")
            (src / "MainActivity.kt").write_text("nothing here", encoding="utf-8")
            (src / "ChimeraQuickStudio.kt").write_text("", encoding="utf-8")
            with self.assertRaises(ValueError):
                patch.patch(Path(tmp))
            self.assertEqual((src / "StudioControls.kt").read_text(encoding="utf-8"), "nothing here")

    def test_patch_applies_to_anchors(self):
        patch = load_patch()
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "src/main/java/com/arcanatable"
            src.mkdir(parents=True)
            (src / "ChimeraQuickStudio.kt").write_text("", encoding="utf-8")
            for name, edits in patch.EDITS.items():
                (src / name).write_text("// head\n" + "".join(old + "\n" for old, _ in edits), encoding="utf-8")
            patch.patch(Path(tmp))
            main = (src / "MainActivity.kt").read_text(encoding="utf-8")
            self.assertIn("ChimeraQuickStudio.open=true", main)
            self.assertNotIn("Arcana Studio is available after this game.", main)
            self.assertIn("passToMyTurnFrom==null", main)
            studio = (src / "StudioControls.kt").read_text(encoding="utf-8")
            self.assertIn("fun quickChange(", studio)
            self.assertIn("fun applyKeepingDraft(", studio)
            with self.assertRaises(ValueError):
                patch.patch(Path(tmp))  # never twice


if __name__ == "__main__":
    unittest.main()
