#!/usr/bin/env python3
"""Build-time: Arcana's tutorial brought up to date for Arcana with Forge (owner, Nov 10: "Audit the tutorial and update
any irrelevant or wrong information, as well as update the tutorial to work with the current version as-is").

Edits assets/tutorials/catalog.json by chapter and step id. Each edit names text that must be present, so a changed
Arcana tutorial fails the build loudly instead of being silently half-edited. Never committed to arcana_table.
"""
import json
import sys
from pathlib import Path

path = Path(sys.argv[1]) / "src/main/assets/tutorials/catalog.json"
catalog = json.loads(path.read_text(encoding="utf-8"))
chapters = {c["id"]: c for c in catalog["chapters"]}
count = 0


def step(chapter, step_id):
    c = chapters.get(chapter) or sys.exit(f"patch_arcana_tutorial: no chapter {chapter}")
    for s in c["steps"]:
        if s["id"] == step_id:
            return s
    sys.exit(f"patch_arcana_tutorial: no step {chapter}/{step_id}")


def text(chapter, step_id, must_contain, title=None, body=None, **fields):
    """Replace a step's text; must_contain is checked against its current title + body."""
    global count
    s = step(chapter, step_id)
    current = s.get("title", "") + " " + s.get("body", "")
    if must_contain not in current:
        sys.exit(f"patch_arcana_tutorial: {chapter}/{step_id} no longer says {must_contain!r}")
    if title is not None: s["title"] = title
    if body is not None: s["body"] = body
    s.update(fields)
    count += 1


def drop(chapter, step_id):
    global count
    c = chapters[chapter]
    step(chapter, step_id)
    c["steps"] = [s for s in c["steps"] if s["id"] != step_id]
    count += 1


def insert(chapter, after, step_id, screen, target, title, body):
    """Add a step the learner reads and passes with NEXT; the highlighted control works while it shows."""
    global count
    step(chapter, after)
    steps = chapters[chapter]["steps"]
    if any(s["id"] == step_id for s in steps):
        sys.exit(f"patch_arcana_tutorial: {chapter}/{step_id} exists already")
    at = next(i for i, s in enumerate(steps) if s["id"] == after)
    steps.insert(at + 1, {"id": step_id, "screen": screen, "target": target, "advance": {"kind": "next"},
                          "title": title, "body": body, "hint": "Next"})
    count += 1


def chapter_text(chapter, must_contain, **fields):
    global count
    c = chapters[chapter]
    if must_contain not in c.get("description", "") + c.get("title", ""):
        sys.exit(f"patch_arcana_tutorial: chapter {chapter} no longer says {must_contain!r}")
    c.update(fields)
    count += 1


# ---- Quick Start
text("first-turn", "complete", "Settings › Learn & tutorials",
     body="You played a land, made mana, cast a creature and passed priority. More lessons are in Settings › Learn & "
          "tutorials whenever you want them.")

# ---- Home, setup
text("home", "settings", "Settings controls card size",
     body="Settings has gameplay behavior, notifications, help and these lessons. The look of the whole game, from card size "
          "and colours to button layouts, is edited in Arcana Studio, on Home or in the ⋮ menu.")
# Saved offline games aren't part of this version (Forge games can't be saved yet).
text("home", "resume", "saved offline game", title="Back to a running game",
     body="If Arcana closes while a game is still running, Home offers to resume it or end it.")
text("setup", "save-note", "never replace your saved offline game",
     body="Practice lessons are separate games and never touch a game in progress. Choosing a deck or AI deck here is a "
          "real choice, and stays for your next game.")
text("setup", "mode", "Argentum runs locally",
     body="Forge, the rules engine, runs on your phone. You don't need an internet connection for an offline match.")
text("setup", "two", "choose Play with a friend",
     body="Offline, choose 2, 3 or 4 players. Each extra player is an AI opponent with its own deck. To play with friends, "
          "use Multiplayer: host or join a game online or on Wi-Fi.")

# ---- Cards and the hand drawer
chapter_text("cards", "Argentum-provided", description="Open your hand, inspect cards and choose the actions the game allows.")
text("cards", "tap", "Argentum currently allows", body="Tap a card to see the actions the game allows right now.")
text("cards", "choose", "what Argentum allows",
     body="This sheet lists only what the game allows with that card right now: play, cast, or an ability. Choose one, or close the sheet.")
text("cards", "resize", "Drag the hand drawer",
     body="Drag the top of the hand drawer to trade battlefield space for larger hand cards. It stays where you let go.")
text("cards", "close", "Tap outside the drawer",
     body="Tap outside the drawer or its ✕, or flick it down, to close your hand and return to the table.")
text("mobile", "hand-resize", "Drag the drawer up",
     body="Drag the drawer up for card readability or down for a larger battlefield. It stays where you let go; a quick flick down closes it.")

