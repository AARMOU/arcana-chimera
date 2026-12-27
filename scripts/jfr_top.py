#!/usr/bin/env python3
"""Where the CPU went in a JFR recording: hottest methods (self) and hottest Forge/host methods (inclusive)."""
import collections, json, subprocess, sys

rec, tag = sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else "PROFILE"
out = subprocess.run(["jfr", "print", "--json", "--stack-depth", "96", "--events", "jdk.ExecutionSample", rec],
                     capture_output=True, text=True, check=True).stdout
events = json.loads(out)["recording"]["events"]
self_c, incl, threads = collections.Counter(), collections.Counter(), collections.Counter()
for e in events:
    v = e["values"]
    frames = (v.get("stackTrace") or {}).get("frames") or []
    names = []
    for f in frames:
        m = f["method"]
        names.append(m["type"]["name"].replace("/", ".") + "." + m["name"])
    if not names:
        continue
    threads[(v.get("sampledThread") or {}).get("javaName", "?")] += 1
    self_c[names[0]] += 1
    for n in set(names):
        if n.startswith(("forge.", "org.arcanachimera.")):
            incl[n] += 1
total = sum(self_c.values()) or 1
print(f"{tag} samples {total}")
for t, c in threads.most_common(6):
    print(f"{tag} thread {100*c/total:5.1f}%  {t}")
for n, c in self_c.most_common(30):
    print(f"{tag} self {100*c/total:5.1f}%  {n}")
for n, c in incl.most_common(70):
    print(f"{tag} incl {100*c/total:5.1f}%  {n}")
