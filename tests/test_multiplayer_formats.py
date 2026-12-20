"""Owner, Dec 20: "I want all the newly added formats available in multiplayer"."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PATCH = (ROOT / "scripts/patch_multiplayer_formats.py").read_text()
SIXTY = (ROOT / "scripts/patch_sixty_card_formats.py").read_text()
KT = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraFormats.kt").read_text()
HOST = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
BUILD = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()


def test_build_runs_it_after_the_formats_patch():
    assert BUILD.index("patch_sixty_card_formats.py") < BUILD.index("patch_multiplayer_formats.py")


def test_play_no_longer_limits_sixty_card_formats_to_one_ai():
    assert "60-card formats: 1 against 1" not in SIXTY
    assert "if (!ChimeraFormats.on) PlayOption(\"Multiplayer\"" not in SIXTY
    assert "chimeraAiDeckIds, levels, savedDecks, offlineAiCount" in SIXTY


def test_both_hosts_and_both_guest_checks_use_the_room_format():
    assert PATCH.count("ChimeraFormats.deckProblem(room.format,") == 2  # Wi-Fi and online friends
    assert "for msg in (\" a multiplayer game.\", \".\"):" in PATCH       # Wi-Fi and online hosts
    assert 'room.format = roomFormat' in PATCH and '.put("format", format)' in PATCH


def test_a_room_is_one_format():
    assert "every player needs a deck of the same format" in HOST
    assert 'return if (commander.isNullOrBlank()) "This room plays Commander.' in KT
    assert 'if (!commander.isNullOrBlank() || cards.size < 60)' in KT


def test_no_bracket_for_sixty_card_seats():
    bracket = (ROOT / "scripts/patch_commander_bracket.py").read_text()
    assert 'if (kind == "waiting" || seat.commander == null) 0' in bracket
