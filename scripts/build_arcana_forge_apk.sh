#!/usr/bin/env bash
# Builds Arcana's real app with Forge as its rules engine (Chimera overlay), as a debug APK.
# Arcana source is staged read-only from a pinned public commit into ignored third_party/; nothing is pushed to Arcana.
set -euo pipefail
ARCANA_SHA="${ARCANA_SHA:-f6a149cb202587e5aa8128191beb630a7d94935d}"
FORGE_SHA="${FORGE_SHA:-d5ae75d13e3d9611fbb1400476b5732e0b16f349}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# Verify host-survival patch invariants before downloading and compiling Forge.
python3 -m unittest discover -s "$ROOT/tests" -p "test_chimera_host_survival.py" -v
python3 -m unittest discover -s "$ROOT/tests" -p "test_engine_running_default.py" -v
python3 -m unittest discover -s "$ROOT/tests" -p "test_chimera_legal_navigation.py" -v
# The approved animations are identical-sized transparent GIF canvases. Fail
# before a costly Forge compile when either is absent or unexpectedly altered.
for gif in gooseclippy_idle.gif gooseclippy_react.gif; do
  [ -s "$ROOT/arcana-overlay/app/src/main/assets/$gif" ] || {
    echo "ERROR: Missing approved GooseClippy asset $gif"
    exit 1
  }
done
(cd "$ROOT/arcana-overlay/app/src/main/assets" &&
 printf '%s  %s\n' \
  '16dde375e89d564b90b160cb460ee42b69dfd2763caaff6d91ce0e3ca8979e92' 'gooseclippy_idle.gif' \
  '295cb5ad25e3656f9a7d22beb44b9e54633cd26dc61c709cd11a350ea6c11f3b' 'gooseclippy_react.gif' |
 sha256sum --check --status) || {
    echo "ERROR: GooseClippy animation mismatch. Require corrected, size-matched 240x360 GIFs."
    exit 1
 }
