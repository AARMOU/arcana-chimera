# Changelog

What players will notice in each Arcana Table build. The source for each build is on the [releases page](https://github.com/AARMOU/arcana-chimera/releases).

## Unreleased

### New
- Decks with two commanders can be imported and played: Partner, Partner with, Friends forever and the other Partner groups, Backgrounds, and Doctor's companions. This works offline, over Wi-Fi, online and for AI players.

### Fixed
- Preconstructed decks with two commanders start with both in the command zone. The second one used to be shuffled into the library.
- The deck builder accepts a Background as the second commander.

## Build 165 (December 26, 2026)

Changes since Build 163, including those from Build 164.

### Fixed
- The game no longer freezes when a second opponent attacks right after the first.
- Replicate, Multikicker and Squad only go as high as your mana can pay. Kicker and Offspring aren't offered when you can't pay for them.
- Revealed cards open large in a window that fits them.
- Opponents' cards stay hidden while moving between zones.
- AI 60-card decks no longer come out with far too many or too few lands.
- Tutors that put a card on top of the library now describe it correctly.

### New
- One creature can block several attackers when the rules allow it.
- Known library cards, player counters, the command zone and day/night are shown.
- The full Forge card catalog, with current Commander legality and the December 14 Game Changers list.

### Faster
- Attacking with large Sliver boards: about half the waiting in desktop tests.
- AI turns against large token boards: up to 44% less waiting in desktop tests.

## Build 163 (December 20, 2026)

### New
- 60-card formats: Standard, Pioneer, Modern, Legacy, Vintage, Pauper and Historic, against AI or in online rooms.
- Commander power level in the deck builder and online rooms.
- A rules judge in the game log that explains why a card left the battlefield.
- Cards you're allowed to look at, and hands an opponent has to reveal, are shown.
- The rules engine moved to a newer version of Forge (December 19).

### Fixed
- Card names with accents are found without typing them: "Lorien Revealed" finds Lórien Revealed.
- Commander games after a 60-card game start at the right life total.
