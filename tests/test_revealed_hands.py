"""Owner, Dec 20 ("how it works when a player plays with their hand revealed"): Telepathy and the like show the hand."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HOST = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()


def test_host_sends_only_the_hand_cards_forge_lets_you_see():
    assert 'if (z == ZoneType.Hand && viewer != null && p != viewer) {' in HOST
    # Dec 23: only while the card's own view also says it is in that hand (cards between zones stay private)
    hand = HOST[HOST.index('if (z == ZoneType.Hand && viewer != null && p != viewer) {'):][:900]
    assert "ZoneType.Hand" in hand[60:] and "view.canBeShownTo(viewer.getView())) {" in hand
    assert hand.index("canBeShownTo") < hand.index("ids.put(cardId(c))")


def test_scenario_checks_both_with_and_without_telepathy():
    scen = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/PromptScenarios.java").read_text()
    assert '"Z-hand-revealed"' in scen and "for (boolean telepathy : new boolean[]{true, false})" in scen


def test_app_shows_them_as_revealed_and_build_runs_it():
    patch = (ROOT / "scripts/patch_revealed_hands.py").read_text()
    assert 'revealed = if (serverId != state.optString(\\"viewingPlayerId\\")) handVisible else emptyList()' in patch
    assert "patch_revealed_hands.py" in (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()


def test_forge_reveals_reach_the_player():
    # Owner, Dec 20: "look at / reveal" effects (Peek...) were dropped by the GUI stand-in
    assert 'case "reveal": revealed(args); return null;' in HOST
    assert '.put("type", "chimeraRevealCards")' in HOST
    scen = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/PromptScenarios.java").read_text()
    assert '"Z-peek-reveal"' in scen


def test_dropped_card_messages_fail_the_soak_test():
    assert 'if (!DISPLAY_ONLY.contains(name) && carriesCards(args)) {' in HOST
    assert 'defaultedPrompts.add("dropped " + name);' in HOST
    assert '"reveal"' not in HOST[HOST.index("DISPLAY_ONLY = "):HOST.index("static boolean carriesCards")]


def test_app_shows_reveals_in_a_window():
    kt = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraRevealedCards.kt").read_text()
    features = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraFeatures.kt").read_text()
    patch = (ROOT / "scripts/patch_revealed_hands.py").read_text()
    assert "fun receive(message: JSONObject, popup: Boolean = true)" in kt and "fun BoxScope.ChimeraRevealedPopup(" in kt and "ChimeraRevealedCardsWindow" not in features
    assert '"chimeraRevealCards" -> ChimeraRevealedCards.receive(incoming)' in patch
    assert "ChimeraRevealedCards.kt" in (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()


def test_reveals_have_a_window_that_fits_the_cards():
    # Owner, Dec 26: "it blocks the whole screen with the card small in the corner"
    kt = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraRevealedCards.kt").read_text()
    assert "CardZoneDialog(" not in kt and "ChimeraRevealLayout.fit(" in kt
    assert "ChimeraRevealLayoutTest.kt" in (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()
    assert "com.arcanatable.ChimeraRevealLayoutTest" in (ROOT / ".github/workflows/arcana-forge-apk.yml").read_text()
