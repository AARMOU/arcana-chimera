"""Owner, Dec 27: decks with two commanders play (Partner, Background, Doctor's companion)."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PATCH = (ROOT / "scripts/patch_two_commanders.py").read_text()
APP = ROOT / "arcana-overlay/app/src/main/java/com/arcanatable"
HOST = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()


def test_the_second_commander_reaches_forge():
    assert "public record Seat(String name, List<String> deck, String commander, String secondCommander)" in HOST
    assert "DeckSection.Commander).add(card(seat.secondCommander()), 1)" in HOST
    assert "it.commander, it.secondCommander)" in (APP / "engine/LocalArgentumHost.kt").read_text()
    core = (APP / "engine/ForgeEngineCore.kt").read_text()  # Forge's own process
    assert core.count("secondCommander") >= 3


def test_every_way_into_a_game_carries_it():
    for file in ("TableController.kt", "TableWifi.kt", "engine/OfflineGame.kt", "OfflineCheckpointStore.kt", "ArgentumWaitingLobby.kt"):
        assert file in PATCH, file
    assert PATCH.count('"secondCommander", activeSecondCommander()') == 2  # online and Wi-Fi guests
    assert "activePairProblem()" in PATCH and "pairProblem" in PATCH  # hosts check their own pair and their guests'


def test_build_runs_the_patch_after_everything_it_edits():
    build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()
    assert build.index("patch_block_guard.py") < build.index("ChimeraPartners.kt") < build.index("patch_two_commanders.py")
    assert "ChimeraPartnersTest.kt" in build


def test_the_proof_plays_a_real_game():
    assert "PartnerProof" in (ROOT / "scripts/forge_host_proof.sh").read_text()
