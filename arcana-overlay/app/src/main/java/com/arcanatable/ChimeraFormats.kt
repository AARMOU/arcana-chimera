package com.arcanatable

// CHIMERA OVERLAY (not Arcana source). Owner, Dec 19: 60-card formats, best-of-1, against the AI.
// Standard first, then "may as well incorporate the rest of the formats": Pioneer, Modern, Legacy, Vintage, Pauper;
// then "include historic as well".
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
    val SIXTY = listOf("Standard", "Pioneer", "Historic", "Modern", "Legacy", "Vintage", "Pauper")

    /** Letters of formats-legal.tsv (ForgeCatalogExport). */
    private val LETTER = mapOf("Standard" to 'S', "Pioneer" to 'P', "Historic" to 'H', "Modern" to 'M', "Legacy" to 'L', "Vintage" to 'V', "Pauper" to 'U')

    /** Same text as ArcanaForgeHost.RANDOM_DECK_PREFIX: "@random:Modern" makes Forge build a random legal Modern deck. */
    const val RANDOM_DECK_PREFIX = "@random:"

    private const val PREFS = "arcana_options"
    private const val KEY_FORMAT = "chimera_format"
    private fun deckKey(format: String) = "chimera_deck_" + format.lowercase(Locale.ROOT)

    /** The format Home is on: Commander or one of [SIXTY]. */
    var format: String by mutableStateOf(COMMANDER)
        private set

    /**
     * Owner, Dec 20 ("I only want the maximum allowed players per format", then "Ffa sounds cool"): the most players a
     * game of [format] seats. Commander: 4 (Arcana's table). The 60-card formats: 4 as casual Free-for-All (each player
     * at 20 life, last one standing wins). Kept as one place to change if a format ever needs a different cap.
     */
    fun maxPlayers(format: String = this.format): Int = 4

    /** True while Home is on a 60-card format. */
    val on: Boolean get() = format != COMMANDER

    /** Bumped on every switch; the table overlay then puts that format's last deck back on Home. */
    var switches: Int by mutableIntStateOf(0)
        private set

    /** The deck to show on Home after a switch (that format's last deck), or null for none yet. */
    var deckAfterSwitch: String? = null
        private set

    private var appliedSwitches = 0

    /**
     * For Home: (true, that format's last deck) the first time after a switch, then (false, null). Owner, Dec 20: Home's
     * effect re-ran whenever Home came back (after every game) and put back the deck from the moment of the switch,
     * often none, so the deck you'd picked since was lost.
     */
    fun takeSwitch(): Pair<Boolean, String?> =
        if (appliedSwitches < switches) { appliedSwitches = switches; true to deckAfterSwitch } else false to null

    private var loaded = false
    private var appContext: Context? = null

    fun load(context: Context) {
        if (appContext == null) appContext = context.applicationContext
        if (loaded) return
        loaded = true
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_FORMAT, COMMANDER)
        // Dec 19 Standard builds saved "standard" / "commander"
        format = SIXTY.firstOrNull { it.equals(saved, ignoreCase = true) } ?: COMMANDER
        // Owner, Dec 19 ("when I open the app it closes in about three seconds every time"): after a crash in the first
        // seconds of the last start, open on Commander, as before 60-card formats; the format menu switches back.
        if (ChimeraCrashLog.crashedOnLastStart(context) && format != COMMANDER) {
            format = COMMANDER
            prefs.edit().putString(KEY_FORMAT, COMMANDER).apply()
        }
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

    /**
     * Owner, Dec 20 ("when I swap from a 20-life format over to commander everyone's life is still at 20"): Home's deck
     * must be a deck of Home's format. A 60-card deck left selected on Commander (or none) started a game without
     * commanders: 20 life. Returns the deck Home should have: [activeId] when it fits (and it becomes this format's
     * remembered deck), else this format's remembered deck if that fits, else null (no deck yet).
     */
    fun fitDeck(context: Context, activeId: String?, savedDecks: List<SavedDeck>): String? {
        load(context)
        fun fits(id: String?): Boolean = when {
            id == null -> false
            id.startsWith("precon:") || id.startsWith("builtin:") -> !on // built-in decks are Commander decks
            id == "table" || id.startsWith("table") -> !on
            else -> savedDecks.firstOrNull { it.name == id }?.let { formatOf(it) == (if (on) format else null) } ?: false
        }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (fits(activeId)) {
            if (prefs.getString(deckKey(format), null) != activeId) prefs.edit().putString(deckKey(format), activeId).apply()
            return activeId
        }
        if (activeId != null && activeId.isNotEmpty() && savedDecks.none { it.name == activeId } && !activeId.contains(':'))
            return activeId // a deck not loaded yet: leave it alone
        return prefs.getString(deckKey(format), null)?.takeIf(::fits)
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

    internal val assetOpener: (String) -> InputStream? = { path -> appContext?.let { c -> runCatching { c.assets.open(path) }.getOrNull() } }

    private fun legality(open: (String) -> InputStream? = assetOpener): Map<String, Legality> = table ?: synchronized(this) {
        table ?: (runCatching {
            open("argentum/formats-legal.tsv")?.bufferedReader()?.useLines { lines ->
                lines.mapNotNull { line ->
                    val parts = line.split('\t')
                    if (parts.size < 3) null
                    else parts[0].lowercase(Locale.ROOT) to Legality(parts[1], if (parts[2] == "any") null else parts[2].toIntOrNull() ?: 4,
                        parts.getOrNull(3) == "vintage-restricted")
                }.toMap()
            }
        }.getOrNull() ?: emptyMap()).also { if (it.isNotEmpty()) table = it } // an unreadable list is retried next time
    }

    /**
     * The name a card is checked under: a two-faced card by its front face. Saved lists and Arena exports often write
     * "Etali, Primal Conqueror // Etali, Primal Sickness", the editor and Forge's list say "Etali, Primal Conqueror"
     * (owner, Dec 19: the game start called Etali illegal while the editor, rightly, didn't).
     */
    private fun checkName(name: String): String = name.substringBefore(" // ").trim()

    private val BASICS = setOf("plains", "island", "swamp", "mountain", "forest", "wastes",
        "snow-covered plains", "snow-covered island", "snow-covered swamp", "snow-covered mountain", "snow-covered forest")

    private class Finding(val message: String, val cards: List<String> = emptyList())

    /**
     * Why a deck can't be played in [format]: fewer than 60 main-deck cards, more copies of a card than allowed across
     * the main deck and sideboard (4, or 1 for Vintage's restricted cards; basics and cards that say so excepted), cards
     * not legal in the format.
     */
    private fun check(format: String, main: List<String>, sideboard: List<String>, open: (String) -> InputStream?): List<Finding> {
        val out = mutableListOf<Finding>()
        if (main.size < 60) out += Finding("A $format deck needs at least 60 cards; this one has ${main.size}.")
        val legal = legality(open)
        val letter = LETTER[format]
        val counts = (main + sideboard).groupingBy { checkName(it) }.eachCount()
        // the deck's own spellings, so the editor highlights the rows the cards are on
        val spelled = (main + sideboard).groupBy { checkName(it) }.mapValues { (_, v) -> v.map { it.trim() }.distinct() }
        fun rows(names: Collection<String>) = names.flatMap { spelled[it] ?: listOf(it) }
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
        if (tooMany.isNotEmpty()) out += Finding("Too many copies: " + tooMany.entries.joinToString { "${it.key} ×${it.value}" } + ".", rows(tooMany.keys))
        if (legal.isNotEmpty() && letter != null) {
            val notLegal = counts.keys.filter { name ->
                val key = name.lowercase(Locale.ROOT)
                key !in BASICS && legal[key]?.formats?.contains(letter) != true
            }
            if (notLegal.isNotEmpty()) out += Finding("Not legal in $format: " + notLegal.take(8).joinToString() +
                (if (notLegal.size > 8) " and ${notLegal.size - 8} more" else "") + ".", rows(notLegal))
        }
        return out
    }

    /** The game-start check: messages for a main deck that can't be played in [format]. */
    fun problems(format: String, cards: List<String>, open: (String) -> InputStream?): List<String> =
        check(format, cards, emptyList(), open).map { it.message }

    /** Whether the deck builder's library shows this card on Home's format (always on Commander). */
    fun allows(name: String): Boolean {
        if (!on) return true
        val legal = legality()
        if (legal.isEmpty()) return true
        val key = checkName(name).lowercase(Locale.ROOT)
        return key in BASICS || legal[key]?.formats?.contains(LETTER[format] ?: return true) == true
    }

    /** The deck builder's checks on Home's 60-card format (in place of the Commander checks). */
    fun validateDraft(deck: DeckDraft, catalog: SupportedCardCatalog): List<DeckIssue> {
        val issues = mutableListOf<DeckIssue>()
        if (deck.commanders.isNotEmpty()) issues += DeckIssue(IssueLevel.ERROR,
            "$format decks have no commander: move ${deck.commanders.joinToString()} into the deck.", deck.commanders)
        deck.companion?.let { issues += DeckIssue(IssueLevel.WARNING, "Companions are saved with the deck but can't be used in Arcana games yet.", listOf(it)) }
        val main = deck.main.flatMap { l -> List(l.count) { l.name } } + deck.commanders
        val side = deck.sideboard.flatMap { l -> List(l.count) { l.name } }
        if (side.size > 15) issues += DeckIssue(IssueLevel.ERROR, "A sideboard has at most 15 cards; this one has ${side.size}.")
        else if (side.isNotEmpty()) issues += DeckIssue(IssueLevel.WARNING, "Best-of-1 games play the main deck; the sideboard is kept with the deck.")
        check(format, main, side, assetOpener).forEach { issues += DeckIssue(IssueLevel.ERROR, it.message, it.cards) }
        val unsupported = (main + side).distinctBy { it.lowercase(Locale.ROOT) }.filter { catalog.find(it) == null }
        if (unsupported.isNotEmpty()) issues += DeckIssue(IssueLevel.ERROR,
            "${unsupported.size} card${if (unsupported.size == 1) " isn't" else "s aren't"} in this build's card library, so Arcana can't play ${if (unsupported.size == 1) "it" else "them"}.", unsupported)
        return issues
    }

    // ---- Home's picture for a 60-card deck (owner, Dec 19: "the main screen needs to show a card") ----

    /**
     * "{2}{U}{U}" -> 4, "{X}{R}" -> 1. Read character by character: Android's regex engine rejects an unescaped "}" that
     * the desktop accepts, and the Dec 19 pattern crashed the app on start whenever a 60-card deck was on Home.
     */
    private fun manaValue(cost: String): Int {
        var total = 0
        var i = 0
        while (i < cost.length) {
            if (cost[i] == '{') {
                val end = cost.indexOf('}', i + 1)
                if (end < 0) break
                val sym = cost.substring(i + 1, end)
                total += sym.toIntOrNull() ?: if (sym.equals("X", true) || sym.isEmpty()) 0 else 1
                i = end + 1
            } else i++
        }
        return total
    }

    /**
     * The card that stands for a 60-card deck on Home, where a Commander deck shows its commander: the non-land card
     * the deck plays most copies of, the highest mana value among those (in a list order tie, the first).
     */
    fun faceCard(deck: SavedDeck, catalog: SupportedCardCatalog?): String? = runCatching { pickFaceCard(deck, catalog) }.getOrNull()

    private fun pickFaceCard(deck: SavedDeck, catalog: SupportedCardCatalog?): String? {
        val entries = parseDeckList(deck.text).filter { !it.commander }
        val counts = LinkedHashMap<String, Int>()
        for (e in entries) counts[e.name] = (counts[e.name] ?: 0) + e.count
        val candidates = counts.entries.filter { (name, _) ->
            val key = checkName(name).lowercase(Locale.ROOT)
            key !in BASICS && catalog?.find(name)?.typeLine?.contains("Land", ignoreCase = true) != true
        }
        val best = candidates.maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }
            .thenBy { manaValue(catalog?.find(it.key)?.manaCost.orEmpty()) }
            .thenByDescending { candidates.indexOf(it) })
        return best?.key?.let { checkName(it) }
    }

    // ---- Games: you against one to three AIs, and multiplayer rooms (owner, Dec 20: "all the newly added formats
    // available in multiplayer") ----

    /** The cards of a saved deck of [format] (at least 60), or null when it isn't one. */
    private fun cardsOf(deck: SavedDeck?, format: String): List<String>? =
        deck?.takeIf { formatOf(it) == format }?.let { d -> parseDeckList(d.text).flatMap { e -> List(e.count) { e.name } } }?.takeIf { it.size >= 60 }

    /**
     * An AI seat of [format]: the saved deck picked for it ("saved:<name>"), shown as "AI · <deck name>", or else a
     * random legal deck of the format that Forge builds when the game starts (ArcanaForgeHost, "@random:<format>").
     */
    fun aiSeat(format: String, deckId: String?, difficulty: AiDifficulty, savedDecks: List<SavedDeck>): LocalSeat {
        val deck = deckId?.takeIf { it.startsWith("saved:") }?.removePrefix("saved:")?.let { n -> savedDecks.firstOrNull { it.name == n } }
        val cards = cardsOf(deck, format)
        return if (deck != null && cards != null) LocalSeat("AI · ${deck.name}", cards, null, difficulty)
        else LocalSeat("AI", listOf(RANDOM_DECK_PREFIX + format), null, difficulty)
    }

    /** Your deck against [aiCount] AIs (at most [maxPlayers] - 1) in the current format, each with its seat's deck from Play. */
    fun offlineSetup(
        base: OfflineSetup,
        playerName: String,
        yourCards: List<String>,
        aiDeckIds: List<String?>,
        difficulties: List<AiDifficulty>,
        savedDecks: List<SavedDeck>,
        aiCount: Int,
    ): OfflineSetup {
        val ais = (0 until aiCount.coerceIn(1, maxPlayers(format) - 1)).map { i ->
            aiSeat(format, aiDeckIds.getOrNull(i), difficulties.getOrElse(i) { AiDifficulty.DEFAULT }, savedDecks)
        }
        val first = ais.first()
        return OfflineSetup(LocalSeat(playerName, yourCards, null), first, emptyList(),
            if (first.name.startsWith("AI · ")) first.name.removePrefix("AI · ") else "a random $format deck", ais.drop(1))
    }

    /** Room AI seats before the host picks decks: a random deck of the room's format each. */
    fun roomAis(format: String): List<LocalSeat> = List(3) { LocalSeat("AI", listOf(RANDOM_DECK_PREFIX + format), null) }

    /** What the room lobby offers for an AI seat's deck in a room of [format]. */
    fun roomAiDecks(format: String, savedDecks: List<SavedDeck>): List<Pair<String, String>> =
        listOf("random" to "Random $format deck") + savedDecks.filter { formatOf(it) == format }.map { "saved:${it.name}" to it.name }

    /** A room AI seat for [deckId] ("random" or "saved:<name>"); an error with the reason when the deck can't be used. */
    fun roomAiSeat(format: String, deckId: String, savedDecks: List<SavedDeck>, open: (String) -> InputStream? = assetOpener): LocalSeat {
        if (deckId == "random") return LocalSeat("AI", listOf(RANDOM_DECK_PREFIX + format), null)
        val seat = aiSeat(format, deckId, AiDifficulty.DEFAULT, savedDecks)
        if (seat.name == "AI") error("that isn't a $format deck.")
        problems(format, seat.deck, open).takeIf { it.isNotEmpty() }?.let { error(it.joinToString(" ")) }
        return seat
    }

    /** A deck link imported for a room AI seat of [format]: (main deck cards) → the seat, or an error with the reason. */
    fun linkedAiSeat(format: String, cards: List<String>, title: String, open: (String) -> InputStream? = assetOpener): LocalSeat {
        if (cards.size < 60) error("a $format deck needs at least 60 cards; found ${cards.size}.")
        problems(format, cards, open).takeIf { it.isNotEmpty() }?.let { error(it.joinToString(" ")) }
        return LocalSeat("AI · $title", cards, null)
    }

    /**
     * Why your deck can't open or join a room of [roomFormat], or null when it can. A room plays one format, fixed when
     * it opens: Commander decks in a Commander room, legal decks of that format in a 60-card room.
     */
    fun deckProblem(roomFormat: String, cards: List<String>, commander: String?, open: (String) -> InputStream? = assetOpener): String? {
        if (roomFormat == COMMANDER)
            return if (commander.isNullOrBlank()) "This room plays Commander. On Home, switch the format to Commander and choose a Commander deck." else null
        if (!commander.isNullOrBlank() || cards.size < 60)
            return "This room plays $roomFormat. On Home, switch the format to $roomFormat and choose a $roomFormat deck."
        return problems(roomFormat, cards, open).takeIf { it.isNotEmpty() }?.let { "Your deck can't be played in $roomFormat: ${it.joinToString(" ")}" }
    }
}
