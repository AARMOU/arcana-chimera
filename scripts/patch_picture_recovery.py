#!/usr/bin/env python3
"""Owner, Dec 29 ("Card images don't appear to be loading now"): pictures come back by themselves after an outage.

See ChimeraPictureHealth.kt. Fail-closed: every anchor must match exactly the expected number of times.
"""
import sys
from pathlib import Path

NAME = Path(__file__).stem
src = Path(sys.argv[1]) / "src/main/java/com/arcanatable"


def sub(name, old, new, count=1):
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(old) != count:
        sys.exit(f"{NAME}: {name}: expected {count} match(es), found {s.count(old)}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


I = "CardImages.kt"
sub(I, "val code = connection.responseCode\n", "val code = connection.responseCode.also { ChimeraPictureHealth.answered(url, it) }\n", 2)
sub(I, """            } catch (_: IOException) {
                return@withLock CardArtLoadResult.RetryableFailure
            } catch (_: Exception) {
                return@withLock CardArtLoadResult.PermanentFailure
            } finally {""", """            } catch (e: IOException) {
                ChimeraPictureHealth.noAnswer(url, e)
                return@withLock CardArtLoadResult.RetryableFailure
            } catch (_: Exception) {
                return@withLock CardArtLoadResult.PermanentFailure
            } finally {""")
sub(I, """        } catch (_: IOException) {
            CardArtLoadResult.RetryableFailure
        } catch""", """        } catch (e: IOException) {
            ChimeraPictureHealth.noAnswer(url, e)
            CardArtLoadResult.RetryableFailure
        } catch""")
sub(I, "                        runCatching { cacheFile(cacheKey)?.writeBytes(bytes) }\n",
    "                        runCatching { cacheFile(cacheKey)?.writeBytes(bytes) }\n                        ChimeraPictureHealth.loaded()\n")

T = "TableBoardViews.kt"
sub(T, "    LaunchedEffect(url, fallbackName) {\n        if (bitmap == null) {\n            // Owner, Nov 9: the chosen link",
    "    val chimeraContext = androidx.compose.ui.platform.LocalContext.current\n"
    "    LaunchedEffect(url, fallbackName) {\n        while (bitmap == null) { // owner, Dec 29: again when the supplier was the trouble\n"
    "            val chimeraBefore = ChimeraPictureHealth.troubles()\n            // Owner, Nov 9: the chosen link")
sub(T, "            if (bitmap == null) ChimeraPictureLog.failed(name, chain)\n",
    "            if (bitmap == null) {\n                ChimeraPictureLog.failed(name, chain)\n"
    "                if (ChimeraPictureHealth.troubles() == chimeraBefore) break // this card has no picture: the name stays\n"
    "                ChimeraPictureHealth.tell(chimeraContext)\n                ChimeraPictureHealth.waitForRecovery()\n            }\n")
print(f"{NAME}: ok")
