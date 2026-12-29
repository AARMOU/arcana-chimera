package com.arcanatable

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray

/** An ability a card has gained, and the card that gives it (blank when the engine doesn't keep it). */
data class CardAddition(val text: String, val source: String) {
    companion object {
        fun parse(list: JSONArray?): List<CardAddition> = (0 until (list?.length() ?: 0)).mapNotNull { list!!.optJSONObject(it) }
            .map { CardAddition(it.optString("text"), it.optString("source")) }.filter { it.text.isNotBlank() }
    }
}

/**
 * Owner, Dec 28 ("I want the menus to have a background that encompasses all the cards, or, make the text that appears at
 * the bottom easier to read and more intuitive"): both. Cards shown over the table sit on one solid panel with their
 * words, at a size that reads at arm's length.
 */
internal fun Modifier.chimeraCardPanel(edge: Color = Color(0xFF3A4744)): Modifier =
    clip(RoundedCornerShape(18.dp)).background(Color(0xFA151C1A)).border(1.5.dp, edge, RoundedCornerShape(18.dp)).padding(14.dp)

@Composable
internal fun ChimeraPanelHint(text: String) = Text(text, color = Color(0xFFB9C6C1), fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))

/** "Choose 2 cards · 1 chosen", in place of "Choose 2–2 card(s)." */
internal fun chimeraChooseText(min: Int, max: Int, noun: String, chosen: Int): String {
    fun n(k: Int) = if (k == 1) "1 $noun" else "$k ${noun}s"
    val what = when {
        min >= max -> "Choose ${n(max)}"
        min <= 0 -> "Choose up to ${n(max)}, or none"
        else -> "Choose $min to ${n(max)}"
    }
    return if (max > 1 || min <= 0) "$what · $chosen chosen" else what
}

@Composable
internal fun ChimeraChooseLine(min: Int, max: Int, noun: String, chosen: Int) =
    Text(chimeraChooseText(min, max, noun, chosen), color = if (chosen in min..max && chosen > 0) Mint else SoftWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("choose-line"))

/** Whether the card differs from its printed self, or has anything on it. */
internal fun chimeraHasDetails(card: GameCard): Boolean = !card.isFaceDown && (card.copyNote != null || card.added.isNotEmpty() || card.facts.isNotEmpty() ||
    card.attachments.isNotEmpty() || card.damage > 0 || ChimeraCardMarks.counters(card).isNotEmpty() || ChimeraCardMarks.ptChange(card) != 0)

/** Everything on the card now that isn't printed on it: counters, gained abilities and from what, Equipment, size, states. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChimeraCardDetails(card: GameCard, modifier: Modifier = Modifier) {
    if (!chimeraHasDetails(card)) return
    Column(modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF22302C)).border(1.dp, Mint.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
        .padding(12.dp).testTag("card-details"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("ON THIS CARD NOW", color = Mint, fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 0.8.sp)
        card.copyNote?.let { Fact(if (card.ownName != null) "Copy: this card is really ${card.ownName}" else it) }
        if (ChimeraCardMarks.ptChange(card) != 0) Fact("${card.power}/${card.toughness} now, ${card.basePower}/${card.baseToughness} before counters and effects", ChimeraCardMarks.ptColor(card) ?: SoftWhite)
        if (card.damage > 0) Fact("${card.damage} damage on it this turn", Color(0xFFFF9A90))
        val counters = ChimeraCardMarks.counters(card)
        if (counters.isNotEmpty()) Part("Counters") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                counters.forEach { (kind, n) -> val (fill, ink) = ChimeraCardMarks.counterColors(kind)
                    Text(ChimeraCardMarks.counterText(kind, n), color = ink, fontSize = 14.sp, fontWeight = FontWeight.Black,
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(fill).padding(horizontal = 10.dp, vertical = 5.dp)) }
            }
        }
        if (card.added.isNotEmpty()) Part("Added abilities") {
            card.added.forEach { a -> Column {
                ManaSymbolText(tapWords(a.text), SoftWhite, 14.sp)
                if (a.source.isNotBlank()) Text("from ${a.source}", color = Color(0xFFB9C6C1), fontSize = 12.sp)
            } }
        }
        if (card.attachments.isNotEmpty()) Part("Attached") { card.attachments.forEach { Fact(it) } }
        if (card.facts.isNotEmpty()) Part("Also") { card.facts.forEach { Fact(it) } }
    }
}

/** "{T}: Add {G}." as "Tap: Add {G}.", and "attack and {T}" as "attack and tap". */
internal fun tapWords(text: String): String = text.replace("{T}:", "Tap:").replace("{T},", "Tap,").replace("{T}", "tap")

