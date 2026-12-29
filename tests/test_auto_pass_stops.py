"""Owner, Dec 28: Avatar's Wrath passed by during "Pass to my turn", and the command zone question couldn't be set aside."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HOST = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text(encoding="utf-8")
PATCH = (ROOT / "scripts/patch_auto_pass_stops.py").read_text(encoding="utf-8")


def test_the_engine_marks_board_wipes_and_the_app_stops_for_them():
    assert 'item.put("chimeraHitsYou", true)' in HOST
    assert "targetsYours(si, me) || hitsYours(si.getSpellAbility(), me)" in HOST
    assert "chimeraHitsYou" in PATCH and "item.hitsYou ||" in PATCH


def test_the_patch_is_part_of_the_build():
    assert "patch_auto_pass_stops.py" in (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")
