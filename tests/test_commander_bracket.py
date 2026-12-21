"""Owner, Dec 19 (power level): the Commander bracket in the deck builder and online rooms."""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BUILD = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()
KT = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraBracket.kt").read_text()


def test_build_copies_and_patches_after_the_formats():
    assert BUILD.index("patch_sixty_card_formats.py") < BUILD.index("ChimeraBracket.kt") < BUILD.index("patch_commander_bracket.py")


def test_catalog_exports_forges_bracket_lists():
    java = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ForgeCatalogExport.java").read_text()
    for name in ("GAMECHANGERS", "MASS_LAND_DENIAL", "_EXTRA_TURNS_FILE", "CHAINED_EXTRA_TURNS", "COMBOS"):
        assert f"COMMANDER_BRACKET_{name}" in java or name in java
    assert "commander-bracket.tsv" in java and "argentum/commander-bracket.tsv" in KT


def test_same_thresholds_as_forge():
    # CommanderBracketCalculator: 4 for MLD, chained turns, 4+ turns, 4+ GCs, early combos; 3 for GCs, 3 turns, late combos
    assert "mld.isNotEmpty() || cet.isNotEmpty() || et.size >= 4 || gc.size >= 4 || combos.any { it.early }" in KT
    assert "gc.isNotEmpty() || et.size >= 3 || combos.isNotEmpty()" in KT and "et.size >= 2) bracket = 2" in KT


def test_rooms_send_a_number_never_the_deck():
    patch = (ROOT / "scripts/patch_commander_bracket.py").read_text()
    assert '.put("bracket",' in patch and not re.search(r'\.put\("(deck|cards)"', patch)
