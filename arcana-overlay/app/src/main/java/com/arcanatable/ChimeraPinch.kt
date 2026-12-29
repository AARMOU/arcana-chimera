package com.arcanatable

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/**
 * Owner, Dec 28 ("The pinch to zoom is capped? I would like it to be able to be resized on both the hand drawer and table
 * to make it scrollable if needed"): fitting cards to the screen overruled the pinch. Now cards fit the screen until you
 * pinch; then they are exactly the size you pinched them to, up to the full width, and the board, table or hand scrolls.
 * Pinching back to about the fitted size, or FIT TO SCREEN, returns to fitting. Saved per place and screen shape.
 */
internal object ChimeraPinch {
    const val BOARD = "board"; const val TABLE = "table"; const val HAND = "hand"
    const val MIN = 36f

    private val widths = mutableStateMapOf<String, Float>() // card width in dp; 0 = fit to screen
    private var prefs: SharedPreferences? = null

    fun key(place: String, widthDp: Int, heightDp: Int) =
        "chimera_pinch_${place}_${if (widthDp > heightDp) "landscape" else "portrait"}_${if (minOf(widthDp, heightDp) >= 600) "wide" else "narrow"}"

    fun load(context: Context) { if (prefs == null) prefs = context.applicationContext.getSharedPreferences("arcana_options", Context.MODE_PRIVATE) }

    /** The pinched card width, or null while cards fit the screen. */
    fun width(key: String): Float? = (widths[key] ?: prefs?.getFloat(key, 0f) ?: 0f).takeIf { it > 0f }

    fun set(key: String, width: Float) { widths[key] = width }

    /** The fingers lifted: keep the size, or go back to fitting when it is about the fitted size. */
    fun finish(key: String, fitted: Float?) {
        val w = widths[key] ?: return
        val keep = if (nearFit(w, fitted)) 0f else w
        widths[key] = keep
        prefs?.edit()?.putFloat(key, keep)?.apply()
    }

    fun nearFit(width: Float, fitted: Float?) = fitted != null && fitted > 0f && abs(width - fitted) / fitted < 0.06f

    fun fit(key: String) { widths[key] = 0f; prefs?.edit()?.remove(key)?.apply() }

    /** Studio's "Fit to screen": the board and the table fit again. */
    fun fitBoards() {
        val saved = prefs?.all?.keys.orEmpty() + widths.keys
        saved.filter { it.startsWith("chimera_pinch_$BOARD") || it.startsWith("chimera_pinch_$TABLE") }.distinct().forEach(::fit)
    }
}

/** The hand at a pinched card width: as many columns as fit, and rows that scroll. */
internal fun chimeraPinchedGrid(count: Int, areaWidth: Float, areaHeight: Float, width: Float, singleRow: Boolean): HandGrid {
    val w = width.coerceIn(1f, areaWidth.coerceAtLeast(1f)); val h = w * 132f / 92f
    if (singleRow) return HandGrid(count.coerceAtLeast(1), 1, w, h, count * (w + HandLayout.GAP) - HandLayout.GAP > areaWidth)
    val columns = ((areaWidth + 4f) / (w + 4f)).toInt().coerceIn(1, count.coerceAtLeast(1))
    val rows = (count + columns - 1) / columns
    return HandGrid(columns, rows, w, h, rows * (h + 4f) - 4f > areaHeight)
}

@Composable
internal fun rememberPinchKey(place: String): String {
    val context = LocalContext.current; val c: Configuration = LocalConfiguration.current
    return remember(place, c.screenWidthDp, c.screenHeightDp) { ChimeraPinch.load(context); ChimeraPinch.key(place, c.screenWidthDp, c.screenHeightDp) }
}

/**
 * Two fingers resize the cards. [shown]: the card width on screen now, where the pinch starts from; [fitted]: the width that
 * fits the screen. One finger is left alone, so scrolling, tapping and holding work as before.
 */
internal fun Modifier.chimeraPinch(key: String, shown: () -> Float, fitted: () -> Float?, onEnd: () -> Unit = {}): Modifier = composed {
    val show by rememberUpdatedState(shown); val fit by rememberUpdatedState(fitted); val end by rememberUpdatedState(onEnd)
    pointerInput(key) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var w = 0f
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } >= 2) {
                    val factor = event.calculateZoom()
                    if (factor != 1f) {
                        if (w <= 0f) w = show()
                        w = (w * factor).coerceIn(ChimeraPinch.MIN, maxOf(ChimeraPinch.MIN, size.width.toDp().value))
                        ChimeraPinch.set(key, w)
                    }
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
            if (w > 0f) { ChimeraPinch.finish(key, fit()); end() }
        }
    }
}

/** Under cards you resized: back to fitting the screen. */
@Composable
internal fun ChimeraFitButton(key: String) {
    if (ChimeraPinch.width(key) == null) return
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, Mint.copy(alpha = 0.5f), RoundedCornerShape(12.dp)).clickable { ChimeraPinch.fit(key) }
            .heightIn(min = 48.dp).padding(horizontal = 18.dp).testTag("chimera-fit-cards"), contentAlignment = Alignment.Center) {
            Text("FIT TO SCREEN", color = Mint, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}
