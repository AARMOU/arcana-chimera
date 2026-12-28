"""Owner, Dec 28: which card is the copy, commanders by their own name, and the display audit."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HOST = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
PATCH = (ROOT / "scripts/patch_copies.py").read_text()
APP = ROOT / "arcana-overlay/app/src/main/java/com/arcanatable"


def test_a_copy_is_told_by_the_engine_not_by_card_names():
    body = HOST[HOST.index("static String copyKind(Card c)"):][:600]
    for part in ("isFaceDown", "getCopiedPermanent", "isCopiedSpell", "isCloned"):
        assert part in body, part


def test_the_tag_is_on_every_screen_that_draws_a_card():
    for file in ("TableBoardViews.kt", "ArgentumCardPick.kt", "ArgentumCombatBoard.kt", "CombatStackBoard.kt", "TableArgentum.kt", "BattlefieldLayout.kt"):
        assert file in PATCH, file
    marks = (APP / "ChimeraCardMarks.kt").read_text()
    assert "fun ChimeraCopyBadge(" in marks and "card.copyNote?.let { parts += it }" in marks  # cards and text lists
    assert "card.facts.forEach { ZoomChip(" in (APP / "ChimeraChoice.kt").read_text()


def test_commander_damage_uses_the_same_name_everywhere():
    assert 'put("commanderName", ownName(e.getKey()))' in HOST
    assert "card.ownCardName to combatPower(card)" in PATCH and "commanderDamageReceived[it.ownCardName]" in PATCH


def test_secret_choices_come_from_forges_view():
    facts = HOST[HOST.index("static Facts facts(Card c, Player viewer)"):HOST.index("private static String join(")]
    assert "v.getChosenType()" in facts and "c.getChosenType()" not in facts
    assert "v.getChosenNumber()" in facts and "c.getChosenNumber()" not in facts


def test_proofs_and_engine_speed_are_in_the_build():
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()
    assert "CopyProof FactsProof" in proof
    assert "patch_forge_replacement_speed.py" in proof and "patch_forge_replacement_speed.py" in build
    assert build.index("patch_two_commanders.py") < build.index("patch_copies.py")


def test_an_answered_question_is_never_shown_again():
    assert "if (pending == d && !d.id().equals(answeredId)) sink.accept(shown);" in HOST
    assert "answeredId = d.id();" in HOST


def test_a_returned_token_and_an_empty_hand_are_explained():
    assert "A token won't reach your hand" in HOST
    assert "was a token, so it left the game" in HOST
    assert "you have no card in hand that it can put onto the battlefield" in HOST
