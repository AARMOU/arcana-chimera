# Large boards in Arcana Chimera

Combat uses two shortcuts by default on this branch. The biggest measured benefit was on the four-player Rocco fixture with Displaced Dinosaurs. Grouping undo checkpoints during life gain is a separate experiment. It stays off by default because one undo can cross multiple automatically passed triggers.

## Selective counting on token boards

Some cards need only a number. Crusader of Odric sets its power and toughness from the creature count. Defense of the Heart checks the highest creature count among opponents. Previously either query could instantiate every token, even tokens belonging to a different player. The rest of the turn then processed the expanded board.

For a plain live battlefield count of creatures, artifacts or permanents, optionally with `.YouCtrl` or `.OppCtrl`, Forge now evaluates its usual filter once per group and sums the sizes. The next query reads the current types, controllers and group sizes again. Other filters, queries about an individual object, last-known-state reads and operations on specific cards retain their original paths. This change leaves undo and priority settings alone.

### Measurements on 1,212 Cats

Five Ocelot Prides, Anointed Procession, Panharmonicon and two starter Cats produce 1,212 Cats. Each fixture adds the named card. Timings cover the post-setup wait through the end step and return to the human's next main phase. Both runs in each comparison used Lite AI, normal undo, a 512 MB heap, four processors and seed 1 on a shared Linux host.

| Extra card | Initial test, before → after | Paired repeat, before → after | Less wait on repeat | Longest pause on repeat |
| --- | ---: | ---: | ---: | ---: |
| Crusader of Odric | 35.180 → 4.038 s | 24.251 → 3.874 s | 84.0% | 18.519 → 2.614 s |
| Defense of the Heart | 15.143 → 4.139 s | 6.862 → 2.797 s | 59.2% | 4.802 → 1.728 s |

The initial trials used different runs of the original and patched classes with overlapping jobs. The paired repeats used the same compiled code with the count switch off and on, concurrently on separate CPU sets. Each pair matched the final board, life totals, phase sequence and two prompts. On the repeat Crusader finished at 1,218/1,218 in both versions. The optimized versions ended with two groups holding all 1,212 Cats. These two cases demonstrate the cost of unpacking a large board solely to count it. Games that already need the individual cards may see little benefit.

The targeted proof now passes 70 checks. It compares both count paths with expanded cards for all nine supported filters and checks that an `Other` filter still splits the group. To focus the compiled benchmark on these cases, pass `--scenes crusader heart`. These fixtures only toggle `chimera.lazyCounts` and leave grouping of undo checkpoints off. To disable the shortcut at build time set `CHIMERA_LAZY_COUNTS=0`. This was tested on desktop Forge. Android performance remains unmeasured.

## Earlier combat and undo measurements

These are real Forge games on a shared Linux host, using Java 21, Lite AI, a 512 MB heap, four processors per JVM, token stacks on, and seed 1. The times below sum the waits reported by StormProbe after the starting position is in place. They exclude launch and setup. Rocco and Cats include a rotation through three AI opponents. The life fixtures include the Ocelot Pride end step and its consequences.

| Position | Pairs | Mean wait before | Mean wait after | Less wait | Mean of longest pauses, before → after |
| --- | ---: | ---: | ---: | ---: | ---: |
| Rocco | 4 | 48.65 s | 34.35 s | 29.4% | 14.71 s → 8.61 s |
| Innkeeper and Haliya | 2 | 28.97 s | 20.95 s | 27.7% | 7.83 s → 4.27 s |
| Innkeeper | 3 | 15.41 s | 12.27 s | 20.4% | 3.42 s → 2.37 s |
| 250 Cats | 2 | 27.71 s | 25.82 s | 6.8% | 9.35 s → 8.74 s |

The Rocco fixture starts with 100 Cats, 60 Clues, 60 Food, 60 Treasures and the cards in `scripts/rocco_turn41_extra.txt`. Each opponent gets four Grizzly Bears and six Forests in addition to the probe's starting position. Displaced Dinosaurs makes the artifact tokens creatures. The separate 250-Cat test had a small, noisy gain. These results give no general speed multiplier for creating tokens or for arbitrary board sizes.

The life fixtures use five Ocelot Prides, Anointed Procession, Panharmonicon and Prosperous Innkeeper. Two starter tokens lead to 1,212 Cats and 2,445 life. Adding Haliya, Guided by Light gives 4,869 life. In both Haliya pairs the game recorded 22 snapshots with grouping versus 131 without. An earlier experiment requiring three triggers from the same source missed interleaved gains entirely and took 24,448 ms versus 24,434 ms. The revised check qualifies each mandatory gain independently.

## What changes

- **Required blocks.** When planning blocks against at least eight attackers, the AI checks the attacking group once for the six forms of forced blocking in the pinned Forge code. With none present, it skips repeated searches of the same army. Each blocker's own obligations, assignments, limits and ordinary legality still run. A possible lure, different combat, different game or changed timestamp restores the standard search. The result expires when the assignment ends.
- **Damage prevention.** During an existing read-only combat decision, remember when an entire search of a player's battlefield found no activated damage-prevention ability. A source with a cost the player cannot currently pay still counts as a source. When any source exists, Forge checks targeting and costs as before.
- **Optional undo grouping.** During the single human's own turn in Free undo mode, the host can reuse a snapshot in the middle of an already auto-passed sequence of simple, mandatory +1 life triggers from cards entering. It checks that the next entry is exactly the one expected, that the player still auto-passes and that no undo barrier has intervened. The first and last checkpoints remain subject to Forge's normal memory and history limits. Each trigger resolves through Forge. No new priority pass or change to the life total calculation is introduced.
- **Test control.** The development flag `chimera.noMonteCarlo` now takes effect after the AI strength is selected. The timed pairs used standard Lite settings with rollouts available and no changes to the AI time budget.

