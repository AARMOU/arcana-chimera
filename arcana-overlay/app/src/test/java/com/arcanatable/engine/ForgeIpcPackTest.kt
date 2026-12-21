package com.arcanatable.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner, Dec 16: a 260 KB table state lost between Forge's process and the app (ForgeIpc). */
class ForgeIpcPackTest {
    private fun table(kb: Int): String {
        val b = StringBuilder("{\"type\":\"stateUpdate\",\"cards\":[")
        var i = 0
        while (b.length < kb * 1024) b.append("{\"id\":\"f").append(i++).append("\",\"name\":\"Food Token\",\"tapped\":false,\"text\":\"{2}, {T}, Sacrifice this artifact: You gain 3 life. ✓\"},")
        return b.append("{}]}").toString()
    }

    @Test fun aBigTableTravelsCompressedInFewSmallPiecesAndComesBackWhole() {
        val payload = table(260)
        val (zipped, pieces) = ForgeIpc.pack(payload)
        assertTrue(zipped)
        assertTrue("pieces ${pieces.size}", pieces.size <= 2)
        assertTrue(pieces.all { it.size <= 32_000 })
        assertEquals(payload, ForgeIpc.unpack(zipped, pieces))
    }

    @Test fun aShortMessageIsSentAsIs() {
        val (zipped, pieces) = ForgeIpc.pack("{\"type\":\"error\",\"message\":\"é\"}")
        assertFalse(zipped)
        assertEquals(1, pieces.size)
        assertEquals("{\"type\":\"error\",\"message\":\"é\"}", ForgeIpc.unpack(zipped, pieces))
    }

    @Test fun manyPiecesComeBackInOrder() {
        val r = java.util.Random(1)
        val payload = String(CharArray(200_000) { (r.nextInt(94) + 33).toChar() })   // random text: compresses poorly
        val (zipped, pieces) = ForgeIpc.pack(payload)
        assertTrue(pieces.size > 3)
        assertEquals(payload, ForgeIpc.unpack(zipped, pieces))
    }
}
