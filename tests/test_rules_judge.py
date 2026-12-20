"""Owner, Dec 19 (rules judge): the game log says why a card left the battlefield, with the rule."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HOST = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
KT = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraJudge.kt").read_text()
BUILD = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()


def test_host_and_app_agree_on_the_line_format():
    assert 'return "⚖ " + text + " ⟦" + rule + "|" + topic + "⟧";' in HOST
    assert 'line.startsWith("⚖ ")' in KT and 'lastIndexOf(" ⟦")' in KT


def test_host_names_the_state_based_action_rules():
    for rule in ("704.5f", "704.5g", "704.5h", "704.5i", "704.5j", "704.5m", "903.9a", "601.2h", "608.2"):
        assert f'"{rule}"' in HOST, rule


def test_destroy_is_told_from_sacrifice():
    # Forge's destroy() goes through sacrificeDestroy(): checking sacrifice first called Decimate's victims "sacrificed"
    assert HOST.index('calls.contains("GameAction.destroy") ? "destroyed"') < HOST.index('calls.contains("GameAction.sacrifice")')


def test_the_combat_scenario_requires_the_reason():
    scen = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/PromptScenarios.java").read_text()
    assert 'judgeLine(state, "Grizzly Bears")' in scen and '"704.5g"' in scen


def test_build_wires_the_log_dialog():
    assert BUILD.index("ChimeraJudge.kt") < BUILD.index("patch_rules_judge.py")
