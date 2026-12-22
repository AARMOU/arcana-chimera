"""Owner, Dec 21 (audit of what reaches the screen): counters, designations, command zone, day/night, face-down looks."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PATCH = (ROOT / "scripts/patch_player_status.py").read_text()
KT = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraPlayerStatus.kt").read_text()
HOST = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
SCEN = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/PromptScenarios.java").read_text()


def test_host_sends_every_players_counters_designations_and_day_night():
    assert '.put("chimeraStatus", playerStatus(game, p))' in HOST
    assert '"chimeraDayNight"' in HOST
    for word in ("Monarch", "Initiative", "City's blessing", "ringTempted", "speed"):
        assert word in HOST


def test_app_shows_counters_in_the_trackers_line():
    assert "playerCounters = ChimeraPlayerStatus.counters(source.optJSONObject(" in PATCH
    assert "fun counters(status: JSONObject?): Map<String, Int>" in KT


def test_command_zone_extras_and_day_night_reach_the_table():
    assert '"COMMAND ZONE"' in PATCH and "ChimeraPlayerStatus.commandCards[player.id]" in PATCH
    assert "ChimeraPlayerStatus.dayNight?.let" in PATCH
    assert "ChimeraPlayerStatus.clear()" in PATCH


def test_face_down_visibility_follows_forge_not_who_controls_it():
    assert "canFaceDownBeShownTo(viewer.getView())" in HOST
    assert "c.getController() == youPlayer()" not in HOST
    assert '.put("revealedName", real)' in HOST
    assert "only you can see this" in PATCH
    assert '"Z-visibility"' in SCEN and "Hill Giant|FaceDown" in SCEN and "Grizzly Bears|FaceDown" in SCEN


def test_build_runs_the_patch_after_known_library():
    build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()
    assert build.index("patch_known_library.py") < build.index("patch_player_status.py")
    assert "ChimeraPlayerStatus.kt" in build
