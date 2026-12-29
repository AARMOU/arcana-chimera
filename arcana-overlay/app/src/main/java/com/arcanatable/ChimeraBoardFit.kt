package com.arcanatable

// CHIMERA OVERLAY (not Arcana source). Owner, Nov 29: "I want the tables to automatically resize to fit cards until
// they can't go any smaller and require scrolling." Both the board view (one player's battlefield) and the boards
// that open on player cards in the table view. The size you pinch to is the largest a card gets; as permanents
// arrive, cards shrink so the whole board fits, down to a smallest readable size, and only then does it scroll.
// Studio › Looks › "Fit board to screen" switches it off (fixed sizes and pinch, as before).

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object ChimeraBoardFit {
    /** Smallest card width, in dp, before the board view scrolls instead. */
    const val MIN_BOARD = 52f
    /** Smallest card width, in dp, on a table-view player card before it scrolls instead. */
    const val MIN_TABLE = 46f

    /**
     * One spot on the board: its width is [widthUnits] card widths plus [extraW] dp, its height [heightUnits] card
     * heights plus [extraH] dp (a tapped card is a card height wide; a count stack adds its 5 dp of depth; an
     * Equipment/Aura pile adds the peeking cards above it).
     */
    data class Slot(val widthUnits: Float, val extraW: Float = 0f, val heightUnits: Float = 1f, val extraH: Float = 0f)

    fun slot(card: GameCard, count: Int = 1, attached: Int = 0, spread: Boolean = false): Slot {
        val tappedW = if (card.tapped) 1f / 0.72f else 1f
        return when {
            attached > 0 && spread -> Slot((attached + 1).toFloat(), 6f * attached + 8f, 1f, 32f)
            attached > 0 -> Slot(tappedW, 0f, 1f + 0.16f * minOf(attached, 3))
            count > 1 -> Slot(tappedW, 5f, 1f, 5f)
            else -> Slot(tappedW)
        }
    }

    // ---- the board view: FlowRows (8 dp gaps) under a type header, in a LazyColumn (10 dp between items)

    private const val HEADER = 16f
    private const val ITEM_GAP = 10f
    private const val FLOW_GAP = 8f

    /** How tall the board view's battlefield is with cards [w] dp wide in a [widthDp] wide column. */
    fun boardHeight(groups: List<List<Slot>>, w: Float, widthDp: Float): Float {
        var total = 0f
        groups.forEachIndexed { i, slots ->
            if (i > 0) total += ITEM_GAP
            total += HEADER + ITEM_GAP
            var rowW = 0f; var rowH = 0f; var rows = 0f
            for (s in slots) {
                val sw = s.widthUnits * w + s.extraW
                val sh = s.heightUnits * (w / 0.72f) + s.extraH
                if (rowW > 0f && rowW + FLOW_GAP + sw > widthDp) { rows += rowH + FLOW_GAP; rowW = 0f; rowH = 0f }
                rowW += (if (rowW > 0f) FLOW_GAP else 0f) + sw
                rowH = maxOf(rowH, sh)
            }
            total += rows + rowH
        }
        return total
    }

    /** The board view's card width: as large as [maxDp] if everything fits, else smaller, but never below the floor. */
    fun boardWidth(groups: List<List<Slot>>, widthDp: Float, heightDp: Float, maxDp: Float, minDp: Float = MIN_BOARD): Float =
        largestFitting(maxDp, minDp) { boardHeight(groups, it, widthDp) <= heightDp }

    // ---- the table view: rows that stretch to the panel's width (7 dp gaps, 5 dp between rows) under a title

    private const val TITLE = 12f
    private const val TABLE_ITEM_GAP = 8f

    /** How tall a player card's open board is when its cards are at least [minW] dp (Arcana's own row packing). */
    fun tableHeight(groups: List<List<Boolean>>, minW: Float, maxW: Float, widthDp: Float): Float {
        var total = TITLE + TABLE_ITEM_GAP // "PINCH TO RESIZE CARDS · SCROLL TO BROWSE"
        for (tapped in groups) {
            total += TITLE + TABLE_ITEM_GAP
            val rows = mutableListOf<List<Boolean>>()
            var row = mutableListOf<Boolean>(); var used = 0f
            for (t in tapped) {
                val sw = minW * if (t) 1f / 0.72f else 1f
                if (row.isNotEmpty() && used + 7f + sw > widthDp) { rows += row; row = mutableListOf(); used = 0f }
                used += (if (row.isEmpty()) 0f else 7f) + sw
                row += t
            }
            if (row.isNotEmpty()) rows += row
            rows.forEachIndexed { i, r ->
                val factors = r.sumOf { if (it) 1.0 / 0.72 else 1.0 }.toFloat()
                val cw = minOf((widthDp - 7f * (r.size - 1)) / factors, maxW)
                total += (if (i > 0) 5f else 0f) + cw / 0.72f
            }
            total += TABLE_ITEM_GAP
        }
        return total
    }

    /** The table view's smallest card width per row: [defaultMin] if everything fits, else smaller, down to the floor. */
    fun tableMinWidth(groups: List<List<Boolean>>, widthDp: Float, heightDp: Float, defaultMin: Float, maxW: Float, minDp: Float = MIN_TABLE): Float =
        largestFitting(defaultMin, minDp) { tableHeight(groups, it, maxW, widthDp) <= heightDp }

    /** The largest value in [lo, hi] for which [fits] holds (to a quarter dp), or [lo] when even that doesn't fit. */
    private inline fun largestFitting(hi: Float, lo: Float, fits: (Float) -> Boolean): Float {
        if (hi <= lo || fits(hi)) return hi
        if (!fits(lo)) return lo
        var good = lo; var bad = hi
        while (bad - good > 0.25f) { val mid = (good + bad) / 2f; if (fits(mid)) good = mid else bad = mid }
        return good
    }
}

/** Studio › Looks: fit the board to the screen (on by default). */
@Composable
internal fun ChimeraBoardFitLook() {
    Text("Board card size", color = darkTableColors.text, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        listOf(true to "Fit to screen", false to "Fixed").forEach { (fit, label) ->
            StudioChip(label, true, "chimera-board-fit-${if (fit) "on" else "off"}", selected = ChimeraAssist.boardFit.value == fit) {
                ChimeraAssist.boardFit.set(fit)
                if (fit) ChimeraPinch.fitBoards()
            }
        }
    }
    Text(if (ChimeraAssist.boardFit.value) "Cards shrink so the whole board fits, until they're as small as they can be; then it scrolls. Pinch to choose your own size."
        else "Cards stay the size you pinch them to; the board scrolls.", color = darkTableColors.muted, fontSize = 11.sp)
}
