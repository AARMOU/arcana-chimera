package com.arcanatable

// CHIMERA OVERLAY (not Arcana source). Owner, Dec 19: 60-card formats, best-of-1, against the AI.
// Standard first, then "may as well incorporate the rest of the formats": Pioneer, Modern, Legacy, Vintage, Pauper.
// A format switch on Home (Commander and the six); the deck lists, the Play screen and the deck checks follow it.
// A 60-card deck is a saved deck labelled with its format (SavedDeck.tags), so saved decks keep their format.

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.arcanatable.engine.LocalSeat
import com.arcanatable.engine.OfflineSetup
import com.arcanatable.engine.ai.AiDifficulty
import java.io.InputStream
import java.util.Locale

internal object ChimeraFormats {
    const val COMMANDER = "Commander"

    /** The 60-card formats, in the order Home shows them (the same names as ArcanaForgeHost.SIXTY_CARD_FORMATS). */
    val SIXTY = listOf("Standard", "Pioneer", "Modern", "Legacy", "Vintage", "Pauper")

    /** Letters of formats-legal.tsv (ForgeCatalogExport). */
    private val LETTER = mapOf("Standard" to 'S', "Pioneer" to 'P', "Modern" to 'M', "Legacy" to 'L', "Vintage" to 'V', "Pauper" to 'U')

    /** Same text as ArcanaForgeHost.RANDOM_DECK_PREFIX: "@random:Modern" makes Forge build a random legal Modern deck. */
    const val RANDOM_DECK_PREFIX = "@random:"

    private const val PREFS = "arcana_options"
    private const val KEY_FORMAT = "chimera_format"
    private fun deckKey(format: String) = "chimera_deck_" + format.lowercase(Locale.ROOT)

    /** The format Home is on: Commander or one of [SIXTY]. */
    var format: String by mutableStateOf(COMMANDER)
        private set

    /** True while Home is on a 60-card format. */
    val on: Boolean get() = format != COMMANDER

    /** Bumped on every switch; the table overlay then puts that format's last deck back on Home. */
    var switches: Int by mutableIntStateOf(0)
        private set

    /** The deck to show on Home after a switch (that format's last deck), or null for none yet. */
    var deckAfterSwitch: String? = null
        private set

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_FORMAT, COMMANDER)
        // Dec 19 Standard builds saved "standard" / "commander"
        format = SIXTY.firstOrNull { it.equals(saved, ignoreCase = true) } ?: COMMANDER
    }

    /** Home's switch. Remembers the deck on Home for the format being left and brings back the new format's last deck. */
    fun choose(context: Context, newFormat: String, deckOnHome: String?) {
        load(context)
        if (newFormat == format || (newFormat != COMMANDER && newFormat !in SIXTY)) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(deckKey(format), deckOnHome).putString(KEY_FORMAT, newFormat).apply()
        deckAfterSwitch = prefs.getString(deckKey(newFormat), null)
        format = newFormat
        switches++
    }

    /** The 60-card format a saved deck is labelled with, or null for a Commander deck. */
    fun formatOf(deck: SavedDeck): String? = SIXTY.firstOrNull { f -> deck.tags.any { it.equals(f, ignoreCase = true) } }

    /** Saved decks shown while Home is on the current format. */
    fun inFormat(deck: SavedDeck): Boolean = formatOf(deck) == (if (on) format else null)

    /** Labels for a deck saved now: a deck without a commander saved on a 60-card format is a deck of that format. */
    fun tagsFor(commander: String?, existing: List<String> = emptyList()): List<String> =
        if (on && commander.isNullOrBlank() && existing.none { it.equals(format, true) }) existing + format else existing

    // ---- Deck checks: which formats each card is legal in, from Forge's own rules (ForgeCatalogExport) ----

    private class Legality(val formats: String, val limit: Int?, val vintageRestricted: Boolean)

    @Volatile private var table: Map<String, Legality>? = null

    private fun legality(open: (String) -> InputStream?): Map<String, Legality> = table ?: synchronized(this) {
        table ?: (runCatching {
            open("argentum/formats-legal.tsv")?.bufferedReader()?.useLines { lines ->
                lines.mapNotNull { line ->
                    val parts = line.split('\t')
                    if (parts.size < 3) null
                    else parts[0].lowercase(Locale.ROOT) to Legality(parts[1], if (parts[2] == "any") null else parts[2].toIntOrNull() ?: 4,
                        parts.getOrNull(3) == "vintage-restricted")
                }.toMap()
            }
        }.getOrNull() ?: emptyMap()).also { table = it }
    }

    private val BASICS = setOf("plains", "island", "swamp", "mountain", "forest", "wastes",
        "snow-covered plains", "snow-covered island", "snow-covered swamp", "snow-covered mountain", "snow-covered forest")

    /**
     * Why a main deck can't be played in [format]: fewer than 60 cards, more copies of a card than allowed (4, or 1 for
     * Vintage's restricted cards; basics and cards that say so excepted), cards not legal in the format.
     */
    fun problems(format: String, cards: List<String>, open: (String) -> InputStream?): List<String> {
        val out = mutableListOf<String>()
        if (cards.size < 60) out += "A $format deck needs at least 60 cards; this one has ${cards.size}."
        val legal = legality(open)
        val letter = LETTER[format]
        val counts = cards.groupingBy { it.trim() }.eachCount()
        val tooMany = counts.filter { (name, n) ->
            val key = name.lowercase(Locale.ROOT)
            if (key in BASICS) false else {
                val l = legal[key]
                val max = when {
                    l == null -> 4
                    format == "Vintage" && l.vintageRestricted -> 1
                    else -> l.limit ?: Int.MAX_VALUE
                }
                n > max
            }
        }
        if (tooMany.isNotEmpty()) out += "Too many copies: " + tooMany.entries.joinToString { "${it.key} ×${it.value}" } + "."
        if (legal.isNotEmpty() && letter != null) {
            val notLegal = counts.keys.filter { name ->
                val key = name.lowercase(Locale.ROOT)
                key !in BASICS && legal[key]?.formats?.contains(letter) != true
            }
            if (notLegal.isNotEmpty()) out += "Not legal in $format: " + notLegal.take(8).joinToString() +
                (if (notLegal.size > 8) " and ${notLegal.size - 8} more" else "") + "."
        }
        return out
    }

    // ---- The game: you against one AI ----

    /**
     * Your deck against one AI in the current format. The AI plays the deck of that format picked for it on the Play
     * screen, or else a random legal deck of the format that Forge builds when the game starts.
     */
    fun offlineSetup(
        base: OfflineSetup,
        playerName: String,
        yourCards: List<String>,
        aiDeckId: String?,
        difficulty: AiDifficulty,
        savedDecks: List<SavedDeck>,
    ): OfflineSetup {
        val chosen = aiDeckId?.takeIf { it.startsWith("saved:") }?.removePrefix("saved:")
            ?.let { name -> savedDecks.firstOrNull { it.name == name && formatOf(it) == format } }
        val aiCards = chosen?.let { deck -> parseDeckList(deck.text).flatMap { e -> List(e.count) { e.name } } }
            ?.takeIf { it.size >= 60 } ?: listOf(RANDOM_DECK_PREFIX + format)
        val ai = LocalSeat("AI", aiCards, null, difficulty)
        return OfflineSetup(LocalSeat(playerName, yourCards, null), ai, emptyList(),
            chosen?.name ?: "a random $format deck", emptyList())
    }
}
