"""Owner's frozen games, Dec 26: the block screen must open for every attack."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PATCH = (ROOT / "scripts/patch_block_guard.py").read_text()
BUILD = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()
FLOW = (ROOT / ".github/workflows/arcana-forge-apk.yml").read_text()


def test_the_latch_is_per_turn_and_per_offer():
    assert "turn != this.turn || (offered && !this.offered)" in PATCH
    assert "argentumBlockGuard.onStep(snapshot.stepKey, snapshot.turnNumber," in PATCH


def test_a_hidden_prompt_comes_back_and_is_logged():
    assert "argentumBlockGuard.release()" in PATCH and "offered again" in PATCH


def test_the_build_applies_it_and_ci_runs_the_replayed_games():
    assert BUILD.index("patch_table_assist.py") < BUILD.index("patch_block_guard.py")
    assert "ChimeraBlockGuardTest.kt" in BUILD
    assert "com.arcanatable.ChimeraBlockGuardTest" in FLOW and "com.arcanatable.ArgentumBlockSubmissionGuardTest" in FLOW
