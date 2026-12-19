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


def test_storm_guard_runs_last_and_the_proof_tries_go_back_and_call():
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_token_memory.py") < s.index("patch_forge_storm_guard.py") < s.index("mvn -B -q"), script
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "-Dstorm.choice=back -Dstorm.choice2=call" in proof and "offline-you" in proof


def test_warning_offers_the_owners_choices_in_plain_words():
    s = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
    body = s.split("private forge.game.StormGuard.Choice stormWarning(")[1].split("\n    }\n")[0]
    assert "too large to calculate reliably and may crash" in body
    assert "Go back to before it got this big" in body and "if (canGoBack)" in body
    assert "Continue anyway: Forge may run out of memory" in body and "don't warn again this game" in body
    assert "Call the game: it ends now." in body and "every other player resigns" in body
    assert "people > 1" in body          # games with other people: no warning until their vote exists
    assert "stormReport(" in body        # the automatic report, every time
    guard = (ROOT / "scripts/patch_forge_storm_guard.py").read_text()
    assert "extends Error" in guard and "restoreLatest" in guard and "p.concede()" in guard


def test_token_stacks_only_on_the_stacks_test_branch():
    # Owner, Dec 10: the token-stacks engine work stays out of future builds. Dec 11 ("A"): one separate test APK
    # with stacks, from its own branch. Dec 14: merged into main ("Merge the stacks into main"), on by default.
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_ai_board_speed.py") < s.index("patch_forge_token_stacks.py") < s.index("mvn -B -q"), script
    host = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
    assert 'ChimeraStacks.setEnabled(!"false".equals(System.getProperty("chimera.stacks")))' in host
    # Owner, Dec 12: the diagnostics say whether tokens stacked, and why not
    assert '.put("stacks", ' in host and "stacks: %s" in host and "ChimeraStacks.summary(game)" in host
    patch = (ROOT / "scripts/patch_forge_token_stacks.py").read_text()
    assert "NOT_STACKED" in patch and "watched by " in patch


def test_storm_probe_fails_the_proof_when_an_expectation_is_missed():
    s = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/StormProbe.java").read_text()
    for prop in ('"storm.expect"', '"storm.expectEnd"', '"storm.expectWarnings"'):
        assert prop in s
    assert "System.exit(fails.isEmpty() ? 0 : 1)" in s


def test_trigger_batching_runs_after_the_storm_guard_and_the_proof_plays_innkeeper():
    # Owner, Dec 10: the real token deck (Innkeeper) drew at 999 stack objects and took minutes a turn
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_storm_guard.py") < s.index("patch_forge_trigger_batching.py") < s.index("mvn -B -q"), script
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "-Dstorm.extra='Prosperous Innkeeper'" in proof and "Human life 2445 " in proof


def test_trigger_batching_only_combines_plain_triggers_after_twenty():
    s = (ROOT / "scripts/patch_forge_trigger_batching.py").read_text()
    assert "sys.exit(" in s and "expected {count} match(es)" in s
    assert 'Integer.getInteger(\\"chimera.combineAfter\\", 20)' in s or 'Integer.getInteger("chimera.combineAfter", 20)' in s
    assert "decider == null && isMandatory && !regtrig.isStatic()" in s           # optional / choice triggers never wait as one
    assert "OptionalDecider" in s and "usesTargeting()" in s and "UnlessCost" in s
    assert "isWaitingSimultaneous" in s                                          # only onto one still waiting
    assert "CHECK_LOOKUP" in s and "chimera.checkLookup" in s                    # the old lookup stays, for checking
    assert "ChimeraStacks" not in s and "ChimeraCount" not in s                  # nothing from the stacks experiment


