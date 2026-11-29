package com.emir.watchbttest.widgets

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.updateAll
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.emir.watchbttest.AppLog
import com.emir.watchbttest.ideas.IdeaInbox
import com.emir.watchbttest.tools.Study
import com.emir.watchbttest.tools.WeatherTool
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Pano: tarif (PanelStore) + en son çözülmüş değerler (panel_state.json).
 * Widget çizilirken ağ/takvim okunmaz; yalnızca bu önbellek okunur. Değerleri [refresh] tazeler.
 */
object Panel {

    data class Line(val label: String, val value: String)
    data class State(val title: String, val lines: List<Line>, val updatedAt: Long)

    @Volatile private var store: PanelStore? = null
    fun store(app: Context): PanelStore =
        store ?: synchronized(this) {
            store ?: PanelStore(File(app.applicationContext.filesDir, "panel.json")).also { store = it }
        }

    private fun stateFile(app: Context) = File(app.applicationContext.filesDir, "panel_state.json")

    /** Widget'ın göstereceği son durum; hiç tazelenmediyse tarifin kendisi ("…" değerleriyle). */
    fun state(app: Context): State {
        try {
            val f = stateFile(app)
            if (f.exists()) {
                val o = JSONObject(f.readText())
                val arr = o.optJSONArray("lines") ?: JSONArray()
                return State(
                    o.optString("title", "Jarvis"),
                    (0 until arr.length()).map { arr.getJSONObject(it).let { l -> Line(l.optString("label"), l.optString("value")) } },
                    o.optLong("updated_at")
                )
            }
        } catch (e: Exception) { /* bozuk dosya: aşağıda tariften kur */ }
        val spec = store(app).get()
        return State(spec.title, spec.rows.map { Line(it.label, "…") }, 0L)
    }

    /** Tarifteki her satırı kaynağından çözer, önbelleğe yazar. Arka plan iş parçacığında çağrılır. */
    fun resolveAndSave(app: Context, now: Long = System.currentTimeMillis()): State {
        val spec = store(app).get()
        if (spec.rows.any { it.source == PanelStore.Source.JOB_STATUS }) IdeaInbox.refreshJobsNow()
        // Ellerin jarvis.panel ile yazdığı satırlar, pano satırlarının altına eklenir
        val lines = spec.rows.map { Line(it.label, resolve(app, it, now)) } +
            com.emir.watchbttest.hands.Hands.store(app).panelLines().map { Line(it.first, it.second) }
        val st = State(spec.title, lines, now)
        stateFile(app).writeText(toJson(st).toString())
        return st
    }

    /** Aynı JSON biçimi saate de gidecek ({title, rows:[{label, value}], updated_at}). */
    fun toJson(st: State): JSONObject = JSONObject()
        .put("title", st.title)
        .put("updated_at", st.updatedAt)
        .put("lines", JSONArray().also { a -> st.lines.forEach { a.put(JSONObject().put("label", it.label).put("value", it.value)) } })

    private fun resolve(app: Context, row: PanelStore.Row, now: Long): String = try {
        when (row.source) {
            PanelStore.Source.COUNTDOWN -> countdownText(row.arg, now)
            PanelStore.Source.CALENDAR_NEXT -> nextEvent(app, now)
            PanelStore.Source.WEATHER -> weather(row.arg)
            PanelStore.Source.STUDY_DUE -> studyDue(app, row.arg)
            PanelStore.Source.JOB_STATUS -> jobStatus(IdeaInbox.prs(), row.arg)
            PanelStore.Source.SPEND -> spendLine(app, row.arg, now)
        }
    } catch (e: Exception) {
        AppLog.log("Pano satırı okunamadı (${row.source.key}): ${e.message}")
        "okunamadı"
    }

    // ---------- Satır kaynakları ----------

    private val ISTANBUL: TimeZone = TimeZone.getTimeZone("Europe/Istanbul")
    private val TR = Locale("tr", "TR")

