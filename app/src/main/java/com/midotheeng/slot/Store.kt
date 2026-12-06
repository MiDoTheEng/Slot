package com.midotheeng.slot

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** handle: what you typed for the YouTube channel (@handle, link or UC… id). Empty = no counter. */
data class Channel(val id: Long, val name: String, val color: Int, val handle: String = "")

/** Latest subscriber count. base = first count seen today, for the "+N today" figure. */
data class Subs(val n: Long, val hidden: Boolean, val at: Long, val base: Long, val baseDate: String) {
    val today: Long get() = if (baseDate == LocalDate.now().toString()) n - base else 0
}

/** days: bit 0 = Monday … bit 6 = Sunday. */
data class Slot(val id: Long, val channelId: Long, val days: Int, val hour: Int, val minute: Int) {
    fun on(day: DayOfWeek) = days and (1 shl (day.value - 1)) != 0
    val time: LocalTime get() = LocalTime.of(hour, minute)
}

/** One slot on one date. */
data class Occurrence(val slot: Slot, val channel: Channel, val date: LocalDate) {
    val at: LocalDateTime get() = date.atTime(slot.time)
    val key: String get() = "${slot.id}|$date"
}

const val ALL_DAYS = 0b1111111

val Palette = listOf(
    0xFFB3261E.toInt(), 0xFF1D4ED8.toInt(), 0xFF15803D.toInt(),
    0xFF7E22CE.toInt(), 0xFFC2410C.toInt(), 0xFF0F766E.toInt(),
)

object Store {
    private lateinit var prefs: SharedPreferences

    // Compose state, so every screen redraws the moment something is added, renamed or ticked.
    var channels by mutableStateOf<List<Channel>>(emptyList()); private set
    var slots by mutableStateOf<List<Slot>>(emptyList()); private set
    private var done by mutableStateOf<Set<String>>(emptySet())
    var subs by mutableStateOf<Map<Long, Subs>>(emptyMap()); private set

    /** Bumped on every change so the UI redraws. */
    val version = MutableStateFlow(0)

    fun load(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("slot", Context.MODE_PRIVATE)
        channels = JSONArray(prefs.getString("channels", "[]")).let { a ->
            List(a.length()) { a.getJSONObject(it).run { Channel(getLong("id"), getString("name"), getInt("color"), optString("handle")) } }
        }
        slots = JSONArray(prefs.getString("slots", "[]")).let { a ->
            List(a.length()) {
                a.getJSONObject(it).run { Slot(getLong("id"), getLong("ch"), getInt("days"), getInt("h"), getInt("m")) }
            }
        }
        done = prefs.getStringSet("done", emptySet())!!.toSet()
        subs = JSONObject(prefs.getString("subs", "{}")!!).let { o ->
            o.keys().asSequence().associate { k ->
                val j = o.getJSONObject(k)
                k.toLong() to Subs(j.getLong("n"), j.optBoolean("hidden"), j.getLong("at"), j.getLong("base"), j.getString("baseDate"))
            }
        }
    }

    var apiKey: String
        get() = prefs.getString("apiKey", "") ?: ""
        set(v) { prefs.edit().putString("apiKey", v.trim()).apply(); version.value++ }

    /** Record new counts (channelId → count, or null when the channel hides it). */
    fun putSubs(fresh: Map<Long, Pair<Long, Boolean>>) {
        val today = LocalDate.now().toString()
        val now = System.currentTimeMillis()
        val m = subs.toMutableMap()
        fresh.forEach { (id, v) ->
            val old = m[id]
            val keepBase = old != null && old.baseDate == today
            m[id] = Subs(v.first, v.second, now, if (keepBase) old!!.base else (old?.n ?: v.first), today)
        }
        subs = m.filterKeys { k -> channels.any { it.id == k } }
        val o = JSONObject()
        subs.forEach { (k, v) ->
            o.put(k.toString(), JSONObject().put("n", v.n).put("hidden", v.hidden).put("at", v.at).put("base", v.base).put("baseDate", v.baseDate))
        }
        prefs.edit().putString("subs", o.toString()).apply()
        version.value++
    }

    private fun save() {
        val ch = JSONArray().apply {
            channels.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("color", it.color).put("handle", it.handle)) }
        }
        val sl = JSONArray().apply {
            slots.forEach {
                put(JSONObject().put("id", it.id).put("ch", it.channelId).put("days", it.days).put("h", it.hour).put("m", it.minute))
            }
        }
        // Keep the done list small: forget ticks older than 90 days.
        val cutoff = LocalDate.now().minusDays(90).toString()
        done = done.filter { it.substringAfter('|') >= cutoff }.toSet()
        prefs.edit().putString("channels", ch.toString()).putString("slots", sl.toString())
            .putStringSet("done", done).apply()
        version.value++
    }

    private fun newId() = System.currentTimeMillis()

    // ---- channels ----
    fun addChannel(name: String, color: Int, handle: String) { channels = channels + Channel(newId(), name.trim(), color, handle.trim()); save() }
    fun updateChannel(c: Channel) { channels = channels.map { if (it.id == c.id) c else it }; save() }
    fun deleteChannel(id: Long) {
        channels = channels.filter { it.id != id }
        slots = slots.filter { it.channelId != id }
        save()
    }

    // ---- slots ----
    fun addSlot(channelId: Long, days: Int, hour: Int, minute: Int) {
        slots = slots + Slot(newId(), channelId, days, hour, minute); save()
    }
    fun updateSlot(s: Slot) { slots = slots.map { if (it.id == s.id) s else it }; save() }
    fun deleteSlot(id: Long) { slots = slots.filter { it.id != id }; save() }
    fun slotsOf(channelId: Long) = slots.filter { it.channelId == channelId }.sortedBy { it.time }

    // ---- done ----
    fun isDone(o: Occurrence) = o.key in done
    fun setDone(slotId: Long, date: LocalDate, value: Boolean) {
        val k = "$slotId|$date"
        done = if (value) done + k else done - k
        save()
    }

    // ---- queries ----
    fun occurrencesOn(date: LocalDate): List<Occurrence> {
        val byId = channels.associateBy { it.id }
        return slots.filter { it.on(date.dayOfWeek) }
            .mapNotNull { s -> byId[s.channelId]?.let { Occurrence(s, it, date) } }
            .sortedBy { it.slot.time }
    }

    fun weekOf(date: LocalDate): List<LocalDate> {
        // Week runs Saturday → Friday (Arabic calendar week).
        val start = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY))
        return List(7) { start.plusDays(it.toLong()) }
    }

    /** Occurrences with a time in (from, to]. */
    fun occurrencesBetween(from: LocalDateTime, to: LocalDateTime): List<Occurrence> {
        val out = mutableListOf<Occurrence>()
        var d = from.toLocalDate()
        while (!d.isAfter(to.toLocalDate())) {
            occurrencesOn(d).filterTo(out) { it.at.isAfter(from) && !it.at.isAfter(to) }
            d = d.plusDays(1)
        }
        return out
    }

    /** Epoch millis of the next slot strictly after [after], or null if there are none. */
    fun nextAfter(after: LocalDateTime): Long? {
        if (slots.isEmpty()) return null
        return occurrencesBetween(after, after.plusDays(8)).minByOrNull { it.at }
            ?.at?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
    }

    var lastCheck: Long
        get() = prefs.getLong("lastCheck", 0L)
        set(v) { prefs.edit().putLong("lastCheck", v).apply() }
}
