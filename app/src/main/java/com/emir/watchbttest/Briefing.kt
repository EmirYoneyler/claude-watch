package com.emir.watchbttest

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.emir.watchbttest.ideas.IdeaInbox
import com.emir.watchbttest.notifications.NotificationStore
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Sabah brifingi (08:30): bugünün takvimi, gece rüyasının sonucu, kaçan bildirimler, yeni fikirler
 * dünkü harcama, bugün vadesi gelen sözler ve (posta bağlıysa) yeni staj başvuru cevapları. Claude çağrılmaz (ücretsiz); metin telefonda hazırlanır, saate sohbet mesajı
 * olarak ve bildirim olarak gider.
 */
object Briefing {

    private val tr = Locale("tr", "TR")

    fun build(context: Context): String {
        val app = context.applicationContext
        Memory.init(app)
        Usage.init(app)
        NotificationStore.init(app)
        IdeaInbox.init(app)

        val parts = ArrayList<String>()
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        parts += (if (h in 5..11) "Günaydın Emir." else "Merhaba Emir.") + " " +
            SimpleDateFormat("d MMMM EEEE", tr).format(Date()) + "."

        val events = todayEvents(app)
        parts += when {
            events == null -> "Takvim izni yok."
            events.isEmpty() -> "Bugün takviminde etkinlik yok."
            else -> "Bugün ${events.size} etkinlik: " + events.take(4).joinToString(", ") +
                (if (events.size > 4) " ve ${events.size - 4} tane daha." else ".")
        }

        Dream.lastRun()?.let { (t, msg) ->
            if (System.currentTimeMillis() - t < 18 * 3_600_000L) parts += "Gece rüyası: $msg"
        }

        val missed = NotificationStore.recent(12)
        if (missed.isNotEmpty()) {
            val byApp = missed.groupingBy { it.app }.eachCount().entries.sortedByDescending { it.value }
            parts += "Gece ${missed.size} bildirim geldi (" + byApp.take(3).joinToString { "${it.key} ${it.value}" } + ")."
        }

        val newIdeas = IdeaInbox.ideas().count { it.optString("status") == "new" }
        if (newIdeas > 0) parts += "Fikir Avcısı'nda dinlemediğin $newIdeas fikir var."

        // Haftalık harcama satırı (bildirimlere göre; hata brifingi bozmaz)
        try { weeklySpendLine(app)?.let { parts += it } } catch (e: Exception) { /* sessiz */ }

        // Bugün vadesi gelen sözler (söz defteri; hata brifingi bozmaz)
        try {
            com.emir.watchbttest.commitments.CommitmentLogic.briefingLine(
                com.emir.watchbttest.commitments.CommitmentStore.get(app).open(), System.currentTimeMillis())?.let { parts += it }
        } catch (e: Exception) { /* sessiz */ }

        // Akşam hazırlık turu: eksik yoksa tek satır, çözülmemiş uyarı varsa cümlesi (hata brifingi bozmaz)
        try {
            com.emir.watchbttest.prep.PrepLogic.briefingLine(
                com.emir.watchbttest.prep.PrepStore.get(app).lastRun(), System.currentTimeMillis())?.let { parts += it }
        } catch (e: Exception) { /* sessiz */ }

        // Yanlış anladım defteri: dün öğrendiğim kural, "kalsın mı?" (hata brifingi bozmaz)
        try {
            val log = com.emir.watchbttest.learning.MisunderstandingLog.get(app)
            com.emir.watchbttest.learning.RuleLogic.briefingLine(
                com.emir.watchbttest.learning.RuleBook.get(app).pending(), log.countRecent())?.let { parts += it }
        } catch (e: Exception) { /* sessiz */ }

        // Staj başvuru cevapları (posta bağlıysa; hata brifingi bozmaz). Yalnızca şirket adları söylenir.
        try { com.emir.watchbttest.tools.StajReplies.briefingLine(app)?.let { parts += it } } catch (e: Exception) { /* sessiz */ }

        // Zamanlı ellerin son sonucu (hata brifingi bozmaz)
        try { parts += com.emir.watchbttest.hands.Hands.store(app).briefingLines() } catch (e: Exception) { /* sessiz */ }

        val y = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        val yDay = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(y.time)
        val spent = Usage.total { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(it)) == yDay }.cost()
        val month = Usage.total { Usage.isThisMonth(it) }.cost()
        parts += "Dün ${Usage.cents(spent)} harcandı, bu ay ${Usage.cents(month)}."
        return parts.joinToString(" ")
    }

    /** "Son 7 günde 1.840 TL, en çok yemek; önceki haftadan %20 fazla (bildirimlere göre)." Kayıt yoksa null. */
    internal fun weeklySpendLine(app: Context, now: Long = System.currentTimeMillis()): String? {
        val items = com.emir.watchbttest.notifications.SpendStore.get(app).all()
        val week = 7 * 86_400_000L
        val cur = com.emir.watchbttest.notifications.SpendReport.summarize(items, now - week, now + 1)
        if (cur.count == 0) return null
        val prev = com.emir.watchbttest.notifications.SpendReport.summarize(items, now - 2 * week, now - week)
        val sb = StringBuilder("Son 7 günde ${com.emir.watchbttest.notifications.SpendParser.formatTl(cur.totalKurus)} TL")
        cur.byCategory.firstOrNull()?.takeIf { cur.byCategory.size > 1 }?.let { sb.append(", en çok ${it.first}") }
        if (prev.totalKurus > 0) {
            val pct = Math.round((cur.totalKurus - prev.totalKurus) * 100.0 / prev.totalKurus).toInt()
            sb.append(when { pct > 0 -> "; önceki haftadan %$pct fazla"; pct < 0 -> "; önceki haftadan %${-pct} az"; else -> "; önceki haftayla aynı" })
        }
        return sb.append(" (bildirimlere göre).").toString()
    }

    /** Saate ve bildirime gönderir. */
    fun deliver(context: Context): String {
        // Zamanı gelmiş zamanlı elleri önce çalıştır ki sonuçları brifinge girsin
        try { com.emir.watchbttest.hands.Hands.runDue(context.applicationContext) } catch (e: Exception) { AppLog.log("Eller brifing öncesi çalışmadı: ${e.message}") }
        val text = build(context)
        val p = prefs(context)
        val hist = try { org.json.JSONArray(p.getString("history", "[]")) } catch (e: Exception) { org.json.JSONArray() }
        hist.put(org.json.JSONObject().put("t", System.currentTimeMillis()).put("text", text))
        while (hist.length() > 30) hist.remove(0)
        p.edit().putString("history", hist.toString()).apply()
        WatchLink.record('C', text)
        Notifier.showReply(context.applicationContext, text)
        return text
    }

    /** Bugünün etkinlikleri ("10:00 Toplantı"); izin yoksa null. Yalnızca başlık ve saat okunur. */
    private fun todayEvents(app: Context): List<String>? {
        if (app.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return null
        val c = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val start = c.timeInMillis
        val end = start + 86_400_000L
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, start)
            ContentUris.appendId(it, end)
        }.build()
        val hm = SimpleDateFormat("HH:mm", tr)
        val utcDay = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(start))
        val out = ArrayList<Pair<Long, String>>()
        return try {
            app.contentResolver.query(
                uri,
                arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY),
                null, null, "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { cur ->
                while (cur.moveToNext() && out.size < 20) {
                    val title = cur.getString(0).orEmpty().ifBlank { "(başlıksız)" }.take(40)
                    val begin = cur.getLong(1)
                    if (cur.getInt(2) == 1) {
                        if (utcDay.format(Date(begin)) == today) out += 0L to "tüm gün $title"
                    } else {
                        out += begin to "${hm.format(Date(begin))} $title"
                    }
                }
            }
            out.sortedBy { it.first }.map { it.second }
        } catch (e: Exception) {
            null
        }
    }

    fun delayUntil(hour: Int, minute: Int, now: Long = System.currentTimeMillis()): Long {
        val c = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis - now
    }

    // ---------- Açma / kapama ----------

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("briefing", Context.MODE_PRIVATE)

    /** Gönderilmiş brifingler, en yenisi önce. */
    fun history(c: Context): List<org.json.JSONObject> {
        val arr = try { org.json.JSONArray(prefs(c).getString("history", "[]")) } catch (e: Exception) { org.json.JSONArray() }
        return List(arr.length()) { arr.getJSONObject(it) }.reversed()
    }

    fun isEnabled(c: Context) = prefs(c).getBoolean("on", true)

    fun setEnabled(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("on", on).apply()
        BriefingWorker.schedule(c)
    }
}

class BriefingWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        if (!Briefing.isEnabled(applicationContext)) return Result.success()
        return try {
            Briefing.deliver(applicationContext)
            AppLog.log("Sabah brifingi gönderildi.")
            Result.success()
        } catch (e: Exception) {
            AppLog.log("Sabah brifingi hazırlanamadı: ${e.message}")
            Result.success()
        }
    }

    companion object {
        private const val NAME = "morning_briefing"

        fun schedule(context: Context) {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (!Briefing.isEnabled(context)) {
                wm.cancelUniqueWork(NAME)
                return
            }
            val req = PeriodicWorkRequestBuilder<BriefingWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(Briefing.delayUntil(8, 30), TimeUnit.MILLISECONDS)
                .build()
            // KEEP: uygulama her açıldığında saat kaymasın
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
