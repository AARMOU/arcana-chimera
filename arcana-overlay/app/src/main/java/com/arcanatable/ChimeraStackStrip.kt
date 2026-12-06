package com.arcanatable

// CHIMERA OVERLAY (not Arcana source). Owner, Dec 2: the Status & stack strip stays concise, one short line:
// "Bello · Goreclaw", "Pantlaza · Zacama ability → your Copter" (the target in red when it's you or yours),
// "You · Starfield Vocalist (warp)", "+2" when more is stacked. Tap it to read the card: picture, name, cost, type,
// how it was cast, who, its targets and its rules text (an ability: what it will do), with the rest of the stack
// underneath to switch between. Tap the picture for it full screen.

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal object ChimeraStackStrip {
    val TargetRed = Color(0xFFFF5C5C)

    fun isAbility(item: ArgentumStackItem): Boolean = item.typeLine.contains("ability", ignoreCase = true)

    /** "You" or the player's name. */
    fun who(item: ArgentumStackItem): String = if (item.isYours) "You" else item.controllerName.ifBlank { "Player" }

    /** "Goreclaw", "Zacama ability", "Starfield Vocalist (warp)". */
    fun what(item: ArgentumStackItem): String = buildString {
        append(item.name)
        if (isAbility(item)) append(" ability")
        if (item.castMode.isNotBlank()) append(" (").append(item.castMode).append(")")
    }

    /** Each target as it reads on the strip: "you", "your Copter", or the card or player's name. */
    fun targets(item: ArgentumStackItem): List<Pair<String, Boolean>> = item.targetNames.mapIndexed { i, name ->
        val yours = item.targetYours.getOrNull(i) == true
        val isPlayer = item.targetIsPlayer.getOrNull(i) == true
        (if (yours) (if (isPlayer) "you" else "your $name") else name) to yours
    }
}

