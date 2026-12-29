"""Owner, Dec 29: blank cards after a picture outage, and a mulligan swipe that was dropped mid-drag."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "arcana-overlay/app/src/main/java/com/arcanatable"
BUILD = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")


def test_the_build_includes_the_picture_recovery():
    assert "ChimeraPictureHealth.kt" in BUILD and "patch_picture_recovery.py" in BUILD
    patch = (ROOT / "scripts/patch_picture_recovery.py").read_text(encoding="utf-8")
    assert "while (bitmap == null)" in patch and "waitForRecovery()" in patch


def test_nothing_that_moves_with_the_hand_restarts_the_swipe():
    text = (APP / "ChimeraTableAssist.kt").read_text(encoding="utf-8")
    hand = text[text.index("internal fun ChimeraOpeningCatalogue"):text.index("private fun ChimeraBottomBadge")]
    assert "pointerInput(pos, n)" in hand and "animateDpAsState" not in hand and "snapTo" not in hand


def test_only_test_builds_share_pictures():
    main = (ROOT / "scripts/patch_picture_store.py").read_text(encoding="utf-8")
    debug = (ROOT / "arcana-overlay/app/src/debug/AndroidManifest.xml").read_text(encoding="utf-8")
    assert "provider" not in main and "ChimeraPictureProvider" in debug
    assert "patch_picture_store.py" in BUILD and "src/debug/AndroidManifest.xml" in BUILD


def test_game_notes_close_by_themselves_and_problems_do_not():
    patch = (ROOT / "scripts/patch_notes_and_stack_pile.py").read_text(encoding="utf-8")
    assert "ChimeraNotes.add" in patch and "patch_notes_and_stack_pile.py" in BUILD and "ChimeraNotes.kt" in BUILD
    assert "INVALID_ACTION" not in patch and "FORGE_HOST" not in patch
