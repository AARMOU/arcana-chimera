# Chimera card catalog authority

The staged donor loads the complete Forge common-card export plus explicit Arcana custom definitions. Argentum's ordinary cards no longer determine membership; legacy art and keywords can supplement matching Forge records. Forge still runs all gameplay; custom definitions are not proof that Forge can run them.

A single Scryfall Oracle bulk download supplies display Oracle text, keywords and Commander legality at build time. Missing data retains the pinned Forge legality (build warning); it never adds a card absent from Forge. Tokens and emblems supply pictures only, never a card's legality. The build log lists every card whose Commander legality differs between Scryfall and the pinned Forge. No runtime update is implemented.

Commander: "Commander-legal only" is on by default, as before, and can be turned off. Cards that aren't legal are then labeled in the list and preview, and deck checks warn without blocking.

60-card formats: that filter, its labels and its switch don't apply. Forge's rules for the format decide what the library shows (`formats-legal.tsv`, `ChimeraFormats.allows`), so cards banned only in Commander appear where they're legal.

Game Changers: `patch_forge_game_changers.py` brings the pinned Forge's list to Wizards' update of Dec 14, 2026. The update's new bracket rules are not implemented.