# ---- Mana, turns, stack
text("mana", "cast", "Argentum checks the cost",
     body="Tap Elvish Mystic and choose to cast it. The game checks the cost and timing, and pays from your mana.")
text("turns", "pass", "Pass tells Argentum",
     body="Pass tells the game you don't want to act right now. It doesn't always mean your entire turn is over.")
text("turns", "stop", "Auto-pass stops by itself",
     title="Stop auto-passing",
     body="Auto-pass stops by itself when something needs your attention, and you can turn it off at any time. To make it "
          "stop at a phase of your choosing, press and hold that phase on the phase bar; hold it again to remove the stop.")
text("stack", "priority", "Argentum says are legal",
     body="Whoever has priority may act. Arcana only offers actions the game says are legal right now.")

# ---- Commander
text("commander", "commandzone", "Argentum's actions",
     body="Your commander starts in the command zone, shown by this chip. Tapping it opens its actions, including Cast when "
          "you can afford it. In the hand drawer, the COMMANDER button opens the same window and glows when you can cast it.")
text("commander", "legal", "Let Argentum adjudicate", title="Let the game adjudicate",
     body="Lessons explain the rules; the rules engine (Forge) applies them. If an action isn't offered, the game doesn't allow it right now.")

# ---- Quick actions, opponents
text("quick-actions", "configure", "Adjust UI lets you choose",
     body="Arcana Studio lets you choose which buttons appear, where they sit and how they look. Open it from Home or the ⋮ menu.",
     screen="board", target=None)
text("opponents", "inspect", "turn that off in Adjust UI",
     body="Tap a recent-play notice to see the card large. When the AI plays a card, a pop-up shows it too.")

# ---- Decks
chapter_text("decks", "gated future features", description="Use the deck picker: your own decks and the WotC precons.")
text("decks", "categories", "ARGENTUM PREMADE DECKS",
     body="Your imported decks come first under YOUR DECKS. Below them, WotC Precons opens to the official Commander decks, "
          "grouped by product, with each deck's colours.")
text("decks", "search", "YOUR OTHER DECKS",
     body="Decks you add with Import new are listed under YOUR DECKS, ready to choose like any other.")

# ---- Settings and layout: Arcana Studio replaced the old Adjust UI editor in this version
chapter_text("settings", "readable and comfortable", description="Make the game readable and comfortable, and find Arcana Studio.")
text("settings", "size", "Card size",
     body="Card size, like everything about how the game looks, is set in Arcana Studio; the presets change it too.", target=None)
text("settings", "layout", "Open the layout editor", title="Arcana Studio",
     body="Arcana Studio, on Home and in the ⋮ menu, edits the game's screens: move, resize and restyle buttons, the hand "
          "drawer, card size, colours, backgrounds and type.", advance={"kind": "next"}, target=None)
text("settings", "reorder", "Resize the table", title="Start from a preset",
     body="In Studio, Layout › Presets restyles the whole game in one tap; every preset can then be changed piece by piece. "
          "Screen layouts are whole-screen designs, each with its own menu.", screen="settings", target=None)
text("settings", "bottom", "Your bottom controls", title="Design your hand drawer",
     body="Studio's Hand screen edits the drawer you play from: card style (row, fan or catalogue), button shapes and sizes, "
          "and whether the Pass button sits under your thumb.", screen="settings", target=None)
text("settings", "restore", "Undo and restore", title="Draft, apply and undo",
     body="Studio keeps your changes as a draft until you tap APPLY. Undo and redo work while you edit, and Reset puts a "
          "screen back to Arcana's default.", screen="settings", target=None)

# ---- Menus
text("tools", "menu", "Adjust UI and Options",
     body="The three-dot button holds Game tools, Room & game, Arcana Studio and Options.")
text("tools", "legal", "Argentum supplies",
     body="The rules engine supplies the allowed actions for the current state, not the tutorial itself.")
text("tools", "room", "Resume, save or return",
     body="Return to the home screen, open the lobby in an online game, or reset.")
text("tools", "reset", "Resetting is destructive",
     body="Room & game holds Reset game and Reset and clear all data. They end your match or erase your data. To give up a "
          "game instead, use Concede in Room & game. Lessons never use either; only choose them when you mean it.")
text("mobile", "layout", "Adjust UI lets you rearrange",
     body="Arcana Studio lets you rearrange the game controls. Use one design for every orientation, or turn on separate "
          "portrait and landscape designs; Arcana fits the design to the folded or unfolded screen.", target=None)

# ---- Owner, Dec 29: the hand opens in Catalogue, and what this version added
text("home", "change-deck", "Change deck lets you pick",
     body="CHANGE DECK lets you pick any of your decks: the included ones and any you've imported.", hint="Tap CHANGE DECK")
insert("home", "change-deck", "edit-deck", "home", "home-edit-deck", "Edit your deck",
       "EDIT DECK opens this deck in the deck editor, where its stats are too. An included deck opens as a copy, saved only if you change it.")
