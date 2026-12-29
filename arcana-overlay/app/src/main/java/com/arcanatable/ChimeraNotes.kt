package com.arcanatable

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Owner, Dec 29: news during a game ("Offline AI picked Bear") opened a window that had to be closed with OK. It is now a
 * small note at the top of the table that closes by itself: tap it to close it sooner, hold it to keep reading. The game
 * never waits for it. Problems and refused moves keep their window.
 */
internal object ChimeraNotes {
    class Note(val id: Long, val text: String)
    val items = mutableStateListOf<Note>()
    private var next = 0L
    private var prefs: SharedPreferences? = null
    var seconds by mutableFloatStateOf(DEFAULT)
        private set

    const val DEFAULT = 4f
    const val MOST = 3

    fun init(p: SharedPreferences) { prefs = p; seconds = p.getFloat("note_seconds", DEFAULT).coerceIn(2f, 15f) }
    fun changeSeconds(v: Float) { seconds = v.coerceIn(2f, 15f); prefs?.edit()?.putFloat("note_seconds", seconds)?.apply() }

    fun add(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        items.removeAll { it.text == clean } // the same news again starts its time over
        items.add(Note(next++, clean))
        while (items.size > MOST) items.removeAt(0)
    }

    fun dismiss(note: Note) { items.remove(note) }
    fun clear() = items.clear()

    /** The chosen time, longer for a text that takes longer to read (about 15 letters a second). */
    fun timeMs(text: String, chosen: Float = seconds): Long = maxOf((chosen * 1000).toLong(), 1000L + text.length * 1000L / 15)
}

@Composable
internal fun ChimeraNoteRows() {
    ChimeraNotes.items.toList().forEach { note ->
        key(note.id) {
            var held by remember { mutableStateOf(false) }
            LaunchedEffect(held, ChimeraNotes.seconds) { if (!held) { delay(ChimeraNotes.timeMs(note.text)); ChimeraNotes.dismiss(note) } }
            Row(Modifier.widthIn(max = 440.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel.copy(alpha = 0.96f))
                .border(1.dp, Mint.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                .pointerInput(note.id) { detectTapGestures(onPress = { held = true; tryAwaitRelease(); held = false }, onLongPress = {}, onTap = { ChimeraNotes.dismiss(note) }) }
                .padding(horizontal = 14.dp, vertical = 12.dp).testTag("chimera-note"), verticalAlignment = Alignment.CenterVertically) {
                Text(note.text, color = SoftWhite, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            }
        }
    }
}
