package com.arcanatable

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.max
import kotlin.math.min

/**
 * Owner, Dec 28 (screenshot of "Do you want to pay 3 life?"): Material's AlertDialog drew its second row of buttons over
 * the first when they didn't fit on one line, and wasted most of the window. Every question pop-up uses this instead:
 * no empty blocks, and buttons that are packed into rows and never overlap.
 */
@Composable
internal fun ChimeraAlertDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null, icon: (@Composable () -> Unit)? = null, title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null, shape: Shape = ChimeraPopup.SHAPE, containerColor: Color = AlertDialogDefaults.containerColor,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor, titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor, tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    properties: DialogProperties = DialogProperties()) {
    Dialog(onDismissRequest, DialogProperties(dismissOnBackPress = properties.dismissOnBackPress, dismissOnClickOutside = properties.dismissOnClickOutside,
        securePolicy = properties.securePolicy, usePlatformDefaultWidth = false)) {
        ChimeraAlertContent(confirmButton, modifier, dismissButton, icon, title, text, containerColor, iconContentColor, titleContentColor, textContentColor, tonalElevation)
    }
}

@Composable
internal fun ChimeraAlertContent(confirmButton: @Composable () -> Unit, modifier: Modifier, dismissButton: (@Composable () -> Unit)?,
    icon: (@Composable () -> Unit)?, title: (@Composable () -> Unit)?, text: (@Composable () -> Unit)?, containerColor: Color,
    iconContentColor: Color, titleContentColor: Color, textContentColor: Color, tonalElevation: Dp) {
    val screen = LocalConfiguration.current
    CompositionLocalProvider(LocalPopupTap provides true, LocalPopupOutline provides true) {
        Surface(Modifier.width(min(screen.screenWidthDp * 0.92f, 480f).dp).heightIn(max = (screen.screenHeightDp * 0.92f).dp).then(modifier).testTag("chimera-popup"),
            shape = ChimeraPopup.SHAPE, color = containerColor, tonalElevation = tonalElevation) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp)) {
                icon?.let { CompositionLocalProvider(LocalContentColor provides iconContentColor) { Box(Modifier.align(Alignment.CenterHorizontally)) { it() } } }
                title?.let { t -> CompositionLocalProvider(LocalContentColor provides titleContentColor) {
                    ProvideTextStyle(MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)) { t() } } }
                text?.let { t -> CompositionLocalProvider(LocalContentColor provides textContentColor) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) { GapAbove(8.dp, Modifier.weight(1f, fill = false)) { t() } } } }
                PopupButtons(confirmButton, dismissButton ?: {})
            }
        }
    }
}

/** [content] with [gap] above it, or nothing at all when it draws nothing (a question with no extra text). */
@Composable
private fun GapAbove(gap: Dp, modifier: Modifier, content: @Composable () -> Unit) = Layout(content, modifier) { measurables, c ->
    val g = gap.roundToPx()
    val placed = measurables.map { it.measure(c.copy(minWidth = 0, minHeight = 0, maxHeight = if (c.hasBoundedHeight) max(0, c.maxHeight - g) else c.maxHeight)) }
    val h = placed.sumOf { it.height }
    layout(placed.maxOfOrNull { it.width } ?: 0, if (h == 0) 0 else h + g) { var y = g; placed.forEach { it.placeRelative(0, y); y += it.height } }
}

/** The pop-up's buttons: all on one line if they fit (Cancel, OK), else the answers first and the rest under them. */
@Composable
private fun PopupButtons(confirm: @Composable () -> Unit, dismiss: @Composable () -> Unit) =
    Layout(contents = listOf(confirm, dismiss), modifier = Modifier.padding(top = 6.dp)) { (yes, no), c ->
        val loose = c.copy(minWidth = 0, minHeight = 0)
        val a = yes.map { it.measure(loose) }.filter { it.width > 0 && it.height > 0 }
        val b = no.map { it.measure(loose) }.filter { it.width > 0 && it.height > 0 }
        val gap = 10.dp.roundToPx()
        val rows = ChimeraPopup.rows(a.map { it.width }, b.map { it.width }, c.maxWidth, gap)
        val all = a + b
        val heights = rows.map { r -> r.maxOf { all[it].height } }
        layout(c.maxWidth, heights.sum()) {
            var y = 0
            rows.forEachIndexed { i, r ->
                var x = max(0, c.maxWidth - r.sumOf { all[it].width } - gap * (r.size - 1))
                r.forEach { k -> all[k].placeRelative(x, y + (heights[i] - all[k].height) / 2); x += all[k].width + gap }
                y += heights[i]
            }
        }
    }

internal object ChimeraPopup {
    val SHAPE = RoundedCornerShape(18.dp)

    /** Which buttons share a line: numbers into the answers' widths followed by the other buttons' widths. */
    fun rows(answers: List<Int>, others: List<Int>, width: Int, gap: Int): List<List<Int>> {
        val w = answers + others
        val first = answers.indices.toList(); val rest = others.indices.map { it + answers.size }
        if (w.isEmpty()) return emptyList()
        if (w.sum() + gap * (w.size - 1) <= width) return listOf(rest + first)
        val rows = mutableListOf<MutableList<Int>>()
        for (group in listOf(first, rest)) {
            var used = Int.MAX_VALUE
            for (i in group) {
                if (used == Int.MAX_VALUE || used + gap + w[i] > width) { rows += mutableListOf(i); used = w[i] }
                else { rows.last() += i; used += gap + w[i] }
            }
        }
        return rows
    }
}

/** Groups buttons in the code without giving them a column of their own, so they pack together. */
@Composable
internal fun ChimeraButtonGroup(content: @Composable () -> Unit) = content()
