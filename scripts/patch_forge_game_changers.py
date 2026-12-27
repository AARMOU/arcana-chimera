#!/usr/bin/env python3
"""Wizards' Commander update of Dec 14, 2026: the Game Changers list (59 cards) in the pinned Forge's own list file.

Forge's bracket calculator and ForgeCatalogExport (the app's bracket) both read res/lists/gamechangers.txt, so they
keep agreeing. A Forge that already has an entry added or removed is left as it is for that entry.
Only the list: the update's new bracket names and fast mana limits are not here.
"""
import sys
from pathlib import Path

ADDED = ["Griselbrand", "Sylvan Primordial", "Entomb", "Demonic Consultation", "Tainted Pact", "Displacer Kitten",
         "Mana Drain", "Mox Opal", "Mox Amber", "Gemstone Caverns"]
REMOVED = ["Biorhythm", "Coalition Victory", "Consecrated Sphinx", "Panoptic Mirror"]


def card(line):
    return line.split("#", 1)[0].strip()


def patch(forge):
    path = Path(forge) / "forge-gui/res/lists/gamechangers.txt"
    lines = path.read_text(encoding="utf-8").splitlines()
    have = {card(l) for l in lines if card(l)}
    if len(have) < 40:
        raise ValueError(f"Unexpected Game Changers list: {len(have)} cards in {path}")
    lines = [l for l in lines if card(l) not in REMOVED] + [n for n in ADDED if n not in have]
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return len({card(l) for l in lines if card(l)})


if __name__ == "__main__":
    print(f"patch_forge_game_changers: {patch(sys.argv[1] if len(sys.argv) > 1 else 'third_party/forge')} Game Changers")
