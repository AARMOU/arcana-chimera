package com.arcanatable

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Owner, Dec 19 (rules judge, offline): why something happened in a game.
 *
 * The Forge host works out the reason while the engine moves a card (state-based actions with their numbers, the legend
 * rule, a cost, the spell or ability that resolved, a commander going home) and puts it in that log line's details as
 * "⚖ <sentence> ⟦<rule>|<topic>⟧". The game log shows it as a WHY box; tapping the rule shows Wizards' own text for it
 * from the Comprehensive Rules the player downloaded once (Rules in the menu), so it works with no connection.
 */
object ChimeraJudge {

    class Reason(val text: String, val rule: String, val topic: String)

    fun isJudgeLine(line: String): Boolean = line.startsWith("⚖ ")

    fun parse(line: String): Reason? {
        if (!isJudgeLine(line)) return null
        val open = line.lastIndexOf(" ⟦")
        val close = line.lastIndexOf('⟧')
        if (open < 0 || close < open) return Reason(line.removePrefix("⚖ ").trim(), "", "")
        val tag = line.substring(open + 2, close)
        return Reason(line.substring(2, open).trim(), tag.substringBefore('|').trim(), tag.substringAfter('|', "").trim())
    }

    /**
     * The rule's own text from the Comprehensive Rules: the rule's line in the rules body (not the contents at the top)
     * and its first subrules, at most [max] lines. Empty when the rule isn't there, or (for the numbered state-based
     * actions and commander rules, which Wizards renumbers now and then) when that line no longer talks about [topic].
     */
    fun excerpt(rules: List<String>, rule: String, topic: String = "", max: Int = 4): List<String> {
        if (rule.isEmpty()) return emptyList()
        val key = if (rule.last().isLetter()) rule else "$rule."
        var start = -1
        for (i in rules.indices) if (rules[i].trim().substringBefore(' ') == key) start = i // the last one is the body
        if (start < 0) return emptyList()
        val out = ArrayList<String>()
        var i = start
        while (i < rules.size && out.size < max) {
            val line = rules[i++].trim()
            if (line.isEmpty() || line.startsWith("Example:")) continue
            if (!line.startsWith(rule)) break // the next rule
            out += line
        }
        val word = topic.lowercase(Locale.ROOT).substringBefore(' ').trimEnd('s')
        val renumberable = rule.startsWith("704.5") || rule.startsWith("714.") || rule.startsWith("903.")
        if (renumberable && word.isNotEmpty() && out.none { it.lowercase(Locale.ROOT).contains(word) }) return emptyList()
        return out
    }

    /** The glossary entry for [topic] ("Sacrifice", "Legend Rule"...), or null. */
    fun glossary(rules: List<String>, topic: String): String? {
        val term = when (topic.lowercase(Locale.ROOT)) { "resolving" -> "resolve"; "" -> return null; else -> topic.lowercase(Locale.ROOT) }
        var g = -1
        for (i in rules.indices) if (rules[i].trim().equals("Glossary", ignoreCase = true)) g = i
        if (g < 0) return null
        for (i in g + 1 until rules.size) {
            if (!rules[i].trim().equals(term, ignoreCase = true)) continue
            val body = ArrayList<String>()
            var k = i + 1
            while (k < rules.size && rules[k].isNotBlank() && body.size < 4) { body += rules[k].trim(); k++ }
            return body.joinToString(" ").takeIf { it.isNotEmpty() }
        }
        return null
    }

    @Volatile private var cached: Pair<Long, List<String>>? = null

    /** The downloaded Comprehensive Rules (RulesLookupDialog's copy), or empty. Read once per download. */
    fun rules(file: File): List<String> {
        if (!file.exists()) return emptyList()
        val stamp = file.lastModified()
        cached?.let { (at, lines) -> if (at == stamp) return lines }
        val lines = runCatching { file.readLines() }.getOrNull().orEmpty()
        cached = stamp to lines
        return lines
    }
}

/** A "⚖" line from the game log's details: the reason, and on tap the rulebook's own text. */
@Composable
internal fun ChimeraJudgeLine(line: String, modifier: Modifier = Modifier) {
    val reason = remember(line) { ChimeraJudge.parse(line) } ?: return
    var open by rememberSaveable(line) { mutableStateOf(false) }
    val context = LocalContext.current
    val rules by produceState(emptyList<String>(), open) {
        if (open) value = withContext(Dispatchers.IO) { ChimeraJudge.rules(File(context.filesDir, "magic-comprehensive-rules.txt")) }
    }
    Column(modifier.fillMaxWidth().padding(start = 10.dp, top = 3.dp, bottom = 3.dp).clip(RoundedCornerShape(8.dp))
        .background(Color(0xFF22303A)).clickable { open = !open }.padding(8.dp)) {
        StudioText("ChimeraJudge.Text.1", "Dialogs and overlays", true,
            "⚖ WHY" + if (reason.rule.isNotEmpty()) " · RULE ${reason.rule} ${if (open) "▲" else "▼"}" else "",
            color = CounterGold, fontSize = 10.sp, fontWeight = FontWeight.Black)
        StudioText("ChimeraJudge.Text.2", "Dialogs and overlays", true, reason.text, color = SoftWhite, fontSize = 12.sp, lineHeight = 16.sp,
            modifier = Modifier.padding(top = 2.dp))
        if (open) {
            val excerpt = remember(rules, reason) { ChimeraJudge.excerpt(rules, reason.rule, reason.topic) }
            val glossary = remember(rules, reason) { ChimeraJudge.glossary(rules, reason.topic) }
            when {
                rules.isEmpty() -> StudioText("ChimeraJudge.Text.3", "Dialogs and overlays", true,
                    "To read the official rule here, download the Comprehensive Rules once (Rules, in the menu). After that it works offline.",
                    color = Muted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 6.dp))
                else -> {
                    for (ruleLine in excerpt) {
                        StudioText("ChimeraJudge.Text.4", "Dialogs and overlays", true, ruleLine, color = Muted, fontSize = 11.sp, lineHeight = 15.sp,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                    val term = reason.topic.take(1).uppercase(Locale.ROOT) + reason.topic.drop(1)
                    if (glossary != null) {
                        StudioText("ChimeraJudge.Text.5", "Dialogs and overlays", true, "$term: $glossary",
                            color = Muted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (excerpt.isEmpty() && glossary == null) StudioText("ChimeraJudge.Text.6", "Dialogs and overlays", true,
                        "Rule ${reason.rule} isn't in your copy of the rules; it may be numbered differently. Search for it under Rules.",
                        color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}
