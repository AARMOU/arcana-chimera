package com.arcanatable

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.arcanatable.engine.ChimeraPictures
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Owner, Dec 29 ("Is there a way to cache card images?"). Every picture seen was already kept, but in the folder Android
 * empties when it wants room, only once it had been on screen, and separately for every test build (each installs as its
 * own app). Now:
 * - pictures are kept in the app's own storage (not backed up, at most [LIMIT] in all, the longest unused go first);
 * - on Wi-Fi, the pictures of every deck in a game are fetched in the background when it starts;
 * - a test build asks the other test builds on this phone for a picture before the internet ([ChimeraPictureProvider]).
 */
internal object ChimeraPictureStore {
    const val LIMIT = 800L * 1024 * 1024
    const val ACTION = "com.arcanatable.CARD_PICTURES"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var context: Context? = null
    private var ahead: Job? = null

    fun folder(c: Context): File = File(c.noBackupFilesDir, "card-art").apply { mkdirs() }

    /** Called once when the app starts: moves what the old folder has, then makes room. */
    fun init(c: Context): File {
        val app = c.applicationContext ?: c
        context = app
        val dir = folder(app)
        scope.launch {
            File(app.cacheDir, "card-art").listFiles()?.forEach { old -> val to = File(dir, old.name); if (to.exists() || !old.renameTo(to)) old.delete() }
            trim(dir, LIMIT)
        }
        return dir
    }

    /** Deletes the pictures unused for longest until the rest fit in [limit]. */
    internal fun trim(dir: File, limit: Long) {
        val files = dir.listFiles().orEmpty()
        var total = files.sumOf { it.length() }
        if (total <= limit) return
        for (f in files.sortedBy { it.lastModified() }) { total -= f.length(); f.delete(); if (total <= limit * 9 / 10) return }
    }

    /** Written whole or not at all, so a picture cut off half-way is never shown again later. */
    fun write(file: File, bytes: ByteArray) {
        val part = File.createTempFile("part", ".tmp", file.parentFile)
        try { part.writeBytes(bytes); if (!part.renameTo(file)) part.copyTo(file, overwrite = true) } finally { part.delete() }
    }

    /** The other test builds' picture providers, found once. */
    private val siblings: List<Uri> by lazy {
        val app = context ?: return@lazy emptyList()
        runCatching {
            app.packageManager.queryIntentContentProviders(Intent(ACTION), 0).map { it.providerInfo }
                .filter { it.packageName != app.packageName }.map { Uri.parse("content://${it.authority}") }
        }.getOrDefault(emptyList())
    }

    /** True when another test build had this picture and it is now saved here too. */
    fun fromSibling(file: File): Boolean {
        val app = context ?: return false
        for (from in siblings) {
            val bytes = runCatching { app.contentResolver.openInputStream(Uri.withAppendedPath(from, file.name))?.use { it.readBytes() } }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) return runCatching { write(file, bytes) }.isSuccess
        }
        return false
    }

    private fun onWifi(): Boolean = runCatching {
        val net = context!!.getSystemService(ConnectivityManager::class.java)
        net.activeNetwork != null && !net.isActiveNetworkMetered
    }.getOrDefault(false)

    /** A game starts: fetch the pictures its decks may need, yours first. A new game replaces what is still waiting. */
    fun fetchAhead(decks: List<Pair<String?, List<String>>>) {
        ahead?.cancel()
        if (!ChimeraAssist.picturesAhead.value) return
        ahead = scope.launch {
            var waited = 0
            while (!ChimeraPictures.ready() && waited++ < 60) delay(500)
            val seen = HashSet<String>()
            for ((seat, deck) in decks) for (name in deck) {
                if (name.isBlank() || !seen.add("$seat|$name")) continue
                val link = ChimeraPictures.picture(name, seat) ?: continue
                while (!onWifi()) delay(30_000)
                val before = ChimeraPictureHealth.troubles()
                if (!CardImages.save(link, name) && ChimeraPictureHealth.troubles() != before) {
                    ChimeraPictureHealth.waitForRecovery()
                    CardImages.save(link, name)
                }
            }
        }
    }

    /** "1,240 pictures saved, 118 MB". */
    fun summary(c: Context): String {
        val files = folder(c).listFiles().orEmpty()
        return "%,d pictures saved, %d MB.".format(java.util.Locale.US, files.size, files.sumOf { it.length() } / (1024 * 1024))
    }
}

/**
 * Test builds only (declared in src/debug): lets another test build on this phone copy a saved card picture. Read-only,
 * and it opens nothing but picture files by their fingerprint name.
 */
class ChimeraPictureProvider : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val name = uri.lastPathSegment.orEmpty()
        val file = if (mode == "r" && allowed(name)) File(ChimeraPictureStore.folder(context!!), name) else null
        if (file == null || !file.isFile) throw FileNotFoundException(name)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(uri: Uri) = "image/*"
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0

    companion object { internal fun allowed(name: String) = Regex("[0-9a-f]{40}\\.img").matches(name) }
}
