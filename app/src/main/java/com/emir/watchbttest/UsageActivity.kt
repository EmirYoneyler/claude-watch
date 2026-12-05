package com.emir.watchbttest

import androidx.appcompat.app.AlertDialog
import com.emir.watchbttest.ui.Page
import com.emir.watchbttest.ui.Palette
import com.emir.watchbttest.usage.FeatureLog
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Kullanım: "Görüşmeler" (her görüşme/yazışma/rüya ayrı, süzgeçli; dokununca ayrıntı),
 * "Günler" (son 14 günün harcaması), "Modeller" (maliyet model başına) ve "Araçlar" (son 7 günde her aracın çağrı sayısı).
 */
class UsageActivity : Page() {

    override val pageTitle = "Kullanım ve maliyet"

    private var tab = 0
    private var filter = 0
    private val dayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    override fun onReady() {
        Usage.init(this)
        FeatureLog.init(this)
        setAction("Sınır") { chooseBudget() }
    }

    override fun render() {
        val today = Usage.total { Usage.isToday(it) }
        val month = Usage.total { Usage.isThisMonth(it) }
        val budget = Usage.dailyBudget()
        setSubtitle("Günlük uyarı: " + if (budget <= 0) "kapalı" else Usage.cents(budget))
        stats(
            Triple("Bugün", Usage.cents(today.cost()), "${kTok(today.tokens)} token"),
            Triple("Bu ay", Usage.cents(month.cost()), "${kTok(month.tokens)} token")
        )
        tabs(listOf("Görüşmeler", "Günler", "Modeller", "Araçlar"), tab) { tab = it }
        when (tab) {
            0 -> renderSessions()
            1 -> renderDays()
            2 -> renderModels()
            else -> renderTools()
        }
    }

    // ---------- Görüşmeler ----------

    private fun type(s: JSONObject): Int = when {
        s.optBoolean("dream") -> 3
        s.optString("label").startsWith("💬") -> 2
        s.optBoolean("extra") -> 4
        else -> 1
    }

    private fun renderSessions() {
        val all = Usage.sessions().reversed()
        val names = listOf("Hepsi", "Sesli", "Yazılı", "Rüya", "Diğer")
        val counts = names.indices.map { i -> if (i == 0) all.size else all.count { type(it) == i } }
        chips(names.mapIndexed { i, n -> "$n ${counts[i]}" }, filter) { filter = it }
        val list = if (filter == 0) all else all.filter { type(it) == filter }
        if (list.isEmpty()) { empty("Bu süzgeçte kayıt yok."); return }
        val total = list.sumOf { Usage.Delta.from(it).cost() }
        content.addView(label("${list.size} kayıt · toplam ${Usage.cents(total)} · ortalama ${Usage.cents(total / list.size)}",
            12f, Palette.MUTED), lp(top = 10))
        val max = list.maxOf { Usage.Delta.from(it).cost() }.takeIf { it > 0 } ?: 1.0
        list.take(120).forEach { s ->
            val d = Usage.Delta.from(s)
            val mins = ((s.optLong("end") - s.optLong("t")) / 60_000).coerceAtLeast(0)
            val c = card(onClick = { details(s) })
            val icon = when (type(s)) { 1 -> "📞 "; 3 -> ""; 2 -> ""; else -> "⚙️ " }
            c.meta("${date(s.optLong("t"))}  ·  " + (if (type(s) == 1) "$mins dk  ·  " else "") + "${d.requests} istek")
            c.heading(icon + s.optString("label").ifBlank { "Görüşme" })
            bar(c, (d.cost() / max).toFloat(), Usage.cents(d.cost()))
        }
        if (list.size > 120) content.addView(label("Son 120 kayıt gösteriliyor.", 12f, Palette.MUTED), lp(top = 8))
    }

    private fun details(s: JSONObject) {
        val d = Usage.Delta.from(s)
        val mins = ((s.optLong("end") - s.optLong("t")) / 60_000).coerceAtLeast(0)
        val msg = buildString {
            append("${date(s.optLong("t"), "d MMMM yyyy HH:mm")}  ·  $mins dk\n\n")
            append("Tutar: ~${Usage.cents(d.cost())}\n")
            append("İstek: ${d.requests}\n\n")
            append("Giriş: ${kTok(d.input)} token\n")
            append("Önbellekten okuma: ${kTok(d.cacheRead)} (ucuz)\n")
            append("Önbelleğe yazma: ${kTok(d.cacheWrite)}\n")
            append("Çıkış: ${kTok(d.output)} token\n")
            val models = Usage.modelsOf(s)
            if (models.size > 1 || models.keys.any { it != Config.MODEL_FAST }) {
                append("\nModel başına:\n")
                models.forEach { (m, md) -> append("• ${Config.modelLabel(m)}: ${Usage.cents(md.cost())} · ${md.requests} istek · ${kTok(md.tokens)} token\n") }
            }
            if (d.webSearches > 0) append("İnternet araması: ${d.webSearches} (~${Usage.cents(d.webSearches * Config.PRICE_WEB_SEARCH)})\n")
            append("\nTutar yaklaşık; kesin rakam Anthropic konsolunda.")
        }
        AlertDialog.Builder(this).setTitle(s.optString("label").ifBlank { "Görüşme" }).setMessage(msg)
            .setPositiveButton("Tamam", null).show()
    }

    // ---------- Günler ----------

