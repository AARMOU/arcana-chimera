package com.arcanatable

// CHIMERA OVERLAY (not Arcana source). Owner, Nov 30: "there doesn't seem to be much in terms of being able to read
// what is being played to be able to counter spells" ... "Like mtg arena".
//
// Owner, Nov 30 (second pass): the big card opened every time and covered the permanent pop-ups at the top ("way too
// intrusive"). Now a one-line bar sits low on the table, above your hand: who cast what, its cost, what it targets (red
// when that's you or yours) and RESOLVE. Tap the bar to read the card: the big view (picture, name, cost, type, full
// rules text, the rest of the stack) opens just above the bar, with RESOLVE and RESPOND; ▾ closes it again.
// RESPOND opens your hand (cards you can use now glow). Options › "Show other players' spells" switches it all off
// (the stack pile and the 2-second popup as before).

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
    /** The stack (item ids, joined) the player opened the big card for; a changed stack closes it again. */
    var openFor by mutableStateOf<String?>(null)
    /** Which stack item is in front (by id); null: the top one. */
    var frontId by mutableStateOf<String?>(null)

    private val RED = Color(0xFFFF5C5C)
    val targetRed: Color get() = RED

    /** The stack, top first, when it should be shown big: someone else's spell or ability is on it. */
    fun items(stack: List<ArgentumStackItem>): List<ArgentumStackItem> =
        if (ChimeraAssist.spotlight.value && stack.any { !it.isYours }) stack else emptyList()

    fun key(stack: List<ArgentumStackItem>): String = stack.joinToString("|") { it.id }
}

/** Is the spell bar on screen? The stack pile, the 2-second popup and the targeting note step aside while it is. */
internal val TableController.chimeraSpotlightShowing: Boolean
    get() = argentumEnabled && !homeOpen && gameInProgress && ChimeraSpotlight.items(argentumSnapshot?.stack.orEmpty()).isNotEmpty()

@Composable
internal fun BoxScope.ChimeraStackSpotlight(t: TableController) {
    val snapshot = t.argentumSnapshot
    val stack = snapshot?.stack.orEmpty()
    val items = ChimeraSpotlight.items(stack)
    if (!(t.argentumEnabled && !t.homeOpen && t.gameInProgress && items.isNotEmpty() && snapshot != null)) return
    val key = ChimeraSpotlight.key(stack)
    val open = ChimeraSpotlight.openFor == key
    val top = items.first()
    val front = items.firstOrNull { it.id == ChimeraSpotlight.frontId } ?: top
    val myPriority = snapshot.priorityPlayer == t.localSeat && "PassPriority" in t.argentumLegalTypes &&
        !t.argentumAwaitingUpdate && (t.argentumPendingDecision == null || t.argentumPendingDecision?.optString("type") == "PlayCardDecision")
    val canAnswer = myPriority && !ChimeraAssist.nothingToDo(snapshot.legalActions)
    val alerts = snapshot.incomingAlerts()
    fun hits(item: ArgentumStackItem) = alerts.firstOrNull { it.stackId == item.id }?.targets.orEmpty()
    val resolve: () -> Unit = { ChimeraSpotlight.frontId = null; ChimeraSpotlight.openFor = null; t.sendArgentumPriority() }
    val screen = LocalConfiguration.current
    val width = minOf(screen.screenWidthDp - 16f, 460f).dp
    Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 132.dp).width(width), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AnimatedVisibility(open, enter = fadeIn() + scaleIn(initialScale = 0.92f), exit = fadeOut() + scaleOut(targetScale = 0.95f)) {
            SpotlightCard(t, items, front, hits(front), myPriority, canAnswer, resolve)
        }
        // The bar: always there while someone else's spell or ability is on the stack.
        val hitTop = hits(top)
        val seat = TurnColors.forSeat(top.isYours)
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).shadow(8.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp))
            .background(Color(0xF0101615)).border(1.5.dp, if (hitTop.isNotEmpty()) ChimeraSpotlight.targetRed else seat, RoundedCornerShape(22.dp))
            .clickable { ChimeraSpotlight.openFor = if (open) null else key }
            .semantics { contentDescription = "${top.controllerName} cast ${top.name}. Tap to read it." }
            .padding(start = 12.dp, end = 4.dp).testTag("chimera-spotlight-bar"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (top.isYours) "YOU" else top.controllerName.uppercase(), color = seat, fontSize = 11.sp, fontWeight = FontWeight.Black,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 90.dp))
            Text(top.name, color = SoftWhite, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            if (top.manaCost.isNotBlank()) ManaCostPips(top.manaCost)
            val aim = when { hitTop.isNotEmpty() -> "→ " + hitTop.joinToString(", "); top.targetNames.isNotEmpty() -> "→ " + top.targetNames.joinToString(", "); else -> "" }
            if (aim.isNotEmpty()) Text(aim, color = if (hitTop.isNotEmpty()) ChimeraSpotlight.targetRed else Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).testTag("chimera-spotlight-targets"))
            if (items.size > 1) Text("+${items.size - 1}", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(0.01f))
            Text(if (open) "▾" else "▴", color = Muted, fontSize = 14.sp, fontWeight = FontWeight.Black)
            if (myPriority) SpotlightButton("RESOLVE", strong = true, enabled = true, modifier = Modifier.padding(vertical = 4.dp).widthIn(min = 96.dp).testTag("chimera-spotlight-resolve"), onClick = resolve)
        }
    }
}