def test_ai_combat_speed_runs_after_trigger_batching_and_the_proof_plays_the_ai_turn():
    # Owner, Dec 11 diagnostics: 16+ minutes of "Forge is still working" at the AI's turn after an Innkeeper storm
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_trigger_batching.py") < s.index("patch_forge_ai_combat_speed.py") < s.index("mvn -B -q"), script
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "-Dstorm.fullRound=true" in proof and "Grizzly Bears*30" in proof and "-Dstorm.expectMaxWaitMs=" in proof
    assert "-Dchimera.checkStatics=true" in proof


def test_ai_combat_speed_reuses_static_sources_only_while_the_heuristics_decide():
    s = (ROOT / "scripts/patch_forge_ai_combat_speed.py").read_text()
    assert "sys.exit(" in s and "expected {count} match(es)" in s
    assert "StaticAbilitySources.begin(game)" in s and "StaticAbilitySources.end(game)" in s
    assert "refineAttackWithFlatMonteCarlo(attacker, combat);   // rollouts change the game: outside the scope" in s
    assert "chimera.checkStatics" in s and "went stale" in s
    assert "AITimeoutTracker.check();   // Chimera, Dec 11" in s


def test_identical_tokens_are_priced_once_and_the_proof_plays_a_treasure_board():
    # Owner, Dec 11: a Rocco board of 400 Treasures and Food took 90+ s per update to list what you can do
    host = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
    assert "possibleAbilities(c, z, me)" in host and "pricedKinds" in host and "CHECK_KINDS" in host
    assert "forge.ai.ComputerUtilMana.beginPricing()" in host and "forge.ai.ComputerUtilMana.endPricing()" in host
    ai = (ROOT / "scripts/patch_forge_ai_combat_speed.py").read_text()
    assert "beginPricing" in ai and "reused mana sources went stale" in ai
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "c_a_treasure_sac*300;c_a_food_sac*300" in proof and "-Dchimera.checkKinds=true" in proof


def test_ai_board_speed_runs_after_ai_combat_speed_and_the_proof_plays_a_four_player_round():
    # Owner, Dec 12 diagnostics: AI turns of 10-53 s on a four-player board of about 300 permanents
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_ai_combat_speed.py") < s.index("patch_forge_ai_board_speed.py") < s.index("mvn -B -q"), script
    patch = (ROOT / "scripts/patch_forge_ai_board_speed.py").read_text()
    assert "sys.exit(" in patch and "chimera.checkTraits" in patch and "went stale" in patch
    assert "StaticAbilitySources.holders(" in patch and "cardsWithReplacements" in patch
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert proof.count("-Dstorm.ais=3") >= 2 and "-Dchimera.checkTraits=true" in proof
    probe = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/StormProbe.java").read_text()
    assert 'Integer.getInteger("storm.ais", 1)' in probe


def test_stacks_only_kept_apart_by_cards_that_could_see_the_token():
    # Owner, Dec 12: a Rocco game where nothing stacked ("watched by Rocco" x147); "are there any other instances?"
    patch = (ROOT / "scripts/patch_forge_token_stacks.py").read_text()
    assert "couldSee" in patch and "couldApply" in patch and "SAME_FOR_EVERY_TOKEN" in patch
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "-Dstorm.extra=Rocco, Cabaretti Caterer" in proof and "StackRulesAudit" in proof
    audit = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/StackRulesAudit.java").read_text()
    assert "STACKAUDIT RESULT" in audit and "performTest" in audit and "canReplace" in audit
def test_slow_waits_say_where_forge_is_busy_and_the_proof_plays_the_rocco_turn():
    # Owner, Dec 12: "make slow waits explain themselves"; the Rocco game's 4-5 s per token
    host = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
    assert "static String busyIn(StackTraceElement[] stack)" in host and '" · busy in: "' in host
    patch = (ROOT / "scripts/patch_forge_ai_board_speed.py").read_text()
    assert "StaticAbilityMode.MinMaxBlocker)) {" in patch and "StaticAbilitySources.holders(game)" in patch
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "Academy Manufactor;Prosperous Innkeeper" in proof and "Human life 467 " in proof


