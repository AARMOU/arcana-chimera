package com.arcanatable

import java.io.InputStream
import java.util.Locale

/**
 * Owner, Dec 19 (power level): a Commander deck's bracket, shown in the deck builder and next to each player in online
 * rooms. Same rules and lists as Forge's CommanderBracketCalculator (assets/argentum/commander-bracket.tsv, written by
 * ForgeCatalogExport), so the app and the engine never disagree:
 * - any mass land denial, any chained extra turn, 4+ extra turns, 4+ Game Changers or an early-game 2-card combo: 4
 * - 1–3 Game Changers, 3 extra turns or a late-game 2-card combo: 3
 * - 2 extra turns: 2
 * The result is a minimum: a deck with nothing flagged shows "Bracket 1–2", since only its owner knows how tuned it is.
 * Bracket 5 (cEDH) is a table agreement, never computed.
 */
object ChimeraBracket {

    class Combo(val early: Boolean, val a: String, val b: String)

    class Result(
        val bracket: Int,
        val gameChangers: List<String>,
        val massLandDenial: List<String>,
        val extraTurns: List<String>,
        val chainedExtraTurns: List<String>,
        val combos: List<Combo>,
    ) {
        /** "Bracket 3 · Upgraded"; nothing flagged reads "Bracket 1–2". */
        val label: String get() = if (bracket <= 1) "Bracket 1–2" else "Bracket $bracket · ${NAMES[bracket]}"

        /** Short tag for a lobby seat: "B3", or "B1–2". */
        val short: String get() = if (bracket <= 1) "B1–2" else "B$bracket"

        /** Why, one line each, most serious first. Empty when nothing is flagged. */
        val reasons: List<String> get() = buildList {
            if (massLandDenial.isNotEmpty()) add("Mass land denial (Bracket 4): ${massLandDenial.joinToString()}")
            if (chainedExtraTurns.isNotEmpty()) add("Chained extra turns (Bracket 4): ${chainedExtraTurns.joinToString()}")
            val early = combos.filter { it.early }
            if (early.isNotEmpty()) add("Early two-card combo${s(early.size)} (Bracket 4): ${early.joinToString("; ") { "${it.a} + ${it.b}" }}")
            if (gameChangers.isNotEmpty()) add("${gameChangers.size} Game Changer${s(gameChangers.size)} (Bracket ${if (gameChangers.size >= 4) 4 else 3}): ${gameChangers.joinToString()}")
            if (extraTurns.size >= 2) add("${extraTurns.size} extra-turn cards (Bracket ${when { extraTurns.size >= 4 -> 4; extraTurns.size >= 3 -> 3; else -> 2 }}): ${extraTurns.joinToString()}")
            else if (extraTurns.size == 1) add("1 extra-turn card (doesn't raise the bracket): ${extraTurns[0]}")
            val late = combos.filter { !it.early }
            if (late.isNotEmpty()) add("Late two-card combo${s(late.size)} (Bracket 3): ${late.joinToString("; ") { "${it.a} + ${it.b}" }}")
        }

        private fun s(n: Int) = if (n == 1) "" else "s"
    }

    private val NAMES = arrayOf("", "Exhibition", "Core", "Upgraded", "Optimized", "cEDH")

    private class Lists(
        val gameChangers: Map<String, String>,
        val massLandDenial: Map<String, String>,
        val extraTurns: Map<String, String>,
        val chainedExtraTurns: Map<String, String>,
        val combos: List<Combo>,
    ) {
        val empty get() = gameChangers.isEmpty() && combos.isEmpty()
    }

    @Volatile private var lists: Lists? = null

    private fun key(name: String) = cardKey(name) // accents and all: Lórien = Lorien (owner, Dec 20)

    private fun parse(lines: Sequence<String>): Lists {
        val g = HashMap<String, String>(); val d = HashMap<String, String>(); val t = HashMap<String, String>(); val c = HashMap<String, String>()
        val combos = ArrayList<Combo>()
        for (line in lines) {
            val parts = line.split('\t')
            when {
                parts.size == 2 -> when (parts[0]) {
                    "G" -> g[key(parts[1])] = parts[1]
                    "D" -> d[key(parts[1])] = parts[1]
                    "T" -> t[key(parts[1])] = parts[1]
                    "C" -> c[key(parts[1])] = parts[1]
                }
                parts.size == 3 && (parts[0] == "early" || parts[0] == "late") -> combos += Combo(parts[0] == "early", parts[1], parts[2])
            }
        }
        return Lists(g, d, t, c, combos)
    }

    private fun lists(open: (String) -> InputStream?): Lists = lists ?: synchronized(this) {
        lists ?: (runCatching { open("argentum/commander-bracket.tsv")?.bufferedReader()?.useLines { parse(it) } }.getOrNull()
            ?: Lists(emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyList()))
            .also { if (!it.empty) lists = it } // an unreadable list is retried next time
    }

    /** Whether the bracket lists are there (an older engine build has none); callers hide the bracket when not. */
    fun available(open: (String) -> InputStream? = ChimeraFormats.assetOpener): Boolean = !lists(open).empty

    /** [cards]: every card name in the deck, commanders included. Counts don't matter. Null when the lists are missing. */
    fun of(cards: Collection<String>, open: (String) -> InputStream? = ChimeraFormats.assetOpener): Result? {
        val l = lists(open)
        if (l.empty) return null
        val names = HashSet<String>()
        for (card in cards) { // the full name and each face of a two-faced card, as Forge's getAllSearchableNames
            names += key(card)
            if (" // " in card) card.split(" // ").forEach { names += key(it) }
        }
        fun find(source: Map<String, String>) = names.mapNotNull { source[it] }.distinct().sorted()
        val gc = find(l.gameChangers); val mld = find(l.massLandDenial); val et = find(l.extraTurns); val cet = find(l.chainedExtraTurns)
        val combos = l.combos.filter { key(it.a) in names && key(it.b) in names }
        var bracket = 1
        if (mld.isNotEmpty() || cet.isNotEmpty() || et.size >= 4 || gc.size >= 4 || combos.any { it.early }) bracket = 4
        else if (gc.isNotEmpty() || et.size >= 3 || combos.isNotEmpty()) bracket = 3
        else if (et.size >= 2) bracket = 2
        return Result(bracket, gc, mld, et, cet, combos.sortedBy { "${it.a} + ${it.b}".lowercase(Locale.ROOT) })
    }

    fun of(draft: DeckDraft): Result? = of(draft.commanders + listOfNotNull(draft.companion) + draft.main.map { it.name })
}
