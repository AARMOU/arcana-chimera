package com.arcanatable

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

// ------------------------------------------------------------------ Grid / Catalogue button (owner, Dec 29)

/** The hand drawer's button that swaps Grid and Catalogue. Styles are a hand design's: grid, row, fan, catalogue. */
internal object ChimeraHandView {
    const val BINDING = "view"

    /** What the button switches to. From a single row or a fan it goes to Catalogue. */
    fun other(style: String): String = if (style == "catalogue") "grid" else "catalogue"

    fun label(style: String): String = if (other(style) == "grid") "Show hand as a grid" else "Show hand as Catalogue"

    /** The icon shows the view the button switches to. */
    fun icon(style: String): ImageVector = if (other(style) == "grid") Icons.Filled.GridView else Icons.Filled.ViewCarousel

    fun arrangement(style: String): HandArrangement = if (style == "grid") HandArrangement.AUTO_FIT else HandArrangement.CATALOGUE

    /** A hand design in play keeps the choice in the design itself, so Studio shows the same view. Its draft follows. */
    fun choose(store: StudioStore, style: String) {
        val saved = store.load() ?: return
        val draft = store.draft()
        store.apply(saved.copy(cards = style))
        if (draft != null) store.saveDraft(draft.copy(cards = style))
    }
}

// ------------------------------------------------------------------ cards glide to their new places (owner, Dec 29)

/** Where a card of a grid sits, in dp from the grid's corner, and how wide it is. */
internal data class ChimeraSlot(val x: Float, val y: Float, val w: Float)

/**
 * Owner, Dec 29 ("I want all the cards to scale smoothly"): dragging the drawer resizes the cards a little at a time, but
 * when another number of cards per row fits better, every card jumped to a new place. Now each card starts from where it
 * was drawn and glides there, while the drawer still follows the finger. A change of mind halfway starts from where the
 * cards are at that moment.
 */
internal class ChimeraGlide {
    private class Shift(val x: Float, val y: Float, val scale: Float)

    private var columns = 0
    private var slots: Map<Int, ChimeraSlot> = emptyMap()
    private var shifts: Map<Int, Shift> = emptyMap()
    private var left by mutableFloatStateOf(0f) // 1: where the cards were; 0: in place
    var run by mutableIntStateOf(0); private set

    /** The grid as it is laid out now; called while composing, so the first frame already starts from the old places. */
    fun place(newColumns: Int, now: Map<Int, ChimeraSlot>) = Snapshot.withoutReadObservation {
        if (columns != 0 && newColumns != columns) {
            shifts = now.mapNotNull { (id, to) ->
                val from = slots[id] ?: return@mapNotNull null
                val s = shifts[id]
                val k = 1f + ((s?.scale ?: 1f) - 1f) * left
                id to Shift(from.x + (s?.x ?: 0f) * left - to.x, from.y + (s?.y ?: 0f) * left - to.y, from.w * k / to.w.coerceAtLeast(1f))
            }.toMap()
            left = 1f
            run++
        }
        columns = newColumns
        slots = now
    }

    suspend fun settle() {
        if (left > 0f) animate(left, 0f, animationSpec = spring(Spring.DampingRatioNoBouncy, 420f, 0.002f)) { v, _ -> left = v.coerceIn(0f, 1f) }
        left = 0f
    }

    /** Moves by placement, not only by drawing, so taps, measuring and the lessons' highlight follow the card. */
    fun modifier(id: Int): Modifier = Modifier
        .offset { val s = shifts[id]; if (s == null || left == 0f) androidx.compose.ui.unit.IntOffset.Zero
            else androidx.compose.ui.unit.IntOffset((s.x * left).dp.roundToPx(), (s.y * left).dp.roundToPx()) }
        .graphicsLayer { val s = shifts[id]; val k = if (s == null) 1f else 1f + (s.scale - 1f) * left
            scaleX = k; scaleY = k; transformOrigin = TransformOrigin(0f, 0f) }
}

@Composable
internal fun rememberChimeraGlide(columns: Int, slots: Map<Int, ChimeraSlot>): ChimeraGlide {
    val glide = remember { ChimeraGlide() }
    glide.place(columns, slots)
    LaunchedEffect(glide.run) { glide.settle() }
    return glide
}

/** The places of [count] cards in a grid. */
internal fun chimeraGridSlots(ids: List<Int>, columns: Int, w: Float, h: Float, gap: Float): Map<Int, ChimeraSlot> {
    val c = columns.coerceAtLeast(1)
    return ids.withIndex().associate { (i, id) -> id to ChimeraSlot((i % c) * (w + gap), (i / c) * (h + gap), w) }
}

// ------------------------------------------------------------------ lessons and the hand (owner, Dec 29)

/** The place in [cards] of the card a running lesson points at, nearest to [near]; null when it points at none of them. */
internal fun chimeraLessonCard(cards: List<GameCard>, near: Float): Int? {
    val target = TutorialCoachState.model?.let { m -> m.lesson.steps.getOrNull(m.index)?.target } ?: return null
    if (!target.startsWith("hand-card:") || target.endsWith(":any")) return null
    return cards.indices.filter { "hand-card:${cards[it].name}" == target }.minByOrNull { kotlin.math.abs(it - near) }
}