@Composable
private fun Fact(text: String, color: Color = SoftWhite) = Text(text, color = color, fontSize = 14.sp)

@Composable
private fun Part(title: String, content: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
    Text(title, color = Color(0xFFB9C6C1), fontSize = 12.sp, fontWeight = FontWeight.Bold)
    content()
}

/** The enlarged card on its panel: picture, then its words large enough to read, then what is on it now. */
@Composable
internal fun ChimeraCardView(card: GameCard, onDismiss: () -> Unit, tag: String = "card-view") {
    val screen = LocalConfiguration.current
    val wide = screen.screenWidthDp > screen.screenHeightDp || screen.screenWidthDp >= 700
    val rich = chimeraHasDetails(card)
    val text = card.oracleText?.takeUnless { card.isFaceDown || it.isBlank() }
    val quiet = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxSize().background(Color(0xCC000000)).clickable(quiet, null, onClick = onDismiss).testTag(tag), contentAlignment = Alignment.Center) {
        // With nothing extra to say the picture stays as large as it was; otherwise it leaves room for the words.
        val art = if (wide) minOf(screen.screenHeightDp * 0.8f * 0.716f, 380f, screen.screenWidthDp * 0.42f)
            else minOf(screen.screenWidthDp * 0.8f, screen.screenHeightDp * (if (rich) 0.34f else 0.56f) * 0.716f, 380f)
        val words: @Composable () -> Unit = {
            Text(if (card.isFaceDown && card.imageUrl.isNullOrBlank()) "Face-down card" else card.name, color = SoftWhite, fontSize = 19.sp, fontWeight = FontWeight.Black)
            Text(listOfNotNull(card.type.ifBlank { null }, if (card.power != null && card.toughness != null) "${card.power}/${card.toughness}" else null).joinToString(" · "),
                color = Color(0xFFB9C6C1), fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
            if (card.isFaceDown && !card.imageUrl.isNullOrBlank()) Text("Face down: only you can see this", color = Mint, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            text?.let { ManaSymbolText(it, SoftWhite, 15.sp, Modifier.padding(top = 8.dp)) }
            ChimeraCardDetails(card)
        }
        Column(Modifier.padding(10.dp).then(if (wide) Modifier.width(minOf(screen.screenWidthDp * 0.94f, 860f).dp) else Modifier.width((screen.screenWidthDp * 0.94f).dp))
            .heightIn(max = (screen.screenHeightDp * 0.93f).dp).chimeraCardPanel()) {
            if (wide) Row(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CardPicture(card, art)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { words() }
            } else Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Box(Modifier.fillMaxWidth().padding(bottom = 10.dp), contentAlignment = Alignment.Center) { CardPicture(card, art) }
                words()
            }
            ChimeraPanelHint("Tap to close")
        }
    }
}

@Composable
private fun CardPicture(card: GameCard, width: Float) = Box(Modifier.width(width.dp).aspectRatio(0.716f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF263B35))) {
    val url = card.imageUrl
    if (!url.isNullOrBlank()) CardArt(url, Modifier.fillMaxSize(), fallbackName = card.name, fallbackType = card.type)
    else Text(if (card.isFaceDown) "FACE DOWN" else card.name, color = SoftWhite, fontSize = 18.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center,
        modifier = Modifier.align(Alignment.Center).padding(12.dp))
}