WORK="$ROOT/third_party"; mkdir -p "$WORK"
ARCANA="$WORK/arcana"; FORGE="$WORK/forge"
[ -d "$ARCANA/.git" ] || git clone --quiet --filter=blob:none --no-checkout https://github.com/AARMOU/arcana_table.git "$ARCANA"
git -C "$ARCANA" checkout --quiet --detach "$ARCANA_SHA"
[ -d "$FORGE/.git" ] || git clone --quiet --filter=blob:none --no-checkout https://github.com/Card-Forge/forge.git "$FORGE"
git -C "$FORGE" checkout --quiet --detach "$FORGE_SHA"
python3 "$(dirname "$0")/patch_forge_big_decks.py" "$FORGE"   # Dec 6: 10,000-card decks (undo, AI copies)
python3 "$(dirname "$0")/patch_forge_lazy_library.py" "$FORGE"   # Dec 6: huge libraries load cards when needed
python3 "$(dirname "$0")/patch_forge_storm_speed.py" "$FORGE"   # Dec 9: token/trigger storms (same game, faster)
python3 "$(dirname "$0")/patch_forge_token_memory.py" "$FORGE"   # Dec 9: smaller tokens (same game)
python3 "$(dirname "$0")/patch_forge_storm_guard.py" "$FORGE"   # Dec 9: the too-large warning
python3 "$(dirname "$0")/patch_forge_trigger_batching.py" "$FORGE"   # Dec 10: combined triggers, fast entered-this-turn lookup
python3 "$(dirname "$0")/patch_forge_ai_combat_speed.py" "$FORGE"   # Dec 11: AI combat decisions on huge boards
python3 "$(dirname "$0")/patch_forge_ai_board_speed.py" "$FORGE"   # Dec 12: AI turns on big boards (4 players, 250 Cats)
python3 "$(dirname "$0")/patch_forge_ai_eval_wait.py" "$FORGE"   # Dec 12: a timed-out AI evaluation never runs next to the game (turn-31 crash)
python3 "$(dirname "$0")/patch_forge_stack_statics_speed.py" "$FORGE"   # Dec 12: spells' stack options without two whole-board passes (Sliver turns)
python3 "$(dirname "$0")/patch_forge_token_entry_speed.py" "$FORGE"   # Dec 12: each token entering costs less (Rocco end step)
python3 "$(dirname "$0")/patch_forge_waiting_triggers_safe.py" "$FORGE"   # Dec 13: a trigger event queued while waiting ones are collected can't end the game
python3 "$(dirname "$0")/patch_forge_storm_guard_memory.py" "$FORGE"   # Dec 13: the too-large warning also watches memory
python3 "$(dirname "$0")/patch_forge_stack_statics_named.py" "$FORGE"   # Dec 13: equipment and "this card gets" no longer force the AI's whole-board passes
python3 "$(dirname "$0")/patch_forge_trigger_reset_speed.py" "$FORGE"   # Dec 13: huge end steps: less work per trigger resolving (Haliya at 262,422 permanents)
python3 "$(dirname "$0")/patch_forge_ai_regen_loop.py" "$FORGE"   # Dec 13: the AI no longer loops for ever deciding whether a blocker can regenerate
python3 "$(dirname "$0")/patch_forge_static_passes.py" "$FORGE"   # Dec 14: fewer and cheaper static effect recalculations (same game)
python3 "$(dirname "$0")/patch_forge_memory_release.py" "$FORGE"   # Dec 14: give back memory the game no longer needs (same game)
python3 "$(dirname "$0")/patch_forge_part_prompts.py" "$FORGE"   # Dec 14: questions say which part of a spell they are for
python3 "$(dirname "$0")/patch_forge_token_stacks.py" "$FORGE"   # token stacks (owner, Dec 14: merged into main)
python3 "$(dirname "$0")/patch_forge_min_api_upstream.py" "$FORGE"   # Dec 19: Forge upgrade, upstream calls newer than minSdk 26
python3 "$(dirname "$0")/patch_forge_upstream_ai_speed.py" "$FORGE"   # Dec 19: Forge upgrade, upstream AI work on big boards (same decisions)
python3 "$(dirname "$0")/patch_forge_sliver_board.py" "$FORGE"   # Dec 26: replicate/kicker within your mana; Sliver boards (same game, faster)
python3 "$(dirname "$0")/patch_forge_lazy_blocks.py" "$FORGE"   # optional combat scans and grouped life undo
python3 "$(dirname "$0")/patch_forge_replacement_speed.py" "$FORGE"   # Dec 28: cheaper replacement-effect checks (same game, faster)
python3 "$(dirname "$0")/patch_forge_game_changers.py" "$FORGE"   # Dec 24: Wizards' Dec 14 Game Changers list
python3 "$(dirname "$0")/patch_forge_undo_casts.py" "$FORGE"   # Dec 28: undo takes a cast back instead of resolving it again
python3 "$(dirname "$0")/patch_forge_board_look_speed.py" "$FORGE"   # Dec 29: no whole-board pass per card an AI looks at (same game, faster)
python3 "$(dirname "$0")/patch_forge_self_rule_speed.py" "$FORGE"   # Dec 29: AI combat plans on boards full of protection (same game, faster)
python3 "$(dirname "$0")/patch_forge_condition_speed.py" "$FORGE"   # Dec 29: conditions counted once per decision, for every card (same game, faster)
python3 "$(dirname "$0")/patch_forge_helper_price.py" "$FORGE"   # Dec 29: convoke/improvise highlights priced exactly
python3 "$(dirname "$0")/patch_forge_card_load_once.py" "$FORGE"   # Dec 29: a card asked for by another of its names is loaded once
python3 "$(dirname "$0")/patch_forge_same_thought.py" "$FORGE"   # Dec 29: the AI judges "pump my team" without predicting the same combat again and again
python3 "$(dirname "$0")/check_min_api.py" --forge-diff "$FORGE" "$FORGE_SHA"   # owner, Dec 15: Chimera's Forge code must run on minSdk 26 too

