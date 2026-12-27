"""Owner, Dec 13: Treasures showed as Dinosaurs, and "It would also be nifty to choose tokens in the deck editor"."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HOST = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text(encoding="utf-8")
ART = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraArt.kt").read_text(encoding="utf-8")
PICS = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/engine/ChimeraPictures.kt").read_text(encoding="utf-8")
CORE = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/engine/ForgeEngineCore.kt").read_text(encoding="utf-8")
PATCH = (ROOT / "scripts/patch_arcana_for_forge.py").read_text(encoding="utf-8")


def test_tokens_use_a_chosen_picture_then_forges_printing_then_the_name():
    for v in ("c", "src"):
        a = HOST.index(f"String img = {v}.isToken() ? chosenPicture(")
        b = HOST.index(f"if (img == null && {v}.isToken()) img = tokenPicture({v});", a)
        c = HOST.index("if (img == null) img = picture(", b)  # a face-down card you may see: its real face's name (Dec 21)
        assert a < b < c
    assert "ArcanaForgeHost.chosenPictures = java.util.function.BiFunction { name, seat -> ChimeraPictures.chosen(name, seat) }" in CORE
    assert "fun chosen(rawName: String, seatId: String?)" in PICS


def test_token_art_picker_in_the_deck_builder():
    assert "fun ChimeraTokenArtPicker(onDismiss: () -> Unit)" in ART
    assert 'ChimeraArt.set(key, p.image)' in ART and 'val key = "${ChimeraArt.tokenBase(name)} Token"' in ART
    # a double-sided token shows the face with this name, not its front
    assert 'face.optString("name").equals(base, ignoreCase = true)' in ART
    assert 'if (chimeraTokenArt) ChimeraTokenArtPicker { chimeraTokenArt = false }' in PATCH and '"TOKEN ART"' in PATCH


def test_counter_removal_cost_is_asked_and_stuck_questions_are_cancelled():
    # Owner, Dec 13: Lieutenant Commander Data's "Remove three counters from among creatures you control" stopped the game
    assert "input instanceof forge.player.HumanCostDecision.InputSelectCardToRemoveCounter rc" in HOST
    assert "private void askRemoveCounter(" in HOST
    assert "input == autoAnswered && pending == null" in HOST and "cancel(you);" in HOST
    # an answer whose work asks a further question is given once
    assert "if (!claimed.compareAndSet(false, true)) return true;" in HOST
    scenarios = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/PromptScenarios.java").read_text(encoding="utf-8")
    assert '"T-data-counters", "T-data-cancel"' in scenarios
