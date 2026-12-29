#!/usr/bin/env bash
# Builds pinned Forge plus Chimera's forge-host and runs the milestone 1 proof (Forge behind Argentum's messages).
set -euo pipefail
FORGE_SHA="${FORGE_SHA:-d5ae75d13e3d9611fbb1400476b5732e0b16f349}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FORGE="${FORGE_DIR:-$ROOT/third_party/forge}"
if [ ! -d "$FORGE/.git" ]; then
  git clone --quiet --filter=blob:none --no-checkout https://github.com/Card-Forge/forge.git "$FORGE"
fi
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
(cd "$FORGE" && mvn -B -q -pl forge-gui-desktop -am package -DskipTests)
FAT="$(ls "$FORGE"/forge-gui-desktop/target/*jar-with-dependencies.jar | head -1)"
OUT="$ROOT/forge-host/target"; rm -rf "$OUT"; mkdir -p "$OUT/classes"
mvn -B -q dependency:copy -Dartifact=org.json:json:20240303 -DoutputDirectory="$OUT"
CP="$FAT:$OUT/json-20240303.jar"
javac --release 17 -encoding UTF-8 -d "$OUT/classes" -cp "$CP" $(find "$ROOT/forge-host/src/main/java" -name '*.java')
cd "$FORGE/forge-gui"
if [[ -n "${CHIMERA_BENCH_DIR:-}" ]]; then
  [[ "$CHIMERA_BENCH_DIR" == /* ]] || { echo "Use an absolute CHIMERA_BENCH_DIR" >&2; exit 2; }
  timeout 300s java -Xmx512m -Djava.awt.headless=true -Dchimera.lazyBlocks=true \
    -Dchimera.lazyPrevention=true -Dchimera.groupLifeUndo=true -Dchimera.checkLazyBlocks=true \
    -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.LazyBoardProof "$FORGE/forge-gui/"
  exec python3 "$ROOT/scripts/benchmark_lazy_board.py" "$CHIMERA_BENCH_DIR" \
    --forge "$FORGE" --classpath "$OUT/classes:$CP" --pairs "${CHIMERA_BENCH_PAIRS:-3}"
fi
timeout 60s java -Djava.awt.headless=true -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.ProtocolGuardSelfTest
# Goose's AI blocking shortcuts (merged Dec 26): forced blocks, prevention and undo, with every skipped search repeated
timeout 300s java -Xmx512m -Djava.awt.headless=true -Dchimera.lazyBlocks=true -Dchimera.lazyPrevention=true \
  -Dchimera.groupLifeUndo=true -Dchimera.checkLazyBlocks=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.LazyBoardProof "$FORGE/forge-gui/"
# Run the prompt scenarios before the long board and random game checks.
timeout 900s java -Xmx4g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.PromptScenarios "$FORGE/forge-gui/"
# Owner, Dec 27: two commanders per seat (Partner, Partner with, Background, Doctor's companion), you, a friend and two AIs
timeout 600s java -Xmx2g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.PartnerProof "$FORGE/forge-gui/"
# Owner, Dec 28: every copy is tagged as one and commanders keep their own name; what is true of a card or player beyond its text is shown
for P in CopyProof FactsProof; do
  timeout 500s java -Xmx1500m -Djava.awt.headless=true -cp "$OUT/classes:$CP" "org.arcanachimera.forgehost.$P" "$FORGE/forge-gui/"
done
# Owner, Nov 21: what Forge keeps in memory, under the phone's 512 MB limit (report only; never fails the proof)
timeout 600s java -Xmx512m -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.ForgeMemoryProbe "$FORGE/forge-gui/" || echo "MEMORY PROBE · did not finish (exit $?)"
# Owner, Dec 6 (Build 148 stalled at 511 MB in the third long game in a row): finished games must leave memory.
# Three long 100-card games back to back at 512 MB; fails if more than the last game is still held after each.
timeout 900s java -Xmx512m -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.LongGamesProbe "$FORGE/forge-gui/" 3 30
# Owner, Dec 9 (Build 154 froze 46 min): six Ocelot Pride end-step triggers with the city's blessing and Anointed
# Procession make 3,642 Cat tokens. Under the phone's 512 MB that must finish with exactly that board.
timeout 900s java -Xmx512m -Djava.awt.headless=true -Dstorm.expect='Cat Token*=3642' -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 6 2 12
# Owner, Dec 10 (the real token deck): Prosperous Innkeeper too, so every Cat is two "gain 1 life" triggers. Forge called
# that a draw past 999 stack objects; with combined triggers it resolves, with the same life as one at a time.
timeout 900s java -Xmx512m -Djava.awt.headless=true -Dstorm.extra='Prosperous Innkeeper' -Dstorm.expectWarnings=0 \
  -Dstorm.expect='Human life 2445 ' -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 5 2 12
# Owner, Dec 11: the AI's next turn against that storm (30 attackers vs 1,212 Cats) took 2 minutes, 16+ in a real
# 4-player game; with patch_forge_ai_combat_speed.py its attack decision takes seconds
timeout 900s java -Xmx512m -Djava.awt.headless=true -Dstorm.extra='Prosperous Innkeeper' -Dstorm.fullRound=true \
  -Dstorm.aiExtra='Grizzly Bears*30;Forest*8' -Dstorm.expectWarnings=0 -Dstorm.expect='Human life 2445 ' \
  -Dstorm.expectMaxWaitMs=45000 -Dchimera.checkStatics=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 5 2 12
# Owner, Dec 12 (four players, 250 of your Cats on a 300-permanent board): every AI turn took 10-53 s. A round of three
# AI turns against 250 Cats took 39 s here before patch_forge_ai_board_speed.py, 18 s after; then the same round with
# every reused list checked against a fresh one (the AI decides on a fixed clock there, so both runs see the same game)
timeout 900s java -Xmx512m -Djava.awt.headless=true -Dstorm.ais=3 -Dstorm.fullRound=true "-Dstorm.tokens=w_1_1_cat*250" \
  "-Dstorm.aiExtra=Carnage Tyrant;Earthshaker Dreadmaw;Etali, Primal Conqueror;Grizzly Bears*6;Forest*10" \
  -Dstorm.expect='Cat Token*=250' -Dstorm.expectMaxWaitMs=30000 -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 0 0 12
timeout 1500s java -Xmx512m -Djava.awt.headless=true -Dstorm.ais=3 -Dstorm.fullRound=true "-Dstorm.tokens=w_1_1_cat*250" \
  "-Dstorm.aiExtra=Carnage Tyrant;Earthshaker Dreadmaw;Etali, Primal Conqueror;Grizzly Bears*6;Forest*10" \
  -Dstorm.expect='Cat Token*=250' -Dchimera.checkStatics=true -Dchimera.checkTraits=true -Dchimera.aiTimeout=100000 \
  -Dchimera.noMonteCarlo=true -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 0 0 22
# Owner, Dec 12 (a Forge error on an AI's turn: "still working" for a minute, then "Forge stopped", no error shown):
# an error on Forge's game thread must end the game at once and say what failed
timeout 300s java -Xmx512m -Djava.awt.headless=true -Dstorm.crash=true -Dstorm.expectEnd='Error: IllegalStateException: StormProbe test crash' \
  -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 0 0 3
# Owner, Dec 12 (the Sliver AI's slow turns): patch_forge_stack_statics_speed.py skips two whole-board passes per
# spell unless a static that reaches the stack could apply; every card in Forge with such a static, on both sides,
# against 30 spells in both hands, each skip also worked out the slow way (-Dchimera.checkStatics) and compared
# Dec 13: also every card whose static names what it affects (equipment attached to a creature, "this card gets ...",
# the card itself cast from your hand): patch_forge_stack_statics_named.py. Every third such card here (all 2,430
# matched in a full run, Dec 13: 77,711 skipped checks)
timeout 2400s java -Xmx2g -Djava.awt.headless=true -Dchimera.checkStatics=true -Daudit.definedEvery=3 -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.StackStaticsAudit "$FORGE/forge-gui/"
# Owner, Dec 29 (a 311 s wait on turn 43): the Rebbec artifact board, 150 permanents. One look through the AI's hand took
# 10,900 ms and one combat plan 101,500 ms before; about 50 and 2,600 now. The second run works out every shortcut the
# slow way too and stops on any difference
timeout 900s java -Xmx2g -Djava.awt.headless=true -Dcopies=3 -Dtop=0 -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.ArtifactBoardProbe "$FORGE/forge-gui/" 600
timeout 900s java -Xmx2g -Djava.awt.headless=true -Dchimera.checkStatics=true -Dcopies=1 -Dconstructs=12 -Dbirds=4 -Drounds=1 -Dtop=0 -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.ArtifactBoardProbe "$FORGE/forge-gui/"
# Owner, Dec 29 ("all cards/combos in general"): the worst card of each slow family SlowCardAudit found; they were 30 to
# 130 times slower than the same board without them. Timed, then with every kept answer worked out again
SLOW="Cautery Sliver;Cloaked Cadet;Fear of the Dark;Elder Arthur Maxson;Gryffwing Cavalry;Consul's Lieutenant;Common Cause;Green Scarab;Angelic Field Marshal;Crabapple Cohort;A-Gutter Skulker;Fangblade Brigand;Expanding Ooze;Sanwell, Avenger Ace;Ethrimik, Imagined Fiend"
timeout 600s java -Xmx2g -Djava.awt.headless=true -DfailOver=12 "-Dnames=$SLOW" -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.SlowCardAudit "$FORGE/forge-gui/" "$OUT/slow-cards.tsv"
timeout 600s java -Xmx2g -Djava.awt.headless=true -Dchimera.checkStatics=true "-Dnames=$SLOW" -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.SlowCardAudit "$FORGE/forge-gui/" "$OUT/slow-cards.tsv"
# Owner, Dec 29 (AI waits "most often in CardDb.addFromSetByName"): every card, face and token name looked up twice in
# every way the game does; 8,670 of those second lookups used to load the card through every edition again
timeout 900s java -Xmx2g -Djava.awt.headless=true -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.CardLoadAudit "$FORGE/forge-gui/"
# Owner, Dec 29 ("Voice of victory didn't highlight as playable"): random lands, filter lands and rocks with random hands;
# shown as playable exactly when a solver that tries everything can pay, and each board Forge alone gets wrong really cast
timeout 600s java -Xmx2g -Djava.awt.headless=true "-DboardsOut=$OUT/filter-boards.tsv" -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.ManaPriceAudit "$FORGE/forge-gui/" 5000 1
timeout 900s java -Xmx2g -Djava.awt.headless=true "-DfilterBoards=$OUT/filter-boards.tsv" -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.PromptScenarios "$FORGE/forge-gui/" Z-filter-random
# Owner, Dec 13 (Treasures showed as Dinosaurs): every token printing Forge knows gets a link to that printing
timeout 600s java -Xmx2g -Djava.awt.headless=true -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.TokenPictureAudit "$FORGE/forge-gui/"
# Owner, Dec 12 ("Cheaper": each token entering costs less): patch_forge_token_entry_speed.py lets a card entering use
# the replacement survey's findings; every Forge card with a replacement effect for moving, on both sides, with varied
# cards entering, each reuse also worked out the old way (-Dchimera.checkStatics) and compared
timeout 1200s java -Xmx3g -Djava.awt.headless=true -Dchimera.checkStatics=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.EnterReplacementAudit "$FORGE/forge-gui/"
# Owner, Dec 13 (turn 40: "OutOfMemoryError" and no too-large warning): the Rocco turn-41 board with Exalted Sunborn and
# 12 more Ocelot Prides; the end step's heavy token copies fill memory below the card count. The warning must come
# (answered "call the game": you win) before memory runs out
timeout 900s java -Xmx512m -Djava.awt.headless=true -Dstorm.choice=call -Dstorm.expectWarnings=1 -Dstorm.expectEnd='"winnerId":"offline-you"' \
  -Dstorm.ais=3 "-Dstorm.extra=$(cat "$ROOT/scripts/rocco_turn41_extra.txt");Exalted Sunborn;Ocelot Pride*12" "-Dstorm.aiExtra=Grizzly Bears*4;Forest*6" \
  "-Dstorm.tokens=c_a_treasure_sac*15;c_a_food_sac*8;c_a_clue_draw*8" -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 1 0 15
# Owner, Dec 14 ("Static effect recalculation"): patch_forge_static_passes.py on the owner's Haliya board (Rocco turn 41
# with Haliya, Avacyn, Lightning Greaves and Displaced Dinosaurs; Ocelot Prides copying Cats in the end step); every
# skipped recomputation also done the old way (-Dchimera.checkStatics) and compared
timeout 1500s java -Xmx1g -Djava.awt.headless=true -Dchimera.checkStatics=true -Dchimera.aiTimeout=100000 -Dchimera.noMonteCarlo=true \
  -Dstorm.ais=3 "-Dstorm.extra=$(cat "$ROOT/scripts/rocco_turn41_extra.txt");Haliya, Guided by Light" \
  "-Dstorm.aiExtra=Grizzly Bears*4;Forest*6;Bog Serpent*20;Island*2" \
  "-Dstorm.tokens=c_a_treasure_sac*15;c_a_food_sac*8;c_a_clue_draw*8" -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 1 60 20
# Owner, Dec 13 (turn 21: a pass from the app arrived while an update was being worked out, and the game crashed): you
# (Rocco, played by the soak bot) against Baylen, Bello and Hazel's squirrels, with passes also sent every 20-120 ms
# from another thread; fails on any Forge error
D="$ROOT/forge-host/decks"
timeout 1200s java -Xmx1g -Djava.awt.headless=true -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.SoakTest "$FORGE/forge-gui/" "$D" \
  decks="$D/rocco.txt,$D/baylen.txt,$D/bello.txt,$D/hazel_squirrels.txt" ai=LITE games=1 seed=3 turns=20 spamPass=true
# Dec 13 (side-by-side stacks check, seed 21: StackOverflowError, the AI asking about regeneration without end):
# the same game, which repeats exactly (no AI clock limit or rollouts, each step from its own seed); fails on any Forge error
timeout 2400s java -Xmx1g -Djava.awt.headless=true -Dchimera.aiTimeout=100000 -Dchimera.noMonteCarlo=true -Dsoak.stepLimit=900 \
  -Dsoak.gameMinutes=40 -Dsoak.fp="$OUT/regen-loop-steps.txt" -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.SoakTest "$FORGE/forge-gui/" "$D" \
  decks="$D/rocco.txt,$D/hazel_squirrels.txt,$D/pantlaza.txt,$D/minstrel.txt" ai=OFF games=1 seed=21 turns=25 boost=5:6 humans=1
# Owner, Dec 12 (turn 31 of a four-player game, Rocco vs Pantlaza, Sliver Overlord and The Wandering Minstrel: the game
# loop died during an AI's turn): the same decks, every seat played by Forge's AI with a 1 s thinking limit so its
# evaluations time out often (patch_forge_ai_eval_wait.py); fails on any Forge error, or a step stuck for 5 minutes
D="$ROOT/forge-host/decks"
timeout 1500s java -Xmx512m -Djava.awt.headless=true -Dchimera.aiTimeout=1 -Dsoak.stepLimit=300 -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.SoakTest "$FORGE/forge-gui/" "$D" decks="$D/rocco.txt,$D/pantlaza.txt,$D/sliver.txt,$D/minstrel.txt" \
  seat0=ai ai=LITE games=1 seed=2 turns=30
# Owner, Dec 12 (Rocco game, turn 41: an end step making Treasures, Food and Clues at 4-5 s per token): the owner's
# board from the log (Academy Manufactor, Ocelot Pride, Innkeeper, Avacyn, ...) against three AIs. 83 s here before
# the rules-text refresh fix in patch_forge_ai_board_speed.py, 12 s after
timeout 900s java -Xmx512m -Djava.awt.headless=true -Dstorm.ais=3 "-Dstorm.aiExtra=Grizzly Bears*4;Forest*6" \
  "-Dstorm.extra=Academy Manufactor;Prosperous Innkeeper;Avacyn, Angel of Hope;Vigor;Biotech Specialist;The Jolly Balloon Man;Wirewood Symbiote;Quest for Renewal;Bag End Banquet;Lightning Greaves;Relic of Legends;Rocco, Cabaretti Caterer;Displaced Dinosaurs;Ancient Adamantoise;Defense of the Heart" \
  "-Dstorm.tokens=c_a_treasure_sac*15;c_a_food_sac*8;c_a_clue_draw*8" -Dstorm.expect='Human life 467 ' \
  -Dstorm.expectMaxWaitMs=40000 -Dchimera.checkStatics=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 1 0 15
# Owner, Dec 11 (Rocco: 400 Treasures and Food, 90+ s per update): identical tokens are priced once per kind and mana
# sources once per board. 600 tokens: about 45 s per update before; the check mode compares every reuse at 200+200
timeout 900s java -Xmx512m -Djava.awt.headless=true "-Dstorm.tokens=c_a_treasure_sac*300;c_a_food_sac*300" \
  -Dstorm.expectMaxWaitMs=30000 -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 1 2 8
timeout 900s java -Xmx512m -Djava.awt.headless=true "-Dstorm.tokens=c_a_treasure_sac*200;c_a_food_sac*200" \
  -Dchimera.checkKinds=true -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 1 2 8
# Owner, Dec 9 (the too-large warning): seven Ocelot Prides pass this phone's limit; the first warning goes back (to the
# last undo point, a few hundred permanents), the second calls the game: you win and the AI resigns.
# The too-large warning itself (go back, then call the game), with stacks off so the storm still reaches it
timeout 900s java -Xmx512m -Djava.awt.headless=true -Dchimera.stacks=false -Dstorm.choice=back -Dstorm.choice2=call -Dstorm.expectWarnings=2 \
  -Dstorm.expectEnd='"winnerId":"offline-you"' -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 7 2 12
# Token-stacks test branch: 7 Ocelots no longer reaches the too-large warning (that was the wall), and 10 Ocelots,
# 295,242 Cats, resolves on the phone-size heap
timeout 900s java -Xmx512m -Djava.awt.headless=true -Dstorm.expectWarnings=0 -Dstorm.expect='Cat Token*=10932' \
  -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 7 2 12
timeout 900s java -Xmx512m -Djava.awt.headless=true -Dstorm.expectWarnings=0 -Dstorm.expect='Cat Token*=295242' \
  -Dstorm.expectMaxWaitMs=30000 -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 10 2 12
# Every card in Forge against the stacking rules: a trigger or replacement judged unable to see a token must agree with
# Forge's own test for a token entering, on your side and an opponent's (any disagreement fails the proof)
timeout 1800s java -Xmx3g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.StackRulesAudit "$FORGE/forge-gui/" 40
# Owner, Dec 12 (Rocco game: nothing stacked, "watched by Rocco" x147): cards that can't see your tokens enter no longer
# keep them apart: your Rocco (its own "enters, if you cast it"), an opponent's Impact Tremors (its own creatures),
# Rest in Peace and Grafdigger's Cage (graveyard). Same storm as above: one stack, no warning
timeout 900s java -Xmx512m -Djava.awt.headless=true "-Dstorm.extra=Rocco, Cabaretti Caterer" \
  "-Dstorm.aiExtra=Impact Tremors;Rest in Peace;Grafdigger's Cage" -Dstorm.expectWarnings=0 -Dstorm.expect='Cat Token*=10932' \
  -Dstorm.expectMaxWaitMs=30000 -cp "$OUT/classes:$CP" org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 7 2 12
# Owner, Dec 5: a 10,000-card Whtz deck ran Forge's process out of memory on the phone. Under the phone's 512 MB:
# play several turns against three AIs, with undo (HugeDeckProof); then what stays in memory (BigDeckMemoryProbe).
timeout 720s java -Xmx512m -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.HugeDeckProof "$FORGE/forge-gui/" 10000 || echo "HUGEDECK RESULT FAIL (exit $?)"
timeout 300s java -Xmx4g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.BigDeckMemoryProbe "$FORGE/forge-gui/" 10000 || echo "BIGMEM 10000 did not finish (exit $?)"
timeout 600s java -Xmx4g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.OneTurnProof "$FORGE/forge-gui/"
# Owner, Nov 23: undo a play (a land) through Arcana's requestUndo; the land must be back in hand
timeout 300s java -Xmx1g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.UndoProof "$FORGE/forge-gui/"
# Owner, Dec 15 (90 s waits on the phone): a question lost on its way is sent again within seconds (checkShown)
echo "Lost-question check:"
timeout 300s java -Xmx2g -Dchimera.test.dropQuestion=2 -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.PromptScenarios "$FORGE/forge-gui/" W
# 4-player Commander start, AI rotation and return to you, through the real host (Goose, PR #17)
timeout 300s java -Xmx4g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.FourSeatProof "$FORGE/forge-gui/"
# Host + friend + 2 AIs: each person's first table state is turn 1, not whenever a person is next asked something
# (phone, Nov 11: host stuck on the loading screen through AI turns after keeping its hand)
timeout 600s java -Xmx4g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.MultiStartProof "$FORGE/forge-gui/" 8
# Owner, Dec 5 (Rulebreaker): Whtz, the Bibliophile has no maximum deck size; a 250-card deck plays with every card
timeout 300s java -Xmx4g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.BigDeckProof "$FORGE/forge-gui/"
# Owner priority 1: every card Forge ships must build into a game object; plus the cards Arcana used to drop
# from the owner's deck (Nov 8 09:45). Report-only for now: printed as ALLCARDS lines, doesn't fail the job.
# Every card in Arcana's bundled decks (precons + AI Commander decks), read at build time from the pinned
# Arcana commit (nothing copied into Chimera), must resolve to a Forge card through the host's own lookup.
ARCANA_SHA="${ARCANA_SHA:-$(sed -n 's/^ARCANA_SHA="\${ARCANA_SHA:-\([0-9a-f]*\)}"/\1/p' "$ROOT/scripts/build_arcana_forge_apk.sh")}"
ADECKS="$OUT/arcana-decks"; rm -rf "$ADECKS"; mkdir -p "$ADECKS"
git clone --quiet --filter=blob:none --no-checkout https://github.com/AARMOU/arcana_table.git "$ADECKS/repo"
git -C "$ADECKS/repo" -c advice.detachedHead=false checkout --quiet "$ARCANA_SHA" -- android/app/src/main/assets/precons android/app/src/main/assets/argentum/commander-decks.json
python3 - "$ADECKS/repo/android/app/src/main/assets" > "$ADECKS/names.txt" <<'PY'
import json, re, sys, pathlib
root = pathlib.Path(sys.argv[1]); names = set()
for f in (root / "precons").glob("*.txt"):
    for line in f.read_text().splitlines():
        m = re.match(r"\s*\d+x?\s+(.+?)\s*$", line)
        if m: names.add(m.group(1))
for d in json.loads((root / "argentum/commander-decks.json").read_text()):
    names.add(d["commander"]); names.update(d["cards"])
print("\n".join(sorted(names)))
PY
echo "Arcana decks at $ARCANA_SHA: $(wc -l < "$ADECKS/names.txt") distinct card names"
timeout 1500s java -Xmx6g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.AllCardsCheck "$FORGE/forge-gui/" "@$ADECKS/names.txt" \
  # now a gate: every Forge card must build and every bundled deck card must resolve
# SOAK: random play through the real bridge, whole games on Arcana's bundled decks (docs/TESTING.md).
# Fixed seeds on every push so a failure is repeatable; the "Soak test" workflow runs more games on demand.
timeout 1500s java -Xmx4g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.SoakTest "$FORGE/forge-gui/" "$ADECKS/repo/android/app/src/main/assets" \
  games="${SOAK_GAMES:-6}" seed="${SOAK_SEED:-1}" turns="${SOAK_TURNS:-12}" players="${SOAK_PLAYERS:-2-4}" ai="${SOAK_AI:-OFF}" humans="${SOAK_HUMANS:-1}"
# 60-CARD FORMATS (owner, Dec 19: Standard, then Pioneer, Historic, Modern, Legacy, Vintage, Pauper; best-of-1, AI on random
# legal decks or your own): Forge's random decks are legal in each format (sets, bans, rarities, restricted, 60, copies)
# and quick to build; then whole games: AI vs AI on Standard, and a saved 60-card list vs a random deck in every format.
# Owner, Dec 26 (Build 164): attacking with 17 Slivers took 66 s on the phone. The same kind of board, everyone attacking:
# once as played, once with every skipped comparison made anyway (stops if one would have mattered). Same board both times.
for CHECK in false true; do
  timeout 1200s java -Xmx512m -Djava.awt.headless=true "-Dstorm.extra=$(cat "$ROOT/scripts/sliver_turn33_extra.txt")" \
    "-Dstorm.tokens=c_1_1_shapeshifter_changeling*2" -Dstorm.attack=true -Dstorm.aiLife=5000 -Dchimera.ai=LITE \
    "-Dstorm.expect=Human life 851 " -Dchimera.checkStatics=$CHECK -cp "$OUT/classes:$CP" \
    org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 0 0 18
done
STD="$OUT/standard"; mkdir -p "$STD"
# Replay the hand-visibility regressions (Vintage seeds 31 and 32) first.
for F in Vintage Standard Pioneer Historic Modern Legacy Pauper; do
  printf '1 @random:%s\n' "$F" > "$STD/random-$F.txt"
  timeout 900s java -Xmx1g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
    org.arcanachimera.forgehost.StandardDeckProbe "$FORGE/forge-gui/" 20 "$STD/own-$F.txt" "$F"
  timeout 1500s java -Xmx2g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
    org.arcanachimera.forgehost.SoakTest "$FORGE/forge-gui/" "$ADECKS/repo/android/app/src/main/assets" \
    games=2 seed=31 turns=40 players=2 decks="$STD/own-$F.txt,$STD/random-$F.txt" ai=LITE
done
timeout 1500s java -Xmx2g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.SoakTest "$FORGE/forge-gui/" "$ADECKS/repo/android/app/src/main/assets" \
  games=2 seed=7 turns=40 players=2 decks="$STD/random-Standard.txt,$STD/random-Standard.txt" seat0=ai ai=LITE
# MULTIPLAYER SOAK: Wi-Fi/internet games, 2-4 people in one game (each a bot with its own view), AIs in the other
# seats; on even seeds with 3+ people one friend leaves mid-game and the AI takes their seat.
timeout 1500s java -Xmx4g -Djava.awt.headless=true -cp "$OUT/classes:$CP" \
  org.arcanachimera.forgehost.SoakTest "$FORGE/forge-gui/" "$ADECKS/repo/android/app/src/main/assets" \
  games="${MULTI_GAMES:-6}" seed="${MULTI_SEED:-500}" turns="${SOAK_TURNS:-12}" players=2-4 humans=2-4 ai="${SOAK_AI:-OFF}"
