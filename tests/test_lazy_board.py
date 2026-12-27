"""Build switch isolation and safeguards for the lazy board timing report."""
from contextlib import redirect_stdout
import io
import os
from pathlib import Path
import runpy
import tempfile
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
MOD = runpy.run_path(str(ROOT / "scripts/patch_forge_lazy_blocks.py"))
BENCH = runpy.run_path(str(ROOT / "scripts/benchmark_lazy_board.py"))


class LazyBoardTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)

    def fixture(self):
        for path, old, _ in MOD["PATCHES"]:
            dest = self.root / path
            dest.parent.mkdir(parents=True, exist_ok=True)
            with dest.open("a") as f:
                f.write(old + "\n\n")

    def contents(self):
        return {p: p.read_text() for p in self.root.rglob("*.java")}

    def test_patches_come_after_other_forge_changes(self):
        for name in ("build_arcana_forge_apk.sh", "forge_host_proof.sh"):
            code = (ROOT / "scripts" / name).read_text()
            self.assertLess(code.index("patch_forge_upstream_ai_speed.py"), code.index("patch_forge_lazy_blocks.py"))
            self.assertLess(code.index("patch_forge_lazy_blocks.py"), code.index("mvn -B -q"))

    def test_can_enable_each_option_and_return_to_baseline(self):
        self.fixture()
        with patch.dict(os.environ, {}, clear=True):
            MOD["apply"](self.root)
            defaults = "".join(self.contents().values())
            for key in ("lazyCounts", "lazyBlocks", "lazyPrevention"):
                self.assertIn(f'System.getProperty("chimera.{key}", "true")', defaults)
            self.assertIn('Boolean.getBoolean("chimera.groupLifeUndo")', defaults)
            os.environ["CHIMERA_LAZY_COUNTS"] = "0"
            os.environ["CHIMERA_LAZY_COMBAT"] = "0"
            MOD["apply"](self.root)
            original = self.contents()
            text = "".join(original.values())
            for name in BENCH["FLAGS"]:
                self.assertIn(f'Boolean.getBoolean("chimera.{name}")', text)
            for key, expected in (("CHIMERA_LAZY_COUNTS", 1), ("CHIMERA_LAZY_COMBAT", 2), ("CHIMERA_GROUP_LIFE_UNDO", 1)):
                with patch.dict(os.environ, {key: "1"}):
                    MOD["apply"](self.root)
                    MOD["apply"](self.root)
                    self.assertEqual("".join(self.contents().values()).count('", "true"))'), expected)
                MOD["apply"](self.root)
                self.assertEqual(self.contents(), original)

    def test_changed_source_does_not_leave_partial_edits(self):
        self.fixture()
        (self.root / MOD["AI"]).write_text("unexpected Forge version")
        old = self.contents()
        with self.assertRaises(ValueError):
            MOD["apply"](self.root)
        self.assertEqual(old, self.contents())

    def test_missing_or_mismatched_pairs_do_not_get_timings(self):
        log = ("Forge AI strength LITE, heap 512 MB\n"
               "STORM turn 3 END · waited 12 ms\n"
               "STORM RESULT storm resolved · after seed 12 ms · longest wait 12 ms · prompts 8\n"
               "STORM BOARD Human life 2445 {Cat Token*=1212}\nSTORM CHECK PASS\n")
        (self.root / "pair_life_1_before.log").write_text(log)
        after = self.root / "pair_life_1_after.log"
        with self.assertRaises(ValueError):
            BENCH["compare"](self.root)
        for old, new in (("prompts 8", "prompts 7"), ("life 2445", "life 2444"), ("END", "CLEANUP"),
                         ("PASS", "FAIL"), ("waited 12", "waited 10"), ("LITE", "MAX")):
            after.write_text(log.replace(old, new))
            with self.assertRaises(ValueError):
                BENCH["compare"](self.root)
        after.write_text(log.replace("12 ms", "11 ms"))
        with redirect_stdout(io.StringIO()):
            self.assertEqual(BENCH["compare"](self.root)["life"], [(12, 11, 12, 11)])