    /** "yyyy-MM-dd" tarihine kaç gün kaldığı (İstanbul gün sınırına göre). */
    internal fun countdownText(arg: String, now: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = ISTANBUL; isLenient = false }
        val target = try { fmt.parse(arg.trim()) } catch (e: Exception) { null } ?: return "tarih anlaşılamadı"
        val today = fmt.parse(fmt.format(Date(now)))!!
        val days = Math.round((target.time - today.time) / 86_400_000.0).toInt()
        return when {
            days > 1 -> "$days gün"
            days == 1 -> "yarın"
            days == 0 -> "bugün"
            else -> "geçti"
        }
    }

    /** Yerel iş listesinden bir işin kısa durum metni. [arg] işin adından bir parça (boşsa en son iş). */
    internal fun jobStatus(jobs: List<JSONObject>, arg: String): String {
        val q = arg.trim().lowercase()
        val job = (if (q.isEmpty()) jobs.lastOrNull() else jobs.lastOrNull {
            it.optString("title").lowercase().contains(q) || it.optString("repo").lowercase().contains(q)
        }) ?: return "iş yok"
        if (job.optBoolean("merged")) return "birleştirildi"
        return when (val s = job.optString("status")) {
            "ready" -> "hazır, onay bekliyor"
            "report" -> "rapor hazır"
            "nochange" -> "değişiklik gerekmedi"
            "question" -> "sana sorusu var"
            "queued", "pending", "in_progress", "waiting" -> "çalışıyor"
            "" -> "bilinmiyor"
            else -> "tamamlanamadı ($s)"
        }
    }

    private fun nextEvent(app: Context, now: Long): String {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return "takvim izni yok"
        }
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now)
            ContentUris.appendId(it, now + 14 * 86_400_000L)
        }.build()
        app.contentResolver.query(
            uri,
            arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY),
            "${CalendarContract.Instances.ALL_DAY} = 0", null, "${CalendarContract.Instances.BEGIN} ASC"
        )?.use { c ->
            if (c.moveToFirst()) {
                val begin = c.getLong(1)
                val title = c.getString(0).orEmpty().ifBlank { "(başlıksız)" }.take(40)
                val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = ISTANBUL }
                val whenText = when {
                    day.format(Date(begin)) == day.format(Date(now)) -> "bugün"
                    day.format(Date(begin)) == day.format(Date(now + 86_400_000L)) -> "yarın"
                    else -> SimpleDateFormat("d MMM", TR).apply { timeZone = ISTANBUL }.format(Date(begin))
                }
                return "$title · $whenText ${SimpleDateFormat("HH:mm", TR).apply { timeZone = ISTANBUL }.format(Date(begin))}"
            }
        }
        return "14 gün içinde etkinlik yok"
    }

    private fun weather(place: String): String {
        val text = WeatherTool().run(JSONObject().put("place", place.ifBlank { "İstanbul" }).put("days", 1))
        // "<yer> şu an: 12°C, hissedilen 10°C, açık, rüzgar ..." -> "12°C, hissedilen 10°C, açık"
        val seg = text.substringAfter("şu an: ", "").substringBefore(", rüzgar")
        return seg.ifBlank { "okunamadı" }
    }

    /** Harcama kutusu: "1.840 TL (bu hafta)". Yalnızca toplam; veri telefondan çıkmaz. */
    private fun spendLine(app: Context, arg: String, now: Long): String {
        val p = com.emir.watchbttest.notifications.SpendReport.Period.of(arg) ?: com.emir.watchbttest.notifications.SpendReport.Period.MONTH
        val (from, to) = com.emir.watchbttest.notifications.SpendReport.range(p, now)
        val s = com.emir.watchbttest.notifications.SpendReport.summarize(
            com.emir.watchbttest.notifications.SpendStore.get(app).all(), from, to
        )
        if (s.count == 0) return "kayıt yok (${p.label})"
        return "${com.emir.watchbttest.notifications.SpendParser.formatTl(s.totalKurus)} TL (${p.label})"
    }

    private fun studyDue(app: Context, course: String): String {
        val next = Study.store(app).nextToAsk(course.ifBlank { null }) ?: return "şimdilik yok"
        return "${next.first}: ${next.second.name}".take(50)
    }

    // ---------- Yenileme ----------

    private const val PERIODIC = "jarvis_panel_periodic"
    private const val NOW = "jarvis_panel_now"

    /** 30 dakikada bir tazeleyen periyodik iş (varsa dokunmaz). */
    fun schedule(app: Context) {
        val req = PeriodicWorkRequestBuilder<PanelWorker>(30, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(app.applicationContext)
            .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /**
     * Olay anında yenileme (pano kurulunca, bir iş bitince): periyodik iş pil kısıtlarıyla gecikebilir.
     * Peş peşe çağrılar tek işe birleşir.
     */
    /** Telefonun ana ekranına en az bir Jarvis panosu eklenmiş mi? */
    fun isPinned(app: Context): Boolean = try {
        android.appwidget.AppWidgetManager.getInstance(app)
            .getAppWidgetIds(android.content.ComponentName(app, JarvisPanelReceiver::class.java)).isNotEmpty()
    } catch (e: Exception) { false }

    /**
     * Android'in "ana ekrana widget ekle" penceresini açar. Desteklenmiyorsa false döner
     * (o zaman elle: ana ekranda uzun bas → Widget'lar → Claude Watch → Jarvis panosu).
     */
    fun requestPin(app: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return false
        val mgr = android.appwidget.AppWidgetManager.getInstance(app)
        if (!mgr.isRequestPinAppWidgetSupported) return false
        return try {
            mgr.requestPinAppWidget(android.content.ComponentName(app, JarvisPanelReceiver::class.java), null, null)
        } catch (e: Exception) { false }
    }

    fun refreshNow(app: Context) {
        try {
            WorkManager.getInstance(app.applicationContext).enqueueUniqueWork(
                NOW, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<PanelWorker>().build()
            )
        } catch (e: Exception) {
            AppLog.log("Pano yenileme kurulamadı: ${e.message}")
        }
    }

    /** Yalnızca widget'ı önbellekten yeniden çizer (ağ yok). */
    suspend fun redraw(app: Context) = JarvisPanelWidget().updateAll(app.applicationContext)
}

class PanelWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        IdeaInbox.init(applicationContext)
        val st = Panel.resolveAndSave(applicationContext)
        // Saat kartı da aynı anda tazelenir (WatchLink bağlı değilse sessizce atlar)
        com.emir.watchbttest.WatchLink.panel(st)
        Panel.redraw(applicationContext)
        Result.success()
    } catch (e: Exception) {
        AppLog.log("Pano yenilenemedi: ${e.message}")
        if (runAttemptCount < 2) Result.retry() else Result.success()
    }
}
