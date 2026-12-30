package com.arcanatable

// CHIMERA OVERLAY (not Arcana source). Owner, Nov 23 batch: auto-pass choices, pop-ups when something happens to your
// permanents, the Catalogue opening hand, following the active (and defending) player on the table, and undo's count.

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import kotlinx.coroutines.Job
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.height
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.relocation.bringIntoViewRequester
import org.json.JSONObject

/** One saved on/off setting, read by the screens as Compose state. */
internal class ChimeraFlag(val key: String, val default: Boolean) {
    var value by mutableStateOf(default)
    fun set(on: Boolean) { value = on; ChimeraAssist.save(key, on) }
}

internal object ChimeraAssist {
    private var prefs: SharedPreferences? = null

    // Auto-pass (the hand's ⋮ menu)
    val skipWhenCantRespond = ChimeraFlag("skip_cant_respond", false)
    val stopAttacked = ChimeraFlag("stop_attacked", true)
    val stopTargeted = ChimeraFlag("stop_targeted", true)
    val stopSpellCast = ChimeraFlag("stop_spell_cast", false)
    // Card pictures (owner, Dec 29)
    val picturesAhead = ChimeraFlag("pictures_ahead", true)
    val stackPileOpen = ChimeraFlag("stack_pile_open", true) // owner, Dec 29: "hide" folds the stack pile to a tab

    // Pop-ups (Options)
    val popups = ChimeraFlag("popups", true)
    val popTargeted = ChimeraFlag("pop_targeted", true)
    val popRemoved = ChimeraFlag("pop_removed", true)
    val popControl = ChimeraFlag("pop_control", true)
    val popDamaged = ChimeraFlag("pop_damaged", true)
    val popTapped = ChimeraFlag("pop_tapped", false) // owner, Nov 29: off by default (too many untap notes)
    val popOpponents = ChimeraFlag("pop_opponents", false)

    // Table (Options)
    val expandActive = ChimeraFlag("expand_active", true)
    val expandDefender = ChimeraFlag("expand_defender", false) // owner, Dec 29: off by default

    val swipePlayers = ChimeraFlag("swipe_players", true) // owner, Dec 29: on by default

    // Studio › Looks
    val catalogueOpeningHand = ChimeraFlag("opening_hand_catalogue", true)
    val boardFit = ChimeraFlag("board_fit", true) // owner, Nov 29: cards shrink to fit the board before it scrolls

    private val all = listOf(picturesAhead, stackPileOpen, skipWhenCantRespond, stopAttacked, stopTargeted, stopSpellCast, popups, popTargeted, popRemoved,
        popControl, popDamaged, popTapped, popOpponents, expandActive, expandDefender, swipePlayers, catalogueOpeningHand, boardFit)

    /** The running auto-pass stops when the turn it started on ends (Pass to end of turn), not at your next turn. */
    @Volatile var toEndOfTurn = false
    /** Set by "Pass to end of turn" just before auto-pass starts; any other start clears it. */
    @Volatile var pendingEndOfTurn = false
    /** The turn auto-pass last declared "no blocks" on (once per turn, like declaring no attack). */
    @Volatile var autoBlockTurn = -1

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("chimera_table_assist", Context.MODE_PRIVATE)
        prefs = p
        ChimeraNotes.init(p)
        all.forEach { it.value = p.getBoolean(it.key, it.default) }
    }

    fun save(key: String, on: Boolean) { prefs?.edit()?.putBoolean(key, on)?.apply() }

    /** True when every legal action is Pass, a mana ability, or something you can't afford. */
    fun nothingToDo(legal: List<JSONObject>): Boolean {
        var pass = false
        for (info in legal) {
            val type = info.optJSONObject("action")?.optString("type").orEmpty()
            when {
                type == "PassPriority" -> pass = true
                info.optBoolean("isManaAbility") -> Unit
                info.has("isAffordable") && !info.optBoolean("isAffordable", true) -> Unit
                else -> return false
            }
        }
        return pass
    }
}

