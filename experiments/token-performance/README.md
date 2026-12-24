# Forge token performance experiments

This branch contains two offline demonstrations and three opt-in changes to Chimera. All five optimization flags default to off. No change to the on-device menu format, token creation rules or Android build settings is required to run the demonstrations.

## Try the labs

Download either HTML file and open it locally in a browser with JavaScript enabled. Each file includes everything it needs. The examples use synthetic boards.

- [Token Lab](token-lab/Arcana-Token-Lab.html) starts with 6,734,898 Cats. Tap the middle Cat and inspect the two untouched ID ranges. Untap it to join the ranges again. Compare one trigger per Cat with one qualifying batch per turn. Resolving all remaining gains assumes uninterrupted resolution.
- [Clue Lab](clue-lab/Arcana-Clue-Lab.html) groups similar actions in the menu while retaining the original source and ability IDs. Sacrifice Clue 250 and try selecting it again. The surrounding Clues still work. This is a prototype of a menu representation. The live wire format stays unchanged.

## Enable one change at a time

Set the desired JVM properties before the host and Forge classes load. Restart without those properties to return to baseline. These switches do not turn on token stacking.

| Area | JVM property | Work avoided |
| --- | --- | --- |
| Action Scan | `-Dchimera.fastTokenKeys=true` | Repeated reads of one token's abilities during the same menu scan |
| Action Scan | `-Dchimera.fastClueResponse=true` | Full response enumeration for ordinary draw-only Clues in the eligible opponent-turn check |
| Static Scan | `-Dchimera.directStatics=true` | Whole-board searches for eligible self-only effects and an extra collection copy for general effects |
| Static Scan | `-Dchimera.staticProperties=true` | Unneeded lookups for selected static properties. Controller checks still use last-known information. |
| AI Combat | `-Dchimera.aiKeywordSources=true` | Repeated searches for potential keyword-granting cards during a read-only combat decision |

Action Scan checks token state and retains per-card payment failures. The Clue shortcut falls back for unusual abilities. Static Scan keeps the original validity filters and gives an entering copy precedence over the stored card. AI Combat stores only a complete traversal in the current decision scope. It keeps evaluating targets, keyword text and costs for each combatant. A different game, a suspended scope, a changed game timestamp or a real-card read with stacking enabled prevents reuse.

Use `-Dchimera.profileStatics=true` alone to count static search opportunities in the original path. For verification, `-Dchimera.checkKinds=true` checks host reuse and `-Dchimera.checkStatics=true` checks static results and the AI source order. The latter also activates Chimera's existing static diagnostics. Disable audits for timing measurements.

## Reproduce

Use Python 3.10+, Node.js 20+ and a JDK with the compiler module. These commands run from the repository root and do not invoke Gradle or an Android build.

Run both labs with the included synthetic data.

```sh
python3 experiments/token-performance/verify.py
```

For the additional source comparisons, supply a clean [Forge checkout at d5ae75d](https://github.com/Card-Forge/forge/tree/d5ae75d13e3d9611fbb1400476b5732e0b16f349). The runner reads original Chimera files from Git at [d3471ea](https://github.com/AARMOU/arcana-chimera/commit/d3471ea325a12183d694d2decb0144d870244d5f). For a shallow checkout or source archive, add `--base /path/to/original-chimera` pointing to that revision.

```sh
python3 experiments/token-performance/verify.py --forge /path/to/forge
```

The full run also checks the Caretaker's Talent entry filter and regenerates the Clue fixtures from the original host. It reads patch data from the branch, compiles selected Java methods alongside test doubles and compares original and candidate behavior. Generated files stay in temporary directories.

## What the local fixtures measured

| Scenario | Original | Enabled |
| --- | ---: | ---: |
| Ability collections built for a menu of 500 ordinary Clues | 2,001 | 504 |
| Full enumerations for 500 draw-only Clues in a quiet response check | 500 | 0 |
| Card validity checks for one self-only effect over 500 entries and 500 removals | 251,000 | 1,000 |
| Ability lists read by the keyword search with 473 permanents and 250 potential blockers | 118,250 | 473 |
| Same search with two keyword sources | 118,250 | 971 |

These counts are specific to the measured paths. The menu tests include cases where equal-size ability sets differ, and compare the result with independent per-source checks. The AI fixtures check blocker identity and order, targeting and payment calls. Reuse assumes a stable set of sources during a read-only decision. The verification mode deliberately tests changes that violate that assumption.

The labs do not run a full match. Before enabling these paths by default, compare seeded full-game replays and measure real turn latency on a device. In particular, time-limited AI turns can explore additional options if a search finishes earlier.
