#!/bin/bash
# Newer-than-Android-8 Java library calls in the compiled Forge modules the phone loads (Forge upgrade, Dec 19).
# Usage: forge_api_scan.sh FORGE_DIR (after mvn package). Compare two Forge builds by diffing their output.
# usage: apiscan.sh FORGE_DIR  -> newer-than-API-26 java library calls in the modules the phone uses
D=$1
for m in forge-core forge-game forge-ai forge-gui; do
  J=$(ls $D/$m/target/$m-*.jar 2>/dev/null | grep -v sources | head -1)
  javap -c -p -classpath "$J" $(unzip -Z1 "$J" | grep '\.class$' | sed 's/\.class$//; s#/#.#g') 2>/dev/null \
   | grep -oE 'Method (java/util/(List|Deque|SortedSet|LinkedHashSet|LinkedHashMap|SequencedCollection|SequencedMap|ArrayList|LinkedList)\.(getFirst|getLast|removeFirst|removeLast|addFirst|addLast|reversed|firstEntry|lastEntry|pollFirstEntry)|java/util/stream/Stream\.toList|java/lang/String\.(isBlank|strip|stripLeading|stripTrailing|lines|repeat|indent)|java/lang/ClassValue|java/util/(List|Set|Map)\.copyOf|java/util/Optional\.isEmpty)[^:]*' \
   | sort | uniq -c | sed "s#^#$m #"
done
