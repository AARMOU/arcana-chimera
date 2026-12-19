package com.arcanatable

// CHIMERA OVERLAY (not Arcana source). Owner, Dec 19: Standard, best-of-1, against the AI.
// A Commander / Standard switch on Home; the deck lists, the Play screen and the deck checks follow it.
// A Standard deck is a saved deck with the "Standard" label (SavedDeck.tags), so saved decks keep their format.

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

internal object ChimeraStandard {
    /** The label that makes a saved deck a Standard deck. */
    const val TAG = "Standard"

    /** Same text as ArcanaForgeHost.RANDOM_STANDARD_DECK: Forge builds a random legal Standard deck for that seat. */
    const val RANDOM_AI_DECK = "@random:Standard"

    private const val PREFS = "arcana_options"
    private const val KEY_FORMAT = "chimera_format"
    private const val KEY_DECK_COMMANDER = "chimera_deck_commander"
    private const val KEY_DECK_STANDARD = "chimera_deck_standard"

    /** True while Home is switched to Standard. */
    var on by mutableStateOf(false)
        private set

    /** Bumped on every switch; the table overlay then puts that format's last deck back on Home. */
    var switches by mutableIntStateOf(0)
        private set

    /** The deck to show on Home after a switch (that format's last deck), or null for none yet. */
    var deckAfterSwitch: String? = null
        private set

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        on = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_FORMAT, "commander") == "standard"
    }

    /** Home's switch. Remembers the deck on Home for the format being left and brings back the other format's. */
    fun choose(context: Context, standard: Boolean, deckOnHome: String?) {
        load(context)
        if (standard == on) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(if (on) KEY_DECK_STANDARD else KEY_DECK_COMMANDER, deckOnHome)
            .putString(KEY_FORMAT, if (standard) "standard" else "commander")
            .apply()
        deckAfterSwitch = prefs.getString(if (standard) KEY_DECK_STANDARD else KEY_DECK_COMMANDER, null)
        on = standard
        switches++
    }

    fun isStandard(deck: SavedDeck): Boolean = deck.tags.any { it.equals(TAG, ignoreCase = true) }

    /** Saved decks shown while Home is on the current format. */
    fun inFormat(deck: SavedDeck): Boolean = isStandard(deck) == on

    /** Labels for a deck imported now: a deck without a commander imported on Standard is a Standard deck. */
    fun tagsFor(commander: String?, existing: List<String> = emptyList()): List<String> =
        if (on && commander.isNullOrBlank() && existing.none { it.equals(TAG, true) }) existing + TAG else existing

    // ---- Deck checks (the Standard-legal card list comes from Forge's own Standard rules, ForgeCatalogExport) ----

    @Volatile private var legal: Set<String>? = null

    /** Every Standard-legal card name in this build, lower case; empty when the build has no list. */
    fun legalNames(open: (String) -> InputStream?): Set<String> = legal ?: synchronized(this) {
        legal ?: (runCatching {
            open("argentum/standard-legal.txt")?.bufferedReader()?.use { r ->
                r.readLines().map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()
            }
        }.getOrNull() ?: emptySet()).also { legal = it }
    }

    private val BASICS = setOf("plains", "island", "swamp", "mountain", "forest", "wastes",
        "snow-covered plains", "snow-covered island", "snow-covered swamp", "snow-covered mountain", "snow-covered forest")

    /** Why a main deck can't be played in Standard: fewer than 60 cards, more than 4 of a card, a card not in Standard. */
    fun problems(cards: List<String>, legalNames: Set<String>): List<String> {
        val out = mutableListOf<String>()
        if (cards.size < 60) out += "A Standard deck needs at least 60 cards; this one has ${cards.size}."
        val counts = cards.groupingBy { it.trim() }.eachCount()
        val tooMany = counts.filter { (name, n) -> n > 4 && name.lowercase(Locale.ROOT) !in BASICS }
        if (tooMany.isNotEmpty()) out += "More than 4 copies: " + tooMany.entries.joinToString { "${it.key} ×${it.value}" } + "."
        if (legalNames.isNotEmpty()) {
            val notLegal = counts.keys.filter { it.lowercase(Locale.ROOT) !in legalNames && it.lowercase(Locale.ROOT) !in BASICS }
            if (notLegal.isNotEmpty()) out += "Not legal in Standard: " + notLegal.take(8).joinToString() +
                (if (notLegal.size > 8) " and ${notLegal.size - 8} more" else "") + "."
        }
        return out
    }

    // ---- The game: you against one AI ----

    /**
     * Your Standard deck against one AI. The AI plays the Standard deck picked for it on the Play screen (a saved deck
     * with the Standard label), or else a random legal Standard deck that Forge builds when the game starts.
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
            ?.let { name -> savedDecks.firstOrNull { it.name == name && isStandard(it) } }
        val aiCards = chosen?.let { deck -> parseDeckList(deck.text).flatMap { e -> List(e.count) { e.name } } }
            ?.takeIf { it.size >= 60 } ?: listOf(RANDOM_AI_DECK)
        val ai = LocalSeat("AI", aiCards, null, difficulty)
        return OfflineSetup(LocalSeat(playerName, yourCards, null), ai, emptyList(),
            chosen?.name ?: "a random Standard deck", emptyList())
    }
}
