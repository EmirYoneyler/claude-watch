package com.emir.watchbttest.events

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Olay geçmişi ([com.emir.watchbttest.notifications.NotificationStore] gibi): filesDir'de küçük bir JSON dosyası,
 * yalnızca son 7 gün. Veri telefondan çıkmaz. Her kayıt olayın kendisi + verilen karar + kararın kaynağı.
 * Aynı olay (kimlik ya da tekrar anahtarı) ikinci kez kabul edilmez.
 */
class EventStore(private val file: File?) {

    companion object {
        const val RETENTION_MS = 7L * 24 * 60 * 60 * 1000
        const val DEDUP_WINDOW_MS = 24L * 60 * 60 * 1000
        private const val MAX_ITEMS = 300

        @Volatile private var instance: EventStore? = null

        fun get(context: Context): EventStore = instance ?: synchronized(this) {
            instance ?: EventStore(File(context.applicationContext.filesDir, "events.json")).also { instance = it }
        }
    }

    /** [decision]: "ara", "bildir", "sessiz". [by]: "kural", "model", "sınır" ya da "varsayılan". [seen]: "ne kaçırdım"da okundu. */
    class Item(
        val event: Event, val decision: Decision, val by: String, val note: String,
        val handledAt: Long, var seen: Boolean = false
    )

    private val items = mutableListOf<Item>()

    init { load() }

    @Synchronized
    private fun load() {
        try {
            if (file != null && file.exists()) {
                val arr = JSONArray(file.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val e = Event(
                        o.optString("id"), o.optLong("ts"), o.optString("source"), o.optString("type"), o.optString("text"),
                        if (o.has("score")) o.optDouble("score") else null, o.optString("dedup")
                    )
                    val d = Decision.parse(o.optString("decision")) ?: continue
                    items += Item(e, d, o.optString("by"), o.optString("note"), o.optLong("handledAt"), o.optBoolean("seen"))
                }
            }
        } catch (e: Exception) {
            items.clear()
        }
        prune(System.currentTimeMillis())
    }

    /** true: bu olay daha önce işlendi (aynı kimlik) ya da son 24 saatte aynı içerik bildirildi. */
    @Synchronized
    fun isDuplicate(e: Event, now: Long = System.currentTimeMillis()): Boolean =
        items.any { it.event.id == e.id } ||
            items.any { it.event.dedupKey() == e.dedupKey() && now - it.handledAt < DEDUP_WINDOW_MS }

    /** Olayı kararıyla kaydeder. Tekrarsa kaydetmez ve false döner (çağıran hiçbir şey yapmamalı). */
    @Synchronized
    fun add(e: Event, decision: Decision, by: String, note: String = "", now: Long = System.currentTimeMillis()): Boolean {
        if (isDuplicate(e, now)) return false
        items += Item(e, decision, by, note.take(160), now)
        prune(now)
        save()
        return true
    }

    /** Yeniden eskiye. */
    @Synchronized
    fun recent(hours: Int = 48, now: Long = System.currentTimeMillis()): List<Item> {
        val since = now - hours.coerceIn(1, 168) * 3_600_000L
        return items.filter { it.handledAt >= since }.sortedByDescending { it.handledAt }
    }

    /** "Ne kaçırdım" özeti için: son [hours] saatte sessize düşen ve henüz okunmamış olaylar. */
    @Synchronized
    fun silentUnseen(hours: Int, now: Long = System.currentTimeMillis()): List<Item> =
        recent(hours, now).filter { it.decision == Decision.SILENT && !it.seen }

    @Synchronized
    fun markSilentSeen(hours: Int, now: Long = System.currentTimeMillis()) {
        val list = silentUnseen(hours, now)
        if (list.isEmpty()) return
        list.forEach { it.seen = true }
        save()
    }

    @Synchronized
    fun count(): Int = items.size

    @Synchronized
    fun clear() {
        items.clear()
        file?.delete()
    }

    private fun prune(now: Long) {
        items.removeAll { now - it.handledAt > RETENTION_MS }
        while (items.size > MAX_ITEMS) items.removeAt(0)
    }

    private fun save() {
        val f = file ?: return
        try {
            val arr = JSONArray()
            items.forEach { i ->
                val o = JSONObject().put("id", i.event.id).put("ts", i.event.ts).put("source", i.event.source)
                    .put("type", i.event.type).put("text", i.event.text).put("dedup", i.event.dedup)
                    .put("decision", i.decision.label).put("by", i.by).put("note", i.note)
                    .put("handledAt", i.handledAt).put("seen", i.seen)
                i.event.score?.let { o.put("score", it) }
                arr.put(o)
            }
            f.writeText(arr.toString())
        } catch (e: Exception) {
            // Kayıt başarısızsa asıl işi bozma
        }
    }
}
