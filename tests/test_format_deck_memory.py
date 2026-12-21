"""Owner, Dec 20: "It doesn't seem to keep the last deck used after a game in the other formats".
Home's effect that restores a format's deck on a switch was keyed on a session-long counter, so it re-ran each time Home
came back (after every game) and put back the deck from the moment of the switch, often none."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PATCH = (ROOT / "scripts/patch_sixty_card_formats.py").read_text()
KT = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraFormats.kt").read_text()


def test_home_applies_a_switch_once():
    assert "ChimeraFormats.takeSwitch()" in PATCH and "if (fresh)" in PATCH
    assert "if (ChimeraFormats.switches > 0)" not in PATCH


def test_take_switch_consumes_it():
    assert "if (appliedSwitches < switches) { appliedSwitches = switches; true to deckAfterSwitch } else false to null" in KT


def test_homes_deck_always_belongs_to_homes_format():
    # Owner, Dec 20: switching to Commander after a 60-card format started a game at 20 life (no Commander deck picked)
    assert "fun fitDeck(context: Context, activeId: String?, savedDecks: List<SavedDeck>): String?" in KT
    assert "ChimeraFormats.fitDeck(context, activeDeckId, savedDecks)" in PATCH


def test_commander_game_needs_your_commander_deck_when_ais_have_one():
    assert "if (!ChimeraFormats.on && setup.you.commander == null && (listOf(setup.ai) + setup.extraAis).any { it.commander != null })" in PATCH