/** The big card, opened from the bar: picture, name, cost, type, full rules text, the rest of the stack, and your answer. */
@Composable
private fun SpotlightCard(t: TableController, items: List<ArgentumStackItem>, front: ArgentumStackItem, hitsMe: List<String>,
                          myPriority: Boolean, canAnswer: Boolean, resolve: () -> Unit) {
    val index = items.indexOf(front)
    val others = items.filter { it.id != front.id }
    val screen = LocalConfiguration.current
    val artWidth = minOf(screen.screenWidthDp * 0.32f, 132f).dp
    var zoom by remember { mutableStateOf<PickCard?>(null) }
    val seat = TurnColors.forSeat(front.isYours)
    Column(Modifier.fillMaxWidth().shadow(14.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
        .background(Color(0xF2101615)).border(1.5.dp, seat, RoundedCornerShape(16.dp)).testTag("chimera-spotlight")) {
        Row(Modifier.fillMaxWidth().background(seat).padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text((if (front.isYours) "YOU" else front.controllerName.uppercase()) + if (front.typeLine.contains("ability", ignoreCase = true)) " · ABILITY" else " CAST",
                color = TurnColors.OnColor, fontSize = 12.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (items.size > 1) Text("${index + 1} of ${items.size}" + if (index == 0) " · resolves next" else "", color = TurnColors.OnColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text("  ▾", color = TurnColors.OnColor, fontSize = 16.sp, fontWeight = FontWeight.Black,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { ChimeraSpotlight.openFor = null }.padding(horizontal = 6.dp).testTag("chimera-spotlight-shrink"))
        }
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(artWidth).aspectRatio(0.716f).clip(RoundedCornerShape(8.dp)).border(2.dp, seat, RoundedCornerShape(8.dp))
                .clickable { zoom = front.pick() }.testTag("chimera-spotlight-card")) { PickFace(front.pick(), Modifier.fillMaxWidth().aspectRatio(0.716f)) }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(front.name, color = SoftWhite, fontSize = 16.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (front.manaCost.isNotBlank()) { Spacer(Modifier.width(6.dp)); ManaCostPips(front.manaCost) }
                }
                if (front.typeLine.isNotBlank()) Text(front.typeLine, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 2.dp))
                val rules = front.oracleText.ifBlank { "Tap the picture to read the card." }
                Box(Modifier.padding(top = 6.dp).heightIn(max = 170.dp).verticalScroll(rememberScrollState())) { ManaSymbolText(rules, SoftWhite, 14.sp) }
            }
        }
        if (hitsMe.isNotEmpty() || front.targetNames.isNotEmpty()) {
            val line = if (hitsMe.isNotEmpty()) "TARGETS " + hitsMe.joinToString(", ") else "Targets " + front.targetNames.joinToString(", ")
            Text("→ $line", color = if (hitsMe.isNotEmpty()) Color.White else SoftWhite, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth().background(if (hitsMe.isNotEmpty()) ChimeraSpotlight.targetRed.copy(alpha = 0.85f) else Color(0x33FFFFFF))
                    .padding(horizontal = 12.dp, vertical = 6.dp))
        }
        if (others.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEach { item ->
                Text(item.name, color = if (item.id == front.id) TurnColors.OnColor else TurnColors.forSeat(item.isYours), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).clip(RoundedCornerShape(10.dp))
                        .background(if (item.id == front.id) TurnColors.forSeat(item.isYours) else Color(0x22FFFFFF))
                        .clickable { ChimeraSpotlight.frontId = item.id }.padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
        if (myPriority) Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SpotlightButton(if (canAnswer) "RESPOND" else "NOTHING TO RESPOND WITH", strong = false, enabled = canAnswer, modifier = Modifier.weight(1f).testTag("chimera-spotlight-respond")) {
                ChimeraSpotlight.openFor = null; t.showHand = true
            }
            SpotlightButton("RESOLVE", strong = true, enabled = true, modifier = Modifier.weight(1f), onClick = resolve)
        } else {
            val waiting = t.argentumSnapshot?.let { s -> s.players.getOrNull(s.priorityPlayer)?.name }
            Text(if (waiting != null) "Waiting for $waiting…" else "Waiting…", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
        }
    }
    zoom?.let { PickZoom(it) { zoom = null } }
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