/** Undo's label and the reason it can't be used, from Forge's latest table. */
internal object ChimeraUndoState {
    var label by mutableStateOf("UNDO")
    var why by mutableStateOf("")
    fun update(available: Boolean, steps: Int, reason: String) {
        label = if (available && steps > 0) "UNDO ($steps)" else "UNDO"
        why = if (available) "" else reason.trim()
    }
}

// ------------------------------------------------------------------ follow the active player (owner, Nov 23)

internal object ChimeraFollow {
    /** Forge's ids of the players being attacked right now. */
    var defenderIds by mutableStateOf<Set<String>>(emptySet())
    /** Scrolling or zooming the table pauses following until the next turn. */
    var pausedTurn by mutableIntStateOf(Int.MIN_VALUE)
    @Volatile var programmatic = false
    /** When the table's own jump to the active player last ended (an instant jump can end before its scroll is seen). */
    @Volatile var programmaticAt = 0L
    fun justJumped(now: Long = android.os.SystemClock.uptimeMillis()) = now - programmaticAt < 400
    private val COMBAT = setOf("DECLARE_ATTACKERS", "DECLARE_BLOCKERS", "FIRST_STRIKE_COMBAT_DAMAGE", "COMBAT_DAMAGE")

    fun following(turn: Int) = ChimeraAssist.expandActive.value && pausedTurn != turn
    fun pause(turn: Int) { pausedTurn = turn }

    private var shown: Set<Int> = emptySet() // the boards drawn full size, kept as they are while paused

    fun defenders(snapshot: ArgentumTableSnapshot?, players: List<TablePlayer>): List<Int> =
        if (!ChimeraAssist.expandDefender.value || snapshot == null || snapshot.stepKey !in COMBAT) emptyList()
        else players.indices.filter { players[it].id in defenderIds }

    /** The boards drawn full size: the active player's, and during an attack the defenders'. Empty = everyone full size. */
    fun expanded(snapshot: ArgentumTableSnapshot?, players: List<TablePlayer>, active: Int, turn: Int): Set<Int> =
        if (players.size < 2 || !ChimeraAssist.expandActive.value) emptySet()
        // Owner, Dec 28 (table scrolling): pausing used to make every board full size under the finger that scrolled.
        else if (!following(turn)) shown.filter { it in players.indices }.toSet()
        else (listOf(active) + defenders(snapshot, players)).filter { it in players.indices }.toSet().also { shown = it }

    /**
     * Owner, Dec 29 ("When it auto switches, sometimes it scrolls to the middle of their expanded view"): the boards open
     * and close while the table is moving, so the place it was heading for moves too. This keeps [target]'s board at the
     * top until the sizes have settled; a finger on the table ends it.
     */
    suspend fun settleAt(grid: androidx.compose.foundation.lazy.grid.LazyGridState, target: Int, columns: Int) {
        val first = target / columns.coerceAtLeast(1) * columns.coerceAtLeast(1)
        val start = androidx.compose.runtime.withFrameNanos { it }
        while (androidx.compose.runtime.withFrameNanos { it } - start < 900_000_000L) {
            val at = grid.firstVisibleItemIndex
            val offset = grid.firstVisibleItemScrollOffset
            if (at > first || at == first && offset > 0 || at < first && grid.canScrollForward) grid.scrollToItem(first)
        }
    }

    fun scrollTarget(snapshot: ArgentumTableSnapshot?, players: List<TablePlayer>, active: Int): Int =
        defenders(snapshot, players).firstOrNull() ?: active
}

/** While boards can be swiped (owner, Dec 29), a row of cards that reaches its end keeps the swipe instead of turning the page. */
internal object ChimeraKeepSwipe : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
    override fun onPostScroll(consumed: androidx.compose.ui.geometry.Offset, available: androidx.compose.ui.geometry.Offset,
        source: androidx.compose.ui.input.nestedscroll.NestedScrollSource) = androidx.compose.ui.geometry.Offset(available.x, 0f)
    override suspend fun onPostFling(consumed: androidx.compose.ui.unit.Velocity, available: androidx.compose.ui.unit.Velocity) =
        androidx.compose.ui.unit.Velocity(available.x, 0f)
}

