"""Owner, Dec 28: revealed cards act like played cards, pop-up options have room to tap, and nothing carries over between games."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "arcana-overlay/app/src/main/java/com/arcanatable"
BUILD = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")


def read(p):
    return p.read_text(encoding="utf-8")


def test_the_reveal_popup_has_no_button_and_closes_by_itself():
    popup = read(APP / "ChimeraRevealedCards.kt").split("fun BoxScope.ChimeraRevealedPopup(")[1].split("object ChimeraCardPopups")[0]
    assert "CLOSE" not in popup and "Button(" not in popup
    assert "delay((seconds * 1000).toLong()); ChimeraRevealedCards.dismiss(shown)" in popup


def test_both_card_popups_are_set_in_options():
    rows = read(APP / "ChimeraRevealedCards.kt").split("fun ChimeraCardPopupRows(")[1]
    for label in ("Played cards", "Played-card time", "Revealed cards", "Revealed-card time"):
        assert f'"{label}"' in rows
    assert "CARD POP-UPS" in read(ROOT / "scripts/patch_card_popups.py")


def test_stops_and_repeated_answers_go_when_the_game_ends():
    play = read(APP / "ChimeraPlay.kt").split("fun TableController.chimeraForgetChoices()")[1].split("\n}")[0]
    for gone in ("ChimeraPhaseStops.clear()", "argentumAutoYes = emptyMap()", "argentumSameTargets = null", "argentumSameOption = null", "argentumAcceptDamageTurn = -1"):
        assert gone in play


def test_a_resumed_game_keeps_its_stops():
    assert 'incoming.optBoolean("chimeraResumed")' in read(ROOT / "scripts/patch_forget_game.py")
    assert 'put("chimeraResumed", true)' in read(ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java")


def test_the_patches_run_in_order():
    names = ["patch_auto_pass_stops.py", "patch_card_popups.py", "patch_forget_game.py", "patch_tap_space.py"]
    at = [BUILD.index(n) for n in names]
    assert at == sorted(at) and "ChimeraTapSpace.kt" in BUILD