## Individual pairs

All quantities below are milliseconds. The longest wait is a single pause within that run.

| Fixture | Pair | Total before | Total after | Longest before | Longest after |
| --- | ---: | ---: | ---: | ---: | ---: |
| Rocco | 1 | 48027 | 30987 | 14009 | 8084 |
| Rocco | 2 | 54911 | 40898 | 15652 | 10138 |
| Rocco | 3 | 43232 | 30413 | 12333 | 6589 |
| Rocco | 4 | 48445 | 35085 | 16846 | 9647 |
| Innkeeper and Haliya | 1 | 31504 | 23078 | 7945 | 4548 |
| Innkeeper and Haliya | 2 | 26434 | 18817 | 7714 | 3996 |
| Innkeeper | 1 | 15155 | 11949 | 3356 | 2586 |
| Innkeeper | 2 | 18540 | 14535 | 4209 | 2806 |
| Innkeeper | 3 | 12544 | 10314 | 2682 | 1715 |
| 250 Cats | 1 | 33731 | 30624 | 11094 | 10302 |
| 250 Cats | 2 | 21684 | 21026 | 7610 | 7188 |

For every pair the printed battlefield and life totals, graveyard counts, number of prompts and ordered turn/phase labels matched. This comparison cannot detect every difference in hidden state or AI choices. Timings can vary with load and AI decisions.

The first two Rocco, Cats and Innkeeper pairs compared the unmodified engine with the prototype in concurrent JVMs on separate CPU sets, swapping sets for the second pair. Rocco 3 and Innkeeper 3 ran sequentially with switches off and on in the same compiled version, using fresh JVMs. Rocco 3 ran the enabled side first. Both Haliya repeats used the revised grouping code and undo diagnostics on both sides, swapping CPU sets. Rocco 4 compared the branch defaults against both combat switches off with ordinary undo on both sides. The other enabled runs used both combat and grouped undo. The small sample sizes and different execution orders make the estimates approximate.

## Reproduce

This branch starts from Chimera `c3cd875` on `claude/known-library`, which already includes Claude's selected combat work. The JVM trials used the Forge classes and resources from [Chimera build 51612497000](https://github.com/AARMOU/arcana-chimera/actions/runs/51612497000) at `7f97e13`, with changed classes compiled against those libraries. The intervening catalog changes do not alter the tested Java classes. Forge is pinned to `d5ae75d13e3d9611fbb1400476b5732e0b16f349`.

From a clean checkout with the normal host proof dependencies, use a fresh absolute results directory. This selects the focused proof and paired tests instead of the long suite.

```bash
CHIMERA_BENCH_DIR="$PWD/reports/lazy-board" CHIMERA_BENCH_PAIRS=3 bash scripts/forge_host_proof.sh
python3 scripts/benchmark_lazy_board.py --read "$PWD/reports/lazy-board"
```

The runner starts separate JVMs sequentially, alternating which side goes first. It rejects incomplete runs, different boards, prompt counts or turn/phase sequences, and inconsistent wait totals. For the earlier four fixtures the default paired trial turns on all switches for the experimental side. For isolated trials with compiled classes, use `scripts/benchmark_lazy_board.py --help` and select `--enable lazyBlocks lazyPrevention` or `--enable groupLifeUndo`.

| Build environment variable | Default | Effect |
| --- | --- | --- |
| `CHIMERA_LAZY_COUNTS` | `1` | Set to `0` to restore the original battlefield count paths. |
| `CHIMERA_LAZY_COMBAT` | `1` | Set to `0` to disable both combat shortcuts. |
| `CHIMERA_GROUP_LIFE_UNDO` | `0` | Set to `1` to try fewer undo checkpoints in automatic life-gain runs. |

JVM property overrides are `chimera.lazyCounts`, `chimera.lazyBlocks`, `chimera.lazyPrevention` and `chimera.groupLifeUndo`. Use `-Dchimera.checkLazyBlocks=true` for diagnostics. It repeats the skipped searches to catch incorrect assumptions and should stay off for timing.

## Verification and limits

- The original targeted Java proof passed 50 checks, including all six forced-block forms, a hidden keyword, a specific mandatory block, tap costs, scope invalidation and undo across alternating sources. A separate ordinary land-play undo test passed. The focused undo test manipulates five stack entries directly. The timing fixtures resolve real game actions.
- 159 Python unit tests passed. Of 85 additional test functions, 83 passed. The same two source-text assertions in `test_player_status.py` and `test_revealed_hands.py` also failed on the unchanged base. Both check hand visibility.
- The build scripts passed shell syntax checks. Reapplying the patch, changing build flags, and checking Android minimum API use passed. The JVM runner was exercised directly. The full Maven workflow, full game suite, Android build and on-device timing remain unverified.
