package com.arcanatable

import java.text.Normalizer
import java.util.Locale

/**
 * Owner, Dec 20 ("Why is this card unavailable?": Lorien Revealed in a Pauper deck): Forge names 93 cards with accents
 * (Lórien Revealed, Barad-dûr, Andúril...) while deck sites and most lists write them plainly. Forge itself accepts both;
 * Arcana's lookups matched exactly. Every Chimera name comparison goes through this key instead: lowercase, accents
 * removed, æ/œ spelled out, curly quotes straightened.
 */
internal fun cardKey(name: String): String {
    val lower = name.trim().lowercase(Locale.ROOT)
        .replace("æ", "ae").replace("œ", "oe").replace('’', '\'').replace('‘', '\'').replace('“', '"').replace('”', '"')
    if (lower.all { it.code < 128 }) return lower
    return Normalizer.normalize(lower, Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
}
