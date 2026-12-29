package com.arcanatable

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Owner, Dec 5: "Counters and such on creatures are too difficult to differentiate on some screens (the combat
 * screen), and it doesn't show attachments." What is on a permanent now, the same on every screen that draws it:
 *
 * - counters, each kind in its own colour (+1/+1 green, -1/-1 red, loyalty purple, shield blue, stun orange,
 *   others gold), instead of identical gold tags;
 * - the Auras and Equipment attached, as a count on the card and by name in the details;
 * - power/toughness coloured by how it compares with the card's base (green up, red down, gold mixed);
 * - keywords as Forge has them now, granted ones included (shown in the details and the card zoom).
 */
internal object ChimeraCardMarks {
    private val Plus = Color(0xFF2F9E5B)
    private val Minus = Color(0xFFC2453F)
    private val Loyalty = Color(0xFF7E57C2)
    private val Shield = Color(0xFF3A7CC2)
    private val Stun = Color(0xFFE08A2E)
    val Attached = Color(0xFF2B8A9A)
    val Copy = Color(0xFF8E44AD)
    val State = Color(0xFF37474F)
    val Up = Color(0xFF8CF0B0)
    val Down = Color(0xFFFF9A90)
    val Mixed = Color(0xFFFFD166)

    /** Background and text colour of a counter tag (theme colours for the plain ones, so @Composable). */
    @Composable
    fun counterColors(kind: String): Pair<Color, Color> {
        val k = kind.trim().lowercase()
        return when {
            k.startsWith("+") -> Plus to Color.White
            k.startsWith("-") -> Minus to Color.White
            k.startsWith("loyalty") || k.startsWith("defense") -> Loyalty to Color.White
            k.startsWith("shield") -> Shield to Color.White
            k.startsWith("stun") -> Stun to Ink
            else -> CounterGold to Ink
        }
    }

    fun counterText(kind: String, n: Int) = if (n == 1) kind else "$kind ×$n"

    /** +1/+1 first, then -1/-1, then the rest by size. */
    fun counters(card: GameCard): List<Pair<String, Int>> = card.counters.filterValues { it > 0 }.toList()
        .sortedWith(compareBy({ if (it.first.startsWith("+")) 0 else if (it.first.startsWith("-")) 1 else 2 }, { -it.second }))

    /** 1 = bigger than its base, -1 = smaller, 2 = some of each, 0 = unchanged or unknown. */
    fun ptChange(card: GameCard): Int {
        val p = card.power?.trim()?.toIntOrNull(); val t = card.toughness?.trim()?.toIntOrNull()
        val bp = card.basePower; val bt = card.baseToughness
        if (p == null || t == null || bp == null || bt == null) return 0
        val up = p > bp || t > bt; val down = p < bp || t < bt
        return when { up && down -> 2; up -> 1; down -> -1; else -> 0 }
    }

    fun ptColor(card: GameCard): Color? = when (ptChange(card)) { 1 -> Up; -1 -> Down; 2 -> Mixed; else -> null }

    /** "Sword of Fire and Ice (Equipment)" entries, as sent by the bridge. */
    fun attachments(card: GameCard): List<String> = card.attachments

    /** One line for text views and tiles: "+1/+1 ×3 · ⛓ Sword of X · 4/4 (base 2/2)". */
    fun summary(card: GameCard, withPt: Boolean = true): String {
        if (card.isFaceDown) return ""
        val parts = mutableListOf<String>()
        card.copyNote?.let { parts += it }
        card.tags.forEach { parts += it }
        counters(card).forEach { (k, n) -> parts += counterText(k, n) }
        attachments(card).forEach { parts += "⛓ $it" }
        if (withPt && ptChange(card) != 0) parts += "${card.power}/${card.toughness} (base ${card.basePower}/${card.baseToughness})"
        return parts.joinToString(" · ")
    }

    /** What makes two same-named permanents look different: kept apart in grouped lists. */
    fun key(card: GameCard): String = listOf(card.copyNote, card.facts.joinToString(), card.added.joinToString(), counters(card).joinToString(), attachments(card).joinToString(), card.power, card.toughness,
        card.keywords.sorted().joinToString(), card.damage).joinToString("|")
}

/** The card's own printed name, whatever it is a copy of now. */
internal val GameCard.ownCardName: String get() = ownName ?: name

/** "Copy · Sakashima of a Thousand Faces", "Token copy", "Copy"; null for a card that isn't a copy. */
internal val GameCard.copyNote: String? get() = when (copyKind) {
    null -> null
    "token" -> "Token copy"
    else -> "Copy" + (ownName?.let { " · $it" } ?: "")
}

/** The purple COPY tag, the same on every screen. */
@Composable
internal fun ChimeraCopyBadge(kind: String, own: String?, font: androidx.compose.ui.unit.TextUnit, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(4.dp)).background(ChimeraCardMarks.Copy).padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.End) {
        Text(if (kind == "token") "TOKEN COPY" else "COPY", color = Color.White, fontSize = font, lineHeight = font, fontWeight = FontWeight.Black, maxLines = 1,
            overflow = TextOverflow.Clip, style = chimeraPipTextStyle)
        if (own != null) Text(own.substringBefore(" // ").substringBefore(','), color = Color.White, fontSize = font, lineHeight = font, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, style = chimeraPipTextStyle)
    }
}

