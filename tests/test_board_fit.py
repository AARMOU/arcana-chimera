"""Fast tests for boards that shrink their cards to fit before scrolling (owner, Nov 29)."""
import importlib.util
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OVERLAY = ROOT / "arcana-overlay/app/src/main/java/com/arcanatable"


def load_patch():
    spec = importlib.util.spec_from_file_location("patch_board_fit", ROOT / "scripts/patch_board_fit.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class BoardFitTests(unittest.TestCase):
    def test_build_copies_and_patches_in_order(self):
        build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")
        self.assertIn("ChimeraQuickStudio ChimeraBoardFit; do", build)
        self.assertLess(build.index("patch_follow_expand.py"), build.index("patch_board_fit.py"))

    def test_on_by_default_with_a_studio_switch(self):
        assist = (OVERLAY / "ChimeraTableAssist.kt").read_text(encoding="utf-8")
        self.assertIn('val boardFit = ChimeraFlag("board_fit", true)', assist)
        self.assertIn("catalogueOpeningHand, boardFit)", assist)  # loaded from saved settings
        self.assertIn("ChimeraBoardFitLook()", (OVERLAY / "ChimeraStudio.kt").read_text(encoding="utf-8"))

    def test_patch_is_fail_closed(self):
        patch = load_patch()
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "src/main/java/com/arcanatable"
            src.mkdir(parents=True)
            (src / "ChimeraBoardFit.kt").write_text("", encoding="utf-8")
            (src / "TableBoardViews.kt").write_text("nothing here", encoding="utf-8")
            (src / "TableMainLayout.kt").write_text("nothing here", encoding="utf-8")
            with self.assertRaises(ValueError):
                patch.patch(Path(tmp))
            self.assertEqual((src / "TableBoardViews.kt").read_text(encoding="utf-8"), "nothing here")

    def test_patch_applies_to_anchors(self):
        patch = load_patch()
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "src/main/java/com/arcanatable"
            src.mkdir(parents=True)
            (src / "ChimeraBoardFit.kt").write_text("", encoding="utf-8")
            for name, edits in patch.EDITS.items():
                (src / name).write_text("// head\n" + "".join(old + "\n" for old, _ in edits), encoding="utf-8")
            patch.patch(Path(tmp))
            views = (src / "TableBoardViews.kt").read_text(encoding="utf-8")
            self.assertIn("WrappingCardStacks(stacks, chimeraCardWidth)", views)
            self.assertIn("val minCardWidth = chimeraTableMin ?:", views)
            self.assertIn("ChimeraAssist.boardFit.value", (src / "TableMainLayout.kt").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