def test_a_forge_crash_ends_the_game_at_once_and_says_what_failed():
    # Owner, Dec 12: "Forge is still working" for 55 s after the game loop had died, and no error in the diagnostics
    host = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
    assert "class CrashHandler implements Thread.UncaughtExceptionHandler" in host
    assert host.count("installCrashHandler();") >= 2 and "Forge hit an error and stopped this game" in host
    body = host.split("private void watchBusy(")[1].split("\n    }\n")[0]
    assert 'startsWith("forge.game.")' in body      # an idle pool thread is not a running game
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "-Dstorm.crash=true" in proof


def test_a_timed_out_ai_evaluation_never_runs_next_to_the_game_and_the_owners_decks_play_whole_games():
    # Owner, Dec 12 (turn 31): Forge gave up on a slow AI evaluation after 2 s and went on while it kept changing the game
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_ai_board_speed.py") < s.index("patch_forge_ai_eval_wait.py") < s.index("mvn -B -q"), script
    patch = (ROOT / "scripts/patch_forge_ai_eval_wait.py").read_text()
    assert "while (t.isAlive() && System.nanoTime() - waitStart < TimeUnit.SECONDS.toNanos(60))" in patch
    assert "t.join(2000); // 2 seconds wait" in patch    # the anchor it replaces
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    step = proof.split("seat0=ai")[0].rsplit("timeout 1500s", 1)[1]
    assert "-Dchimera.aiTimeout=1" in step and "rocco.txt" in step and "sliver.txt" in step
    for deck in ("rocco", "pantlaza", "sliver", "minstrel"):
        lines = (ROOT / f"forge-host/decks/{deck}.txt").read_text().splitlines()
        assert lines[0].startswith("COMMANDER ")
        assert 1 + sum(int(l.split(" ", 1)[0]) for l in lines[1:] if l.strip()) == 100, deck
    soak = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/SoakTest.java").read_text()
    assert 'return "FAIL FORGE_CRASH' in soak


def test_spells_stack_options_skip_the_whole_board_passes_only_when_no_stack_static_could_apply():
    # Owner, Dec 12: the Sliver AI's turns (Hatchery Sliver made every spell's options cost two whole-board passes)
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_ai_eval_wait.py") < s.index("patch_forge_stack_statics_speed.py") < s.index("mvn -B -q"), script
    patch = (ROOT / "scripts/patch_forge_stack_statics_speed.py").read_text()
    # Forge upgrade (Dec 19): Forge's own check (#12520) decides the skip; Chimera keeps counting it and comparing it
    # against the full passes under -Dchimera.checkStatics=true
    assert "hasStaticAbilityAffectingCard" in patch and "chimeraCheckStackSkip" in patch
    assert "CHIMERA_STACK_SKIPS.incrementAndGet()" in patch and "chimeraStackStaticsReach" not in patch
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "-Dchimera.checkStatics=true" in proof.split("StackStaticsAudit")[0].rsplit("timeout", 1)[1]
    audit = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/StackStaticsAudit.java").read_text()
    assert "n[0] >= 50" in audit and "run with -Dchimera.checkStatics=true" in audit


def test_each_token_entering_costs_less_and_every_replacement_card_is_checked_against_the_old_way():
    # Owner, Dec 12 ("Cheaper" rather than stacking Treasures, Food and Clues)
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_stack_statics_speed.py") < s.index("patch_forge_token_entry_speed.py") < s.index("mvn -B -q"), script
    patch = (ROOT / "scripts/patch_forge_token_entry_speed.py").read_text()
    assert "chimeraSameReplacers" in patch and "chimeraTextFrom" in patch and "c.updateKeywordsCache(c.getCurrentState())" in patch
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "-Dchimera.checkStatics=true" in proof.split("EnterReplacementAudit")[0].rsplit("timeout", 1)[1]
    audit = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/EnterReplacementAudit.java").read_text()
    assert "n[0] >= 500 && n[2] >= 500" in audit


