package com.arcanatable

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * Owner, Dec 21 (audit of what reaches the screen): public game state the Forge host sends that Arcana never showed.
 * - A player's counters and designations ("chimeraStatus"): poison (sent, never shown), energy, experience, rad,
 *   tickets..., the monarch, the initiative, the city's blessing, the Ring's temptations, speed. They go into the
 *   player's trackers line, where manual games already show them.
 * - What else sits in a command zone besides commanders: emblems, dungeons, the Ring. Arcana only looked for the
 *   commander there.
 * - Day or night.
 */
internal object ChimeraPlayerStatus {

    var dayNight: String? by mutableStateOf(null)
        private set

    /** Command-zone cards other than commanders, by player id (TablePlayer.id). */
    var commandCards: Map<String, List<GameCard>> by mutableStateOf(emptyMap())
        private set

    fun update(dayNight: String?, commandCards: Map<String, List<GameCard>>) {
        val dn = dayNight?.takeIf { it == "Day" || it == "Night" }
        if (dn != this.dayNight) this.dayNight = dn
        val cleaned = commandCards.filterValues { it.isNotEmpty() }
        if (cleaned != this.commandCards) this.commandCards = cleaned
    }

    fun clear() { dayNight = null; commandCards = emptyMap() }

    /** The trackers a player shows: counters by name, designations as 1, "The Ring tempted" and "Speed" by count. */
    fun counters(status: JSONObject?): Map<String, Int> {
        if (status == null) return emptyMap()
        val out = LinkedHashMap<String, Int>()
        status.optJSONArray("designations")?.let { d -> for (i in 0 until d.length()) d.optString(i).takeIf(String::isNotBlank)?.let { out[it.uppercase()] = 1 } }
        status.optJSONObject("counters")?.let { c -> c.keys().forEach { k -> c.optInt(k).takeIf { it > 0 }?.let { out[k] = it } } }
        status.optInt("ringTempted").takeIf { it > 0 }?.let { out["Ring tempted"] = it }
        status.optInt("speed").takeIf { it > 0 }?.let { out["Speed"] = it }
        return out
    }
}
