#!/usr/bin/env python3
"""Fail the build if shipped Java code calls APIs that minSdk 26 (Android 8.0) devices may lack.

Owner, Nov 11-12: a Pixel 5 on Android 13 crashed with NoSuchMethodError in humanTypes() because
Matcher.appendTail(StringBuilder) only exists on Android 14 (API 34), and String.isBlank() is a Java 11
call. This is a denylist, not a full lint: it catches the known-bad calls and keeps them from coming back.

Owner, Dec 15: a OnePlus 7 Pro on Android 11 could not start a game: Chimera's Forge memory patch used
java.lang.ClassValue, which Android only has from API 34. Forge's patched code now goes through the same check:
--forge-diff FORGE_DIR BASE_SHA scans only the lines Chimera's patches add to Forge (stock Forge is left alone).

Usage: check_min_api.py FILE_OR_DIR [...]   (exit 1 on any hit). Run it on shipped sources only.
       check_min_api.py --forge-diff FORGE_DIR BASE_SHA
"""
import re
import sys
from pathlib import Path

# (pattern, why)
DENYLIST = [
    (re.compile(r"\.isBlank\(\)"),
     "String.isBlank() is Java 11; use trim().isEmpty()"),
    (re.compile(r"\.strip\(\)|\.stripLeading\(\)|\.stripTrailing\(\)"),
     "String.strip() family is Java 11; use trim()"),
    (re.compile(r"\.repeat\(\s*\d|String\.repeat\("),
     "String.repeat() is Java 11; build the string another way"),
    (re.compile(r"\bList\.of\(|\bMap\.of\(|\bSet\.of\("),
     "List.of/Map.of/Set.of are Java 9; use Arrays.asList or new HashMap"),
    (re.compile(r"\bClassValue\b"),
     "java.lang.ClassValue needs Android API 34; use a ConcurrentHashMap keyed by the class"),
    (re.compile(r"\.stream\(\)[^;]*\.toList\(\)|\)\.toList\(\)"),
     "Stream.toList() needs Android API 34; use collect(Collectors.toList())"),
    (re.compile(r"\bThread\.ofVirtual\b|\bThread\.ofPlatform\b|\bScopedValue\b"),
     "virtual threads / ScopedValue are not on Android"),
    (re.compile(r"\.getFirst\(\)|\.getLast\(\)|\.reversed\(\)|\.removeFirst\(\)|\.removeLast\(\)"),
     "SequencedCollection methods are Java 21 (Android API 35); index the list instead"),
]


def builder_calls(text):
    """Matcher.appendTail/appendReplacement given a StringBuilder variable (API 34 only on Android)."""
    names = set(re.findall(r"StringBuilder\s+(\w+)\s*[=;,)]", text))
    hits = []
    for name in names:
        call = re.compile(r"\.(appendTail|appendReplacement)\(\s*" + re.escape(name) + r"\b")
        for number, line in enumerate(text.splitlines(), 1):
            if call.search(line):
                hits.append((number, "Matcher.appendTail/appendReplacement(StringBuilder) needs API 34; use StringBuffer"))
    return hits


def scan(roots):
    hits = []
    for root in roots:
        target = Path(root)
        paths = [target] if target.is_file() else sorted(target.rglob("*.java"))
        for path in paths:
            text = path.read_text(encoding="utf-8")
            for number, why in builder_calls(text):
                hits.append(f"{path}:{number}: {why}")
            for number, line in enumerate(text.splitlines(), 1):
                if line.lstrip().startswith(("//", "*", "/*")):
                    continue
                for pattern, why in DENYLIST:
                    if pattern.search(line):
                        hits.append(f"{path}:{number}: {why}\n    {line.strip()}")
    return hits


def scan_forge_diff(forge, base):
    """Lines Chimera's patches add to Forge's Java sources (git diff against the stock commit)."""
    import subprocess
    subprocess.run(["git", "-C", forge, "add", "-N", "."], check=True, capture_output=True)
    diff = subprocess.run(["git", "-C", forge, "diff", "-U0", base, "--", "*.java"], check=True,
                          capture_output=True, text=True).stdout
    hits, path, number = [], None, 0
    for line in diff.splitlines():
        if line.startswith("+++ "):
            path = line[6:] if line.startswith("+++ b/") else None
        elif line.startswith("@@"):
            m = re.search(r"\+(\d+)", line)
            number = int(m.group(1)) - 1 if m else 0
        elif line.startswith("+") and path:
            number += 1
            code = line[1:]
            if code.lstrip().startswith(("//", "*", "/*")):
                continue
            for pattern, why in DENYLIST:
                if pattern.search(code) and "List.of" not in why:   # D8 backports List/Set/Map.of in the dexed Forge JARs
                    hits.append(f"{path}:{number}: {why}\n    {code.strip()}")
    return hits


if __name__ == "__main__":
    if len(sys.argv) == 4 and sys.argv[1] == "--forge-diff":
        found = scan_forge_diff(sys.argv[2], sys.argv[3])
        if found:
            print("\n".join(found))
            print(f"\n{len(found)} line(s) Chimera adds to Forge need a newer Android than minSdk 26. Fix them or the build fails.")
            raise SystemExit(1)
        print("Chimera's Forge changes: no API calls above minSdk 26 found")
        raise SystemExit(0)
    if len(sys.argv) < 2:
        raise SystemExit("usage: check_min_api.py DIR [DIR ...]")
    found = scan(sys.argv[1:])
    if found:
        print("\n".join(found))
        print(f"\n{len(found)} call(s) need a newer Android than minSdk 26. Fix them or the build fails.")
        raise SystemExit(1)
    print("No API calls above minSdk 26 found")