def test_nothing_changes_the_game_from_another_thread_while_it_runs_and_waiting_triggers_cant_end_it():
    # Owner, Dec 13 (turn 21): ConcurrentModificationException in TriggerHandler.collectTriggerForWaiting
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_token_entry_speed.py") < s.index("patch_forge_waiting_triggers_safe.py") < s.index("mvn -B -q"), script
    patch = (ROOT / "scripts/patch_forge_waiting_triggers_safe.py").read_text()
    assert "for (int i = 0; i < waitingTriggers.size(); i++)" in patch
    host = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
    assert "awaitOnGameThread((CountDownLatch) args[0])" in host and "((CountDownLatch) args[0]).await()" not in host
    assert "if (!onGameThread(this::emitSafelyHere)) scheduleSelf();" in host
    assert "if (!onGameThread(work)) work.run();" in host
    ask = host.split("private JSONObject ask(")[1].split("\n    }\n")[0]
    assert "primary.waitingGameThread = null;" in ask and "primary.waitingGameThread = waitingBefore;" in ask
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "spamPass=true" in proof


def test_the_too_large_warning_also_watches_memory():
    # Owner, Dec 13 (turn 40: OutOfMemoryError with no warning; heavy token copies ran memory out below the card count)
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_waiting_triggers_safe.py") < s.index("patch_forge_storm_guard_memory.py") < s.index("mvn -B -q"), script
    patch = (ROOT / "scripts/patch_forge_storm_guard_memory.py").read_text()
    assert "memoryTight" in patch and "System.gc();" in patch
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "Ocelot Pride*12" in proof


def test_named_statics_no_longer_force_the_ai_passes():
    # Owner, Dec 13 (AI turns of 10-27 s at ~80 permanents): equipment and "this card gets ..." counted as reaching the stack
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_storm_guard_memory.py") < s.index("patch_forge_stack_statics_named.py") < s.index("mvn -B -q"), script
    patch = (ROOT / "scripts/patch_forge_stack_statics_named.py").read_text()
    # Forge upgrade (Dec 19): superseded by Forge #12520, which asks what each static affects; the script changes nothing
    assert "PATCHES = [\n]" in patch and "#12520" in patch
    stack = (ROOT / "scripts/patch_forge_stack_statics_speed.py").read_text()
    assert "hasStaticAbilityAffectingCard" in stack
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "StackStaticsAudit" in proof and "TokenPictureAudit" in proof


def test_trigger_reset_speed():
    # Owner, Dec 13 (262,422 permanents, Haliya's +1 life one at a time for minutes)
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_stack_statics_named.py") < s.index("patch_forge_trigger_reset_speed.py") < s.index("mvn -B -q"), script
    patch = (ROOT / "scripts/patch_forge_trigger_reset_speed.py").read_text()
    assert "chimeraStateTriggerIds" in patch and "chimeraActiveIds" in patch and 'm.equals("LifeGained")' in patch


def test_ai_regeneration_loop():
    # Dec 13 (side-by-side stacks check, seed 21: StackOverflowError in the AI's combat prediction)
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_trigger_reset_speed.py") < s.index("patch_forge_ai_regen_loop.py") < s.index("mvn -B -q"), script
    assert "CHIMERA_REGEN_DEPTH" in (ROOT / "scripts/patch_forge_ai_regen_loop.py").read_text()
    assert "seed=21 turns=25 boost=5:6 humans=1" in (ROOT / "scripts/forge_host_proof.sh").read_text()


def test_waiting_notes_are_short_and_a_lost_question_is_sent_again():
    # Owner, Dec 15: "the waiting messages are too verbose and often"; three 90 s waits in one turn on a phone
    host = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
    body = host.split("private void watchBusy(")[1].split("\n    }\n")[0]
    assert "busy >= 30_000 && now - busyShown >= 60_000" in body       # on screen: after 30 s, then once a minute
    assert 'diag("Forge is still working' in body                         # the details: diagnostic report only
    assert "checkShown(you, now)" in body and "private void checkShown(" in host
    assert '"WIFI_NOTE"' in host.split("private void diag(")[1].split("\n    }\n")[0]
    proof = (ROOT / "scripts/forge_host_proof.sh").read_text()
    assert "-Dchimera.test.dropQuestion=2" in proof


