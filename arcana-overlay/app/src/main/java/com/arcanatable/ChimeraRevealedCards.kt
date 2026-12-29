package com.arcanatable

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/**
 * Owner, Dec 20 ("look at / reveal" effects: Peek, Gitaxian Probe, a tutor's "reveal it", the top card of a library):
 * Forge shows a player cards with a message that needs no answer. The Forge host sends it to that player only as
 * {"type":"chimeraRevealCards","title":..,"cards":[..],"items":[..]}. Several in a row wait their turn; the game doesn't.
 */
internal object ChimeraRevealedCards {

    class Shown(val title: String, val cards: List<GameCard>, val items: List<String>) {
        /** From your own hand or library ("Your library · Cultivate"). */
        val yours: Boolean get() = title.startsWith("Your ", ignoreCase = true)
    }

    var queue: List<Shown> by mutableStateOf(emptyList())
        private set
    /** A reveal is on the table now; the played-card pop-up waits for it. */
    var showing by mutableStateOf(false)

    private var nextId = -500_000 // ids of their own, so they never clash with the table's cards
    private var nextKey = -1
    private val recent = LinkedHashMap<Int, Shown>() // the ones the recent-plays strip can open again

    /** Queues the pop-up when [popup] is on; returns its entry for the recent-plays strip. */
    fun receive(message: JSONObject, popup: Boolean = true): PlayedCard? {
        val shown = parse(message) ?: return null
        if (popup) queue = (queue + shown).takeLast(6)
        val first = shown.cards.firstOrNull() ?: return null
        val key = nextKey--
        recent[key] = shown
        while (recent.size > 8) recent.remove(recent.keys.first())
        return PlayedCard(key, if (shown.cards.size == 1) first.name else "${shown.cards.size} revealed cards",
            first.imageUrl.takeUnless { first.isFaceDown }, shown.yours, PlayedCard.Kind.SPELL, shown.title)
    }

    /** Shows a reveal from the recent-plays strip again; false when [key] is a played card. */
    fun reopen(key: Int): Boolean {
        val shown = recent[key] ?: return false
        queue = listOf(shown) + queue.filter { it !== shown }
        return true
    }

    fun dismiss(shown: Shown) { queue = queue.filter { it !== shown } }