/** Owner, Dec 29: the row of player chips moves by itself so the chip of whoever's turn it is shows whole. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.chimeraTurnChip(active: Boolean, turn: Int): Modifier {
    val requester = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val hint = with(androidx.compose.ui.platform.LocalDensity.current) { 30.dp.toPx() } // the arrows at the row's ends
    LaunchedEffect(active, turn, size != androidx.compose.ui.unit.IntSize.Zero) {
        if (active && size.width > 0) requester.bringIntoView(androidx.compose.ui.geometry.Rect(-hint, 0f, size.width + hint, size.height.toFloat()))
    }
    return this.then(Modifier.onSizeChanged { size = it }.bringIntoViewRequester(requester))
}

// ------------------------------------------------------------------ permanent pop-ups (owner, Nov 23)

internal object ChimeraPopups {
    data class Popup(val key: Long, val card: GameCard, val seat: Int, val text: String, val at: Long)
    val items = mutableStateListOf<Popup>()
    private var next = 0L

    private fun add(card: GameCard, seat: Int, text: String) {
        items.add(Popup(next++, card, seat, text, System.currentTimeMillis()))
        while (items.size > 4) items.removeAt(0)
    }

    fun dismiss(p: Popup) { items.remove(p) }
    fun expire(now: Long = System.currentTimeMillis()) { items.removeAll { now - it.at > 5_000 } }
    fun clear() { items.clear() }

    /**
     * Compares two tables and reports what happened to your permanents (and, if chosen, opponents'): targeted,
     * removed, control changed, damaged or given counters, tapped or untapped. Something a player did to their own
     * permanents (their spell or ability went on or left the stack) is not reported.
     */
    fun observe(prev: ArgentumTableSnapshot?, next: ArgentumTableSnapshot, me: Int) {
        if (!ChimeraAssist.popups.value || prev == null || next.gameOver) return
        if (prev.players.size != next.players.size || prev.turnNumber == 0) return
        val nextStack = next.stack.map { it.id }.toSet()
        val prevStack = prev.stack.map { it.id }.toSet()
        val resolved = prev.stack.filter { it.id !in nextStack }
        val added = next.stack.filter { it.id !in prevStack }
        val seats = next.players.indices.filter { it == me || ChimeraAssist.popOpponents.value }
        // Owner, Nov 29: the untap step untaps everything; that is never news, so no tapped/untapped notes across a new turn.
        val newTurn = next.turnNumber != prev.turnNumber || next.stepName.contains("UNTAP", ignoreCase = true)
        for (i in seats) {
            val owner = next.players[i].name
            val whose = if (i == me) "Your" else "$owner's"
            val selfCaused = (resolved + added).any { it.controllerName == owner }
            val otherResolved = resolved.any { it.controllerName != owner }
            val before = prev.players[i].battlefield
            val after = next.players[i].battlefield
            val afterById = after.associateBy { it.id }
            if (ChimeraAssist.popTargeted.value) for (item in added) {
                if (item.controllerName == owner) continue
                val hit = item.targetIds.mapNotNull { tid -> next.serverCardIds.entries.firstOrNull { it.value == tid }?.key }
                    .mapNotNull { id -> afterById[id] }.distinctBy { it.id }
                hit.forEach { add(it, i, "${item.controllerName}'s ${item.name} targets $whose ${it.name}") }
            }
            for (card in before) {
                val now = afterById[card.id]
                if (now == null) {
                    val taker = next.players.indexOfFirst { p -> p.battlefield.any { it.id == card.id } }
                    if (taker >= 0 && taker != i) {
                        if (ChimeraAssist.popControl.value) add(card, i, "${next.players[taker].name} took control of $whose ${card.name}")
                        continue
                    }
                    if (!ChimeraAssist.popRemoved.value || selfCaused) continue
                    val where = when {
                        next.players.any { p -> p.graveyard.any { it.id == card.id } } -> "went to the graveyard"
                        next.players.any { p -> p.exile.any { it.id == card.id } } -> "was exiled"
                        next.players.any { p -> p.hand.any { it.id == card.id } } -> "was returned to its owner's hand"
                        else -> "left the battlefield"
                    }
                    add(card, i, "$whose ${card.name} $where")
                    continue
                }
                if (selfCaused) continue
                if (ChimeraAssist.popDamaged.value) {
                    if (now.damage > card.damage) add(now, i, "$whose ${card.name} was dealt ${now.damage - card.damage} damage")
                    val more = now.counters.filter { (k, v) -> v > (card.counters[k] ?: 0) }
                    if (more.isNotEmpty()) add(now, i, "$whose ${card.name} got " + more.entries.joinToString { (k, v) -> "${v - (card.counters[k] ?: 0)} $k" } + " counter" + if (more.values.sum() > 1) "s" else "")
                }
                if (ChimeraAssist.popTapped.value && otherResolved && !newTurn && now.tapped != card.tapped)
                    add(now, i, "$whose ${card.name} was ${if (now.tapped) "tapped" else "untapped"}")
            }
        }
    }
}

