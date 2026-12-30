package com.arcanatable

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.max

/**
 * Owner, Dec 29 ("I want it to look the exact same as the stock hand drawer when editing"): Studio used to start from a
 * generic design of its own. [layout] is the standard drawer (ChimeraNativeTop, HandDrawerControls) as a design, piece by
 * piece at the same place and size; [ChimeraHandLive] is what the drawer shows in the game right now.
 */
internal object ChimeraHandStock {
    private const val SIDE = 16f
    private const val STRIP = 36f
    private const val GAP = 6f
    private val ACTIONS = listOf(Triple("pass", "PASS", 145f), Triple("undo", "UNDO", 63f), Triple("actions", "ACTIONS", 78f), Triple("log", "LOG", 71f))
    private val ZONES = listOf(Triple("commander", "COMMANDER", 1f), Triple("metric1", "LIBRARY", 1f), Triple("metric2", "GRAVEYARD", 1f), Triple("metric3", "EXILE", 1f))

    private fun perRow(inner: Float, fontScale: Float) = if (inner < 360f * fontScale) 2 else 4
    private fun height(lines: Int, fontScale: Float) = max(48f, 20f + 14f * lines * fontScale)

    /** Everything above the cards in the standard drawer, in dp; [inner] is the drawer's width without its side margins. */
    fun chrome(inner: Float, fontScale: Float): Float {
        val rows = 4 / perRow(inner, fontScale)
        return STRIP + rows * (height(1, fontScale) + height(2, fontScale)) + (2 * rows - 1) * GAP
    }

    fun layout(widthDp: Float, heightDp: Float, fontScale: Float = ChimeraHandLive.fontScale, cards: String = ChimeraHandLive.cards,
               fraction: Float = ChimeraHandLive.fraction): StudioLayout {
        val w = widthDp.coerceIn(240f, 2000f); val h = heightDp.coerceIn(240f, 4000f)
        // The drawer opens as high as it is now: its default height comes from the design's origin (TableOverlays).
        val o = (h + 84f - fraction * h).coerceIn(0f, h - 96f)
        val inner = w - 2 * SIDE
        val textW = (inner - 64f) / 2f
        val els = mutableListOf(
            StudioElement("chimera-status", "status", "Hand 7 · Main 1 · 2 playable", SIDE - 2f, o, textW + 4f, STRIP, fs = 12f, r = 0f, binding = "status"),
            StudioElement("chimera-menu", "icon", "⋮", w - SIDE - 72f, o, 36f, STRIP, fs = 16f, r = 8f, binding = "menu"),
            StudioElement("chimera-close", "icon", "✕", w - SIDE - 36f, o, 36f, STRIP, fs = 16f, r = 8f, binding = "close"))
        var y = o + STRIP
        for ((items, kind) in listOf(ACTIONS to "button", ZONES to "metric")) {
            val rowH = height(if (kind == "button") 1 else 2, fontScale)
            items.chunked(perRow(inner, fontScale)).forEach { row ->
                val unit = (inner - GAP * (row.size - 1)) / row.sumOf { it.third.toDouble() }.toFloat()
                var x = SIDE
                row.forEach { (binding, label, weight) ->
                    els += StudioElement(binding, kind, label, x, y, weight * unit, if (binding == "commander") height(1, fontScale) else rowH,
                        strong = binding == "pass", binding = binding)
                    x += weight * unit + GAP
                }
                y += rowH + GAP
            }
        }
        y -= GAP
        val cw = 92f; val ch = 132f
        els += StudioElement("card0", "card", "Card 1", SIDE, y, cw, ch, r = 5f, binding = "card0")
        if (inner >= cw * 2 + 8f) els += StudioElement("card1", "card", "Card 2", w - SIDE - cw, y, cw, ch, r = 5f, binding = "card1")
        return ChimeraHandDesign.withView(StudioLayout(els, canvasWidth = w, canvasHeight = h, originY = o, chimera = ChimeraHandDesign.VERSION, cards = cards, stock = true))
    }
}

/** What the hand drawer shows right now, kept up to date by the table for Studio's hand page. */
internal object ChimeraHandLive {
    var labels by mutableStateOf<Map<String, String>>(emptyMap())
    var enabled by mutableStateOf<Set<String>>(emptySet())
    var playable by mutableStateOf<Set<Int>>(emptySet())
    var glow by mutableStateOf<Set<String>>(emptySet())
    var cards by mutableStateOf("catalogue")
    var fraction by mutableFloatStateOf(0.52f)
    var fontScale by mutableFloatStateOf(1f)

    fun style(a: HandArrangement) = when (a) {
        HandArrangement.CATALOGUE -> "catalogue"; HandArrangement.FAN -> "fan"; HandArrangement.SINGLE_ROW -> "row"; else -> "grid"
    }
}