/** The strip's stack line: one short line for the top of the stack, "+N" for the rest. Tap to read the card. */
@Composable
internal fun ChimeraStackStripLine(stack: List<ArgentumStackItem>) {
    if (stack.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val top = stack.first()
    val aims = ChimeraStackStrip.targets(top)
    val line = buildAnnotatedString {
        withStyle(SpanStyle(color = TurnColors.forSeat(top.isYours), fontWeight = FontWeight.Black)) { append(ChimeraStackStrip.who(top)) }
        withStyle(SpanStyle(color = Muted)) { append(" · ") }
        withStyle(SpanStyle(color = SoftWhite, fontWeight = FontWeight.Bold)) { append(ChimeraStackStrip.what(top)) }
        if (aims.isNotEmpty()) {
            withStyle(SpanStyle(color = Muted)) { append(" → ") }
            aims.forEachIndexed { i, (label, yours) ->
                if (i > 0) withStyle(SpanStyle(color = Muted)) { append(", ") }
                withStyle(SpanStyle(color = if (yours) ChimeraStackStrip.TargetRed else Muted, fontWeight = if (yours) FontWeight.Bold else FontWeight.Normal)) { append(label) }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 32.dp).clip(RoundedCornerShape(8.dp)).background(PanelLight)
        .clickable { open = true }
        .semantics { contentDescription = "${ChimeraStackStrip.who(top)} · ${ChimeraStackStrip.what(top)}. Tap to read it." }
        .padding(horizontal = 8.dp, vertical = 5.dp).testTag("argentum-stack"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("STACK", color = CounterGold, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 0.6.sp)
        Text(line, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).testTag("chimera-stack-line"))
        if (stack.size > 1) Text("+${stack.size - 1}", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
    if (open) ChimeraStackCardDialog(stack) { open = false }
}

/** The card behind a stack entry, read in full; the rest of the stack below it to switch between. */
@Composable
internal fun ChimeraStackCardDialog(stack: List<ArgentumStackItem>, onDismiss: () -> Unit) {
    var frontId by remember { mutableStateOf(stack.firstOrNull()?.id) }
    var zoom by remember { mutableStateOf<PickCard?>(null) }
    val front = stack.firstOrNull { it.id == frontId } ?: stack.firstOrNull() ?: run { onDismiss(); return }
    val index = stack.indexOf(front)
    val seat = TurnColors.forSeat(front.isYours)
    val screen = LocalConfiguration.current
    val artWidth = minOf(screen.screenWidthDp * 0.34f, 140f).dp
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth(0.94f).clip(RoundedCornerShape(16.dp)).background(Color(0xF7101615))
            .border(1.5.dp, seat, RoundedCornerShape(16.dp)).testTag("chimera-stack-card")) {
            Row(Modifier.fillMaxWidth().background(seat).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val verb = when {
                    ChimeraStackStrip.isAbility(front) -> if (front.typeLine.contains("trigger", ignoreCase = true)) "TRIGGERED" else "ACTIVATED"
                    front.castMode.isNotBlank() -> "CAST · ${front.castMode.uppercase()}"
                    else -> "CAST"
                }
                Text("${ChimeraStackStrip.who(front).uppercase()} · $verb", color = TurnColors.OnColor, fontSize = 12.sp, fontWeight = FontWeight.Black,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(if (stack.size > 1) "${index + 1} of ${stack.size}" + if (index == 0) " · resolves next" else "" else "resolves next",
                    color = TurnColors.OnColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val pick = PickCard(front.id, front.name, front.imageUrl, front.typeLine, group = "Stack", groupOrder = 0, isYou = front.isYours, detail = front.controllerName)
                Box(Modifier.width(artWidth).aspectRatio(0.716f).clip(RoundedCornerShape(8.dp)).border(2.dp, seat, RoundedCornerShape(8.dp))
                    .clickable { zoom = pick }.testTag("chimera-stack-card-picture")) { PickFace(pick, Modifier.fillMaxWidth().aspectRatio(0.716f)) }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(front.name, color = SoftWhite, fontSize = 16.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false))
                        if (front.manaCost.isNotBlank()) { Spacer(Modifier.width(6.dp)); ManaCostPips(front.manaCost) }
                    }
                    if (front.typeLine.isNotBlank()) Text(front.typeLine, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 2.dp))
                    val rules = front.stackText.ifBlank { front.oracleText }.ifBlank { "Tap the picture to read the card." }
                    Box(Modifier.padding(top = 6.dp).heightIn(max = 200.dp).verticalScroll(rememberScrollState())) { ManaSymbolText(rules, SoftWhite, 14.sp) }
                }
            }
            val aims = ChimeraStackStrip.targets(front)
            if (aims.isNotEmpty()) {
                val hitsYou = aims.any { it.second }
                Text("Targets " + aims.joinToString(", ") { it.first }, color = if (hitsYou) Color.White else SoftWhite, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth().background(if (hitsYou) ChimeraStackStrip.TargetRed.copy(alpha = 0.85f) else Color(0x33FFFFFF))
                        .padding(horizontal = 12.dp, vertical = 6.dp).testTag("chimera-stack-card-targets"))
            }
            if (stack.size > 1) Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("ON THE STACK · top resolves first", color = CounterGold, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 0.6.sp)
                stack.forEach { item ->
                    val here = item.id == front.id
                    Text("${ChimeraStackStrip.who(item)} · ${ChimeraStackStrip.what(item)}", color = if (here) TurnColors.OnColor else TurnColors.forSeat(item.isYours),
                        fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (here) TurnColors.forSeat(item.isYours) else Color(0x22FFFFFF))
                            .clickable { frontId = item.id }.padding(horizontal = 10.dp, vertical = 7.dp))
                }
            }
            Text("CLOSE", color = SoftWhite, fontSize = 13.sp, fontWeight = FontWeight.Black,
                modifier = Modifier.align(Alignment.End).padding(8.dp).heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onDismiss)
                    .padding(horizontal = 16.dp, vertical = 12.dp).testTag("chimera-stack-card-close"))
        }
    }
    zoom?.let { PickZoom(it) { zoom = null } }
}
