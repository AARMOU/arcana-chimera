"""Owner, Dec 20 ("Why is this card unavailable?"): "Lorien Revealed" vs Forge's "Lórien Revealed" (93 accented names)."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OV = ROOT / "arcana-overlay/app/src/main/java/com/arcanatable"
PATCH = (ROOT / "scripts/patch_card_names.py").read_text()
BUILD = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()


def test_one_name_key_folds_accents():
    kt = (OV / "ChimeraNames.kt").read_text()
    assert "internal fun cardKey(name: String): String" in kt and "Normalizer.Form.NFD" in kt and '.replace("æ", "ae")' in kt


def test_library_lookup_and_both_searches_use_it():
    assert "private val byFolded: Map<String, SupportedCard>\n" in PATCH  # declared before init fills it
    assert "byFolded[cardKey(key)]" in PATCH
    assert PATCH.count("CardQuery.parse(foldNames(query))") == 2
    assert "val q = cardKey(query)" in PATCH and "val name = cardKey(card.name)" in PATCH


def test_format_legality_and_brackets_use_it():
    formats = (OV / "ChimeraFormats.kt").read_text()
    assert "else cardKey(parts[0]) to Legality(" in formats
    assert "private fun key(name: String) = cardKey(name)" in (OV / "ChimeraBracket.kt").read_text()


def test_build_copies_and_patches():
    assert "ChimeraNames.kt" in BUILD and "patch_card_names.py" in BUILD