    fun clear() { queue = emptyList(); recent.clear(); showing = false }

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

/**
 * Owner, Dec 28 ("I want the revealed cards to look and act like the played cards. I don't want a button to close it"):
 * the same pop-up in the middle of the table. It leaves by itself after the time set in Options (Card pop-ups), a tap
 * closes it, and holding it keeps it. It waits for the played card that was up when it arrived, and the played-card
 * pop-up waits while it shows. [playKey] is the played card showing now, or null.
 */
@Composable
internal fun BoxScope.ChimeraRevealedPopup(playKey: Int?, seconds: Float) {
    val next = ChimeraRevealedCards.queue.firstOrNull()
    val waitFor = remember(next) { playKey }
    val shown = next?.takeIf { playKey == null || playKey != waitFor }
    SideEffect { ChimeraRevealedCards.showing = shown != null }
    DisposableEffect(Unit) { onDispose { ChimeraRevealedCards.showing = false } }
    var last by remember { mutableStateOf(shown) } // drawn while it fades out
    if (shown != null && last !== shown) last = shown
    var holding by remember(shown) { mutableStateOf(false) }
    LaunchedEffect(shown, holding, seconds) {
        if (shown != null && !holding) { delay((seconds * 1000).toLong()); ChimeraRevealedCards.dismiss(shown) }
    }
    AnimatedVisibility(visible = shown != null, enter = fadeIn(tween(140)) + scaleIn(initialScale = 0.85f, animationSpec = tween(200)),
        exit = fadeOut(tween(250)), modifier = Modifier.align(Alignment.Center).testTag("chimera-revealed")) {
        val r = last ?: return@AnimatedVisibility
        val screen = LocalConfiguration.current
        val fit = ChimeraRevealLayout.fit(r.cards.size, screen.screenWidthDp * 0.96f - 28f, screen.screenHeightDp * 0.5f)
        val width = if (r.cards.isEmpty()) 260f else maxOf(260f, fit.cardWidth * fit.columns + ChimeraRevealLayout.GAP * (fit.columns - 1))
        val color = TurnColors.forSeat(r.yours)
        val (place, by) = revealWords(r.title)
        Column(Modifier.width((width + 28f).dp).pointerInput(r) {
            detectTapGestures(onTap = { ChimeraRevealedCards.dismiss(r) }, onPress = { holding = true; tryAwaitRelease(); holding = false })
        }.chimeraCardPanel(color), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (r.cards.size > 1) "REVEALED · ${r.cards.size} CARDS" else "REVEALED", color = color, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
            Text(place, color = SoftWhite, fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            Text((listOfNotNull(by) + r.items).joinToString("\n"), color = Color(0xFFB9C6C1), fontSize = 14.sp, textAlign = TextAlign.Center, maxLines = 5, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 8.dp))
            if (r.cards.isNotEmpty()) Column(
                Modifier.heightIn(max = (screen.screenHeightDp * 0.51f).dp).then(if (fit.scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                verticalArrangement = Arrangement.spacedBy(ChimeraRevealLayout.GAP.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                r.cards.chunked(fit.columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(ChimeraRevealLayout.GAP.dp)) {
                        row.forEach { card ->
                            val shape = RoundedCornerShape(if (r.cards.size == 1) 12.dp else 8.dp)
                            Box(Modifier.width(fit.cardWidth.dp).aspectRatio(0.716f).clip(shape).border(2.dp, color, shape).background(Color(0xFF1C2523))) {
                                if (card.imageUrl != null && !card.isFaceDown) CardArt(card.imageUrl, Modifier.fillMaxWidth().aspectRatio(0.716f), contentScale = ContentScale.Crop, fallbackName = card.name)
                                else Text(if (card.isFaceDown) "Face-down card" else card.name, color = SoftWhite, fontSize = 14.sp, fontWeight = FontWeight.Black,
                                    textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(8.dp))
                            }
                        }
                    }
                }
            }
            ChimeraPanelHint("Tap to close · hold to keep reading")
        }
    }
}

private val REVEAL_PLACE = Regex("^(.*(?:library|hand|graveyard|exile|sideboard|command zone)) · (.+)$", RegexOption.IGNORE_CASE)

/** "AI · Bello's library · Cultivate" as "From AI · Bello's library" and "by Cultivate". */
internal fun revealWords(title: String): Pair<String, String?> {
    val m = REVEAL_PLACE.find(title.trim()) ?: return title to null
    val place = m.groupValues[1].let { if (it.startsWith("Your ")) "your " + it.drop(5) else it }
    return "From $place" to "by ${m.groupValues[2]}"
}

/** Options › Card pop-ups: the played-card and revealed-card switches and times (also in Studio › Game). */
internal object ChimeraCardPopups {
    var content by mutableStateOf<(@Composable () -> Unit)?>(null)
}

@Composable
internal fun ChimeraCardPopupRows(played: Boolean, onPlayed: (Boolean) -> Unit, playedSeconds: Float, onPlayedSeconds: (Float) -> Unit,
    revealed: Boolean, onRevealed: (Boolean) -> Unit, revealedSeconds: Float, onRevealedSeconds: (Float) -> Unit,
    stack: Boolean = true, onStack: (Boolean) -> Unit = {}) {
    SettingsToggle("Played cards", "Show the card when another player plays one.", played, onPlayed)
    if (played) PopupTime("Played-card time", playedSeconds, 1f..8f, onPlayedSeconds)
    SettingsToggle("Revealed cards", "Show cards that are revealed to you or that you look at.", revealed, onRevealed)
    if (revealed) PopupTime("Revealed-card time", revealedSeconds, 1f..15f, onRevealedSeconds)
    SettingsToggle("Stack on the table", "Show the spells and abilities waiting to resolve as a small pile at the right edge. Its hide button folds it to a tab.", stack, onStack)
    PopupTime("Notice time", ChimeraNotes.seconds, 2f..15f) { ChimeraNotes.changeSeconds(it) }
    Text("Notices, such as what a player chose, close by themselves; long ones stay a little longer.", color = Muted, fontSize = 10.sp)
    Text("Tap a card pop-up to close it, or hold it to keep reading. Revealed cards also stay in the recent-plays strip.", color = Muted, fontSize = 10.sp)
}

@Composable
private fun PopupTime(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = SoftWhite, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text("${"%.1f".format(value)} sec", color = Mint, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
    Slider(value, onChange, valueRange = range, colors = SliderDefaults.colors(thumbColor = Mint, activeTrackColor = Mint, inactiveTrackColor = PanelLight))
}
