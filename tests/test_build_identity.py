"""Owner, Dec 28: old and new test builds looked the same, so an old one stayed installed unnoticed."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BUILD = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")
FLOW = (ROOT / ".github/workflows/arcana-forge-apk.yml").read_text(encoding="utf-8")


def test_each_build_is_its_own_app_named_by_commit():
    assert '-Parcana.debugApplicationIdSuffix=.t$CHIMERA_ID' in BUILD and '-Parcana.debugLabel=Arcana $CHIMERA_ID' in BUILD
    assert "arcana-test-${{ env.CHIMERA_ID }}" in FLOW


def test_the_finished_apk_is_checked():
    assert "verify_apk_identity.py" in BUILD and (ROOT / "scripts/verify_apk_identity.py").is_file()
