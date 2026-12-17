import json
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
from catalog_metadata import enrich, update
from patch_catalog_legality import EDITS, patch


class CatalogTests(unittest.TestCase):
    def test_unban_and_ban_do_not_change_membership(self):
        rows = [
            {"name": "Griselbrand", "legalFormats": [], "oracleText": "old"},
            {"name": "Example banned card", "legalFormats": ["COMMANDER"]},
        ]
        oracle = {
            "griselbrand": {"name": "Griselbrand", "legalities": {"commander": "legal"}, "oracle_text": "current"},
            "example banned card": {"name": "Example banned card", "legalities": {"commander": "banned"}},
            "not in forge": {"name": "Not in Forge", "legalities": {"commander": "legal"}},
        }
        legacy = {"griselbrand": {"legalFormats": [], "metadata": {"imageUri": "https://example.invalid/art"}}}
        got = list(enrich(rows, oracle, legacy))
        self.assertEqual([r["name"] for r in got], ["Griselbrand", "Example banned card"])
        self.assertEqual(got[0]["legalFormats"], ["COMMANDER"])
        self.assertEqual(got[0]["oracleText"], "current")
        self.assertEqual(got[1]["commanderStatus"], "banned")
        self.assertEqual(got[1]["legalFormats"], [])

    def test_missing_snapshot_preserves_forge_not_legacy_legality(self):
        got = list(enrich([{"name": "Griselbrand", "legalFormats": []}], {}, {"griselbrand": {"legalFormats": ["COMMANDER"]}}))
        self.assertEqual(got[0]["legalFormats"], [])
        self.assertNotIn("commanderStatus", got[0])

    def test_split_alias_and_ambiguous_alias(self):
        oracle = {"a // b": {"name": "A // B", "legalities": {"commander": "legal"}}}
        self.assertEqual(list(enrich([{"name": "A"}], oracle, {}))[0]["legalFormats"], ["COMMANDER"])
        oracle["a // c"] = {"name": "A // C", "legalities": {"commander": "banned"}}
        self.assertNotIn("legalFormats", list(enrich([{"name": "A"}], oracle, {}))[0])

    def test_index_mismatch_fails(self):
        with tempfile.TemporaryDirectory() as d:
            base = Path(d)
            (base / "forge-cards.jsonl").write_text(json.dumps({"name": "A"}) + "\n")
            (base / "forge-cards.index.tsv").write_text("B\tcard\n")
            with self.assertRaises(ValueError):
                update(base, base / "missing")

    def test_patch_anchors_and_visibility(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d) / "src/main/java/com/arcanatable"
            root.mkdir(parents=True)
            for name, edits in EDITS.items():
                (root / name).write_text("\n".join(old for old, _ in edits))
            patch(Path(d))
            filters = (root / "CardFilters.kt").read_text()
            self.assertIn("val commanderLegalOnly: Boolean = false", filters)
            self.assertIn('put("legal", if (commanderLegalOnly) "1" else "0")', filters)
            self.assertIn("Banned in Commander", (root / "DeckBuilderScreen.kt").read_text())


if __name__ == "__main__":
    unittest.main()
