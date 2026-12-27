"""Owner, Dec 21: top card any time (Future Sight), revealed tops (Courser of Kruphix), known cards from the hand drawer."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PATCH = (ROOT / "scripts/patch_known_library.py").read_text()
KT = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraKnownLibrary.kt").read_text()


def test_every_players_known_library_cards_are_kept():
    assert 'if (zoneType == "LIBRARY") zone.optJSONArray("positions")?.let { positions ->' in PATCH
    assert "ChimeraKnownLibrary.update(state.optString" in PATCH


def test_each_area_shows_a_top_card_you_may_see():
    assert "ChimeraKnownLibrary.top(player.id)?.let { top ->" in PATCH
    assert 'if (mine) "YOUR TOP CARD" else "TOP OF LIBRARY"' in PATCH


def test_hand_drawer_library_lists_known_cards():
    assert "val chimeraKnown = ChimeraKnownLibrary.known(ChimeraKnownLibrary.viewerId)" in PATCH
    assert 'fun place(position: Int): String' in KT


def test_your_top_card_opens_the_play_window_and_scenario_covers_courser():
    features = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraFeatures.kt").read_text()
    assert "ChimeraKnownLibraryOpener()" in features and "argentumTopLibraryOpen = true" in KT
    scen = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/PromptScenarios.java").read_text()
    assert '"Z-revealed-top"' in scen and "Courser of Kruphix" in scen
    assert "patch_known_library.py" in (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()
