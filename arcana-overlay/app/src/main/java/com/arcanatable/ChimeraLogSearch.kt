package com.arcanatable

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Owner, Dec 28 ("I also want a search and filter feature for the game log"): find lines by any words in them (a card, a
 * player, "damage"), and show only yours, only opponents' or only some kinds of event.
 */
internal data class ChimeraLogFilter(val query: String = "", val yours: Boolean? = null, val kinds: Set<Kind> = emptySet()) {
    /** Kinds of event, by the type Forge gives each line. */
    enum class Kind(val label: String, val types: Set<String>) {
        SPELLS("Spells & abilities", setOf("stack_add", "stack_resolve", "effect_replaced")),
        COMBAT("Combat & damage", setOf("combat", "damage")),
        LIFE("Life", setOf("life")),
        LANDS("Lands", setOf("land")),
        MOVES("Cards moved", setOf("zone_change", "discard", "player_control")),
    }

    val active: Boolean get() = query.isNotBlank() || yours != null || kinds.isNotEmpty()

    private fun keeps(text: String, details: List<String>, isYours: Boolean?, type: String?): Boolean =
        (yours == null || isYours == yours) && (kinds.isEmpty() || kinds.any { type in it.types }) &&
            (query.isBlank() || matchesSearch(text + "\n" + details.joinToString("\n"), query))

    /** The lines to show, oldest first: those that match, each under its own turn's heading. */
    fun indices(entries: List<String>, ownership: List<Boolean?>?, turnMarkers: List<Boolean>?, types: List<String>?, details: List<List<String>>?): List<Int> {
        if (!active) return entries.indices.toList()
        val out = ArrayList<Int>()
        var heading = -1
        for (i in entries.indices) {
            if (turnMarkers?.getOrNull(i) == true) { heading = i; continue }
            if (!keeps(entries[i], details?.getOrNull(i).orEmpty(), ownership?.getOrNull(i), types?.getOrNull(i))) continue
            if (heading >= 0) { out += heading; heading = -1 }
            out += i
        }
        return out
    }
}

/** The whole game's log: Forge sends only the last 200 lines each time, so the app keeps the earlier ones. */
internal object ChimeraLogHistory {
    var lines by mutableStateOf<List<ArgentumLogLine>>(emptyList())
        private set

    fun record(latest: List<ArgentumLogLine>) { val next = merge(lines, latest); if (next != lines) lines = next }

    fun clear() { lines = emptyList() }

    /** Earlier lines, then [latest], which wins where they overlap (an undo rewrites the end of the log). */
    fun merge(kept: List<ArgentumLogLine>, latest: List<ArgentumLogLine>): List<ArgentumLogLine> {
        val from = latest.firstOrNull()?.index ?: return if (latest.isEmpty()) kept else latest
        if (from <= 0) return latest
        return (kept.takeWhile { it.index in 0 until from } + latest).takeLast(6000)
    }
}

/** The search box and the filter buttons at the top of the game log. */
@Composable
internal fun ChimeraLogSearchBar(filter: ChimeraLogFilter, engineGame: Boolean, onChange: (ChimeraLogFilter) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(filter.query, { onChange(filter.copy(query = it.take(60))) }, singleLine = true, shape = RoundedCornerShape(12.dp),
            textStyle = TextStyle(color = SoftWhite, fontSize = 14.sp),
            placeholder = { Text("Search cards, players, words…", color = Muted, fontSize = 13.sp) },
            trailingIcon = if (filter.query.isEmpty()) null else ({
                Box(Modifier.size(48.dp).clickable { onChange(filter.copy(query = "")) }.testTag("log-search-clear"), contentAlignment = Alignment.Center) { Text("✕", color = Muted, fontSize = 15.sp) }
            }), modifier = Modifier.fillMaxWidth().testTag("log-search"))
        if (engineGame) Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp).hintedHorizontalScroll(rememberScrollState()).testTag("log-filters"),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterButton("All", !filter.active) { onChange(ChimeraLogFilter()) }
            FilterButton("You", filter.yours == true) { onChange(filter.copy(yours = if (filter.yours == true) null else true)) }
            FilterButton("Opponents", filter.yours == false) { onChange(filter.copy(yours = if (filter.yours == false) null else false)) }
            ChimeraLogFilter.Kind.entries.forEach { k ->
                FilterButton(k.label, k in filter.kinds) { onChange(filter.copy(kinds = if (k in filter.kinds) filter.kinds - k else filter.kinds + k)) }
            }
        }
    }
}

@Composable
private fun FilterButton(label: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.clip(shape).background(if (on) Mint else Color.Transparent).border(1.dp, if (on) Mint else Muted.copy(alpha = 0.5f), shape)
        .clickable(role = Role.Button, onClick = onClick).semantics { selected = on }.heightIn(min = 48.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (on) Ink else SoftWhite, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
