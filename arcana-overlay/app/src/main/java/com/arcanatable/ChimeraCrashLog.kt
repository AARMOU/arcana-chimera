package com.arcanatable

import android.content.Context
import android.util.Log
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Owner, Nov 21: the diagnostic report kept only the most recent crash, so earlier out-of-memory crashes (a game that
 * stopped mid-turn, then the deck editor) couldn't be told apart. Every crash, from the app and from the separate Forge
 * game process, now goes into a small file both can write (SharedPreferences are not shared between processes), with
 * the memory in use at that moment. The report lists the newest [KEEP].
 */
internal object ChimeraCrashLog {
    private const val FILE = "chimera-crashes.txt"
    private const val KEEP = 6
    private const val SEPARATOR = "\n=====\n"

    /** "App: 412 of 512 MB in use" for this process. */
    fun memoryLine(): String {
        val rt = Runtime.getRuntime()
        val used = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        return "$used of ${rt.maxMemory() / (1024 * 1024)} MB in use"
    }

    /** Free room left in this process's memory, in MB. */
    fun headroomMb(): Long {
        val rt = Runtime.getRuntime()
        return (rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())) / (1024 * 1024)
    }

    /** When this process started (uptime), to tell a crash right after opening from one later on. */
    private val processStart = android.os.SystemClock.elapsedRealtime()
    private const val PREFS = "arcana_options"
    private const val KEY_START_CRASH = "chimera_crashed_on_start"
    private const val START_WINDOW_MS = 20_000L

    /**
     * Owner, Dec 19: true once after the app crashed within 20 s of opening, so the next start can avoid what it was
     * doing (ChimeraFormats opens on Commander). Cleared by asking.
     */
    fun crashedOnLastStart(context: Context): Boolean = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getBoolean(KEY_START_CRASH, false).also { if (it) prefs.edit().putBoolean(KEY_START_CRASH, false).apply() }
    }.getOrDefault(false)

    /**
     * Owner, Dec 19 ("it keeps crashing before I can export it"): each crash also goes to Download/Arcana as a text file
     * (the crash, then the diagnostic log), readable from My Files or a PC while the app won't stay open. Android 10+.
     */
    private fun saveToDownloads(context: Context, at: String, entry: String) {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        val log = runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("diagnostic_events", "").orEmpty() }
            .getOrDefault("").takeLast(400_000)
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "Arcana crash " + at.replace(':', '-').substringBefore('.') + ".txt")
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/Arcana")
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
        resolver.openOutputStream(uri)?.use { out ->
            out.write(("Arcana crash report\n\n" + entry + "\n\n===== Diagnostic log (newest last) =====\n" + log).toByteArray(Charsets.UTF_8))
        }
    }

    /** Records an uncaught crash or a stopped process. Never throws; small allocations only (it may run during OOM). */
    fun record(context: Context, where: String, error: Throwable?, note: String? = null) {
        runCatching {
            if (error != null && where == "App" && android.os.SystemClock.elapsedRealtime() - processStart < START_WINDOW_MS) {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_START_CRASH, true).commit()
            }
        }
        runCatching {
            val at = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            val trace = error?.let { Log.getStackTraceString(it).take(6_000) } ?: note.orEmpty()
            val entry = "$at · $where · ${memoryLine()}\n$trace"
            if (error != null) runCatching { saveToDownloads(context, at, entry) }
            val file = File(context.filesDir, FILE)
            RandomAccessFile(file, "rw").use { raf ->
                raf.channel.lock().use {
                    val old = ByteArray(raf.length().toInt().coerceAtMost(200_000)).also { raf.readFully(it) }.toString(Charsets.UTF_8)
                    val kept = (old.split(SEPARATOR).filter { it.isNotBlank() } + entry).takeLast(KEEP)
                    val bytes = kept.joinToString(SEPARATOR).toByteArray(Charsets.UTF_8)
                    raf.setLength(0)
                    raf.write(bytes)
                }
            }
        }
    }

    /** Newest first. */
    fun entries(context: Context): List<String> = runCatching {
        File(context.filesDir, FILE).takeIf { it.exists() }?.readText()?.split(SEPARATOR)?.filter { it.isNotBlank() }?.reversed()
    }.getOrNull().orEmpty()

    @Volatile private var installed = false

    /** Chains a recorder in front of whatever handler this process already has (once per process). */
    @Synchronized
    fun install(context: Context, where: String) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            record(app, where, error)
            previous?.uncaughtException(thread, error)
        }
    }
}
