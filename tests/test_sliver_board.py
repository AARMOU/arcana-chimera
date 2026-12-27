"""Owner's Sliver game, Dec 26: additional costs within your mana, and the 66 s attack."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PATCH = (ROOT / "scripts/patch_forge_sliver_board.py").read_text()
HOST = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
PROOF = (ROOT / "scripts/forge_host_proof.sh").read_text()
BUILD = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()


def test_every_repeatable_or_optional_cost_goes_through_the_limit():
    assert "PlayerControllerHuman.chimeraLimit = this::mostPayable;" in HOST
    assert "limit.most(this, sa, cost, max)" in PATCH and "limit.most(this, choosen, o.getCost(), 1)" in PATCH


def test_only_adding_effects_skip_the_order_comparison():
    keys = PATCH[PATCH.index("CHIMERA_ADD_ONLY_KEYS"):PATCH.index("/** Applying it can't take")]
    assert "Remove" not in keys and "CantHave" not in keys and "Gain" not in keys


def test_phone_and_proof_use_the_same_engine_and_the_board_is_checked():
    assert "patch_forge_sliver_board.py" in BUILD and "patch_forge_sliver_board.py" in PROOF
    assert PROOF.count("sliver_turn33_extra.txt") == 1 and "-Dchimera.checkStatics=$CHECK" in PROOF
