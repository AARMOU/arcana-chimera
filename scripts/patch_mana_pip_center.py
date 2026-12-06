#!/usr/bin/env python3
"""Chimera-only (owner, Dec 5): mana pip letters centred in their circles.

Arcana's ManaPip drew a 28 dp circle with plain text inside. Android's font padding and line height put the letter
off centre, and pips inside text (ManaSymbolText's inline placeholders, 1.55x the font size) squeezed the circle
while the letter kept its 13 sp size. The pip now sizes its letter from the circle it actually got and sets the
text with no font padding and a line box trimmed to the letter, so it sits in the middle at every size. Number and
hybrid symbols in ManaCostPips use the same pip (keeping their Studio id).

Fail-closed: each anchor must match exactly once. Apply to an ephemeral staged Arcana donor, NEVER to arcana_table.
"""
from pathlib import Path
import sys

MARK = "chimeraPipTextStyle"

OLD_PIP = '''    Box(Modifier.size(28.dp).clip(CircleShape).background(fill).border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape), contentAlignment = Alignment.Center) {
        StudioText("TableBoardViews.Text.2", "Table and player", true, normalized, color = if (normalized == "W") Color(0xFF40362A) else Color.White, fontSize = if (normalized.length > 1) 9.sp else 13.sp, fontWeight = FontWeight.Black, maxLines = 1)
    }
}
'''
NEW_PIP = '''    // Chimera (owner, Dec 5): the letter sized from the circle it really got and centred in it.
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.size(28.dp).clip(CircleShape).background(fill).border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape), contentAlignment = Alignment.Center) {
        // dp to sp through the density, so a large system font size can't push the letter out of the circle
        val glyph = with(androidx.compose.ui.platform.LocalDensity.current) { (minOf(maxWidth, maxHeight) * (if (normalized.length > 1) 0.34f else 0.5f)).toSp() }
        StudioText(site, "Table and player", true, normalized, color = if (normalized == "W") Color(0xFF40362A) else Color.White, fontSize = glyph, lineHeight = glyph, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false, textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = chimeraPipTextStyle)
    }
}

/** Text set with no font padding and a line box trimmed to the glyphs, so a letter centres in a circle. */
internal val chimeraPipTextStyle = androidx.compose.ui.text.TextStyle(
    platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
        androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.Both))
'''

EDITS = [
    ("internal fun ManaPip(symbol: String) {\n", 'internal fun ManaPip(symbol: String, site: String = "TableBoardViews.Text.2") {\n'),
    (OLD_PIP, NEW_PIP),
    ('''            else Box(Modifier.size(28.dp).clip(CircleShape).background(Color(0xFF737C78)).border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape), contentAlignment = Alignment.Center) {
                StudioText("TableBoardViews.Text.4", "Table and player", true, symbol, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black, maxLines = 1)
            }
''', '''            else ManaPip(symbol, site = "TableBoardViews.Text.4") // Chimera (owner, Dec 5): numbers and hybrids centred too
'''),
]


def patch(app: Path) -> None:
    f = app / "src/main/java/com/arcanatable/TableBoardViews.kt"
    text = f.read_text(encoding="utf-8")
    if MARK in text:
        raise RuntimeError("mana pip patch already applied")
    for old, new in EDITS:
        n = text.count(old)
        if n != 1:
            raise RuntimeError(f"mana pip anchor matched {n} times: {old[:70]!r}")
        text = text.replace(old, new)
    f.write_text(text, encoding="utf-8")
    print("Mana pips: letters centred at every size")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: patch_mana_pip_center.py STAGED_ANDROID_APP")
    patch(Path(sys.argv[1]))
