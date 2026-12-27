package com.arcanatable

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import org.json.JSONArray
import org.json.JSONObject

/**
 * Owner, Dec 20 ("look at / reveal" effects: Peek, Gitaxian Probe, a tutor's "reveal it", the top card of a library):
 * Forge shows a player cards with a message that needs no answer. The Forge host now sends it to that player only as
 * {"type":"chimeraRevealCards","title":..,"cards":[..],"items":[..]}; Arcana shows the cards in a window that
 * fits them, titled with Forge's own words. Several in a row wait their turn; the game doesn't wait.
 */
internal object ChimeraRevealedCards {

    class Shown(val title: String, val cards: List<GameCard>, val items: List<String>)

    var queue: List<Shown> by mutableStateOf(emptyList())
        private set

    private var nextId = -500_000 // ids of their own, so they never clash with the table's cards

    fun receive(message: JSONObject) {
        val shown = parse(message) ?: return
        queue = (queue + shown).takeLast(6)
    }

    fun dismiss() { queue = queue.drop(1) }

    fun clear() { queue = emptyList() }

    internal fun parse(message: JSONObject): Shown? {
        val cards = message.optJSONArray("cards") ?: JSONArray()
        val items = message.optJSONArray("items")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter(String::isNotBlank) }.orEmpty()
        val list = (0 until cards.length()).mapNotNull { cards.optJSONObject(it) }.map { card(it) }
        if (list.isEmpty() && items.isEmpty()) return null
        val title = message.optString("title").trim().ifBlank { "Revealed" }
        return Shown(title, list, items)
    }

    private fun card(c: JSONObject): GameCard {
        val name = c.optString("name").ifBlank { "Card" }
        val colors = c.optJSONArray("colors")
        val color = (0 until (colors?.length() ?: 0)).asSequence().map { colors!!.optString(it).uppercase() }.mapNotNull { when (it) {
            "WHITE", "W" -> Color(0xFFF3EAD2); "BLUE", "U" -> Color(0xFF4E93C8); "BLACK", "B" -> Color(0xFF69636F)
            "RED", "R" -> Color(0xFFC85450); "GREEN", "G" -> Color(0xFF4F9363); else -> null
        } }.firstOrNull() ?: Color(0xFFB8C4BE)
        fun text(key: String) = c.optString(key).takeUnless { it.isBlank() || it == "null" }
        val token = c.optBoolean("isToken")
        return GameCard(
            id = nextId--,
            name = name,
            type = c.optString("typeLine", "Card"),
            color = color,
            imageUrl = text("imageUri") ?: artByName(name, token),
            isToken = token,
            isFaceDown = c.optBoolean("isFaceDown"),
            oracleText = text("oracleText"),
            manaCost = text("manaCost"),
            power = c.opt("power")?.toString()?.takeUnless { it == "null" },
            toughness = c.opt("toughness")?.toString()?.takeUnless { it == "null" },
            artCropUrl = text("imageUri"),
        )
    }
}

/**
 * Owner, Dec 26 ("when it reveals a card it blocks the whole screen with the card small in the corner"): the cards are
 * drawn as large as fits, and the window is only as big as they are. Many cards keep a readable size and scroll.
 */
internal object ChimeraRevealLayout {
    const val GAP = 8f
    const val LARGEST = 230f
    const val SMALLEST = 96f
    class Fit(val columns: Int, val cardWidth: Float, val scrolls: Boolean)

    /** Sizes in dp; [width] and [height] are the room for the cards themselves. */
    fun fit(count: Int, width: Float, height: Float): Fit {
        var columns = 1
        var best = 0f
        for (c in 1..count.coerceAtLeast(1)) {
            val rows = (count.coerceAtLeast(1) + c - 1) / c
            val w = minOf((width - GAP * (c - 1)) / c, (height - GAP * (rows - 1)) / rows * 0.72f, LARGEST)
            if (w > best) { best = w; columns = c }
        }
        if (best >= SMALLEST) return Fit(columns, best, false)
        val c = ((width + GAP) / (SMALLEST + GAP)).toInt().coerceIn(1, count.coerceAtLeast(1))
        return Fit(c, minOf((width - GAP * (c - 1)) / c, LARGEST), true)
    }
}

/** The window for the oldest reveal not yet dismissed. The table stays visible around it; a tap outside closes it. */
@Composable
internal fun TableController.ChimeraRevealedCardsWindow() {
    val shown = ChimeraRevealedCards.queue.firstOrNull() ?: return
    val more = ChimeraRevealedCards.queue.size - 1
    val close = { ChimeraRevealedCards.dismiss() }
    val screen = LocalConfiguration.current
    val fit = ChimeraRevealLayout.fit(shown.cards.size, screen.screenWidthDp * 0.92f - 24f, screen.screenHeightDp * 0.6f)
    val cardsWidth = if (shown.cards.isEmpty()) 0f else fit.cardWidth * fit.columns + ChimeraRevealLayout.GAP * (fit.columns - 1)
    val width = maxOf(cardsWidth, minOf(230f, screen.screenWidthDp * 0.92f - 24f)).dp
    StudioDialog("Revealed cards", onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val dialogWindow = LocalView.current.parent as? DialogWindowProvider
        SideEffect { dialogWindow?.window?.setDimAmount(0.25f) }
        Column(Modifier.clip(RoundedCornerShape(14.dp)).background(Panel).padding(12.dp).width(width).testTag("chimera-revealed"),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Revealed · ${shown.title}" + if (shown.cards.size > 1) " (${shown.cards.size})" else "", color = SoftWhite, fontSize = 14.sp,
                fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
            if (shown.items.isNotEmpty()) Text(shown.items.joinToString(), color = CounterGold, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            if (shown.cards.isNotEmpty()) Column(
                Modifier.padding(top = 8.dp).heightIn(max = (screen.screenHeightDp * 0.62f).dp)
                    .then(if (fit.scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                verticalArrangement = Arrangement.spacedBy(ChimeraRevealLayout.GAP.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                shown.cards.chunked(fit.columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(ChimeraRevealLayout.GAP.dp)) {
                        row.forEach { card ->
                            val large = { preview = CardPreview(localSeat, card, fromHand = false, canManipulate = false) }
                            CardFace(card, Modifier.width(fit.cardWidth.dp), onClick = { if (shown.cards.size == 1) close() else large() }, onLongClick = large)
                        }
                    }
                }
            }
            Text(if (more > 0) "NEXT ($more more)" else "CLOSE", color = Mint, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { close() }.heightIn(min = 44.dp)
                    .padding(vertical = 13.dp).testTag("chimera-revealed-close"))
        }
    }
}
