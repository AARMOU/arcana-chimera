import contextlib
import io
import json
import runpy
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
from catalog_metadata import enrich, update
from patch_catalog_legality import EDITS, patch
from patch_forge_game_changers import ADDED, REMOVED, patch as patch_list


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
            self.assertIn("commander: Boolean = !ChimeraFormats.on", filters)
            self.assertNotIn("val commanderLegalOnly: Boolean = false", filters)
            self.assertIn("if (!ChimeraFormats.on) Column {", (root / "DeckBuilderFilters.kt").read_text())
            screen = (root / "DeckBuilderScreen.kt").read_text()
            self.assertEqual(screen.count("Banned in Commander"), 2)
            self.assertEqual(screen.count("if (!ChimeraFormats.on && card.commanderLegal == false) {"), 2)

    def scryfall(self, cards):
        """Runs scryfall_images.py on [cards] instead of the network: (picture names, catalog by name)."""
        class Reply(io.BytesIO):
            pass
        listing = {"data": [{"type": "oracle_cards", "download_uri": "https://data.scryfall.io/x"}]}

        def urlopen(request, **_):
            url = request if isinstance(request, str) else request.full_url
            return Reply(json.dumps(listing if "bulk-data" in url else cards).encode())
        with tempfile.TemporaryDirectory() as d:
            out, meta = Path(d) / "i.tsv", Path(d) / "m.jsonl"
            with mock.patch("urllib.request.urlopen", urlopen), mock.patch.object(sys, "argv", ["x", str(out), str(meta)]), \
                    contextlib.redirect_stdout(io.StringIO()):
                runpy.run_path(str(ROOT / "scripts/scryfall_images.py"), run_name="__main__")
            pictures = dict(l.split("\t") for l in out.read_text().splitlines())
            return pictures, {json.loads(l)["name"]: json.loads(l) for l in meta.read_text().splitlines()}

    def test_a_token_never_replaces_the_card_of_its_name(self):
        def entry(layout, status, img):
            return {"name": "Ajani's Pridemate", "layout": layout, "legalities": {"commander": status},
                    "image_uris": {"normal": f"https://cards.scryfall.io/{img}"}}
        card, token = entry("normal", "legal", "card"), entry("token", "not_legal", "token")
        playtest = entry("normal", "not_legal", "playtest")
        for order in ([card, token], [token, card], [playtest, token, card], [card, playtest]):
            pictures, catalog = self.scryfall(order)
            self.assertEqual(catalog["Ajani's Pridemate"]["legalities"]["commander"], "legal")
            if playtest not in order:
                self.assertTrue(pictures["Ajani's Pridemate"].endswith("/card"))
        pictures, catalog = self.scryfall([dict(token, name="Treasure")])
        self.assertIn("Treasure", pictures)  # tokens keep their pictures
        self.assertNotIn("Treasure", catalog)

    def test_game_changers_december_2026(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "forge-gui/res/lists/gamechangers.txt"
            path.parent.mkdir(parents=True)
            path.write_text("\n".join([f"Card {i}" for i in range(48)] + REMOVED + ["Mana Drain # already there"]) + "\n")
            self.assertEqual(patch_list(d), 58)
            first = path.read_text()
            self.assertEqual(patch_list(d), 58)  # running it twice changes nothing
            self.assertEqual(path.read_text(), first)
            self.assertEqual(first.count("Mana Drain"), 1)
            self.assertFalse(any(n in first for n in REMOVED))
            self.assertTrue(all(n in first for n in ADDED))


if __name__ == "__main__":
    unittest.main()
