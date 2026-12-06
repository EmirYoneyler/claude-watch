package com.emir.watchbttest

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Claude'un Emir'i aradığı her aramanın kaydı: ne zaman, ne için, açıldı mı.
 *
 * Eskiden yalnızca 40 saniyelik çalma süresi dolup "cevapsız" kalan aramalar not ediliyordu; Emir saatte
 * reddettiğinde ya da uygulama arada yeniden başladığında hiçbir iz kalmıyordu. Geri aradığında Claude
 * "seni aradığıma dair kayıt yok" diyordu. Artık konu, çalmaya başlamadan ÖNCE diske yazılır.
 */
object CallLog {

    private const val MAX = 40
    private var app: Context? = null
    private val tr = Locale("tr", "TR")

    fun init(context: Context) {
        if (app == null) app = context.applicationContext
    }

    private fun prefs() = app?.getSharedPreferences("call_log", Context.MODE_PRIVATE)

    @Synchronized
    private fun read(): JSONArray = try { JSONArray(prefs()?.getString("calls", "[]") ?: "[]") } catch (e: Exception) { JSONArray() }

    @Synchronized
    private fun write(a: JSONArray) {
        while (a.length() > MAX) a.remove(0)
        prefs()?.edit()?.putString("calls", a.toString())?.apply()
    }

    /** Arama çalmaya başlamadan önce çağrılır. */
    @Synchronized
    fun ringing(reason: String, kind: String) {
        val a = read()
        a.put(JSONObject().put("t", System.currentTimeMillis()).put("reason", reason.take(200)).put("kind", kind).put("state", "ringing"))
        write(a)
    }

    /** Son çalan aramanın sonucu: answered / missed / rejected. */
    @Synchronized
    fun finish(state: String) {
        val a = read()
        if (a.length() == 0) return
        val last = a.getJSONObject(a.length() - 1)
        if (last.optString("state") != "ringing") return
        if (System.currentTimeMillis() - last.optLong("t") > 10 * 60_000L) return
        last.put("state", state).put("ended", System.currentTimeMillis())
        write(a)
        if (state != "answered") try { com.emir.watchbttest.ideas.IdeaInbox.markUnanswered() } catch (e: Exception) { }
        if (state == "rejected") app?.let {
            Notifier.showIdea(it, "📞 Claude seni aradı", "Konu: ${last.optString("reason")}. Müsait olunca Claude'u ara; neden aradığını hatırlıyor.")
        }
    }

    /** En yenisi önce. */
    fun list(): List<JSONObject> {
        val a = read()
        return List(a.length()) { a.getJSONObject(it) }.reversed()
    }

    /** Son [hours] saatte açılmayan aramalar (en yenisi önce). Hâlâ "ringing" kalanlar da cevapsız sayılır. */
    fun unanswered(hours: Int = 12): List<JSONObject> {
        val since = System.currentTimeMillis() - hours * 3_600_000L
        return list().filter {
            it.optLong("t") > since && (it.optString("state") in setOf("missed", "rejected") ||
                (it.optString("state") == "ringing" && System.currentTimeMillis() - it.optLong("t") > 2 * 60_000L))
        }
    }

    /** Claude'un bağlamı için: "22:50'de şu konu için aradın, açmadı (reddetti)". */
    fun contextNote(): String? {
        val list = unanswered(12)
        if (list.isEmpty()) return null
        val hm = SimpleDateFormat("HH:mm", tr)
        return "AÇILMAYAN ARAMALARIN (Emir 'beni aramışsın' derse buradan cevap ver, 'kayıt yok' deme): " + list.take(4).joinToString("; ") {
            "${hm.format(Date(it.optLong("t")))}'de '${it.optString("reason")}' için aradın, " +
                (if (it.optString("state") == "rejected") "Emir reddetti" else "açılmadı")
        }
    }

    fun label(state: String) = when (state) {
        "answered" -> "açıldı"; "rejected" -> "reddedildi"; "missed" -> "cevapsız"; else -> "çalıyordu"
    }
}
