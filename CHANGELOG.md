# Changelog

What players will notice in each Arcana Table build. The source for each build is on the [releases page](https://github.com/AARMOU/arcana-chimera/releases).

## Unreleased

### New
- A button beside ⋮ in the hand drawer swaps Grid and Catalogue. Your choice is kept.
- Notices during a game, such as what a player chose, close by themselves. Tap one to close it sooner or hold it to keep reading. Options sets how long they stay.
- The stack pile on the table has a hide button that folds it to a tab, and a switch in Options › Card pop-ups.
- Card pictures stay on the phone. On Wi-Fi, starting a game saves the pictures of every deck in it, so they show without the internet. Settings shows how many are saved and can turn this off.
- Decks with two commanders can be imported and played: Partner, Partner with, Friends forever and the other Partner groups, Backgrounds, and Doctor's companions. This works offline, over Wi-Fi, online and for AI players.

- Copies carry a purple COPY tag on the table, in combat and in card choices. A card that became a copy also shows which card it really is.
- Cards show their current state and choices: goaded, detained, exerted, suspected, saddled, a chosen color, type, number, player or card name, Class level and more. The enlarged card lists all of it, including what the card exiled.
- Players show public effects such as hexproof, no maximum hand size, extra turns, and Auras and Curses on them.
- Cards on the opening hand and mulligan screen are bigger: about 45% wider on a phone.
- Modal spells on the stack show the chosen modes, and X spells show X.
- Choosing what to return to your hand warns you when tokens are among the choices, and a note says when a returned token left the game. A note also says when an effect found no card in your hand to put onto the battlefield.

### Fixed
- Cards you can pay for through lands and rocks that cost mana to use, such as Skycloud Expanse, Mystic Gate and the Signets, now light up every time, and casting them taps the right lands by itself. Before, the other cards in your hand could make a playable card look unplayable.
- Convoke, improvise and waterbend spells such as Kappa Cannoneer light up only when you can really pay, counting colors, cost reducers and each artifact once.
- Card pictures come back by themselves after Scryfall, which supplies them, has been down. Before, a card could stay blank until you left the screen. A short note says when pictures can't load.
- Swiping through the opening hand follows your finger smoothly and no longer drops the swipe as a card passes the middle.
- Home: EDIT DECK (it was Deck stats) opens your loaded deck in the deck editor, where the stats now are, and every button label is in capitals.
- The hand drawer opens in the Catalogue view; its cards grow and shrink with the drawer, and the big card is always in the middle.
- Grid view: cards glide to their new places while you drag the drawer, instead of jumping when the number per row changes.
- The Stack lesson no longer gets stuck at Cast Giant Growth, and the combat lesson says when to pass so the damage happens.
- The lessons work in both hand views: the card a lesson asks for comes to the middle, and one tap uses it. Their text covers the deck editor, formats, two commanders, undo, copies, pinching and swiping.
- Studio's hand page starts from the hand drawer exactly as the game shows it.
- The table stops at the top of a player's board when it moves by itself, and the player chips scroll to whoever's turn it is.
- Swipe left or right on a board to go to the next player or back to the table. An option turns it off. "Also expand the player being attacked" and "Show AI decks after a game" are now off by default.
- AI turns on ordinary boards are quicker. The AI no longer plans the same combat again for every creature when it considers an ability that pumps its whole team, and tokens that copy a card no longer make the game search every set again and again.
- Many more cards no longer slow the AI down: attack triggers with a condition (training, mentor, renown), "as long as" effects, damage prevention, and creatures that pump themselves.
- Big boards are much faster. The AI no longer recalculates every continuous effect for each card it looks at, and it plans combat far quicker against boards full of protection, such as Rebbec with many artifacts. Your triggers resolve faster for the same reason. The rules are unchanged.
- Green on a card now always means you can play or use it now. The card you picked has a white ring, tapped cards have a plain border, and the glow goes away as soon as you pass.
- Spells and abilities with no legal target are no longer highlighted, and the card says why.
- "Pass to my turn" stops when an opponent's spell or ability would hit your permanents without targeting them, such as a board wipe.
- Yes/no questions, including the command zone question, have a VIEW TABLE button.
- Revealed cards now look and act like the played-card pop-up: no button, they leave by themselves, a tap closes them and holding keeps them. The recent-plays strip can show them again.
- Options has a Card pop-ups section: played cards and revealed cards each have an on/off switch and a time.
- Question pop-ups are compact, and their buttons are outlined, spaced apart and never drawn over each other.
- Tapping or holding a card lists everything on it now: counters, added abilities and what gives them, Equipment and Auras, its size and states.
- Played, revealed and enlarged cards sit on a solid panel with larger, clearer words. Card choices say "Choose up to 2 cards" with how many are chosen.
- Undo takes back a spell you cast. It used to return to the spell on the stack, which then resolved again.
- The table stays where you scroll it: boards keep their size and nothing moves it until the next turn.
- The game log has search and filters (you, opponents, spells, combat, life, lands, cards moved), and keeps the whole game instead of the last 200 lines.
- Pinch the board, the table or the hand drawer to any card size; it scrolls when the cards no longer fit. Pinch back to the fitted size, or tap Fit to screen, to undo it.
- When a game ends, its auto-pass stops and repeated answers are forgotten. The log, recent plays and everything else from it are cleared when you leave or start another.
- Dividing mana between colors no longer ends the game.
- Commanders always show their own name, even while copying another creature.
- Phased-out permanents stay visible, marked PHASED OUT. They used to disappear from the table.
- Commander damage on a player's card is listed per commander. It used to be one total, which could look lethal when it wasn't.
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
