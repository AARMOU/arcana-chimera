#!/usr/bin/env python3
"""Owner, Dec 19 (rules judge, offline): the game log explains why cards left the battlefield.

The Forge host puts the reason in the log line's details ("⚖ ..."; ArcanaForgeHost.ChimeraLog.reason). Here the log
dialog shows such a line as a WHY box (ChimeraJudge.kt) with the rule's official text on tap, and marks rows that have
one with ⚖ next to the ▼, so players know there's an explanation inside.

Fail-closed: every anchor must match exactly once. Usage: patch_rules_judge.py APP_DIR
"""
import sys
from pathlib import Path

NAME = "patch_rules_judge"
app = Path(sys.argv[1])
src = app / "src/main/java/com/arcanatable"


def sub(name, old, new, count=1):
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    n = s.count(old)
    if n != count:
        sys.exit(f"{NAME}: {name}: expected {count} match(es), found {n}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


# A single entry's details
sub("TableDialogs.kt",
    '''                            if (row.count == 1 && row.firstIndex in openDetails) details?.getOrNull(row.firstIndex)?.forEach { line ->
                                ManaSymbolText(line, color = Muted, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(start = 14.dp, top = 1.dp, bottom = 1.dp))
                            }''',
    '''                            if (row.count == 1 && row.firstIndex in openDetails) details?.getOrNull(row.firstIndex)?.forEach { line ->
                                if (ChimeraJudge.isJudgeLine(line)) ChimeraJudgeLine(line) // owner, Dec 19: rules judge
                                else ManaSymbolText(line, color = Muted, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(start = 14.dp, top = 1.dp, bottom = 1.dp))
                            }''')

# The entries of a folded row (×N)
sub("TableDialogs.kt",
    '''                                    if (original in openDetails) more.forEach { line ->
                                        ManaSymbolText(line, color = Muted.copy(alpha = 0.8f), fontSize = 10.sp, modifier = Modifier.fillMaxWidth().padding(start = 26.dp, top = 1.dp, bottom = 1.dp))
                                    }''',
    '''                                    if (original in openDetails) more.forEach { line ->
                                        if (ChimeraJudge.isJudgeLine(line)) ChimeraJudgeLine(line, Modifier.padding(start = 16.dp))
                                        else ManaSymbolText(line, color = Muted.copy(alpha = 0.8f), fontSize = 10.sp, modifier = Modifier.fillMaxWidth().padding(start = 26.dp, top = 1.dp, bottom = 1.dp))
                                    }''')

# ⚖ on rows with a reason inside
sub("TableDialogs.kt",
    '''                                else if (details?.getOrNull(row.firstIndex).orEmpty().isNotEmpty()) Text(if (row.firstIndex in openDetails) "▲" else "▼",
                                    color = Muted, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 4.dp))''',
    '''                                else if (details?.getOrNull(row.firstIndex).orEmpty().isNotEmpty()) Text(
                                    (if (details?.getOrNull(row.firstIndex).orEmpty().any(ChimeraJudge::isJudgeLine)) "⚖ " else "") + if (row.firstIndex in openDetails) "▲" else "▼",
                                    color = if (details?.getOrNull(row.firstIndex).orEmpty().any(ChimeraJudge::isJudgeLine)) CounterGold else Muted,
                                    fontSize = 10.sp, modifier = Modifier.padding(horizontal = 4.dp))''')

print(f"{NAME}: ok")
