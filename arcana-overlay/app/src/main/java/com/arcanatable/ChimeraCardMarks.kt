package com.arcanatable

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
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
        counters(card).forEach { (k, n) -> parts += counterText(k, n) }
        attachments(card).forEach { parts += "⛓ $it" }
        if (withPt && ptChange(card) != 0) parts += "${card.power}/${card.toughness} (base ${card.basePower}/${card.baseToughness})"
        return parts.joinToString(" · ")
    }

    /** What makes two same-named permanents look different: kept apart in grouped lists. */
    fun key(card: GameCard): String = listOf(counters(card).joinToString(), attachments(card).joinToString(), card.power, card.toughness,
        card.keywords.sorted().joinToString(), card.damage).joinToString("|")
}

/** Counters (bottom left) and attachments (right edge) on a card face, sized for the card they sit on. */
@Composable
internal fun BoxScope.ChimeraCardMarkings(card: GameCard, showCounters: Boolean) {
    if (card.isFaceDown) return
    val counters = if (showCounters) ChimeraCardMarks.counters(card) else emptyList()
    val attached = ChimeraCardMarks.attachments(card)
    if (counters.isEmpty() && attached.isEmpty()) return
    BoxWithConstraints(Modifier.matchParentSize()) {
        val w = maxWidth.value
        val font = (w * 0.105f).coerceIn(7f, 11f).sp
        val shown = if (w < 44f) 1 else if (w < 70f) 2 else 3
        if (counters.isNotEmpty()) Column(Modifier.align(Alignment.BottomStart).padding(start = 2.dp, bottom = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            counters.take(shown).forEach { (kind, n) ->
                val (bg, ink) = ChimeraCardMarks.counterColors(kind)
                Text(ChimeraCardMarks.counterText(kind, n), color = ink, fontSize = font, lineHeight = font, fontWeight = FontWeight.Black, maxLines = 1,
                    overflow = TextOverflow.Clip, style = chimeraPipTextStyle,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(bg).padding(horizontal = 4.dp, vertical = 2.dp))
            }
            if (counters.size > shown) Text("+${counters.size - shown} more", color = Ink, fontSize = font, lineHeight = font, fontWeight = FontWeight.Black, maxLines = 1,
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
    if (counters.isEmpty() && attached.isEmpty() && pt == null) return
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