    private fun renderDays() {
        val sessions = Usage.sessions()
        val days = (0 until 14).map { back ->
            val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -back) }
            val key = dayKey.format(c.time)
            val list = sessions.filter { dayKey.format(Date(it.optLong("t"))) == key }
            Triple(c.timeInMillis, list.sumOf { Usage.Delta.from(it).cost() }, list.size)
        }
        val total = days.sumOf { it.second }
        content.addView(label("Son 14 gün: ${Usage.cents(total)} · günlük ortalama ${Usage.cents(total / 14)}", 12f, Palette.MUTED), lp(top = 12))
        val max = days.maxOf { it.second }.takeIf { it > 0 } ?: 1.0
        val budget = Usage.dailyBudget()
        val c = card()
        days.forEach { (t, cost, n) ->
            c.meta((if (Usage.isToday(t)) "Bugün" else date(t, "d MMM EEE")) + (if (n > 0) "  ·  $n kayıt" else ""))
            bar(c, (cost / max).toFloat(), Usage.cents(cost), if (budget > 0 && cost >= budget) Palette.BAD else Palette.ACCENT)
        }
        val web = Usage.total { Usage.isToday(it) }.webSearches
        content.addView(label("Bugün $web/${Config.WEB_SEARCH_MAX_PER_DAY} internet araması. Kırmızı = günlük uyarı sınırı aşıldı. " +
            "Fikir Avcısı ve arka plan işleri aboneliğinden gider, burada sayılmaz.", 12f, Palette.MUTED), lp(top = 10))
    }

    // ---------- Modeller ----------

    /** Maliyetin model başına dökümü: bugün / bu ay / son 14 gün ve geçişin ne kazandırdığı. */
    private fun renderModels() {
        val periods = listOf("Bugün" to { t: Long -> Usage.isToday(t) }, "Bu ay" to { t: Long -> Usage.isThisMonth(t) })
        periods.forEach { (title, f) ->
            val by = Usage.totalByModel(f)
            val c = card()
            c.meta(title)
            if (by.isEmpty()) {
                c.heading("Kayıt yok")
            } else {
                val max = by.values.maxOf { it.cost() }.takeIf { it > 0 } ?: 1.0
                by.forEach { (m, d) ->
                    c.meta("${Config.modelLabel(m)}  ·  ${d.requests} istek  ·  ${kTok(d.tokens)} token", Palette.SOFT)
                    bar(c, (d.cost() / max).toFloat(), Usage.cents(d.cost()), if (m == Config.MODEL_DEEP) Palette.WARN else Palette.ACCENT)
                }
            }
        }
        // Geçişin ne kazandırdığı: görüşme başına ortalama, hızlı ve derin görüşmeler ayrı
        val voice = Usage.sessions().filter { type(it) == 1 }
        val deep = voice.filter { Usage.modelsOf(it).containsKey(Config.MODEL_DEEP) }
        val fast = voice.filter { !Usage.modelsOf(it).containsKey(Config.MODEL_DEEP) }
        fun avg(l: List<JSONObject>) = if (l.isEmpty()) "-" else Usage.cents(l.sumOf { Usage.Delta.from(it).cost() } / l.size)
        val switches = FeatureLog.modelSwitchCount(7)
        content.addView(label(
            "Sesli görüşme başına ortalama: hızlı ${avg(fast)} (${fast.size} görüşme) · derin ${avg(deep)} (${deep.size} görüşme).\n" +
                "Son 7 günde görüşme başında büyük modele $switches geçiş yapıldı. " +
                "Geçiş yalnızca görüşmenin başında olur: görüşmenin ilk cümlesinde \"derin düşün\" ya da \"acele etme\" demen yeter.",
            12f, Palette.MUTED), lp(top = 12))
    }

    // ---------- Araçlar ----------

    private fun renderTools() {
        val rows = FeatureLog.rows(7)
        val errors = FeatureLog.errorCounts(7)
        val ch = FeatureLog.channelCounts(7)
        content.addView(label("Son 7 gün: sesli ${ch[FeatureLog.VOICE] ?: 0} · yazılı ${ch[FeatureLog.TEXT] ?: 0} araç çağrısı. " +
            "Kırmızı = bu hafta hiç kullanılmadı. Yalnızca araç adı ve sayı tutulur, konuşma içeriği tutulmaz.", 12f, Palette.MUTED), lp(top = 12))
        content.addView(label("⚡ Refleksle cevaplanan (Claude'a gitmeden, son 7 gün): ${FeatureLog.reflexCount(7)}", 13f, Palette.SOFT), lp(top = 8))
        if (rows.isEmpty()) { empty("Henüz kayıt yok. Claude ile bir kez konuşunca araç listesi burada görünür."); return }
        val max = rows.maxOf { it.second }.coerceAtLeast(1)
        val c = card()
        rows.forEach { (name, n) ->
            val e = errors[name] ?: 0
            val dead = n == 0
            c.meta(name + (if (e > 0) "  ·  $e hatalı" else "") + (if (dead) "  ·  hiç çağrılmadı" else ""),
                if (dead) Palette.BAD else if (e > 0) Palette.WARN else Palette.SOFT)
            bar(c, n.toFloat() / max, n.toString(), if (dead) Palette.BAD else Palette.ACCENT)
        }
    }

    // ---------- yardımcılar ----------

    private fun chooseBudget() {
        val values = doubleArrayOf(0.0, 0.25, 0.5, 1.0, 2.0, 5.0)
        val labels = values.map { if (it == 0.0) "Kapalı" else "$" + String.format(Locale.US, "%.2f", it) }.toTypedArray()
        val cur = values.indexOfFirst { kotlin.math.abs(it - Usage.dailyBudget()) < 0.001 }
        AlertDialog.Builder(this)
            .setTitle("Günlük harcama uyarısı")
            .setSingleChoiceItems(labels, cur) { d, i ->
                Usage.setDailyBudget(values[i])
                d.dismiss()
                rerender()
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun kTok(n: Long) = if (n >= 1000) String.format(Locale.US, "%.1fk", n / 1000.0) else n.toString()
}
