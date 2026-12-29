"""Owner, Dec 28: undo takes casts back; the table stays where you scroll it."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HOST = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text(encoding="utf-8")


def test_every_prompt_the_host_passes_is_marked_for_undo():
    # both places where the host answers a priority prompt by itself
    assert HOST.count("lastAutoPassed = input;") == HOST.count("promptPassedFor(you.getPlayer())") == 2


def test_the_real_game_undo_check_and_the_patches_are_in_the_build():
    build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")
    assert "patch_forge_undo_casts.py" in build and "patch_table_scroll.py" in build
    scenarios = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/PromptScenarios.java").read_text(encoding="utf-8")
    assert '"Z-undo-casts"' in scenarios
