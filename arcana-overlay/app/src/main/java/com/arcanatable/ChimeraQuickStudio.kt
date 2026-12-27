package com.arcanatable

// CHIMERA OVERLAY (not Arcana source). Owner, Nov 29: Studio during games with other people, as a small panel over the
// table. The full editor takes over the screen, so it still waits until the game ends (others would be kept waiting).
// Only instant settings are here: what shows on screen, sizes, the hand drawer's opacity and the turn label. They save
// as you change them (no APPLY), and the panel closes by itself when the game needs you.

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal object ChimeraQuickStudio {
    /** Open from any Studio entry point (⋮ menu, Settings) during a game with other people. */
    var open by mutableStateOf(false)
}

/**
 * The Quick Studio panel: the bottom of the screen, the table still visible above it. Tapping above it closes it.
 * [needsYou] is true while the game waits on this player (their priority or choice, auto-pass off); when it turns
 * true the panel closes so nobody is kept waiting. Opened while it is already true, the panel says so at the top.
 */
@Composable
internal fun ChimeraQuickStudioSheet(studio: StudioControlsRuntime, look: StudioLookHost, needsYou: Boolean) {
    val close = { ChimeraQuickStudio.open = false }
    var wasNeeded by remember { mutableStateOf(needsYou) }
    LaunchedEffect(needsYou) {
        if (needsYou && !wasNeeded) { StudioLog.add("Quick Studio closed: the game needs you"); close() }
        wasNeeded = needsYou
    }
    val project = studio.project()
    Box(Modifier.fillMaxSize().testTag("chimera-quick-studio")) {
        Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null, onClick = close))
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.58f)
            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)).background(darkTableColors.panel)
            .clickable(interactionSource = null, indication = null) {}
            .navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Quick Studio", color = StudioEditorRequests.chromeGold, fontSize = 16.sp, fontWeight = FontWeight.Black)
                    Text("Changes save as you make them. The full Studio opens after this game.", color = darkTableColors.muted, fontSize = 11.sp)
                }
                TextButton(onClick = close, modifier = Modifier.heightIn(min = 48.dp).testTag("chimera-quick-studio-close")) {
                    Text("CLOSE", color = darkTableColors.accent, fontWeight = FontWeight.Bold)
                }
            }
            if (needsYou) Text("The game is waiting on you", color = Color(0xFF101615), fontSize = 12.sp, fontWeight = FontWeight.Black,
                modifier = Modifier.padding(top = 4.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(darkTableColors.counter)
                    .clickable(onClick = close).padding(horizontal = 10.dp, vertical = 6.dp).testTag("chimera-quick-studio-waiting"))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 6.dp)) {
                QuickHeading("Show on screen")
                SCREEN_PIECES.forEach { (key, name) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, color = darkTableColors.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Switch(key !in project.hiddenPieces, { on ->
                            studio.quickChange { p -> p.copy(hiddenPieces = if (on) p.hiddenPieces - key else p.hiddenPieces + key) }
                        }, modifier = Modifier.testTag("chimera-quick-piece-$key"))
                    }
                }
                QuickHeading("Sizes")
                val now = look.read()
                QuickSlider("Cards on the table", now.cardSize, 0.75f..1.4f, "quick-card-size") { look.write(look.read().copy(cardSize = it)) }
                QuickSlider("Cards in your hand", now.handCards, 0.7f..1.4f, "quick-hand-size") { look.write(look.read().copy(handCards = it)) }
                QuickSlider("Buttons", now.buttons, 0.78f..1.3f, "quick-button-size") { look.write(look.read().copy(buttons = it)) }
                QuickSlider("Hand drawer opacity", ChimeraDrawer.opacity, 0f..1f, "quick-drawer-opacity") { ChimeraDrawer.set((it * 10f).roundToInt() / 10f) }
                QuickHeading("Turn label")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("both" to "R2 · T3", "round" to "Round", "turn" to "Turn", "hidden" to "Hidden").forEach { (mode, label) ->
                        val picked = project.turnLabel == mode
                        Text(label, color = if (picked) Color(0xFF101615) else darkTableColors.text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (picked) darkTableColors.accent else darkTableColors.raised)
                                .clickable { studio.quickChange { p -> p.copy(turnLabel = mode) } }
                                .padding(horizontal = 12.dp, vertical = 12.dp).testTag("chimera-quick-turn-$mode"))
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickHeading(text: String) {
    Text(text, color = StudioEditorRequests.chromeGold, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
}

@Composable
private fun QuickSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, tag: String, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = darkTableColors.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text("${(value * 100f).roundToInt()}%", color = darkTableColors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Slider(value.coerceIn(range.start, range.endInclusive), onChange, valueRange = range, modifier = Modifier.testTag(tag))
    }
}