echo "== Forge libraries"
LIBS="$WORK/forge-libs"; rm -rf "$LIBS"; mkdir -p "$LIBS"
(cd "$FORGE" && mvn -B -q -pl forge-gui -am package dependency:copy-dependencies -DskipTests -DincludeScope=runtime -DoutputDirectory="$LIBS")
cp "$FORGE"/forge-gui/target/forge-gui-*.jar "$LIBS"/
rm -f "$LIBS"/*-sources.jar "$LIBS"/*-tests.jar "$LIBS"/json-*.jar   # Android ships org.json
rm -f "$LIBS"/slf4j-api-*.jar "$LIBS"/listenablefuture-*.jar   # Arcana already ships slf4j and Guava
# Keep only the newest version when Forge's modules pull in two versions of one library.
for base in $(ls "$LIBS" | sed -E 's/-[0-9][0-9.]*(-[A-Za-z0-9.]+)?\.jar$//' | sort | uniq -d); do
  ls "$LIBS"/"$base"-[0-9]*.jar | sort -V | head -n -1 | xargs -r rm -f
done
# GPL audit (Nov 10): jUPnP is CDDL-1.0, which cannot be combined with GPLv3 Forge in one app. It only serves
# Forge's own UPnP network hosting, which Chimera never starts; Jetty and the servlet API are only its transport.
# forge-host/src/stubs supplies the one type Forge's interfaces name. third_party_notices.py refuses these JARs.
rm -f "$LIBS"/org.jupnp*.jar "$LIBS"/jetty-*.jar "$LIBS"/javax.servlet-api-*.jar
STUB="$ROOT/forge-host/src/stubs/java/org/jupnp/UpnpServiceConfiguration.java"
ls -1 "$LIBS"; du -sh "$LIBS"

echo "== Forge data (card scripts as one zip Forge reads directly)"
DATA="$WORK/forge-data"; rm -rf "$DATA"; mkdir -p "$DATA/res/cardsfolder"
RES="$FORGE/forge-gui/res"
du -sh "$RES"/* | sort -h | tail -15
rsync -a --exclude cardsfolder --exclude adventure --exclude skins --exclude sound --exclude music \
  --exclude puzzle --exclude quest --exclude conquest --exclude 'planechase' --exclude images "$RES"/ "$DATA/res"/
(cd "$RES/cardsfolder" && zip -q -r -9 "$DATA/res/cardsfolder/cardsfolder.zip" . -x 'cardsfolder.zip')
(cd "$DATA" && rm -f "$WORK/forge-res.zip" && zip -q -r -1 "$WORK/forge-res.zip" res)
du -sh "$DATA/res" "$WORK/forge-res.zip"

echo "== Overlay onto Arcana"
APP="$ARCANA/android/app"
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/engine/LocalArgentumHost.kt" "$APP/src/main/java/com/arcanatable/engine/LocalArgentumHost.kt"
mkdir -p "$APP/src/main/java/org/arcanachimera/forgehost" "$APP/libs/forge" "$APP/src/main/assets"
cp "$ROOT/forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java" "$APP/src/main/java/org/arcanachimera/forgehost/"
python3 "$ROOT/scripts/check_min_api.py" "$APP/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java" # owner, Nov 12: shipped code must not need a newer Android than minSdk 26
rm -f "$APP"/libs/forge/*.jar   # a reused staging tree must not keep JARs this build no longer ships
cp "$LIBS"/*.jar "$APP/libs/forge/"
mkdir -p "$APP/src/main/java/org/jupnp" && cp "$STUB" "$APP/src/main/java/org/jupnp/"
cp "$WORK/forge-res.zip" "$APP/src/main/assets/forge-res.zip"
python3 "$ROOT/scripts/patch_arcana_for_forge.py" "$APP" # owner: no Argentum card check; Forge decides
python3 "$ROOT/scripts/patch_catalog_legality.py" "$APP" # Forge's catalog, Commander labels; the Commander filter leaves 60-card formats alone
python3 -m unittest discover -s "$ROOT/tests" -p "test_catalog_legality.py" -v
python3 "$ROOT/scripts/patch_commander_art_editor.py" "$APP" # Chimera: commander art picker and persistent previews
echo "== Chimera official WotC Commander decklists (bundled offline; no Arcana writes)"
mkdir -p "$APP/src/main/assets/precons"
if [ -n "${PRECON_CATALOG:-}" ]; then mkdir -p "$APP/src/main/assets/precons"; cp "$PRECON_CATALOG" "$APP/src/main/assets/precons/wotc-commander-precons.json"; else python3 "$ROOT/scripts/build_wotc_commander_precons.py" --out "$APP/src/main/assets/precons/wotc-commander-precons.json" --forge-cards "$RES/cardsfolder"; fi
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraPrecons.kt" "$APP/src/main/java/com/arcanatable/"
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraPreconTree.kt" "$APP/src/main/java/com/arcanatable/"
python3 "$ROOT/scripts/patch_commander_precons.py" "$APP"
python3 "$ROOT/scripts/patch_ai_deck_selector.py" "$APP" # Chimera #39: saved/imported and WotC precons for AI lobby seats
python3 "$ROOT/scripts/patch_offline_ai_decks.py" "$APP" # Chimera #39: independent offline Forge AI decks
python3 "$ROOT/scripts/patch_online_ai_decks.py" "$APP" # owner, Nov 13: CHANGE DECK for AI seats in the multiplayer room lobby
python3 "$ROOT/scripts/patch_import_link_wording.py" "$APP" # owner, Nov 13: the import screen says it takes deck links
python3 "$ROOT/scripts/patch_rematch_same_room.py" "$APP" # owner, Nov 13: PLAY AGAIN returns a host to the same room
echo "== Card pictures for Forge's cards (Scryfall bulk data; skipped without network)"
rm -f "$WORK/scryfall-catalog.jsonl"
python3 "$ROOT/scripts/scryfall_images.py" "$WORK/scryfall-images.tsv" "$WORK/scryfall-catalog.jsonl" || { : > "$WORK/scryfall-images.tsv"; rm -f "$WORK/scryfall-catalog.jsonl"; }
echo "== Forge's cards for Arcana's deck import and editor (ForgeCatalogExport)"
(cd "$FORGE" && mvn -B -q dependency:copy -Dartifact=org.json:json:20240303 -DoutputDirectory="$WORK/jvm")
mkdir -p "$WORK/jvm/classes"
javac --release 17 -encoding UTF-8 -nowarn -d "$WORK/jvm/classes" -cp "$LIBS/*:$WORK/jvm/json-20240303.jar" \
  "$STUB" \
  "$ROOT/forge-host/src/main/java/org/arcanachimera/forgehost/ArcanaForgeHost.java" \
  "$ROOT/forge-host/src/main/java/org/arcanachimera/forgehost/ForgeCatalogExport.java"
(cd "$FORGE/forge-gui" && java -Xmx3g -Djava.awt.headless=true -cp "$WORK/jvm/classes:$LIBS/*:$WORK/jvm/json-20240303.jar" \
  org.arcanachimera.forgehost.ForgeCatalogExport "$FORGE/forge-gui/" "$APP/src/main/assets/argentum" "images=$WORK/scryfall-images.tsv")
python3 "$ROOT/scripts/catalog_metadata.py" "$APP/src/main/assets/argentum" "$WORK/scryfall-catalog.jsonl"
wc -l "$APP/src/main/assets/argentum/forge-cards.index.tsv"
echo "== ManaBox deck link reader on the owner's deck (informational)"
python3 "$ROOT/scripts/manabox_check.py" "https://manabox.app/decks/AaEEwuDaehSDHbcRSSDwBw" || true
echo "== One small name -> picture file for games (mulligan screen, table)"
python3 "$ROOT/scripts/chimera_pictures.py" "$APP/src/main/assets/argentum"
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraDeckImport.kt" "$APP/src/main/java/com/arcanatable/"
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/engine/ForgeGameService.kt" "$APP/src/main/java/com/arcanatable/engine/"
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/engine/ChimeraPictures.kt" "$APP/src/main/java/com/arcanatable/engine/"
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/engine/ChimeraLoading.kt" "$APP/src/main/java/com/arcanatable/engine/"
for f in ForgeEngineCore ForgeIpc ForgeProcessService ForgeRemote; do # owner, Nov 21: Forge in its own process
  cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/engine/$f.kt" "$APP/src/main/java/com/arcanatable/engine/"
done
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraArt.kt" "$APP/src/main/java/com/arcanatable/"
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraHandFit.kt" "$APP/src/main/java/com/arcanatable/"
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraDrawer.kt" "$APP/src/main/java/com/arcanatable/"
for f in ChimeraView ChimeraHand ChimeraHandCards ChimeraBackdrops ChimeraPresets ChimeraPlay ChimeraStudio ChimeraSkins ChimeraChoice ChimeraTerminal ChimeraTutorialBoards ChimeraHaptics ChimeraFeatures ChimeraXp ChimeraLegal GooseClippyLines GooseClippyFeature ChimeraRoomHostGuardService ChimeraGuestSeat ChimeraCrashLog ChimeraTableAssist ChimeraQuickStudio ChimeraBoardFit ChimeraStackStrip ChimeraCardMarks ChimeraRulebreaker ChimeraHandStock ChimeraDeckEdit; do
  cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/$f.kt" "$APP/src/main/java/com/arcanatable/"
done
mkdir -p "$APP/src/main/assets/chimera_xp" && cp "$ROOT"/arcana-overlay/app/src/main/assets/chimera_xp/*.jpg "$APP/src/main/assets/chimera_xp/" # XP Desktop wallpapers
# Copy independent assistant code, tests and both approved animations into the
# temporary donor. No files are written to the actual Arcana Git repository.
mkdir -p "$APP/src/test/java/com/arcanatable"
cp "$ROOT"/arcana-overlay/app/src/test/java/com/arcanatable/GooseClippy*Test.kt "$APP/src/test/java/com/arcanatable/"
cp "$ROOT"/arcana-overlay/app/src/test/java/com/arcanatable/ChimeraLegal*Test.kt "$APP/src/test/java/com/arcanatable/"
cp "$ROOT/arcana-overlay/app/src/test/java/com/arcanatable/ChimeraBlockGuardTest.kt" "$APP/src/test/java/com/arcanatable/"
cp "$ROOT/arcana-overlay/app/src/test/java/com/arcanatable/ChimeraRevealLayoutTest.kt" "$APP/src/test/java/com/arcanatable/"
cp "$ROOT/arcana-overlay/app/src/test/java/com/arcanatable/ChimeraPartnersTest.kt" "$APP/src/test/java/com/arcanatable/"
cp "$ROOT/arcana-overlay/app/src/test/java/com/arcanatable/ChimeraPopupLayoutTest.kt" "$APP/src/test/java/com/arcanatable/"
cp "$ROOT/arcana-overlay/app/src/test/java/com/arcanatable/ChimeraLogSearchTest.kt" "$APP/src/test/java/com/arcanatable/"
cp "$ROOT/arcana-overlay/app/src/test/java/com/arcanatable/ChimeraPictureHealthTest.kt" "$APP/src/test/java/com/arcanatable/"
cp "$ROOT/arcana-overlay/app/src/test/java/com/arcanatable/ChimeraPictureStoreTest.kt" "$APP/src/test/java/com/arcanatable/"
cp "$ROOT/arcana-overlay/app/src/test/java/com/arcanatable/ChimeraCardPanelTest.kt" "$APP/src/test/java/com/arcanatable/"
cp "$ROOT/arcana-overlay/app/src/test/java/com/arcanatable/ChimeraLessonPlayTest.kt" "$APP/src/test/java/com/arcanatable/"
mkdir -p "$APP/src/test/java/com/arcanatable/ui"
cp "$ROOT/arcana-overlay/app/src/test/java/com/arcanatable/ui/ChimeraScreensTest.kt" "$APP/src/test/java/com/arcanatable/ui/"
cp "$ROOT/arcana-overlay/app/src/test/java/com/arcanatable/ui/ChimeraLessonsTest.kt" "$APP/src/test/java/com/arcanatable/ui/"
mkdir -p "$APP/src/test/java/com/arcanatable/engine"
cp "$ROOT"/arcana-overlay/app/src/test/java/com/arcanatable/engine/ForgeIpc*Test.kt "$APP/src/test/java/com/arcanatable/engine/"
for gif in gooseclippy_idle.gif gooseclippy_react.gif; do
  cp "$ROOT/arcana-overlay/app/src/main/assets/$gif" "$APP/src/main/assets/"
done
# Every Chimera skin, including debug builds, includes the actual GPLv3 text.
# Source-access metadata remains explicitly UNPUBLISHED until an audited
# version-matched archive has been hosted and release checks are approved.
mkdir -p "$APP/src/main/assets/legal"
cp "$ROOT/LICENSE" "$APP/src/main/assets/legal/GPL-3.0.txt"
cp "$ROOT/LICENSE_SCOPE.md" "$APP/src/main/assets/legal/CHIMERA-LICENSE-SCOPE.md"
cp "$ROOT/third_party_licenses/Forge-GPL-3.0.txt" "$APP/src/main/assets/legal/Forge-GPL-3.0.txt"
cp "$ROOT/docs/GPLV3_RELEASE_READINESS.md" "$APP/src/main/assets/legal/GPL-RELEASE-NOTICES.md"
# SOURCE-ACCESS.txt and THIRD-PARTY-NOTICES.txt are written just before the Gradle build, below.
python3 "$ROOT/scripts/patch_arcana_nov9.py" "$APP" # owner's Nov 9 list: drawer, Commander, presets, fan/catalogue, backgrounds, log detail
python3 "$ROOT/scripts/patch_arcana_nov9c.py" "$APP" # owner's third Nov 9 list: choices, pictures, combat, mulligan grid, home picture
python3 "$ROOT/scripts/patch_arcana_tutorial.py" "$APP" # the tutorial's text for Arcana with Forge (owner, Nov 10)
python3 "$ROOT/scripts/patch_diagnostic_role.py" "$APP" # owner, Nov 12: a guest reports Role: guest, not Forge on this device
python3 "$ROOT/scripts/patch_waiting_on_other.py" "$APP" # owner, Nov 12: no "answer the open prompt" or false alarm while another player decides
python3 "$ROOT/scripts/patch_accept_all_targets.py" "$APP" # owner, Nov 13: ACCEPT ALL ON STACK on a repeated target prompt
python3 "$ROOT/scripts/patch_fast_pass.py" "$APP" # owner, Nov 13 slowdown: Forge passes empty opponent windows itself during Pass to my turn
python3 "$ROOT/scripts/patch_pass_safety.py" "$APP" # owner, Nov 14: Pass to my turn stops for a lethal unblocked attack; restarting passes the same spell
python3 "$ROOT/scripts/patch_arcana_wording.py" "$APP" # owner, Nov 9: no "Argentum" on screen (fails the build if any is left)
python3 "$ROOT/scripts/patch_chimera_host_survival.py" "$APP" # host lock + directed relay recovery; Worker deploy separate
python3 "$ROOT/scripts/patch_chimera_restart_host.py" "$APP" # Host Lobby ends a frozen game's open session (owner, Nov 11)
python3 "$ROOT/scripts/patch_chimera_always_yes.py" "$APP" # ALWAYS on trigger questions = Forge's always-accept (owner, Nov 11)
python3 "$ROOT/scripts/patch_view_table.py" "$APP" # owner, Nov 12: declare attackers LATER reads VIEW TABLE
python3 "$ROOT/scripts/patch_blocker_strip_center.py" "$APP" # owner, Nov 11-12: "CAN BLOCK WITH" strip centered
python3 "$ROOT/scripts/patch_multiple_blocks.py" "$APP"
python3 "$ROOT/scripts/patch_chimera_legal_navigation.py" "$APP" # notices and source in Options; no intrusive menu shortcuts
python3 "$ROOT/scripts/patch_engine_running_default.py" "$APP" # engine processing banner OFF unless owner opts in
python3 "$ROOT/scripts/patch_life_log.py" "$APP" # owner, Nov 17: every life change, with its cause, in the diagnostic log
python3 "$ROOT/scripts/patch_room_server_endpoint.py" "$APP" # owner, Nov 17: online rooms on Arcana's own domain (config/room-server.env)
python3 "$ROOT/scripts/patch_studio_usability.py" "$APP" # owner, Nov 19: Studio + Options audit fixes, Stack lesson, home picture
python3 "$ROOT/scripts/patch_stale_pictures.py" "$APP" # owner, Nov 21: no previous game's pictures on this game's cards
python3 "$ROOT/scripts/patch_status_strip.py" "$APP" # owner, Nov 21: status strip is a Studio item and can be switched off; problems always show
python3 "$ROOT/scripts/patch_guest_rejoin.py" "$APP" # owner, Nov 21: guests kept running online; Rejoin your game after Android closes the app
python3 "$ROOT/scripts/patch_memory_safety.py" "$APP" # owner, Nov 21: crash history, memory in the log, deck editor memory check
python3 "$ROOT/scripts/patch_forge_process.py" "$APP" # owner, Nov 21: Forge in its own process with its own memory
python3 "$ROOT/scripts/patch_table_chat.py" "$APP" # owner, Nov 23: chat in Forge multiplayer games, relayed by the host
python3 "$ROOT/scripts/patch_hand_log.py" "$APP" # owner, Nov 23: Game log in Cast's place (Cast stays in Studio)
python3 "$ROOT/scripts/patch_table_assist.py" "$APP" # owner, Nov 23: auto-pass, pop-ups, Catalogue opening hand, follow, undo
python3 "$ROOT/scripts/patch_follow_expand.py" "$APP" # owner, Nov 29: the table view opens the active player's board
python3 "$ROOT/scripts/patch_board_fit.py" "$APP" # owner, Nov 29: boards shrink their cards to fit before they scroll
python3 "$ROOT/scripts/patch_quick_studio.py" "$APP" # owner, Nov 29: Quick Studio during games with other people
python3 "$ROOT/scripts/patch_dec2_fixes.py" "$APP" # owner, Dec 2: concise stack strip + card view, clocks reset, no build number on home
python3 "$ROOT/scripts/patch_dec5_fixes.py" "$APP" # owner, Dec 5: NO · ALWAYS, SKIP · REST OF TURN, banners/recap off by default, Chimera build in the report
python3 "$ROOT/scripts/patch_mana_pip_center.py" "$APP" # owner, Dec 5: mana pip letters centred
python3 "$ROOT/scripts/patch_card_marks.py" "$APP" # owner, Dec 5: counters, attachments and buffs on every screen
python3 "$ROOT/scripts/patch_rulebreaker.py" "$APP" # owner, Dec 5: Rulebreaker in deck rules and checks
python3 "$ROOT/scripts/patch_pass_new_game.py" "$APP" # owner, Dec 7: Pass to my turn never carries into the next game
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraFormats.kt" "$APP/src/main/java/com/arcanatable/"
python3 "$ROOT/scripts/patch_sixty_card_formats.py" "$APP" # owner, Dec 19: Standard, Pioneer, Historic, Modern, Legacy, Vintage, Pauper; best-of-1 vs the AI; deck builder
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraBracket.kt" "$APP/src/main/java/com/arcanatable/"
python3 "$ROOT/scripts/patch_commander_bracket.py" "$APP" # owner, Dec 19: Commander bracket in the deck builder and room seats
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraJudge.kt" "$APP/src/main/java/com/arcanatable/"
python3 "$ROOT/scripts/patch_rules_judge.py" "$APP" # owner, Dec 19: rules judge (why a card left play) in the game log
python3 "$ROOT/scripts/patch_multiplayer_formats.py" "$APP" # owner, Dec 20: every format in multiplayer rooms
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraRevealedCards.kt" "$APP/src/main/java/com/arcanatable/"
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraTapSpace.kt" "$APP/src/main/java/com/arcanatable/" # owner, Dec 28: room to tap in pop-ups
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraPopupLayout.kt" "$APP/src/main/java/com/arcanatable/" # owner, Dec 28: compact pop-ups whose buttons never overlap
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraPinch.kt" "$APP/src/main/java/com/arcanatable/" # owner, Dec 28: pinch sets the exact card size
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraLogSearch.kt" "$APP/src/main/java/com/arcanatable/" # owner, Dec 28: search and filter the game log
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraPictureHealth.kt" "$APP/src/main/java/com/arcanatable/" # owner, Dec 29: pictures come back by themselves
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraPictureStore.kt" "$APP/src/main/java/com/arcanatable/" # owner, Dec 29: pictures kept, fetched ahead, shared by test builds
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraNotes.kt" "$APP/src/main/java/com/arcanatable/" # owner, Dec 29: notes that close by themselves
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraCardPanel.kt" "$APP/src/main/java/com/arcanatable/" # owner, Dec 28: cards on a panel, with what they have gained
python3 "$ROOT/scripts/patch_revealed_hands.py" "$APP" # owner, Dec 20: hands you may see (Telepathy) under REVEALED
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraNames.kt" "$APP/src/main/java/com/arcanatable/"
python3 "$ROOT/scripts/patch_card_names.py" "$APP" # owner, Dec 20: accent-free card names (Lorien Revealed)
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraKnownLibrary.kt" "$APP/src/main/java/com/arcanatable/"
python3 "$ROOT/scripts/patch_known_library.py" "$APP" # owner, Dec 21: known library cards (top card any time, revealed tops)
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraPlayerStatus.kt" "$APP/src/main/java/com/arcanatable/"
python3 "$ROOT/scripts/patch_player_status.py" "$APP" # owner, Dec 21: player counters, designations, command zone, day/night
python3 "$ROOT/scripts/patch_block_guard.py" "$APP" # Dec 26: the block screen opens for every attack (two frozen games)
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraPartners.kt" "$APP/src/main/java/com/arcanatable/"
python3 "$ROOT/scripts/patch_two_commanders.py" "$APP" # owner, Dec 27: Partner, Background and Doctor's companion decks play with both commanders
python3 "$ROOT/scripts/patch_copies.py" "$APP" # owner, Dec 28: a COPY tag on every copy, and commanders by their own name
python3 "$ROOT/scripts/patch_play_highlight.py" "$APP" # owner, Dec 28: green only on what you can play or use now
python3 "$ROOT/scripts/patch_auto_pass_stops.py" "$APP" # owner, Dec 28: auto-pass stops for board wipes; VIEW TABLE on yes/no questions
python3 "$ROOT/scripts/patch_card_popups.py" "$APP" # owner, Dec 28: revealed cards pop up like played cards; both set in Options
python3 "$ROOT/scripts/patch_forget_game.py" "$APP" # owner, Dec 28: nothing from an old game carries over
python3 "$ROOT/scripts/patch_tap_space.py" "$APP" # owner, Dec 28: room to tap in every pop-up; after the other patches
python3 "$ROOT/scripts/patch_pinch.py" "$APP" # owner, Dec 28: pinch the board, table and hand to any size
python3 "$ROOT/scripts/patch_log_search.py" "$APP" # owner, Dec 28: search and filters over the whole game's log
python3 "$ROOT/scripts/patch_table_scroll.py" "$APP" # owner, Dec 28: the table stays where you scroll it
python3 "$ROOT/scripts/patch_picture_recovery.py" "$APP" # owner, Dec 29: pictures come back by themselves
python3 "$ROOT/scripts/patch_notes_and_stack_pile.py" "$APP" # owner, Dec 29: notes close by themselves; the stack pile hides
python3 "$ROOT/scripts/patch_picture_store.py" "$APP"
mkdir -p "$APP/src/debug"; [ ! -e "$APP/src/debug/AndroidManifest.xml" ] || { echo "src/debug/AndroidManifest.xml exists: merge it"; exit 1; }
cp "$ROOT/arcana-overlay/app/src/debug/AndroidManifest.xml" "$APP/src/debug/"
python3 "$ROOT/scripts/patch_card_panel.py" "$APP" # owner, Dec 28: readable card pop-ups; a tapped card lists what it has gained
python3 "$ROOT/scripts/patch_dec29_requests.py" "$APP" # owner, Dec 29: ten requests (Home, hand drawer, Studio, table)
cp "$ROOT/arcana-overlay/app/src/main/java/com/arcanatable/ChimeraHandView.kt" "$APP/src/main/java/com/arcanatable/"
python3 "$ROOT/scripts/patch_hand_view.py" "$APP" # owner, Dec 29: Grid glide, Grid/Catalogue button, lessons in both views
# Foreground service: keeps the Forge game alive while the player is in another app.
python3 - "$APP/src/main/AndroidManifest.xml" <<'PY'
import sys; p = sys.argv[1]; s = open(p).read()
if 'ForgeGameService' not in s:
    s = s.replace('<application', '<uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />\n    <application', 1)
    s = s.replace('</application>', '    <service android:name=".engine.ForgeGameService" android:exported="false" android:foregroundServiceType="specialUse">\n            <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="Keeps an offline card game running while the app is in the background" />\n        </service>\n    </application>', 1)
    open(p, 'w').write(s)
PY
grep -q 'android:largeHeap' "$APP/src/main/AndroidManifest.xml" || sed -i 's/<application/<application android:largeHeap="true"/' "$APP/src/main/AndroidManifest.xml"
cat >> "$APP/build.gradle.kts" <<'GRADLE'

// CHIMERA OVERLAY: Forge replaces Argentum as the rules engine; installs beside real Arcana.
android {
    defaultConfig { applicationId = "org.arcanachimera.arcanaforge" }
    packaging { resources { excludes += setOf("META-INF/*", "**/module-info.class") } }
}
dependencies { implementation(fileTree(mapOf("dir" to "libs/forge", "include" to listOf("*.jar")))) }
configurations.all { exclude(group = "com.google.guava", module = "listenablefuture") } // Forge brings full Guava
GRADLE

