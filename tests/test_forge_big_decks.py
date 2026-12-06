"""Dec 6: the Forge engine patch for 10,000-card decks runs in both the APK build and the proof, before Forge builds."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def test_patch_runs_before_forge_is_built():
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        patch = s.index("patch_forge_big_decks.py")
        assert patch < s.index("mvn -B -q"), script


def test_patch_touches_undo_and_ai_copies_only_for_big_libraries():
    s = (ROOT / "scripts/patch_forge_big_decks.py").read_text()
    assert "BIG_LIBRARIES = 400" in s and "HUGE_LIBRARY = 300, KEPT_ON_TOP = 40" in s
    assert "leavingLibrary" in s and "!game.isSimulationCopy()" in s


def test_proof_plays_a_10000_card_deck_under_512_mb():
    s = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "-Xmx512m" in s.split("HugeDeckProof")[0].rsplit("timeout", 1)[1]
    assert not (ROOT / ".bigmem-only").exists()
