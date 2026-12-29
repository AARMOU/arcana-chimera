package com.arcanatable

import android.content.Context
import android.widget.Toast
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owner, Dec 29 ("Card images don't appear to be loading now"): Scryfall, which supplies the pictures, was not answering
 * everywhere, and a card that failed three times stayed blank for as long as it was on screen, with no word why. Now a
 * visible card keeps waiting: one card at a time asks again every 20 seconds, and the moment any picture arrives all of
 * them load. The first cards to fail in an outage say so once, and the diagnostic report names the cause.
 */
internal object ChimeraPictureHealth {
    const val PROBE_MS = 20_000L
    private val arrived = MutableStateFlow(0)
    private val probing = AtomicBoolean(false)
    @Volatile private var troubleCount = 0
    @Volatile private var last = ""
    private var waiting = 0
    private var told = false

    /** A picture came over the network: the supplier answers again. */
    fun loaded() { synchronized(this) { waiting = 0; told = false }; arrived.value++ }

    /** The supplier answered with this status. Busy, refused and broken answers are its trouble; 404 is the card's. */
    fun answered(url: String, code: Int) {
        if (code == 403 || code == 408 || code == 429 || code >= 500) trouble("${host(url)} answered $code")
    }

    fun noAnswer(url: String, e: Exception) = trouble("${host(url)}: ${e.javaClass.simpleName}")

    private fun trouble(what: String) { synchronized(this) { troubleCount++; last = what } }

    /** Compare before and after trying a card: did the supplier (not the card) cause a failure meanwhile? */
    fun troubles(): Int = troubleCount

    /** Returns when it is this card's turn to ask again, or at once when a picture has arrived. */
    suspend fun waitForRecovery() {
        val before = arrived.value
        while (true) {
            if (probing.compareAndSet(false, true)) {
                try { withTimeoutOrNull(PROBE_MS) { arrived.first { it != before } } } finally { probing.set(false) }
                return
            }
            if (withTimeoutOrNull(PROBE_MS / 4) { arrived.first { it != before } } != null) return
        }
    }

    /** True once per outage, when a third card is left without its picture. */
    internal fun shouldTell(): Boolean = synchronized(this) { waiting++; if (waiting >= 3 && !told) { told = true; true } else false }

    fun tell(context: Context) {
        if (shouldTell()) Toast.makeText(context.applicationContext,
            "Card pictures can't load right now: Scryfall, which supplies them, isn't answering. They'll appear by themselves when it does.", Toast.LENGTH_LONG).show()
    }

    fun line(): String = if (troubleCount == 0) "Picture supplier: no trouble" else "Picture supplier: $troubleCount failed request(s), last: $last"

    private fun host(url: String) = url.substringAfter("://").substringBefore('/')
}
