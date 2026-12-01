package com.arcanatable

// CHIMERA OVERLAY (not Arcana source). Owner, Nov 30: "there doesn't seem to be much in terms of being able to read
// what is being played to be able to counter spells" ... "Like mtg arena".
//
// While another player's spell or ability is on the stack, it is shown large in the middle of the table: its picture,
// name, mana cost, type and full rules text, who cast it and what it targets (in red when that's you or yours).
// Everything else on the stack fans out behind it; tap one to bring it forward, tap the picture to see it full screen.
// RESOLVE lets the top item resolve when you have priority; RESPOND opens your hand (cards you can use now glow).
// The ▾ button shrinks it to a chip over the stack pile until the stack changes. Options › "Show other players'
// spells big" switches it off (the stack pile and the 2-second popup as before).

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object ChimeraSpotlight {
    /** The stack (top item ids, joined) the player shrank the spotlight for; a changed stack shows it again. */
    var shrunkFor by mutableStateOf<String?>(null)
    /** Which stack item is in front (by id); null: the top one. */
    var frontId by mutableStateOf<String?>(null)

    private val RED = Color(0xFFFF5C5C)
    val targetRed: Color get() = RED

    /** The stack, top first, when it should be shown big: someone else's spell or ability is on it. */
    fun items(stack: List<ArgentumStackItem>): List<ArgentumStackItem> =
        if (ChimeraAssist.spotlight.value && stack.any { !it.isYours }) stack else emptyList()

    fun key(stack: List<ArgentumStackItem>): String = stack.joinToString("|") { it.id }
}

/** Is the big card on screen (not shrunk)? The 2-second popup and the targeting note step aside while it is. */
internal val TableController.chimeraSpotlightShowing: Boolean
    get() {
        val stack = argentumSnapshot?.stack.orEmpty()
        return argentumEnabled && !homeOpen && gameInProgress && ChimeraSpotlight.items(stack).isNotEmpty() &&
            ChimeraSpotlight.shrunkFor != ChimeraSpotlight.key(stack)
    }

/** Is the spotlight shrunk to its chip (the stack pile then shows as before)? */
internal val TableController.chimeraSpotlightShrunk: Boolean
    get() {
        val stack = argentumSnapshot?.stack.orEmpty()
        return ChimeraSpotlight.items(stack).isNotEmpty() && ChimeraSpotlight.shrunkFor == ChimeraSpotlight.key(stack)
    }

