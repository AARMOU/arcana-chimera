"""Owner, Dec 29: a 311 s wait on turn 43 (Rebbec, Mirror Box and Ironheart copies, 150 permanents)."""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LOOK = (ROOT / "scripts/patch_forge_board_look_speed.py").read_text(encoding="utf-8")
SELF = (ROOT / "scripts/patch_forge_self_rule_speed.py").read_text(encoding="utf-8")
PROOF = (ROOT / "scripts/forge_host_proof.sh").read_text(encoding="utf-8")
BUILD = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text(encoding="utf-8")


def test_phone_and_proof_use_the_same_engine_in_the_same_order():
    for text in (BUILD, PROOF):
        order = [text.index(n) for n in ("patch_forge_undo_casts.py", "patch_forge_board_look_speed.py", "patch_forge_self_rule_speed.py")]
        assert order == sorted(order)


def test_the_board_is_timed_and_every_shortcut_checked():
    runs = re.findall(r"timeout[^\n]*\\\n  org\.arcanachimera\.forgehost\.ArtifactBoardProbe[^\n]*", PROOF)
    assert len(runs) == 2
    assert runs[0].rstrip().endswith(" 600") and "-Dchimera.checkStatics=true" in runs[1]


def test_each_shortcut_stops_on_a_difference():
    assert LOOK.count("throw new IllegalStateException") == 3
    assert SELF.count("throw new IllegalStateException") == 2 and "throw new AssertionError" in SELF


def test_only_keywords_that_add_no_way_to_cast_skip_the_stack_look():
    plain = LOOK[LOOK.index("CHIMERA_NO_NEW_SPELL"):LOOK.index("CHIMERA_KEYWORD_ONLY_KEYS")]
    for keyword in ("Flashback", "Escape", "Warp", "Evoke", "Replicate", "Madness", "Emerge"):
        assert keyword not in plain


def test_the_slow_card_families_are_watched():
    assert "patch_forge_condition_speed.py" in BUILD and "patch_forge_condition_speed.py" in PROOF
    assert PROOF.count("SlowCardAudit \"$FORGE") == 2 and "-DfailOver=" in PROOF


def test_convoke_and_improvise_are_priced():
    assert "patch_forge_helper_price.py" in BUILD and "patch_forge_helper_price.py" in PROOF


def test_filter_lands_are_checked_against_every_way_to_tap():
    audit = PROOF.index("forgehost.ManaPriceAudit")
    assert audit < PROOF.index("Z-filter-random") and "filter-boards.tsv" in PROOF
    host = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text(encoding="utf-8")
    assert "|| payableWithFilters(sa, me)" in host and "askToPayWithLife(input, paidFor, you, life, () -> tapAndPay" in host


def test_color_and_shared_type_conditions_are_kept():
    text = (ROOT / "scripts/patch_forge_condition_speed.py").read_text(encoding="utf-8")
    assert "chimeraSafeLate" in text and "sharesCreatureTypeWith" in text


def test_ai_waits_on_ordinary_boards():
    for text in (BUILD, PROOF):
        assert text.index("patch_forge_condition_speed.py") < text.index("patch_forge_card_load_once.py") < text.index("patch_forge_same_thought.py")
    assert "forgehost.CardLoadAudit" in PROOF
    thought = (ROOT / "scripts/patch_forge_same_thought.py").read_text(encoding="utf-8")
    assert thought.count("throw new IllegalStateException") == 2 and "sameLuck" in thought
