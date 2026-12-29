#!/usr/bin/env python3
"""Owner, Dec 29 ("Is there a way to cache card images?"): kept for good, fetched ahead, shared between test builds.

See ChimeraPictureStore.kt. After patch_picture_recovery.py. Fail-closed: every anchor must match exactly once.
"""
import sys
from pathlib import Path

NAME = Path(__file__).stem
app = Path(sys.argv[1])
src = app / "src/main/java/com/arcanatable"


def sub(p, old, new):
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(old) != 1:
        sys.exit(f"{NAME}: {p.name}: expected 1 match, found {s.count(old)}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


I = src / "CardImages.kt"
sub(I, '        dir = File(context.cacheDir, "card-art").apply { mkdirs() }\n', "        dir = ChimeraPictureStore.init(context)\n")
sub(I, "            cacheFile(cacheKey)?.takeIf { it.exists() && it.length() > 0 }?.let { file ->\n",
    "            cacheFile(cacheKey)?.takeIf { it.exists() && it.length() > 0 || ChimeraPictureStore.fromSibling(it) }?.let { file ->\n"
    "                file.setLastModified(System.currentTimeMillis()) // the longest unused are deleted first\n")
sub(I, "runCatching { cacheFile(cacheKey)?.writeBytes(bytes) }\n", "runCatching { cacheFile(cacheKey)?.let { ChimeraPictureStore.write(it, bytes) } }\n")
sub(I, "    /** A Scryfall JSON lookup → real picture link, remembered on the phone. Misses are not remembered. */\n",
    """    /** Saves a picture for later without showing it; true when it is on the phone. */
    internal suspend fun save(url: String, name: String): Boolean = withContext(Dispatchers.IO) {
        val file = cacheFile(pictureCacheKey(url, name)) ?: return@withContext false
        if (file.exists() && file.length() > 0 || ChimeraPictureStore.fromSibling(file)) return@withContext true
        delay(50) // the cards on screen go first
        if (isScryfallApi(url)) return@withContext loadForCardArt(url, name) is CardArtLoadResult.Loaded
        val got = fetchBytes(url) as? CardArtLoadResult.Loaded ?: return@withContext false
        ChimeraPictureHealth.loaded()
        runCatching { ChimeraPictureStore.write(file, got.value) }.isSuccess
    }

    /** A Scryfall JSON lookup → real picture link, remembered on the phone. Misses are not remembered. */
""")
sub(src / "engine/LocalArgentumHost.kt", "        ChimeraPictures.warm(app())\n",
    "        ChimeraPictures.warm(app())\n"
    "        com.arcanatable.ChimeraPictureStore.fetchAhead(seats.mapIndexed { i, s ->\n"
    "            (if (i == 0) HUMAN_ID.value else null) to listOfNotNull(s.commander(), s.secondCommander()) + s.deck() })\n")
sub(app / "src/main/AndroidManifest.xml", '    <uses-permission android:name="android.permission.INTERNET" />\n',
    '    <uses-permission android:name="android.permission.INTERNET" />\n    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />\n')
print(f"{NAME}: ok")
