package com.arcanatable

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Owner, Dec 21 ("cards that let you look at the top card of your library at any time"; "I want both fixed. I also want
 * known cards to show up when you tap the library button from the hand drawer"): every library card Forge lets you see,
 * for every player, with its place from the top (0 = top).
 *
 * The Forge host sends only those cards, each with its position (ArcanaForgeHost: Future Sight, Courser of Kruphix's
 * revealed top card, Bolas's Citadel...). Arcana kept only your own top card; now:
 * - a TOP OF LIBRARY row on each player whose top card you may see (yours privately, an opponent's when it's revealed),
 *   updating as it changes;
 * - the hand drawer's LIBRARY button lists your known cards with their places.
 */
internal object ChimeraKnownLibrary {

    /** Known cards by player id (the engine's player id, TablePlayer.id), top first. */
    var byPlayer: Map<String, List<Pair<Int, GameCard>>> by mutableStateOf(emptyMap())
        private set

    /** The player this view is (your own library: the one you may cast or play from). */
    var viewerId: String? by mutableStateOf(null)
        private set

    /** Set by a tap on your own top card; Arcana's table opens its top-card window (with CAST / PLAY when legal). */
    var openOwnTop: Boolean by mutableStateOf(false)

    fun update(viewer: String?, known: Map<String, List<Pair<Int, GameCard>>>) {
        val cleaned = known.mapValues { (_, cards) -> cards.filter { it.first >= 0 }.distinctBy { it.first }.sortedBy { it.first } }
            .filterValues { it.isNotEmpty() }
        if (cleaned != byPlayer) byPlayer = cleaned
        if (viewer != viewerId) viewerId = viewer
    }

    fun clear() { byPlayer = emptyMap(); openOwnTop = false }

    fun known(playerId: String?): List<Pair<Int, GameCard>> = playerId?.let { byPlayer[it] }.orEmpty()

    fun top(playerId: String?): GameCard? = known(playerId).firstOrNull { it.first == 0 }?.second

    fun isMine(playerId: String?): Boolean = playerId != null && playerId == viewerId

    /** "Top", "2nd from top", "3rd from top"... */
    fun place(position: Int): String = when (position) {
        0 -> "Top"
        else -> {
            val n = position + 1
            val suffix = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
            "$n$suffix from top"
        }
    }
}

/** Opens the table's top-card window (CAST / PLAY when Forge allows) when your own top card is tapped anywhere. */
@androidx.compose.runtime.Composable
internal fun TableController.ChimeraKnownLibraryOpener() {
    androidx.compose.runtime.LaunchedEffect(ChimeraKnownLibrary.openOwnTop) {
        if (ChimeraKnownLibrary.openOwnTop) { ChimeraKnownLibrary.openOwnTop = false; argentumTopLibraryOpen = true }
    }
}
