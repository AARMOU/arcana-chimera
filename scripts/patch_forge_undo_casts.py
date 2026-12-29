#!/usr/bin/env python3
"""Owner, Dec 28 ("My undo says it works but it doesn't"): undo goes back to the last time you were really asked.

A snapshot is taken at each of your priority prompts, also the ones the host passes for you while your own spell or
trigger waits on the stack. Undoing a cast went back to such a prompt, which was passed again at once, so the spell
resolved again and nothing had changed. The host marks those prompts; undo and "go back" skip them.
"""
import sys
from pathlib import Path

PATH = "forge-game/src/main/java/forge/game/undo/UndoManager.java"
PATCHES = [
    ("    private record Entry(GameMemento memento, int logSize) {}\n",
     """    private static final class Entry {
        private final GameMemento memento;
        private final int logSize;
        /** Chimera, Dec 28: this prompt was passed for the player, so it is no place to go back to. */
        private boolean passed;
        Entry(final GameMemento memento, final int logSize) { this.memento = memento; this.logSize = logSize; }
        GameMemento memento() { return memento; }
        int logSize() { return logSize; }
    }

    /** Chimera, Dec 28. The host answers {@code who}'s current priority prompt itself (their own spell on the stack). */
    public synchronized void promptPassedFor(final Player who) {
        if (!bigBoard && owner == who && !stack.isEmpty()) { stack.peek().passed = true; }
    }

    /** The prompts below the current one that the player was really asked at. */
    private int stepsBack() {
        int n = 0;
        boolean current = true;
        for (final Entry e : stack) {
            if (!current && !e.passed) { n++; }
            current = false;
        }
        return n;
    }
"""),
    ("public synchronized int depth() { return Math.max(0, stack.size() - 1); }", "public synchronized int depth() { return stepsBack(); }"),
    ("!bigBoard && stack.size() >= 2 && (!LIMITED", "!bigBoard && stepsBack() > 0 && (!LIMITED"),
    ("            stack.pop();\n            if (LIMITED) undosLeft--;\n",
     "            stack.pop();\n            while (stack.peek().passed) { stack.pop(); }   // Chimera, Dec 28: canUndo saw one that wasn't\n            if (LIMITED) undosLeft--;\n"),
    ("            if (mode == Mode.OFF || stack.isEmpty()) return false;\n            target = stack.peek();\n",
     "            if (mode == Mode.OFF || stack.isEmpty()) return false;\n            while (stack.size() > 1 && stack.peek().passed) { stack.pop(); }   // Chimera, Dec 28\n            target = stack.peek();\n"),
]


def apply(forge):
    p = Path(forge) / PATH
    s = p.read_text(encoding="utf-8")
    for old, new in PATCHES:
        if s.count(new) == 1:
            continue
        if s.count(old) != 1:
            raise ValueError(f"{PATH}: expected one match for {old[:80]!r}, found {s.count(old)}")
        s = s.replace(old, new)
    p.write_text(s, encoding="utf-8")


if __name__ == "__main__":
    apply(sys.argv[1] if len(sys.argv) > 1 else "third_party/forge")
    print("patch_forge_undo_casts: ok")