/** The pop-ups along the top of the table. Tap one to see the card; they fade by themselves and never stop the game. */
@Composable
internal fun TableController.ChimeraPermanentPopups() {
    val items = ChimeraPopups.items
    if (items.isEmpty() && ChimeraNotes.items.isEmpty()) return
    LaunchedEffect(items.size, items.firstOrNull()?.key) {
        while (ChimeraPopups.items.isNotEmpty()) { delay(500); ChimeraPopups.expire() }
    }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 52.dp, start = 12.dp, end = 12.dp),
        contentAlignment = Alignment.TopCenter) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ChimeraNoteRows()
            items.toList().forEach { p ->
                Row(Modifier.widthIn(max = 440.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel.copy(alpha = 0.96f))
                    .border(1.dp, Mint.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                    .clickable { preview = CardPreview(p.seat, p.card, fromHand = false, canManipulate = false); ChimeraPopups.dismiss(p) }
                    .padding(horizontal = 10.dp, vertical = 6.dp).testTag("chimera-permanent-popup"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CardFace(p.card, Modifier.width(30.dp), onClick = { preview = CardPreview(p.seat, p.card, fromHand = false, canManipulate = false); ChimeraPopups.dismiss(p) },
                        onLongClick = {}, showCounters = false)
                    Text(p.text, color = SoftWhite, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f))
                    Text("✕", color = Muted, fontSize = 14.sp, modifier = Modifier.clickable { ChimeraPopups.dismiss(p) }.padding(horizontal = 16.dp, vertical = 14.dp))
                }
            }
        }
    }
}

// ------------------------------------------------------------------ hand menu: auto-pass (owner, Nov 23)

@Composable
internal fun ChimeraAutoPassMenu(autoPassing: Boolean, enabled: Boolean, onAutoPass: () -> Unit, close: () -> Unit) {
    HorizontalDivider()
    Text("AUTO-PASS", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp,
        modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 2.dp))
    if (autoPassing) DropdownMenuItem(text = { Text("Stop auto-pass") }, onClick = { close(); onAutoPass() })
    else {
        DropdownMenuItem(text = { Text("Pass to end of turn") }, enabled = enabled,
            onClick = { ChimeraAssist.pendingEndOfTurn = true; close(); onAutoPass() })
        DropdownMenuItem(text = { Text("Pass to my turn") }, enabled = enabled,
            onClick = { ChimeraAssist.pendingEndOfTurn = false; close(); onAutoPass() })
    }
    ChimeraCheckItem("Skip when I can't respond", ChimeraAssist.skipWhenCantRespond)
    Text("Always stop when", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 12.dp, top = 6.dp))
    ChimeraCheckItem("I'm attacked", ChimeraAssist.stopAttacked)
    ChimeraCheckItem("Something targets me or hits my permanents", ChimeraAssist.stopTargeted)
    ChimeraCheckItem("A spell is cast", ChimeraAssist.stopSpellCast)
}