insert("home", "edit-deck", "format", "home", "home-format", "Choose a format",
       "This button shows the format you're playing. Tap it for Commander or a 60-card format such as Standard or Modern.")
text("cards", "browse", "Scroll through the hand",
     body="Your hand opens in Catalogue: one large card in the middle, the others at its sides. Swipe, or tap a card at the side, "
          "to bring it to the middle.")
insert("cards", "browse", "switch-view", "board", "hand-view", "Catalogue or Grid",
       "This button swaps between Catalogue and Grid, which shows the whole hand at once. The drawer remembers your choice.")
text("cards", "tap", "Tap a card to see the actions",
     body="Tap a card to see the actions the game allows right now. In Catalogue, that's the large card in the middle.")
insert("turns", "pass", "undo", "board", None, "Take it back",
       "UNDO in the hand drawer takes back a land you played or a spell you cast, when the game still can. If it can't, tapping it says why.")
text("combat", "combat-step", "Tap Pass to leave your main phase",
     body="Your Grizzly Bears have been with you since your last turn, so they can attack. Combat comes after your main phase.", hint="Next")
text("combat", "attack", "then confirm",
     body="Tap Pass to go to attackers. Your creatures appear as stacks in the middle of the attack board: tap Grizzly Bears, then "
          "confirm. Identical creatures share one stack, and − and + choose how many of them attack. Attacking taps the creature. "
          "Then tap Pass once more to let the attack go through.", hint="Attack with Grizzly Bears, then Pass")
text("combat", "damage", "dealt combat damage straight",
     body="Nothing can block, so tap Pass: your Bears deal combat damage straight to your opponent, 2 damage, equal to their power.",
     target="bottom-bar-pass-button", hint="Tap Pass", advance={"kind": "event", "event": "CombatDamageDealt"})
text("table", "seat-tabs", "Switch between TABLE",
     body="Switch between TABLE, your player view and the opponent's view. You can also swipe left or right on a board to go to "
          "the next one. These are different views of the same game.")
text("mobile", "zoom", "Pinch the table overview", title="Pinch to any size",
     body="Pinch the table, a player's board or your hand to make the cards any size; it scrolls when they no longer fit. "
          "FIT TO SCREEN, under the cards, goes back.")
text("commander", "format", "exactly 100 cards including the commander",
     body="Commander decks normally have exactly 100 cards including the commander. Some decks have two commanders, such as two "
          "with Partner; both start in the command zone. On this practice board your commander is Ayula, Queen Among Bears.")
text("zones", "tokens", "Tokens are permanents created",
     body="Tokens are permanents created by effects. They work like cards on the battlefield but aren't real cards: they vanish if "
          "they leave it. A purple COPY tag marks a token or card that is a copy of another.")
text("quick-actions", "log", "newer actions appear first",
     body="Review the whole game: played cards, choices and events, newest first. Search it, or filter by player, spells, combat, "
          "life and more.")
text("decks", "coming", "Import new on the Home screen",
     body="IMPORT NEW on the Home screen adds a deck from a pasted list or a deck link. Imported decks appear in CHANGE DECK alongside the included ones.")
text("decks", "search", "Import new", body="Decks you add with IMPORT NEW are listed under YOUR DECKS, ready to choose like any other.")

# ---- Help
drop("help", "self-test")  # the engine self-test left Settings (Nov 10)
text("help", "status", "while Argentum works",
     body="Turn this on to show a banner with the elapsed time while Forge works out a big turn.")

# Studio builds rewrite any step that points at the Arcana Studio button (TutorialHubDialog.studioTutorialLessons), so
# the Studio steps above point at nothing and keep their own words.

glossary_path = Path(sys.argv[1]) / "src/main/assets/tutorials/glossary.json"
glossary = json.loads(glossary_path.read_text(encoding="utf-8"))
if "Argentum" not in glossary.get("Legal action", ""):
    sys.exit("patch_arcana_tutorial: glossary 'Legal action' changed")
glossary["Legal action"] = "An action currently permitted by the game rules; Arcana offers only these."
if any("Argentum" in v for v in glossary.values()):
    sys.exit("patch_arcana_tutorial: the glossary still says Argentum")
glossary_path.write_text(json.dumps(glossary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

# Nothing may still name Argentum, Arcana's old rules engine.
leftover = [f"{c['id']}/{s['id']}" for c in catalog["chapters"] for s in c["steps"]
            if "Argentum" in s.get("title", "") + s.get("body", "")]
leftover += [c["id"] for c in catalog["chapters"] if "Argentum" in c.get("title", "") + c.get("description", "")]
if leftover:
    sys.exit("patch_arcana_tutorial: still says Argentum: " + ", ".join(leftover))

path.write_text(json.dumps(catalog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(f"patch_arcana_tutorial: {count} edits")
