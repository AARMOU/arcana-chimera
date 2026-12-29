package com.arcanatable

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Owner, Dec 29: Home's button opens the loaded deck in the deck editor. A saved deck is edited itself; a built-in one
 * opens as a copy that is saved (and becomes the loaded deck) with your first change. Leaving the editor goes Home.
 */
internal object ChimeraDeckEdit {
    data class Request(val savedName: String?, val text: String?, val title: String)

    private var request: Request? = null
    /** The deck being edited from Home was changed, renamed or saved as a copy. */
    private var changed: String? = null
    private var editing: Request? = null

    fun open(r: Request) { request = r; editing = r; changed = null }
    /** The deck builder takes the request when it opens; opened any other way there is none. */
    fun take(): Request? = request.also { request = null }
    fun saved(original: String?, name: String) {
        val now = editing ?: return
        if (original == now.savedName) { editing = now.copy(savedName = name); changed = name }
    }
    fun closed(): String? { val c = changed; editing = null; changed = null; request = null; return c }
}

internal fun TableController.chimeraEditLoadedDeck() {
    val id = activeDeckId
    val saved = savedDecks.firstOrNull { it.name == id }
    val precon = id?.removePrefix("precon:")?.takeIf { it != id }?.let { p -> preconDecks.firstOrNull { it.id == p } }
    ChimeraDeckEdit.open(if (saved != null) ChimeraDeckEdit.Request(saved.name, null, saved.name) else {
        val (names, commander) = activeDeckCards()
        val text = precon?.decklist ?: buildString {
            if (commander != null) append("Commander\n1 $commander\n")
            append("Deck\n")
            names.filterNot { it.equals(commander, true) }.groupingBy { it }.eachCount().forEach { (n, c) -> append("$c $n\n") }
        }
        ChimeraDeckEdit.Request(null, text, precon?.name ?: id?.removePrefix("builtin:")?.let { b -> premadeDecks.firstOrNull { it.id == b }?.name } ?: commander ?: "My deck")
    })
    deckBuilderReturnToImport = false
    deckBuilderOpen = true
}

/** A save in the editor opened from Home: a rename or a first copy stays the loaded deck. */
internal fun TableController.chimeraDeckEdited(original: String?, name: String) {
    val before = activeDeckId
    ChimeraDeckEdit.saved(original, name)
    if (before != name && (original == before && original != null || original == null && savedDecks.none { it.name == before })) {
        activeDeckId = name; saveActiveDeck(context, name)
    }
}

/** Back on Home: an edited loaded deck is also put on your table again, as when it is picked. */
internal fun TableController.chimeraDeckEditorClosed() {
    val name = ChimeraDeckEdit.closed() ?: return
    val deck = savedDecks.firstOrNull { it.name == name && it.name == activeDeckId } ?: return
    if (!argentumEnabled) { selectedPlayer = localSeat; importDeck(deck.text, saveAsMine = false) }
}

/** Under the editor's stats: 1,000 shuffled games with the deck as it is now (it was the Deck stats window on Home). */
@Composable
internal fun ChimeraDeckGoldfish(draft: DeckDraft, catalog: SupportedCardCatalog) {
    if (draft.deckSize == 0) return
    var stats by remember { mutableStateOf<ChimeraDeckStats?>(null) }
    LaunchedEffect(draft) {
        kotlinx.coroutines.delay(300)
        val names = draft.commanders + draft.main.flatMap { l -> List(l.count) { l.name } }
        stats = withContext(Dispatchers.Default) { ChimeraDeckMath.compute(names, draft.commanders.firstOrNull(), catalog, second = draft.commanders.getOrNull(1)) }
    }
    ChimeraGoldfishBody(stats)
}