@Composable
private fun ChimeraCheckItem(label: String, flag: ChimeraFlag) {
    DropdownMenuItem(text = { Text(label, fontSize = 13.sp) }, onClick = { flag.set(!flag.value) },
        leadingIcon = { Checkbox(checked = flag.value, onCheckedChange = null) })
}

// ------------------------------------------------------------------ Options rows (owner, Nov 23)

@Composable
internal fun ChimeraAssistSettingsRows() {
    val pictures = androidx.compose.ui.platform.LocalContext.current.let { c -> remember { ChimeraPictureStore.summary(c) } }
    SettingsToggle("Save card pictures ahead", "On Wi-Fi, a new game saves the pictures of every deck in it, so they show without the internet. $pictures",
        ChimeraAssist.picturesAhead.value, { ChimeraAssist.picturesAhead.set(it) })
    SettingsToggle("Expand the active player on the table", "The table view shows whose turn it is full size and shrinks the others to fit, " +
        "scrolling to them. Scrolling or zooming the table pauses this until the next turn.", ChimeraAssist.expandActive.value, { ChimeraAssist.expandActive.set(it) })
    if (ChimeraAssist.expandActive.value) SettingsToggle("Also expand the player being attacked", "While attackers and blockers are declared and combat damage is dealt.",
        ChimeraAssist.expandDefender.value, { ChimeraAssist.expandDefender.set(it) })
    SettingsToggle("Swipe between players", "Swipe left or right on a player's board to go to the next player or the table. Swiping a row of cards still scrolls the row.",
        ChimeraAssist.swipePlayers.value, { ChimeraAssist.swipePlayers.set(it) })
    SettingsToggle("Pop-ups for your permanents", "A short note at the top when something happens to one of your permanents. Tap it to see the card. " +
        "Things you do to your own permanents aren't shown, and pop-ups never pause the game.", ChimeraAssist.popups.value, { ChimeraAssist.popups.set(it) })
    if (ChimeraAssist.popups.value) Column(Modifier.padding(start = 12.dp)) {
        SettingsToggle("Targeted", "A spell or ability targets one of them.", ChimeraAssist.popTargeted.value, { ChimeraAssist.popTargeted.set(it) })
        SettingsToggle("Removed", "Destroyed, exiled, sacrificed or returned to hand.", ChimeraAssist.popRemoved.value, { ChimeraAssist.popRemoved.set(it) })
        SettingsToggle("Control changed", "Another player takes control of it.", ChimeraAssist.popControl.value, { ChimeraAssist.popControl.set(it) })
        SettingsToggle("Damaged or given counters", "By another player's spell, ability or creature.", ChimeraAssist.popDamaged.value, { ChimeraAssist.popDamaged.set(it) })
        SettingsToggle("Tapped or untapped", "By another player's spell or ability.", ChimeraAssist.popTapped.value, { ChimeraAssist.popTapped.set(it) })
        SettingsToggle("Opponents' permanents too", "The same pop-ups for what happens to other players' permanents.", ChimeraAssist.popOpponents.value, { ChimeraAssist.popOpponents.set(it) })
    }
}

// ------------------------------------------------------------------ Catalogue opening hand (owner, Nov 23)

/**
 * One card large in the middle with its neighbours beside it, two each side, smaller and dimmer further out.
 * Owner, Nov 29: it flows like the in-game Catalogue hand. The row follows your finger, a flick glides past several
 * cards and eases onto the nearest one, cards grow and shrink smoothly as they move to and from the middle, and tapping
 * a side card (or a dot) glides it to the middle. While choosing cards for the bottom, tap the middle card to choose
 * it; its BOTTOM badge pops in and out. Hold any card to see it large.
 *
 * Owner, Dec 29 ("still kinda buggy and won't scroll smoothly sometimes"): passing a card resized the dots, which resized
 * the cards by a few pixels, which restarted the swipe handler and dropped the finger. Nothing changes size now, the
 * handler lives as long as the hand, a new swipe takes over from a glide at once, and a moving hand only redraws the
 * cards' positions instead of building all of them again on every frame. Side cards are dimmed, not see-through.
 */