/** Counters (bottom left) and attachments (right edge) on a card face, sized for the card they sit on. */
@Composable
internal fun BoxScope.ChimeraCardMarkings(card: GameCard, showCounters: Boolean) {
    if (card.isFaceDown) return
    val counters = if (showCounters) ChimeraCardMarks.counters(card) else emptyList()
    val attached = ChimeraCardMarks.attachments(card)
    if (counters.isEmpty() && attached.isEmpty() && card.copyKind == null && (card.tags.isEmpty() || !showCounters)) return
    BoxWithConstraints(Modifier.matchParentSize()) {
        val room = maxWidth
        val w = maxWidth.value
        val font = (w * 0.105f).coerceIn(7f, 11f).sp
        // Owner, Dec 28: which one is the copy. In place of TOKEN (top right); a card with room also says which card it is.
        if (card.copyKind != null) ChimeraCopyBadge(card.copyKind, if (w >= 70f) card.ownName else null, font,
            Modifier.align(Alignment.TopEnd).padding(3.dp).widthIn(max = room * 0.72f))
        val shown = if (w < 44f) 1 else if (w < 70f) 2 else 3
        // Owner, Dec 28: states and choices (GOADED, PHASED OUT, a chosen color or card) sit above the counters
        val tags = if (showCounters) card.tags else emptyList()
        val shownTags = tags.take(if (counters.isEmpty()) shown else 1)
        val hidden = tags.size - shownTags.size + (counters.size - shown).coerceAtLeast(0)
        if (counters.isNotEmpty() || tags.isNotEmpty()) Column(Modifier.align(Alignment.BottomStart).padding(start = 2.dp, bottom = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            shownTags.forEach {
                Text(it, color = Color.White, fontSize = font, lineHeight = font, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = chimeraPipTextStyle, modifier = Modifier.widthIn(max = room * 0.68f).clip(RoundedCornerShape(4.dp)).background(ChimeraCardMarks.State)
                        .padding(horizontal = 4.dp, vertical = 2.dp))
            }
            counters.take(shown).forEach { (kind, n) ->
                val (bg, ink) = ChimeraCardMarks.counterColors(kind)
                Text(ChimeraCardMarks.counterText(kind, n), color = ink, fontSize = font, lineHeight = font, fontWeight = FontWeight.Black, maxLines = 1,
                    overflow = TextOverflow.Clip, style = chimeraPipTextStyle,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(bg).padding(horizontal = 4.dp, vertical = 2.dp))
            }
            if (hidden > 0) Text("+$hidden more", color = Ink, fontSize = font, lineHeight = font, fontWeight = FontWeight.Black, maxLines = 1,
                style = chimeraPipTextStyle, modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(CounterGold).padding(horizontal = 4.dp, vertical = 2.dp))
        }
        if (attached.isNotEmpty()) Text("⛓ ${attached.size}", color = Color.White, fontSize = font, lineHeight = font, fontWeight = FontWeight.Black, maxLines = 1,
            style = chimeraPipTextStyle,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 2.dp).clip(RoundedCornerShape(4.dp)).background(ChimeraCardMarks.Attached)
                .padding(horizontal = 4.dp, vertical = 2.dp))
    }
}

/** Under a combat tile: counters, attachments by name and the change in power/toughness, in their colours. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ChimeraCardDetails(card: GameCard?) {
    if (card == null || card.isFaceDown) return
    val counters = ChimeraCardMarks.counters(card)
    val attached = ChimeraCardMarks.attachments(card)
    val pt = ChimeraCardMarks.ptColor(card)
    if (counters.isEmpty() && attached.isEmpty() && pt == null && card.copyKind == null && card.tags.isEmpty()) return
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        card.copyNote?.let { Text(it, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clip(RoundedCornerShape(3.dp)).background(ChimeraCardMarks.Copy).padding(horizontal = 4.dp, vertical = 1.dp)) }
        card.tags.forEach { Text(it, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clip(RoundedCornerShape(3.dp)).background(ChimeraCardMarks.State).padding(horizontal = 4.dp, vertical = 1.dp)) }
        counters.forEach { (kind, n) ->
            val (bg, ink) = ChimeraCardMarks.counterColors(kind)
            Text(ChimeraCardMarks.counterText(kind, n), color = ink, fontSize = 9.sp, fontWeight = FontWeight.Black, maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(3.dp)).background(bg).padding(horizontal = 4.dp, vertical = 1.dp))
        }
        attached.forEach { a ->
            Text("⛓ $a", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(RoundedCornerShape(3.dp)).background(ChimeraCardMarks.Attached).padding(horizontal = 4.dp, vertical = 1.dp))
        }
        if (pt != null) Text("${card.power}/${card.toughness} · base ${card.basePower}/${card.baseToughness}", color = pt, fontSize = 9.sp, fontWeight = FontWeight.Black,
            maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(3.dp)).background(Ink).padding(horizontal = 4.dp, vertical = 1.dp))
    }
}
