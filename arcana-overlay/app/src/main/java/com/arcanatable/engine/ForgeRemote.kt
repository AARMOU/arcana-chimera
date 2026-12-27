package com.arcanatable.engine

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Messenger
import org.arcanachimera.forgehost.ArcanaForgeHost
import org.json.JSONObject

/**
 * The app's side of the Forge game process (owner, Nov 21). Messages sent before the process is ready wait in order;
 * replies arrive on their own thread, as Forge's messages always did. If the process ends during a game, [lost] is
 * told once.
 */
internal class ForgeRemote(
    private val app: Context,
    private val deliver: (to: String?, message: JSONObject) -> Unit,
    private val lost: (reason: String) -> Unit,
) {
    private val session = java.util.UUID.randomUUID().toString()
    @Volatile private var generation = Fresh.generation
    private val thread = HandlerThread("forge-ipc-app").also { it.start() }
    private val handler = Handler(thread.looper)
    private val inbox = ForgeIpc.Reassembler()
    private val lock = Any()
    private var service: Messenger? = null
    private val waiting = ArrayList<Triple<Int, String, Bundle?>>()
    private var bound = false
    @Volatile private var closed = false

    private val reply = Messenger(Handler(thread.looper) { m ->
        val data = m.data
        if (data != null && data.getString("s") == session) runCatching {
            when (m.what) {
                ForgeIpc.EMIT -> inbox.add(data)?.let { val o = JSONObject(it); Fresh.note(o); deliver(data.getString("to"), o) }
                ForgeIpc.PROGRESS -> ChimeraLoading.report(data.getFloat("f"), data.getString("t").orEmpty())
            }
        }
        true
    })

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null) { gone("the game process didn't answer"); return }
            runCatching { binder.linkToDeath({ gone("the game process ended") }, 0) }
            synchronized(lock) {
                if (closed) return
                service = Messenger(binder)
                val queued = waiting.toList()
                waiting.clear()
                queued.forEach { (what, payload, extras) -> post(what, payload, extras) }
            }
        }
        override fun onServiceDisconnected(name: ComponentName?) = gone("the game process ended")
        override fun onBindingDied(name: ComponentName?) = gone("the game process ended")
        override fun onNullBinding(name: ComponentName?) = gone("the game process didn't answer")
    }

    /**
     * Owner, Dec 6 ("I can't start a second game after playing through the first"): a long token-heavy game left the
     * game process at its 512 MB ceiling, and the next game, sent to the same process, never got its first turn. When
     * the last game came near the ceiling (or Forge turned undo off for low memory), that process is ended and the new
     * game starts in a fresh one, with all its memory. It loads its card database again (the loading screen shows).
     */
    internal object Fresh {
        @Volatile var generation = 0
        @Volatile private var peakUsedMb = 0
        @Volatile private var lowMemory = false
        const val RESTART_AT_MB = 300

        /** Every Forge state carries the process's memory in use; remember the most it reached this game. */
        fun note(o: JSONObject) {
            val t = o.optJSONObject("engineTimingsMs") ?: return
            val used = t.optInt("usedMb", 0)
            if (used > peakUsedMb) peakUsedMb = used
            if (t.optString("undo") == "Low memory") lowMemory = true
        }

        fun needed(): Boolean = peakUsedMb >= RESTART_AT_MB || lowMemory

        /** Ends the game process if it's running. Returns its pid, or null if there was none. */
        fun end(app: Context): Int? {
            val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return null
            val name = app.packageName + ":forge"
            val pid = runCatching { am.runningAppProcesses?.firstOrNull { it.processName == name }?.pid }.getOrNull()
            generation++               // the old game's connection dying is expected: not "the engine stopped"
            peakUsedMb = 0
            lowMemory = false
            if (pid != null) android.os.Process.killProcess(pid)
            return pid
        }

        fun alive(app: Context, pid: Int): Boolean {
            val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return false
            return runCatching { am.runningAppProcesses?.any { it.pid == pid } == true }.getOrDefault(false)
        }
    }

    /** Starts the game process and sends it the new game. False: it couldn't be started (use this process instead). */
    fun start(createPayload: String): Boolean {
        if (Fresh.needed()) {
            val pid = Fresh.end(app)
            generation = Fresh.generation
            ChimeraLoading.report(0f, "Starting a fresh game engine")
            if (pid != null) {
                // Bind once the old process is gone, so the new game can't land in it; messages wait until then.
                send(ForgeIpc.CREATE, createPayload)
                val began = android.os.SystemClock.uptimeMillis()
                val bindWhenGone = object : Runnable {
                    override fun run() {
                        if (closed) return
                        if (Fresh.alive(app, pid) && android.os.SystemClock.uptimeMillis() - began < 5_000) { handler.postDelayed(this, 50); return }
                        bound = runCatching {
                            app.bindService(Intent(app, ForgeProcessService::class.java), connection, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
                        }.getOrDefault(false)
                        if (!bound) gone("the game process couldn't be started")
                    }
                }
                handler.post(bindWhenGone)
                return true
            }
        }
        bound = runCatching {
            app.bindService(Intent(app, ForgeProcessService::class.java), connection, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
        }.getOrDefault(false)
        if (!bound) { runCatching { app.unbindService(connection) }; thread.quitSafely(); return false }
        send(ForgeIpc.CREATE, createPayload)
        return true
    }

    fun receive(from: String, message: JSONObject, stops: Set<String>) =
        send(ForgeIpc.RECEIVE, message.toString(), Bundle().apply { putString("from", from); putStringArrayList("stops", ArrayList(stops)) })

    fun addGuest(seatId: String, seat: ArcanaForgeHost.Seat) =
        send(ForgeIpc.ADD_GUEST, JSONObject().put("seatId", seatId).put("seat", ForgeEngineCore.seatJson(seat)).toString())

    fun flags(quiet: Boolean, ownStack: Boolean) =
        send(ForgeIpc.FLAGS, JSONObject().put("quiet", quiet).put("ownStack", ownStack).toString())

    /** The game is over or abandoned: tell the process and let it go. */
    fun close() {
        synchronized(lock) {
            if (closed) return
            post(ForgeIpc.SHUTDOWN, "", null)
            closed = true
        }
        if (bound) runCatching { app.unbindService(connection) }
        handler.postDelayed({ thread.quitSafely() }, 2_000)
    }

    private fun send(what: Int, payload: String, extras: Bundle? = null) {
        synchronized(lock) {
            if (closed) return
            if (service == null) waiting += Triple(what, payload, extras) else post(what, payload, extras)
        }
    }

    /** Caller holds [lock]. */
    private fun post(what: Int, payload: String, extras: Bundle?) {
        val target = service ?: return
        try {
            ForgeIpc.send(target, what, session, payload, extras, reply)
        } catch (e: android.os.DeadObjectException) {
            handler.post { gone("the game process ended") }
        } catch (e: android.os.RemoteException) {
            // still full after 5 s of waiting (ForgeIpc.sendPiece): this message is lost, the game process is not;
            // the app's own watchdog asks for a refresh
            android.util.Log.w("ForgeRemote", "a message to Forge was lost: $e")
        }
    }

    private fun gone(reason: String) {
        synchronized(lock) {
            if (closed) return
            closed = true
            service = null
        }
        if (bound) runCatching { app.unbindService(connection) }
        if (generation == Fresh.generation) handler.post { lost(reason) } // else: ended on purpose for a fresh game
        handler.postDelayed({ thread.quitSafely() }, 2_000)
    }
}
