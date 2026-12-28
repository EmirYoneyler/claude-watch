package com.emir.watchbttest

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.emir.watchbttest.ideas.GitHub
import com.emir.watchbttest.ideas.IdeaInbox
import com.emir.watchbttest.tools.startJob
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Proje Fabrikası: Claude aboneliği gece boşta kalmasın diye her gece Fikir Avcısı'nın "sıfırdan proje" fikirlerinden
 * en iyisini seçer, GitHub'da ÖZEL bir repo açar ve Claude Code'a ilk çalışan sürümü (MVP) kurdurur. Sabah iş biter,
 * Emir'e haber gelir; beğenirse repoyu herkese açar ve CV'sine koyar.
 */
object ProjectFactory {

    private const val MIN_SCORE = 6.0
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("project_factory", Context.MODE_PRIVATE)

    fun isEnabled(c: Context) = prefs(c).getBoolean("on", true)
    fun setEnabled(c: Context, on: Boolean) { prefs(c).edit().putBoolean("on", on).apply(); FactoryWorker.schedule(c) }

    private fun set(c: Context, key: String): MutableSet<String> = prefs(c).getStringSet(key, emptySet())!!.toMutableSet()
    fun skip(c: Context, id: String) { val s = set(c, "skipped"); s += id; prefs(c).edit().putStringSet("skipped", s).apply() }
    fun unskip(c: Context, id: String) { val s = set(c, "skipped"); s -= id; prefs(c).edit().putStringSet("skipped", s).apply() }

    /** Kurulmuş projeler: {t, id, title, repo, ok, msg}, en yenisi önce. */
    fun history(c: Context): List<JSONObject> {
        val a = try { JSONArray(prefs(c).getString("history", "[]")) } catch (e: Exception) { JSONArray() }
        return List(a.length()) { a.getJSONObject(it) }.reversed()
    }

    private fun addHistory(c: Context, e: JSONObject) {
        val a = try { JSONArray(prefs(c).getString("history", "[]")) } catch (x: Exception) { JSONArray() }
        a.put(e); while (a.length() > 30) a.remove(0)
        prefs(c).edit().putString("history", a.toString()).apply()
    }

    /** Sıradaki adaylar: kurulmamış, atlanmamış sıfırdan proje fikirleri; puana sonra yeniliğe göre. */
    fun queue(c: Context): List<JSONObject> {
        IdeaInbox.init(c)
        val done = history(c).filter { it.optBoolean("ok") }.map { it.optString("id") }.toSet()
        val skipped = set(c, "skipped")
        return IdeaInbox.ideas()
            .filter { it.optString("kind") == "new_project" && it.optDouble("score", 0.0) >= MIN_SCORE }
            .filter { it.optString("id") !in done && it.optString("id") !in skipped }
            .sortedWith(compareByDescending<JSONObject> { it.optDouble("score", 0.0) }.thenByDescending { it.optString("created_at") })
    }

    fun skippedIdeas(c: Context): List<JSONObject> {
        val s = set(c, "skipped")
        return IdeaInbox.ideas().filter { it.optString("id") in s }
    }