@Composable
internal fun BoxScope.ChimeraStackSpotlight(t: TableController) {
    val snapshot = t.argentumSnapshot
    val stack = snapshot?.stack.orEmpty()
    val items = ChimeraSpotlight.items(stack)
    val key = ChimeraSpotlight.key(stack)
    val show = t.argentumEnabled && !t.homeOpen && t.gameInProgress && items.isNotEmpty()
    if (show && ChimeraSpotlight.shrunkFor == key) {
        // The chip: one tap brings the big card back.
        val top = items.first()
        Text("▴ ${top.controllerName}: ${top.name}" + if (items.size > 1) "  +${items.size - 1}" else "",
            color = TurnColors.OnColor, fontSize = 12.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 72.dp).widthIn(max = 300.dp).clip(RoundedCornerShape(16.dp))
                .background(TurnColors.forSeat(top.isYours)).clickable { ChimeraSpotlight.shrunkFor = null }
                .padding(horizontal = 14.dp, vertical = 8.dp).testTag("chimera-spotlight-chip"))
        return
    }
    AnimatedVisibility(show, Modifier.align(Alignment.TopCenter).padding(top = 64.dp),
        enter = fadeIn() + scaleIn(initialScale = 0.85f), exit = fadeOut() + scaleOut(targetScale = 0.9f)) {
        if (items.isEmpty()) return@AnimatedVisibility
        val front = items.firstOrNull { it.id == ChimeraSpotlight.frontId } ?: items.first()
        val index = items.indexOf(front)
        val others = items.filter { it.id != front.id }
        val myPriority = snapshot != null && snapshot.priorityPlayer == t.localSeat && "PassPriority" in t.argentumLegalTypes &&
            !t.argentumAwaitingUpdate && (t.argentumPendingDecision == null || t.argentumPendingDecision?.optString("type") == "PlayCardDecision")
        val canAnswer = myPriority && snapshot != null && !ChimeraAssist.nothingToDo(snapshot.legalActions)
        val alerts = snapshot?.incomingAlerts().orEmpty()
        val hitsMe = alerts.firstOrNull { it.stackId == front.id }?.targets.orEmpty()
        val screen = LocalConfiguration.current
        val panelWidth = minOf(screen.screenWidthDp * 0.94f, 420f).dp
        val artWidth = minOf(screen.screenWidthDp * 0.36f, 150f).dp
        var zoom by remember { mutableStateOf<PickCard?>(null) }
        val seat = TurnColors.forSeat(front.isYours)
        Column(Modifier.width(panelWidth).shadow(18.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
            .background(Color(0xF2101615)).border(2.dp, seat, RoundedCornerShape(16.dp))
            .semantics { contentDescription = "${front.controllerName} cast ${front.name}" }.testTag("chimera-spotlight")) {
            // Who cast it
            Row(Modifier.fillMaxWidth().background(seat).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text((if (front.isYours) "YOU" else front.controllerName.uppercase()) + if (front.typeLine.contains("ability", ignoreCase = true)) " · ABILITY" else " CAST",
                    color = TurnColors.OnColor, fontSize = 12.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (items.size > 1) Text("${index + 1} of ${items.size}" + if (index == 0) " · resolves next" else "", color = TurnColors.OnColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text("  ▾", color = TurnColors.OnColor, fontSize = 16.sp, fontWeight = FontWeight.Black,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { ChimeraSpotlight.shrunkFor = key }.padding(horizontal = 6.dp).testTag("chimera-spotlight-shrink"))
            }
            Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // The card itself, with the rest of the stack fanned behind it
                Box(Modifier.width(artWidth + (minOf(others.size, 3) * 10).dp)) {
                    others.take(3).forEachIndexed { i, o ->
                        Box(Modifier.offset(x = ((minOf(others.size, 3) - i) * 10).dp, y = 0.dp).width(artWidth).aspectRatio(0.716f)
                            .clip(RoundedCornerShape(8.dp)).border(1.dp, TurnColors.forSeat(o.isYours), RoundedCornerShape(8.dp))
                            .clickable { ChimeraSpotlight.frontId = o.id }) { PickFace(o.pick(), Modifier.fillMaxWidth().aspectRatio(0.716f)) }
                    }
                    Box(Modifier.width(artWidth).aspectRatio(0.716f).clip(RoundedCornerShape(8.dp)).border(2.dp, seat, RoundedCornerShape(8.dp))
                        .clickable { zoom = front.pick() }.testTag("chimera-spotlight-card")) { PickFace(front.pick(), Modifier.fillMaxWidth().aspectRatio(0.716f)) }
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(front.name, color = SoftWhite, fontSize = 17.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (front.manaCost.isNotBlank()) { Spacer(Modifier.width(6.dp)); ManaCostPips(front.manaCost) }
                    }
                    if (front.typeLine.isNotBlank()) Text(front.typeLine, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 2.dp))
                    val rules = front.oracleText.ifBlank { "Tap the picture to read the card." }
                    Box(Modifier.padding(top = 6.dp).heightIn(max = 190.dp).verticalScroll(rememberScrollState())) {
                        ManaSymbolText(rules, SoftWhite, 14.sp)
                    }
                }
            }
            // What it targets
            if (hitsMe.isNotEmpty() || front.targetNames.isNotEmpty()) {
                val line = if (hitsMe.isNotEmpty()) "TARGETS " + hitsMe.joinToString(", ") else "Targets " + front.targetNames.joinToString(", ")
                Text("→ $line", color = if (hitsMe.isNotEmpty()) Color.White else SoftWhite, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth().background(if (hitsMe.isNotEmpty()) ChimeraSpotlight.targetRed.copy(alpha = 0.85f) else Color(0x33FFFFFF))
                        .padding(horizontal = 12.dp, vertical = 6.dp).testTag("chimera-spotlight-targets"))
            }
            // The rest of the stack, in order, as a row of names
            if (others.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items.forEach { item ->
                    Text(item.name, color = if (item.id == front.id) TurnColors.OnColor else TurnColors.forSeat(item.isYours), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).clip(RoundedCornerShape(10.dp))
                            .background(if (item.id == front.id) TurnColors.forSeat(item.isYours) else Color(0x22FFFFFF))
                            .clickable { ChimeraSpotlight.frontId = item.id }.padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }
            // Your answer
            Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (myPriority) {
                    SpotlightButton(if (canAnswer) "RESPOND" else "NOTHING TO RESPOND WITH", strong = false, enabled = canAnswer, modifier = Modifier.weight(1f).testTag("chimera-spotlight-respond")) {
                        t.showHand = true
                    }
                    SpotlightButton("RESOLVE", strong = true, enabled = true, modifier = Modifier.weight(1f).testTag("chimera-spotlight-resolve")) {
                        ChimeraSpotlight.frontId = null
                        t.sendArgentumPriority()
                    }
                } else {
                    val waiting = snapshot?.players?.getOrNull(snapshot.priorityPlayer)?.name
                    Text(if (waiting != null) "Waiting for $waiting…" else "Waiting…", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(4.dp))
                }
            }
        }
        zoom?.let { PickZoom(it) { zoom = null } }
    }
}

@Composable
private fun SpotlightButton(label: String, strong: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val bg = when { !enabled -> Color(0x22FFFFFF); strong -> CounterGold; else -> Color(0x33FFFFFF) }
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(bg)
        .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier), contentAlignment = Alignment.Center) {
        Text(label, color = if (strong && enabled) TurnColors.OnColor else if (enabled) SoftWhite else Muted, fontSize = if (label.length > 12) 11.sp else 15.sp,
            fontWeight = FontWeight.Black, maxLines = 1, modifier = Modifier.padding(horizontal = 10.dp))
    }
}

private fun ArgentumStackItem.pick() = PickCard(id, name, imageUrl, typeLine, group = "Stack", groupOrder = 0, isYou = isYours, detail = controllerName)
