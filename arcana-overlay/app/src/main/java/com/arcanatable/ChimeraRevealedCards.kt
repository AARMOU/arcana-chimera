package com.arcanatable

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

/**
 * Owner, Dec 20 ("look at / reveal" effects: Peek, Gitaxian Probe, a tutor's "reveal it", the top card of a library):
 * Forge shows a player cards with a message that needs no answer. The Forge host now sends it to that player only as
 * {"type":"chimeraRevealCards","title":..,"cards":[..],"items":[..]}; Arcana shows the cards in the card viewer used for
 * graveyards and exile, titled with Forge's own words. Several in a row wait their turn; the game doesn't wait.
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

/** The window for the oldest reveal not yet dismissed. */
@Composable
internal fun TableController.ChimeraRevealedCardsWindow() {
    val shown = ChimeraRevealedCards.queue.firstOrNull() ?: return
    val more = ChimeraRevealedCards.queue.size - 1
    StudioScreen("Revealed cards") {
        CardZoneDialog(
            zone = shown.title + (if (shown.items.isEmpty()) "" else " · " + shown.items.joinToString()) + (if (more > 0) " · $more more after this" else ""),
            player = "Revealed",
            cards = shown.cards,
            onDismiss = { ChimeraRevealedCards.dismiss() },
            onPreview = { preview = CardPreview(localSeat, it, fromHand = false, canManipulate = false) },
        )
    }
}