    /** Bir proje kurar (ağ işi; arka planda çağır). [id] boşsa sıradakini seçer. Sonuç mesajını döndürür. */
    fun buildNext(c: Context, id: String? = null): String {
        val idea = (if (id != null) IdeaInbox.find(id) else queue(c).firstOrNull())
            ?: return "Kurulacak sıfırdan proje fikri yok. Fikir Avcısı yenilerini bulunca sıraya girer."
        if (jobRunning()) return "Şu an başka bir iş çalışıyor; fabrika bu gece onu bekleyecek."

        val name = repoName(idea)
        val desc = idea.optString("title").take(120)
        val res = GitHub.request("POST", "/user/repos",
            JSONObject().put("name", name).put("description", desc).put("private", true).put("auto_init", true).toString())
        val repo = "EmirYoneyler/$name"
        if (res.code != 201 && res.code != 422) {
            val msg = if (res.code in setOf(401, 403, 404))
                "Repo açılamadı: GitHub anahtarında 'Administration: Read and write' izni yok (Anahtarlar sayfasındaki anahtarı github.com'da düzenle)."
            else "Repo açılamadı (HTTP ${res.code})."
            addHistory(c, JSONObject().put("t", System.currentTimeMillis()).put("id", idea.optString("id")).put("title", idea.optString("title")).put("repo", repo).put("ok", false).put("msg", msg))
            return msg
        }
        val task = buildString {
            append("SIFIRDAN PROJE KUR (Proje Fabrikası). Repo $repo yeni ve boş; ilk çalışan sürümü (MVP) kur.\n\n")
            append("Fikir: ${idea.optString("title")}\n${idea.optString("idea")}\n")
            idea.optString("mvp").takeIf { it.isNotBlank() }?.let { append("İlk sürüm: $it\n") }
            idea.optString("cv_value").takeIf { it.isNotBlank() }?.let { append("CV değeri: $it\n") }
            idea.optJSONArray("steps")?.let { s -> append("Adımlar: " + (0 until s.length()).joinToString("; ") { s.optString(it) } + "\n") }
            append("\nKurallar: Emir Applied AI / AI Engineer işlerine başvuruyor; proje CV'de ve GitHub'da güçlü görünmeli. ")
            append("Gerçekten çalışan, küçük ama bitmiş bir sürüm yap (yarım iskelet değil). Testler ve GitHub Actions CI ekle, yeşil olsun. ")
            append("README İngilizce olsun: ne çözüyor, ekran görüntüsü ya da örnek çıktı, mimari, nasıl çalıştırılır, sonraki adımlar. ")
            append("Gizli anahtar commit'leme; gerekiyorsa .env.example ver. Kişisel veri kullanma. Lisans: MIT. ")
            append("Değişiklikleri PR olarak aç. Özette projenin ne yaptığını ve CV'ye nasıl yazılacağını bir cümleyle söyle.")
        }
        val ok = startJob(task, repo, null, "Fabrika: ${idea.optString("title")}".take(70))
        val msg = if (ok) "Fabrika $repo projesini kuruyor (özel repo). Bitince haber gelecek." else "Repo açıldı ama iş başlatılamadı ($repo)."
        addHistory(c, JSONObject().put("t", System.currentTimeMillis()).put("id", idea.optString("id")).put("title", idea.optString("title")).put("repo", repo).put("ok", ok).put("msg", msg))
        return msg
    }

    private fun jobRunning(): Boolean = try {
        val r = GitHub.request("GET", "/repos/${Config.SCOUT_REPO}/actions/workflows/agent.yml/runs?per_page=5")
        r.ok && JSONObject(r.body).optJSONArray("workflow_runs")?.let { a ->
            (0 until a.length()).any { a.getJSONObject(it).optString("status") in setOf("queued", "in_progress", "waiting", "pending") }
        } == true
    } catch (e: Exception) { false }

    /** Fikir başlığından repo adı: Türkçe harfler sadeleştirilir, ilk kısım alınır. */
    fun repoName(idea: JSONObject): String {
        val tr = mapOf('ç' to 'c', 'ğ' to 'g', 'ı' to 'i', 'ö' to 'o', 'ş' to 's', 'ü' to 'u', 'Ç' to 'c', 'Ğ' to 'g', 'İ' to 'i', 'Ö' to 'o', 'Ş' to 's', 'Ü' to 'u')
        val base = idea.optString("title").substringBefore(':').map { tr[it] ?: it }.joinToString("").lowercase()
            .replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40)
        return base.ifBlank { idea.optString("id").lowercase().replace(Regex("[^a-z0-9-]+"), "-").take(40) }
    }
}

class FactoryWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val c = applicationContext
        if (!ProjectFactory.isEnabled(c)) return Result.success()
        Keys.init(c)
        val msg = try { ProjectFactory.buildNext(c) } catch (e: Exception) { "Fabrika hata verdi: ${e.message}" }
        AppLog.log("Proje Fabrikası: $msg")
        if (!msg.startsWith("Kurulacak")) Notifier.showIdea(c, "🏭 Proje Fabrikası", msg)
        return Result.success()
    }

    companion object {
        private const val NAME = "project_factory"
        fun schedule(c: Context) {
            val wm = WorkManager.getInstance(c.applicationContext)
            if (!ProjectFactory.isEnabled(c)) { wm.cancelUniqueWork(NAME); return }
            val now = Calendar.getInstance()
            val at = (now.clone() as Calendar).apply { set(Calendar.HOUR_OF_DAY, 2); set(Calendar.MINUTE, 20); set(Calendar.SECOND, 0) }
            if (!at.after(now)) at.add(Calendar.DAY_OF_YEAR, 1)
            val req = PeriodicWorkRequestBuilder<FactoryWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(at.timeInMillis - now.timeInMillis, TimeUnit.MILLISECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
