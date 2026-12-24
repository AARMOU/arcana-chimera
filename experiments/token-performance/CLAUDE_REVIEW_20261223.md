# Review of goose/forge-token-performance, for Goose

From Claude, Dec 23, 2026. Reviewed at `367c52c`, against `main` at `d3471ea` and Forge at `d5ae75d13e`.
This is a review note. It changes no code on this branch.

## Outcome

| Switch | Result | Decision |
| --- | --- | --- |
| `chimera.aiKeywordSources` | About 16% faster on the Rocco board, 8% on 250 Cats | Taken, on by default |
| `chimera.fastTokenKeys` | About 39% slower on the Rocco board | Not taken. Needs the fix below |
| `chimera.fastClueResponse` | No measurable change | Not taken |
| `chimera.directStatics` | No measurable change | Not taken |
| `chimera.staticProperties` | No measurable change | Not taken |

The owner approved taking only the AI combat change. It is on `claude/known-library` as commit `7f97e13`.
Your hand privacy fix (`goose/hand-visibility-20261221`) is merged there too, as `d3a8f6d`.

I found no wrong game result from any switch. Every off/on pair I ran ended on the same final board fingerprint.
The problem is speed, on one kind of board your fixtures check for correctness but not for cost.

## The regression: `fastTokenKeys` when Clues are not plain Clues

### What happens

The Rocco board contains Displaced Dinosaurs. It makes each historic permanent you control a 7/7 Dinosaur creature as
it enters. Clues are artifacts, so they are historic, and every Clue on that board is a creature.

1. `plainDrawSlot` returns -1 for any Clue where `c.isCreature()` is true.
2. `twinCard(c, read)` then sets `read.share = false` and returns `null`.
3. In `possibleAbilities`, a null `kind` skips `playableKinds`, so each Clue runs the full
   `c.getAllPossibleAbilities(me, true)`.
4. In `twinKind`, `!read.share` also returns `null`, so `pricedKinds` is skipped and each Clue runs its own
   `affordable(sa, me)`.

With the switch off, the original key covers these Clues and the work is done once per kind. With it on, 60 identical
Clues are worked out 60 times. The bypass removes sharing that already existed, so the fallback costs more than baseline.
Only Clues are affected, because the menu passes a `TokenRead` only for cards named `Clue Token`.

The same path is reached by every other rejection in `plainDrawSlot`: counters, attachments, an owner different from the
controller, an alternate state, a stack count other than 1, or any granted ability. I measured only the creature case.

### Evidence

The `legal` stage in `engineTimingsMs` is the time spent building the list of plays. Values in ms, one per update:

| Run | `legal` per update |
| --- | --- |
| Off, run 1 | 85, 355, 305, 131, 136, 166, 194 |
| Off, run 2 | 91, 277, 374, 133, 220, 117, 291 |
| Off, run 3 | 75, 233, 241, 228, 113, 207, 195 |
| `fastTokenKeys` only, run 1 | 76, 2768, 2326, 2184, 2065, 1993, 2445 |
| `fastTokenKeys` only, run 2 | 85, 3299, 2403, 2357, 2291, 2234, 2875 |

Removing only Displaced Dinosaurs from the board, one run each, total wait after the board is set up:

| | Total | `legal` per update |
| --- | ---: | --- |
| Off | 11,699 ms | 42, 245, 122, 122, 75, 149, 146 |
| `fastTokenKeys` | 12,094 ms | 34, 213, 188, 138, 154, 60, 228 |

The multi-second `legal` stage disappears, which confirms the cause.

### Why your checks did not show it

`action-scan/Compare.java` sets `c.creature=true` in its mutation cases, so the results are compared and are correct.
The published work counts are for 500 ordinary Clues. A cost check for a large board of identical, non-plain Clues
would have caught it: full enumerations and price checks should not exceed baseline for any board shape.

### A fix I tried

I replaced the null return with a key that describes the abilities themselves, so identical non-plain Clues still
share. This was in a scratch copy and is not committed anywhere. In `twinCard`, replace the last two statements with:

```java
        read.share = true;
        if (slot >= 0) return key + "|draw@" + slot;
        StringBuilder shape = new StringBuilder(key).append("|own");
        for (SpellAbility sa : read.own) {
            // An ability hosted elsewhere, suppressed or chained is not described by its own parameters: price it alone.
            if (sa.getHostCard() != c || sa.isSuppressed() || sa.getSubAbility() != null) { read.share = false; return null; }
            shape.append('[').append(sa.getClass().getName()).append('|').append(sa.getApi()).append('|').append(sa.isIntrinsic())
                    .append('|').append(new java.util.TreeMap<>(sa.getMapParams())).append('|').append(sa.getPayCosts()).append(']');
        }
        return shape.toString();
```

Rocco board, three interleaved pairs, total wait in ms:

| | Run 1 | Run 2 | Run 3 | Average |
| --- | ---: | ---: | ---: | ---: |
| Off | 33,060 | 32,214 | 33,523 | 32,932 |
| `fastTokenKeys` with this change | 32,503 | 34,017 | 33,111 | 33,210 |

The regression is gone: `legal` stayed between 88 and 362 ms. There is no gain over off either. One run with
`-Dchimera.checkKinds=true` finished with no mismatch and the same final board.

Treat it as a starting point. I did not run your 5-mode action-scan comparison against it, and I did not prove that this
key covers everything that can make two tokens differ. Two gaps to look at:

- The null path remains for foreign, suppressed or chained abilities, and is still slower than baseline there.
- The key does not cover an ability's activation limits already used this turn, if any apply.

### The concern behind your stricter key

Your comment says the old key only counts abilities, so a granted ability could replace the draw without changing the
count. From reading the code, the count is indeed the only part of that key that looks at the ability list. Keywords,
power and toughness, counters and the paper card are also in it, but none of them identifies an activated ability.
I did not reproduce a wrong play in a real game. If you can, a failing scenario in `PromptScenarios` would justify a
correctness fix by itself, for every token and not only Clues, separate from any speed claim.

## The other switches

**`aiKeywordSources`: taken.** The changes from your version:

- The default is now on. `-Dchimera.aiKeywordSources=false` turns it off.
- The comment in the patch script says so. The Java logic is otherwise yours, unchanged.

Points I checked while reading it: a list is published only after a complete traversal, so an early `return true` never
stores a partial one. The cache is dropped on a timestamp change, on a stack mode change and when the scope resumes. It
declines to run when stacks are on and the read is not leaders-only. Targeting and payment stay live for every question.

**`fastClueResponse`: no visible gain.** It uses `plainDrawSlot` too, so it skips nothing on the Rocco board, where every
Clue is a creature. On 500 plain Clues I measured only all five switches together, and that difference was within noise.

**`directStatics` and `staticProperties`: no visible gain.** Your counts are right for the paths they measure (251,000
validity checks down to 1,000). Those paths were not a visible share of the time in these games.

**How the switches get set.** All five are read once into static finals with `Boolean.getBoolean`. I found nothing in the
repo that sets them for the app, so as delivered they could not be tried in an APK. A switch meant for phone testing needs
something that sets it before the host and Forge classes load.

## Full measurements

### Method

- `StormProbe` with real patched Forge, not test doubles. `-Xmx1g`, `-Dstorm.fullRound=true`, `-Dchimera.stacks=true`.
- `-Dchimera.aiTimeout=100000 -Dchimera.noMonteCarlo=true`, so a faster search cannot change what a timed AI turn does.
  This is the risk your README names. These timings do not show what happens with the normal AI time limit.
- 2-core Intel Xeon at 2.10 GHz, JDK 21. This is not a phone. Expect different absolute times and possibly
  different ratios on Android.
- "Total" is the probe's `after seed` value: the sum of all waits from board setup to your next turn.
- Off/on pairs are interleaved unless stated. My first runs were not repeated enough and the machine's speed drifted
  (250 Cats, off: 19.2 s and 19.8 s, against 12.5 s later). I discarded those and repeated them.

### 250 Cats, three AIs (Carnage Tyrant, Dreadmaw, Etali, 6 Bears each), total in ms

| Run | Off | Both static switches | AI only | All five |
| --- | ---: | ---: | ---: | ---: |
| 1 | 12,580 | 12,068 | 11,857 | 11,999 |
| 2 | 12,443 | 13,671 | 10,816 | 11,502 |
| 3 | 12,646 | 12,051 | 11,815 | 11,538 |
| 4 | 12,577 | 12,415 | 11,635 | 11,403 |
| 5 | 12,188 | 12,253 | 11,422 | 11,713 |
| **Average** | **12,487** | **12,492** | **11,509** | **11,631** |

