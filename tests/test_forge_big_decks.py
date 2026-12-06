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
    assert "BIG_LIBRARIES = 300" in s and "HUGE_LIBRARY = 300, KEPT_ON_TOP = 40" in s
    assert "leavingLibrary" in s and "!game.isSimulationCopy()" in s


def test_proof_plays_a_10000_card_deck_under_512_mb():
    s = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "-Xmx512m" in s.split("HugeDeckProof")[0].rsplit("timeout", 1)[1]
    assert not (ROOT / ".bigmem-only").exists()


def test_lazy_library_patch_runs_after_the_big_deck_patch():
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_big_decks.py") < s.index("patch_forge_lazy_library.py") < s.index("mvn -B -q"), script


def test_lazy_library_cards_are_only_plain_cards_with_nothing_active_in_a_library():
    s = (ROOT / "scripts/patch_forge_lazy_library.py").read_text()
    for guard in ("rules.getSplitType() != CardSplitType.None", "hasFunctionalVariants()", 'contains("*")',
                  '"Changeling"', '"EffectZone"', '"CharacteristicDefining"', '"TriggerZones"', '"ActiveZones"',
                  '"ActivationZone"', "sectionSize >= 300", "c.chimeraWake(); // Chimera: a lazily created library card gets its abilities before it moves"):
        assert guard in s, guard
