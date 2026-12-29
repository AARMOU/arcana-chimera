"""Owner, Dec 28: green on a card means it can be played or used now."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HOST = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text(encoding="utf-8")
PATCH = (ROOT / "scripts/patch_play_highlight.py").read_text(encoding="utf-8")
HAND = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraHandCards.kt").read_text(encoding="utf-8")


def test_the_picked_card_is_not_green():
    assert "border(3.dp, Mint" not in HAND
    assert HAND.count("Modifier.chimeraPicked()") >= 2


def test_every_offer_and_every_auto_pass_stop_checks_targets():
    assert HOST.count("hasLegalTargets(sa)") == 3  # canRespond, canActNow and the offers
    assert 'put("chimeraWhyNot"' in HOST and "chimeraWhyNot" in PATCH


def test_the_patch_is_part_of_the_build():
    assert "patch_play_highlight.py" in (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")


def test_opening_hand_cards_are_large():
    assist = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraTableAssist.kt").read_text(encoding="utf-8")
    assert "minOf(maxWidth * 0.78f, maxHeight / 1.4f)" in assist