# Owner, Dec 5: the diagnostic report names this Chimera build (test APKs keep the donor's version name "build142").
CHIMERA_BRANCH="${GITHUB_HEAD_REF:-${GITHUB_REF_NAME:-$(git -C "$ROOT" rev-parse --abbrev-ref HEAD 2>/dev/null || echo local)}}"
CHIMERA_BUILD="$(printf '%s @ %s (%s)' "$CHIMERA_BRANCH" "$(git -C "$ROOT" rev-parse --short HEAD 2>/dev/null || echo unknown)" "$(git -C "$ROOT" log -1 --format=%cs 2>/dev/null || date +%F)" | tr -cd 'A-Za-z0-9 ._/@()+:-')"
cat >> "$APP/build.gradle.kts" <<GRADLE
android { defaultConfig { buildConfigField("String", "CHIMERA_BUILD", "\"$CHIMERA_BUILD\"") } }
GRADLE
echo "sdk.dir=${ANDROID_HOME:-/usr/local/lib/android/sdk}" > "$ARCANA/android/local.properties"
echo "== Licence notices and source location packaged in the app"
mkdir -p "$ROOT/reports/license-audit"
(cd "$ARCANA/android" && ./gradlew --no-daemon --max-workers=2 :app:dependencies --configuration releaseRuntimeClasspath) > "$ROOT/reports/license-audit/runtime.txt"
python3 "$ROOT/scripts/third_party_notices.py" --jars "$APP/libs/forge" --jars "$APP/libs" \
  --gradle-report "$ROOT/reports/license-audit/runtime.txt" \
  --out "$APP/src/main/assets/legal/THIRD-PARTY-NOTICES.txt" --report "$ROOT/reports/license-audit/notices.json"
