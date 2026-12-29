package com.arcanatable

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner, Dec 29: card pictures stay on the phone. */
class ChimeraPictureStoreTest {
    private val dir: File = Files.createTempDirectory("art").toFile()

    @Test fun theLongestUnusedPicturesGoFirst() {
        for (i in 1..10) File(dir, "p$i.img").apply { writeBytes(ByteArray(100)); setLastModified(1_000_000L * i) }
        ChimeraPictureStore.trim(dir, 1_000); assertEquals("all fit", 10, dir.list()!!.size)
        ChimeraPictureStore.trim(dir, 500)
        assertEquals(setOf("p7.img", "p8.img", "p9.img", "p10.img"), dir.list()!!.toSet())
    }

    @Test fun aPictureIsWrittenWholeAndCanBeReplaced() {
        val f = File(dir, "a.img")
        ChimeraPictureStore.write(f, byteArrayOf(1, 2)); ChimeraPictureStore.write(f, byteArrayOf(3))
        assertArrayEquals(byteArrayOf(3), f.readBytes()); assertEquals("nothing left over", listOf("a.img"), dir.list()!!.toList())
    }

    @Test fun otherBuildsCanOnlyReadPictures() {
        assertTrue(ChimeraPictureProvider.allowed("0123456789abcdef0123456789abcdef01234567.img"))
        for (bad in listOf("", "../shared_prefs/chimera_art.xml", "decks.json", "0123.img", "0123456789abcdef0123456789abcdef01234567.img/..")) assertFalse(bad, ChimeraPictureProvider.allowed(bad))
    }
}