@Composable
internal fun ChimeraOpeningCatalogue(modifier: Modifier, cards: List<GameCard>, selectable: Boolean, selection: Set<Int>,
                                     onToggle: (GameCard) -> Unit, needed: Int) {
    val n = cards.size
    val pos = remember(cards.map { it.id }) { mutableFloatStateOf(0f) }
    val glide = remember(pos) { arrayOfNulls<Job>(1) }
    val ink = Ink
    val scope = rememberCoroutineScope()
    val moveTo: (Int, Float, Float, Float) -> Unit = { i, speed, damping, stiffness ->
        glide[0]?.cancel()
        glide[0] = scope.launch {
            animate(pos.floatValue, i.coerceIn(0, (n - 1).coerceAtLeast(0)).toFloat(), speed, spring(dampingRatio = damping, stiffness = stiffness)) { v, _ -> pos.floatValue = v }
        }
    }
    val glideTo: (Int) -> Unit = { i -> moveTo(i, 0f, 0.85f, 260f) }
    val c by remember(pos, n) { derivedStateOf { pos.floatValue.roundToInt().coerceIn(0, (n - 1).coerceAtLeast(0)) } }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (selectable) Text("${selection.size} of ${if (needed > 0) needed else selection.size} chosen", color = Mint, fontSize = 14.sp,
            fontWeight = FontWeight.Black, modifier = Modifier.padding(bottom = 6.dp).testTag("opening-hand-chosen"))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            if (n == 0) return@BoxWithConstraints
            val big = minOf(maxWidth * 0.78f, maxHeight / 1.4f) // owner, Dec 28: the size they outlined on a screenshot (was 0.54 of the width)
            val near = big * 0.62f   // middle → first side card
            val far = big * 0.36f    // first → second side card
            val stepPx = rememberUpdatedState(with(LocalDensity.current) { near.toPx() }.coerceAtLeast(1f))
            // Owner, Dec 2: after a game, swiping did nothing (only tapping a side card moved it). The swipe handler was
            // keyed on the hand size only, so a new hand of the same size kept driving the old hand's position.
            Box(Modifier.fillMaxSize().testTag("opening-hand-row").pointerInput(pos, n) {
                val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                detectHorizontalDragGestures(
                    onDragStart = { glide[0]?.cancel(); tracker.resetTracking() },
                    onDragEnd = {
                        val cardsPerSecond = -tracker.calculateVelocity().x / stepPx.value
                        moveTo((pos.floatValue + cardsPerSecond * 0.3f).coerceIn(0f, n - 1f).roundToInt(), cardsPerSecond, 0.9f, 90f)
                    },
                    onDragCancel = { moveTo(pos.floatValue.roundToInt(), 0f, 0.9f, 90f) },
                    onHorizontalDrag = { change, dx ->
                        change.consume(); tracker.addPosition(change.uptimeMillis, change.position)
                        pos.floatValue = (pos.floatValue - dx / stepPx.value).coerceIn(0f, n - 1f)
                    })
            }) {
                cards.forEachIndexed { i, card ->
                    if (abs(i - c) > 3) return@forEachIndexed
                    val focused = i == c
                    val chosen = card.id in selection
                    key(card.id) {
                        val badge by animateFloatAsState(if (chosen) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 500f), label = "opening-bottom-badge")
                        Box(Modifier.align(Alignment.Center).width(big).zIndex(-abs(i - c).toFloat())
                            .graphicsLayer {
                                val d = i - pos.floatValue
                                val first = min(abs(d), 1f)
                                val second = (abs(d) - 1f).coerceIn(0f, 1f)
                                translationX = (near * first + far * second).toPx() * (if (d < 0) -1f else 1f)
                                val scale = 1f - 0.34f * first - 0.12f * second
                                scaleX = scale; scaleY = scale
                                alpha = (1f - (abs(d) - 2f) / 0.6f).coerceIn(0f, 1f) // the outermost fade in and out
                            }
                            .drawWithContent {
                                drawContent()
                                val ad = abs(i - pos.floatValue)
                                val dim = 0.3f * min(ad, 1f) + 0.3f * (ad - 1f).coerceIn(0f, 1f)
                                if (dim > 0f) drawRoundRect(ink.copy(alpha = dim), cornerRadius = CornerRadius(size.width * 0.05f))
                            }) {
                            CardFace(card,
                                Modifier.width(big).testTag(if (focused) "opening-hand-card" else "opening-hand-side")
                                    .then(if (focused) Modifier.tutorialTarget("opening-hand-card") else Modifier),
                                onClick = { if (focused) { if (selectable) onToggle(card) } else glideTo(i) },
                                onLongClick = {}, showCounters = false, glow = chosen)
                            if (badge > 0.01f) ChimeraBottomBadge(Modifier.align(Alignment.TopCenter)
                                .graphicsLayer { val s = 0.5f + 0.5f * badge; scaleX = s; scaleY = s; alpha = badge.coerceIn(0f, 1f) })
                        }
                    }
                }
            }
        }
        Row(Modifier.padding(top = 10.dp).height(12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            cards.forEachIndexed { i, card ->
                val dot by animateFloatAsState(if (i == c) 1f else 0.67f, spring(stiffness = 400f), label = "opening-dot")
                Box(Modifier.size(12.dp).graphicsLayer { scaleX = dot; scaleY = dot }.clip(CircleShape)
                    .background(when { card.id in selection -> Mint; i == c -> SoftWhite; else -> Muted.copy(alpha = 0.6f) })
                    .clickable { glideTo(i) })
            }
        }
        Text("${c + 1} of ${n} · swipe or tap a side card" + if (selectable) " · tap the middle card to put it on the bottom" else "",
            color = SoftWhite, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp).fillMaxWidth())
    }
}

