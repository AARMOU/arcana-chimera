package com.arcanatable

import java.net.SocketTimeoutException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner, Dec 29: cards stayed blank after a picture outage. */
class ChimeraPictureHealthTest {
    private val url = "https://cards.scryfall.io/normal/front/a/b/x.jpg"

    @Test fun onlyTheSuppliersOwnTroubleKeepsACardWaiting() {
        val before = ChimeraPictureHealth.troubles()
        ChimeraPictureHealth.answered(url, 200); ChimeraPictureHealth.answered(url, 404)
        assertEquals("a card without a picture is not an outage", before, ChimeraPictureHealth.troubles())
        for (code in listOf(403, 429, 500, 503)) ChimeraPictureHealth.answered(url, code)
        ChimeraPictureHealth.noAnswer(url, SocketTimeoutException())
        assertEquals(before + 5, ChimeraPictureHealth.troubles())
        assertTrue(ChimeraPictureHealth.line().endsWith("cards.scryfall.io: SocketTimeoutException"))
    }

    @Test fun everyWaitingCardWakesWhenOnePictureArrives() = runBlocking {
        val cards = List(20) { async { ChimeraPictureHealth.waitForRecovery() } }
        delay(200)
        assertTrue("nobody asks again at once", cards.none { it.isCompleted })
        ChimeraPictureHealth.loaded()
        withTimeout(3_000) { cards.forEach { it.await() } }
    }

    @Test fun anOutageIsMentionedOnce() {
        ChimeraPictureHealth.loaded()
        assertEquals(listOf(false, false, true, false, false), List(5) { ChimeraPictureHealth.shouldTell() })
        ChimeraPictureHealth.loaded()
        assertFalse(ChimeraPictureHealth.shouldTell())
    }
}