def test_forge_upgrade_keeps_android_8_and_token_stacks():
    # Owner, Dec 19 ("I want the fixes and patches now"): Forge moved past 2.0.16
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert "d5ae75d13e3d9611fbb1400476b5732e0b16f349" in s, script
        assert s.index("patch_forge_token_stacks.py") < s.index("patch_forge_min_api_upstream.py") < s.index("mvn -B -q"), script
    api = (ROOT / "scripts/patch_forge_min_api_upstream.py").read_text()
    assert "CardEdition.java" in api and "SetExclusions.java" in api and "ForgePreferences.java" in api
    # Forge's new static pre-check scans the board for abilities: token stacks must stay leaders there, or every spell
    # and every token entering would turn each stack back into cards
    stacks = (ROOT / "scripts/patch_forge_token_stacks.py").read_text()
    assert "ChimeraStacks.leadersOnly(() -> game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES))" in stacks
    # the merged replacement survey keeps Forge's per-layer reuse and Chimera's early exit for other events
    storm = (ROOT / "scripts/patch_forge_storm_speed.py").read_text()
    assert "life gain, damage and draw storms" in storm


def test_upstream_ai_work_is_kept_cheap_on_big_boards():
    # Forge upgrade, Dec 19: the proof's 250-Cat four-player board went from 2.3 s to 6.8 s per AI turn on new Forge
    for script in ("scripts/build_arcana_forge_apk.sh", "scripts/forge_host_proof.sh"):
        s = (ROOT / script).read_text()
        assert s.index("patch_forge_min_api_upstream.py") < s.index("patch_forge_upstream_ai_speed.py") < s.index("mvn -B -q"), script
    patch = (ROOT / "scripts/patch_forge_upstream_ai_speed.py").read_text()
    assert "final SpellAbility engine = engine(ai);" in patch and "holdersIn(attacker.getGame(), ZoneType.Battlefield, true)" in patch


def test_sixty_card_formats_are_built_in():
    # Owner, Dec 19: Standard, then the rest of the 60-card formats; best-of-1 against random legal AI decks or your own
    build = (ROOT / "scripts/build_arcana_forge_apk.sh").read_text()
    assert build.index("patch_pass_new_game.py") < build.index("patch_sixty_card_formats.py")
    assert "ChimeraFormats.kt" in build
    kt = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraFormats.kt").read_text()
    host = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
    assert 'RANDOM_DECK_PREFIX = "@random:"' in kt and 'RANDOM_DECK_PREFIX = "@random:"' in host
    for f in ("Standard", "Pioneer", "Historic", "Modern", "Legacy", "Vintage", "Pauper"):
        assert f'"{f}"' in kt and f'"{f}"' in host
    export = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ForgeCatalogExport.java").read_text()
    assert "formats-legal.tsv" in export and "argentum/formats-legal.tsv" in kt and "vintage-restricted" in kt


def test_deck_builder_follows_the_format():
    # Owner, Dec 19: "update the deck builder": 60-card checks, legal cards only, format kept when saving
    patch = (ROOT / "scripts/patch_sixty_card_formats.py").read_text()
    assert "ChimeraFormats.validateDraft(deck, catalog)" in patch
    assert "ChimeraFormats.allows(it.name)" in patch
    assert "ChimeraFormats.tagsFor(deck.commander, previous?.tags.orEmpty())" in patch
    kt = (ROOT / "arcana-overlay/app/src/main/java/com/arcanatable/ChimeraFormats.kt").read_text()
    assert "A sideboard has at most 15 cards" in kt and "fun validateDraft" in kt
    host = (ROOT / "forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java").read_text()
    assert 'java.util.List.of("Standard"' not in host  # minSdk 26
