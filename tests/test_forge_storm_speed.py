"""Dec 9: the Forge speed patch for token/trigger storms runs in the APK build and the proof, and the proof plays the storm."""
from pathlib import Path
import subprocess, sys

ROOT = Path(__file__).resolve().parents[1]


def test_storm_patch_runs_after_the_library_patch_and_before_forge_is_built():
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_lazy_library.py") < s.index("patch_forge_storm_speed.py") < s.index("mvn -B -q"), script


def test_proof_plays_3642_tokens_under_512_mb():
    s = (ROOT / "scripts/forge_host_proof.sh").read_text()
    line = s.split("StormProbe")[0].rsplit("timeout", 1)[1]
    assert "-Xmx512m" in line and "Cat Token*=3642" in line


def test_patch_keeps_every_rule_check_and_only_skips_repeats():
    s = (ROOT / "scripts/patch_forge_storm_speed.py").read_text()
    # the survey falls through to the unchanged per-layer loop whenever it finds anything
    assert "getReplacementList(event, runParams, null).isEmpty()" in s
    assert "runParams.get(AbilityKey.ReplacementEffect) == null" in s
    # conditions are still checked per player / per card
    assert "stAb.checkConditions(StaticAbilityMode.Devotion)" in s
    assert "stAb.checkConditions(StaticAbilityMode.NoCleanupDamage)" in s
    assert "BIG_BOARD" in s and '"Too many permanents to record ("' in s


def test_patch_is_fail_closed():
    s = (ROOT / "scripts/patch_forge_storm_speed.py").read_text()
    assert "sys.exit(" in s and "expected {count} match(es)" in s


def test_host_says_forge_is_still_working_and_reports_a_dead_game():
    s = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
    body = s.split("private void watchBusy(")[1].split("\n    }\n")[0]
    assert "InputLockUI" in body                     # Forge's busy placeholder is not a question for the person
    assert 'startsWith("Game-")' in body             # the game thread itself, not "Game AI Eval"
    assert 'note("Forge is still working' in body    # shown plainly, like other notes (LINK_NOTE)
    assert '"FORGE_HOST"' in body and '"Low memory"' in body   # error, and ForgeRemote starts the next game fresh


def test_token_memory_patch_runs_right_after_the_speed_patch():
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_storm_speed.py") < s.index("patch_forge_token_memory.py") < s.index("mvn -B -q"), script


def test_token_memory_patch_keeps_last_known_copies_sharing_and_views_in_order():
    s = (ROOT / "scripts/patch_forge_token_memory.py").read_text()
    assert "clone.replacing = replacing;" in s                 # a last-known copy still shares replacing objects
    assert "this instanceof forge.game.trigger.WrappedAbility" in s
    assert "CompactEnumMap" in s and "ClassValue" in s          # one shared enum table, not a copy per view
    assert "snapshot.putAll(obj.getProps())" in s               # net-play copy no longer needs an EnumMap
