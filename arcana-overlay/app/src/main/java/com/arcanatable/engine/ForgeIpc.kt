package com.arcanatable.engine

import android.os.Bundle
import android.os.Message
import android.os.Messenger
import java.util.concurrent.atomic.AtomicLong

/**
 * Owner, Nov 21: Forge in its own process, with its own memory. Android gives each process of the app its own 512 MB
 * (largeHeap), so Forge's card database no longer shares the app's memory with the table, the deck editor and pictures,
 * and if Forge does run out, the app stays up and says so instead of closing.
 *
 * The two processes exchange the same JSON messages Arcana and Forge always did, as text. Binder limits one
 * transaction to about 1 MB shared by everything in flight, and a busy four-player table is a few hundred KB, so long
 * messages travel compressed, in pieces, and are put back together on the other side.
 */
internal object ForgeIpc {
    /** Forge in its own process. False: in the app's process, as before (also the automatic fallback). */
    const val SEPARATE_PROCESS = true

    // app -> Forge process
    const val CREATE = 1
    const val RECEIVE = 2
    const val ADD_GUEST = 3
    const val FLAGS = 4
    const val SHUTDOWN = 5
    // Forge process -> app
    const val EMIT = 10
    const val PROGRESS = 11

    /**
     * Owner, Dec 16 (OnePlus, Android 11): twice after a play the table sat still for 90 s. Forge had sent the new
     * state (a 4-player board of ~260 KB of text), but a piece of it failed to cross to the app, and that failure was
     * dropped without a word, so the app never got the message. Now (1) long messages are compressed first (a table's
     * JSON shrinks about tenfold), so far less goes through Binder's shared buffer; (2) the pieces are small; and (3)
     * a piece that fails because the buffer is full is sent again after a short wait, instead of being lost.
     */
    private const val CHUNK_BYTES = 32_000
    private const val COMPRESS_FROM = 8_000 // bytes
    private val ids = AtomicLong()
    /** Pieces that had to wait for room before they went through, and messages lost anyway (for the diagnostic report). */
    val retried = AtomicLong()
    val lost = AtomicLong()

    /** Sends [payload] as one or more messages. Throws RemoteException if the other process is gone. */
    fun send(target: Messenger, what: Int, session: String, payload: String, extras: Bundle? = null, replyTo: Messenger? = null) {
        val id = ids.incrementAndGet()
        val (zipped, pieces) = pack(payload)
        for (i in pieces.indices) {
            val data = (if (extras != null) Bundle(extras) else Bundle()).apply {
                putString("s", session)
                putLong("id", id)
                putInt("i", i)
                putInt("n", pieces.size)
                putBoolean("z", zipped)
                putByteArray("b", pieces[i])
            }
            sendPiece(target, what, data, replyTo)
        }
    }

    private fun sendPiece(target: Messenger, what: Int, data: Bundle, replyTo: Messenger?) {
        var wait = 10L
        val deadline = System.currentTimeMillis() + 5_000
        while (true) {
            val m = Message.obtain(null, what)
            m.data = data
            if (replyTo != null) m.replyTo = replyTo
            try {
                target.send(m)
                return
            } catch (e: android.os.DeadObjectException) {
                throw e // the other process is gone
            } catch (e: android.os.RemoteException) {
                // Binder's buffer is full (the other side is still reading earlier messages): wait and send again
                if (System.currentTimeMillis() + wait > deadline) { lost.incrementAndGet(); throw e }
                retried.incrementAndGet()
                Thread.sleep(wait)
                wait = minOf(wait * 2, 400)
            }
        }
    }

    /** The payload as pieces of at most [CHUNK_BYTES], gzip-compressed first when it is long. */
    fun pack(payload: String): Pair<Boolean, List<ByteArray>> {
        val raw = payload.toByteArray(Charsets.UTF_8)
        val zipped = raw.size >= COMPRESS_FROM
        val bytes = if (!zipped) raw else java.io.ByteArrayOutputStream(raw.size / 6 + 64).also { out ->
            java.util.zip.GZIPOutputStream(out, 16_384).use { it.write(raw) }
        }.toByteArray()
        val pieces = ArrayList<ByteArray>(bytes.size / CHUNK_BYTES + 1)
        var at = 0
        do {
            val end = minOf(bytes.size, at + CHUNK_BYTES)
            pieces += bytes.copyOfRange(at, end)
            at = end
        } while (at < bytes.size)
        return zipped to pieces
    }

    /** The payload back from its pieces, in order. */
    fun unpack(zipped: Boolean, pieces: List<ByteArray>): String {
        val all = java.io.ByteArrayOutputStream(pieces.sumOf { it.size })
        for (p in pieces) all.write(p)
        val bytes = all.toByteArray()
        if (!zipped) return String(bytes, Charsets.UTF_8)
        return java.util.zip.GZIPInputStream(bytes.inputStream(), 16_384).use { String(it.readBytes(), Charsets.UTF_8) }
    }

    /** Puts pieces back together. Use from one thread only (each side reads on its own handler thread). */
    class Reassembler {
        private val pending = HashMap<Long, Array<ByteArray?>>()

        /** The whole payload once its last piece is in, else null. */
        fun add(data: Bundle): String? {
            val parts = data.getInt("n", 1)
            val piece = data.getByteArray("b") ?: return data.getString("p").orEmpty()
            val zipped = data.getBoolean("z", false)
            if (parts <= 1) return unpack(zipped, listOf(piece))
            val id = data.getLong("id")
            val slots = pending.getOrPut(id) { arrayOfNulls(parts) }
            slots[data.getInt("i").coerceIn(0, parts - 1)] = piece
            if (slots.any { it == null }) return null
            pending.remove(id)
            return unpack(zipped, slots.map { it!! })
        }
    }
}