python3 "$ROOT/scripts/write_source_access.py" --app "$APP"
echo "== Build"
# Owner, Dec 28 (reports kept coming from an old build after installing newer links): every test build is its own app,
# named by its commit. It never has to replace another one (each run signs with a new key, which Android refuses as an
# update), and the name under the icon says which build it is.
CHIMERA_ID="$(git -C "$ROOT" rev-parse --short=7 HEAD 2>/dev/null || echo local)"
(cd "$ARCANA/android" && ./gradlew --no-daemon --max-workers=2 :custom-cards:exportCards :app:assembleDebug "-Parcana.debugLabel=Arcana $CHIMERA_ID" "-Parcana.debugApplicationIdSuffix=.t$CHIMERA_ID")
APK="$(ls "$APP"/build/outputs/apk/debug/*.apk | head -1)"
# Dec 28: every test build had the same file name, so an old download looked like the new one. Name it by its commit.
NAMED="$(dirname "$APK")/Arcana-Test-$CHIMERA_ID.apk"
mv "$APK" "$NAMED"; APK="$NAMED"
# The APK itself must be this build: its package, its name and the version the diagnostic report shows.
python3 "$ROOT/scripts/verify_apk_identity.py" "$APK" "$CHIMERA_ID" "$CHIMERA_BUILD"
echo "CHIMERA_ID=$CHIMERA_ID" >> "${GITHUB_ENV:-/dev/null}"
# Which key signed it: Android only updates an installed app signed with the same key.
SIGNER="$(ls "${ANDROID_HOME:-/usr/local/lib/android/sdk}"/build-tools/*/apksigner 2>/dev/null | tail -1)"
[ -z "$SIGNER" ] || "$SIGNER" verify --print-certs "$APK" | grep -i 'SHA-256 digest' || true
ls -la "$APK"
echo "APK=$APK" >> "${GITHUB_ENV:-/dev/null}"