@Composable
private fun ChimeraBottomBadge(modifier: Modifier) {
    Text("BOTTOM", color = Ink, fontSize = 10.sp, fontWeight = FontWeight.Black,
        modifier = modifier.padding(6.dp).clip(RoundedCornerShape(5.dp)).background(Mint).padding(horizontal = 7.dp, vertical = 2.dp))
}

/** Studio › Looks: the opening hand's style. */
@Composable
internal fun ChimeraOpeningHandLook() {
    Text("Opening hand", color = darkTableColors.text, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        listOf(true to "Catalogue", false to "Grid").forEach { (catalogue, label) ->
            StudioChip(label, true, "chimera-opening-hand-${label.lowercase()}", selected = ChimeraAssist.catalogueOpeningHand.value == catalogue) {
                ChimeraAssist.catalogueOpeningHand.set(catalogue)
            }
        }
    }
}

// ------------------------------------------------------------------ ALWAYS answers (owner, Dec 5)

/**
 * Triggers answered YES · ALWAYS or NO · ALWAYS this game ("Cream of the Crop (always no)"), as the Forge host reports
 * them with every table, and the link to tell the host to ask about them again.
 */
internal object ChimeraAlways {
    var names by mutableStateOf(emptyList<String>())
    @Volatile var send: ((String, org.json.JSONObject) -> Unit)? = null

    fun update(list: org.json.JSONArray?) {
        val now = (0 until (list?.length() ?: 0)).map { list!!.optString(it) }
        if (now != names) names = now
    }
}

/** The hand's ⋮ menu: "Ask again" for triggers set to ALWAYS (shown only while there are some). */
@Composable
internal fun ChimeraAlwaysMenu(close: () -> Unit) {
    val names = ChimeraAlways.names
    if (names.isEmpty()) return
    HorizontalDivider()
    Text("ALWAYS THIS GAME", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp,
        modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 2.dp))
    for (n in names.take(6)) Text(n, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 2.dp))
    if (names.size > 6) Text("+${names.size - 6} more", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 12.dp, top = 2.dp))
    DropdownMenuItem(text = { Text("Ask about these triggers again") }, onClick = {
        close(); ChimeraAlways.send?.invoke("chimeraForgetAlways", org.json.JSONObject())
    })
}
