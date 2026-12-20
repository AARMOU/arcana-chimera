"""Owner, Dec 20 ("how it works when a player plays with their hand revealed"): Telepathy and the like show the hand."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HOST = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()


def test_host_sends_only_the_hand_cards_forge_lets_you_see():
    assert 'if (z == ZoneType.Hand && viewer != null && p != viewer) {' in HOST
    assert 'if (c.getView().canBeShownTo(viewer.getView())) { ids.put(cardId(c));' in HOST


def test_scenario_checks_both_with_and_without_telepathy():
    scen = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/PromptScenarios.java").read_text()
    assert '"Z-hand-revealed"' in scen and "for (boolean telepathy : new boolean[]{true, false})" in scen


def test_app_shows_them_as_revealed_and_build_runs_it():
    patch = (ROOT / "scripts/patch_revealed_hands.py").read_text()
    assert 'revealed = if (serverId != state.optString(\\"viewingPlayerId\\")) handVisible else emptyList()' in patch
    assert "patch_revealed_hands.py" in (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()