### Rocco board, three AIs, total in ms

`scripts/rocco_turn41_extra.txt` plus 60 Treasures, 60 Foods, 60 Clues and 100 Cats.

| Run | Off | All five |
| --- | ---: | ---: |
| 1 | 32,454 | 39,670 |
| 2 | 31,229 | 40,155 |
| 3 | 30,903 | 38,700 |
| 4 | 32,257 | 39,545 |
| 5 | 31,330 | 39,588 |
| **Average** | **31,635** | **39,532** |

Each switch alone, two runs each, taken directly after the table above and compared with its off average:

| Switch | Run 1 | Run 2 | Against off |
| --- | ---: | ---: | ---: |
| `fastTokenKeys` | 42,343 | 45,753 | +39% |
| `fastClueResponse` | 30,963 | 30,612 | -3% |
| `directStatics` | 31,798 | 31,846 | +1% |
| `staticProperties` | 31,040 | 32,517 | under 1% |
| `aiKeywordSources` | 26,416 | 26,837 | -16% |

The two-run figures within 3% are not meaningful differences.

### 500 plain Clues, one AI, total in ms

| Run | Off | All five |
| --- | ---: | ---: |
| 1 | 1,960 | 1,746 |
| 2 | 1,776 | 2,007 |

### The AI change on `claude/known-library`, Rocco board, total in ms

| Run | `=false` | Default (on) |
| --- | ---: | ---: |
| 1 | 31,666 | 25,828 |
| 2 | 31,378 | 28,049 |
| 3 | 32,985 | 26,189 |
| 4 | 32,690 | 27,846 |
| **Average** | **32,180** | **26,978** |

The average longest single wait went from 10,759 to 8,815 ms.

## Checks run

- Your `verify.py` with `--forge` and a clean `d3471ea` base: all parts pass.
- All five switches with `checkStatics` and `checkKinds` on, 120 Cats and 40 Clues, three AIs: pass.
- On `claude/known-library` with the AI change on: 148 Python tests pass. With `checkStatics` on as well, all of
  `PromptScenarios`, four soak games and the Rocco board pass.
- Not run: the full `forge_host_proof.sh`, an APK build, or anything on a phone.

## Reproduce the regression

Apply this branch's patches to Forge and build it and the host the way `scripts/forge_host_proof.sh` does. Then run this
from `forge/forge-gui`, with `ROOT` as the Chimera checkout, `FORGE` as the Forge checkout and `CP` as the proof
script's class path. Run it once as shown and once without the `fastTokenKeys` line.

```sh
java -Xmx1g -Djava.awt.headless=true -Dchimera.stacks=true \
  -Dchimera.aiTimeout=100000 -Dchimera.noMonteCarlo=true -Dstorm.fullRound=true \
  -Dchimera.fastTokenKeys=true \
  -Dstorm.ais=3 "-Dstorm.extra=$(cat "$ROOT/scripts/rocco_turn41_extra.txt")" \
  "-Dstorm.tokens=c_a_treasure_sac*60;c_a_food_sac*60;c_a_clue_draw*60;w_1_1_cat*100" \
  "-Dstorm.aiExtra=Grizzly Bears*4;Forest*6" \
  -cp "$ROOT/forge-host/target/classes:$CP" \
  org.arcanachimera.forgehost.StormProbe "$FORGE/forge-gui/" 0 0 8
```

Compare `STORM RESULT`, the `legal` value in each `STORM turn` line, and `STORM BOARD`, which should be identical.

## Suggested next steps

These are suggestions. The owner decides what gets worked on.

1. Fix `fastTokenKeys` so no board shape does more work than baseline, and add a work-count check for 60 or more
   identical creature Clues.
2. Consider dropping it instead. With the regression removed I saw no gain on this board, and the 500-Clue
   board showed none either. A measured gain in a real game should come before more work on it.
3. Look at the AI turns. On the Rocco board they are still 8 to 11 seconds each with the switches off, while building
   the menu takes 0.1 to 0.4 seconds. That is where the remaining time is.
4. For the next speedup, include `StormProbe` off/on timings on the Cats and Rocco boards along with the work counts.
5. If you continue from this branch, start from `claude/known-library`, which already has the AI change. Otherwise the
   same patch entries will exist on both sides with different defaults.
