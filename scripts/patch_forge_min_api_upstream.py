#!/usr/bin/env python3
"""Upstream Forge's own calls that need a newer Android than minSdk 26 (Forge upgrade, Dec 19). Applied last.

Forge after 2.0.16 added a few Java 11 calls in code the phone loads (the card editions and set exclusions read at
start-up, the preferences file, the loop shortcuts) and in Rogue Commander code Arcana never runs. Found by scanning
the compiled engine for library methods newer than Android 8 (scripts/forge_api_scan.sh); these are the ones the
upgrade added. Same behaviour: String.isBlank() -> trim().isEmpty() on text read from Forge's own files, and
List/Set.copyOf -> Guava's ImmutableList/ImmutableSet.copyOf (also immutable, also reject nulls).

Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

NAME = "patch_forge_min_api_upstream"
forge = Path(sys.argv[1] if len(sys.argv) > 1 else "third_party/forge")


def sub(path, old, new, count=1):
    p = forge / path
    s = p.read_text(encoding="utf-8")
    if new in s:
        return  # already applied
    n = s.count(old)
    if n != count:
        sys.exit(f"{NAME}: {path}: expected {count} match(es), found {n}:\n{old[:160]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


PATCHES = [
    ("forge-core/src/main/java/forge/card/CardEdition.java",
     "            if (!t.isBlank())", "            if (!t.trim().isEmpty())"),
    ("forge-core/src/main/java/forge/card/SetExclusions.java",
     "        if (!value.isBlank())", "        if (!value.trim().isEmpty())"),
    ("forge-gui/src/main/java/forge/gui/card/CardScriptLinter.java",
     "            if (line.isBlank() || line.startsWith(\"#\")) {",
     "            if (line.trim().isEmpty() || line.startsWith(\"#\")) {"),
    ("forge-gui/src/main/java/forge/localinstance/properties/ForgePreferences.java",
     "            if (!entry.isBlank()) {", "            if (!entry.trim().isEmpty()) {"),
    ("forge-gui/src/main/java/forge/player/RecordActionsMacroSystem.java",
     "        return name.isBlank() ? defaultName : name.trim();",
     "        return name.trim().isEmpty() ? defaultName : name.trim();"),
    ("forge-gui/src/main/java/forge/gamemodes/rogue/RoguePlaneboundDeckGenerator.java",
     "        if (oracleText == null || oracleText.isBlank()) {",
     "        if (oracleText == null || oracleText.trim().isEmpty()) {"),
    ("forge-gui/src/main/java/forge/gamemodes/rogue/npc/TeferiEncounter.java",
     "        return List.copyOf(getStoryTextChunks());",
     "        return com.google.common.collect.ImmutableList.copyOf(getStoryTextChunks());"),
    ("forge-gui/src/main/java/forge/gamemodes/rogue/RogueCustomDeckGenerator.java",
     "        return new CommanderInfo(colorIdentity, Set.copyOf(commanderNames), Set.copyOf(bracketNames));",
     "        return new CommanderInfo(colorIdentity, com.google.common.collect.ImmutableSet.copyOf(commanderNames),"
     " com.google.common.collect.ImmutableSet.copyOf(bracketNames));"),
]

for path, old, new in PATCHES:
    sub(path, old, new)
print(f"{NAME}: {len(PATCHES)} changes, 0 new file(s)")
