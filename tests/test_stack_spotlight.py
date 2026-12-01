"""Fast tests for other players' spells shown big, like MTG Arena (owner, Nov 30)."""
import importlib.util
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OVERLAY = ROOT / "arcana-overlay/app/src/main/java/com/arcanatable"


def load_patch():
    spec = importlib.util.spec_from_file_location("patch_stack_spotlight", ROOT / "scripts/patch_stack_spotlight.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class StackSpotlightTests(unittest.TestCase):
    def test_build_copies_and_patches(self):
        build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")
        self.assertIn("ChimeraBoardFit ChimeraStackSpotlight; do", build)
        self.assertLess(build.index("patch_table_assist.py"), build.index("patch_stack_spotlight.py"))

    def test_on_by_default_with_an_option(self):
        assist = (OVERLAY / "ChimeraTableAssist.kt").read_text(encoding="utf-8")
        self.assertIn('val spotlight = ChimeraFlag("stack_spotlight", true)', assist)
        self.assertIn("boardFit, spotlight)", assist)
        self.assertIn("Show other players' spells big", assist)

    def test_view_has_resolve_respond_and_shrink(self):
        view = (OVERLAY / "ChimeraStackSpotlight.kt").read_text(encoding="utf-8")
        for tag in ("chimera-spotlight-resolve", "chimera-spotlight-respond", "chimera-spotlight-shrink", "chimera-spotlight-chip", "chimera-spotlight-targets"):
            self.assertIn(tag, view)
        self.assertIn("t.sendArgentumPriority()", view)
        self.assertIn("ManaSymbolText(rules", view)

    def test_forge_never_skips_a_spell_you_can_answer(self):
        host = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text(encoding="utf-8")
        self.assertIn("return !canRespond(me);", host)

    def test_patch_is_fail_closed(self):
        patch = load_patch()
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "src/main/java/com/arcanatable"
            src.mkdir(parents=True)
            (src / "ChimeraStackSpotlight.kt").write_text("", encoding="utf-8")
            for name in patch.EDITS:
                (src / name).write_text("nothing here", encoding="utf-8")
            with self.assertRaises(ValueError):
                patch.patch(Path(tmp))
            self.assertEqual((src / "ArgentumBackend.kt").read_text(encoding="utf-8"), "nothing here")

    def test_patch_applies_to_anchors(self):
        patch = load_patch()
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "src/main/java/com/arcanatable"
            src.mkdir(parents=True)
            (src / "ChimeraStackSpotlight.kt").write_text("", encoding="utf-8")
            for name, edits in patch.EDITS.items():
                (src / name).write_text("// head\n" + "".join(old + "\n" for old, _ in edits), encoding="utf-8")
            patch.patch(Path(tmp))
            effects = (src / "TableEffects.kt").read_text(encoding="utf-8")
            self.assertIn("ChimeraAssist.stopSpellCast.value || chimeraCanAnswer", effects)
            self.assertIn("delay(1300)", effects)
            self.assertIn("oracleText = card.optString", (src / "ArgentumBackend.kt").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
