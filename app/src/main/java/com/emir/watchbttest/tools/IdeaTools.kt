package com.emir.watchbttest.tools

import com.emir.watchbttest.Keys
import com.emir.watchbttest.AppLog
import com.emir.watchbttest.Config
import com.emir.watchbttest.ideas.GitHub
import com.emir.watchbttest.ideas.IdeaInbox
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Fikir Avcısı'nın son fikirlerini listeler. */
class GetIdeasTool : AssistantTool {

    override val name = "get_ideas"
    override val description =
        "Fikir Avcısı'nın haberlerden Emir'in GitHub projeleri için ürettiği son fikirleri getirir " +
            "(kimlik, repo, başlık, puan, fikir, adımlar, durum)."
    override val inputSchema = objectSchema(
        "repo" to stringProp("İsteğe bağlı: sadece bu repoya ait fikirler (ör. 'MyMood')"),
        "count" to intProp("Kaç fikir (varsayılan 5)")
    )

    override fun run(input: JSONObject): String {
        val repo = input.optString("repo").trim().lowercase()
        val count = input.optInt("count", 5).coerceIn(1, 15)
        // Her zaman GitHub'daki güncel fikir kutusundan oku; telefondaki kopya eksik olabilir
        val local = IdeaInbox.ideas().associateBy { it.optString("id") }
        val all = try {
            val r = GitHub.request("GET", "/repos/${Config.SCOUT_REPO}/contents/inbox/ideas.json", raw = true)
            if (r.ok) JSONArray(r.body).let { a -> List(a.length()) { a.getJSONObject(it) } }.map { remote ->
                local[remote.optString("id")]?.let { l ->
                    remote.put("status", l.optString("status"))
                    if (l.has("issue_url")) remote.put("issue_url", l.optString("issue_url"))
                }
                remote
            } else IdeaInbox.ideas()
        } catch (e: Exception) {
            IdeaInbox.ideas()
        }
        val list = all
            .filter { repo.isEmpty() || it.optString("repo").lowercase().contains(repo) }
            .takeLast(count).reversed()
        if (list.isEmpty()) return "Henüz fikir yok." + if (repo.isNotEmpty()) " ('$repo' için)" else ""
        return list.joinToString("\n") { i ->
            val steps = i.optJSONArray("steps")?.let { a -> List(a.length()) { a.getString(it) }.joinToString("; ") }
            "- id=${i.optString("id")} | ${i.optString("created_at").take(16)} | ${i.optString("repo")} | " +
                "tür ${i.optString("kind").ifBlank { "improvement" }} | puan ${i.optDouble("score")} | durum ${i.optString("status").ifBlank { "yeni" }}${if (i.has("issue_url")) " (issue açıldı)" else ""}\n" +
                "  ${i.optString("title")}: ${i.optString("idea")} Adımlar: ${steps ?: "-"}. " +
                "Haber: ${i.optString("news_title")}"
        }
    }
}

/** Emir'in fikir tepkilerini kalıcı hafızaya (memories/fikir-geri-bildirim.md) yazar. */
object IdeaFeedback {
    fun record(ideaId: String, title: String, reaction: String, note: String = ""): Boolean {
        val mem = MemoryTool.shared ?: return false
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val line = "- $date | ${title.take(80)} (id=$ideaId) | $reaction" +
            (if (note.isNotBlank()) " | not: ${note.replace('\n', ' ').take(160)}" else "")
        val ok = mem.appendLine(MemoryTool.IDEA_FEEDBACK_PATH, line)
        if (!ok) AppLog.log("Fikir geri bildirimi hafızaya yazılamadı.")
        return ok
    }
}

/** Emir bir fikre tepki verince (beğendi, beğenmedi, sonra bakarım) bunu hafızaya yazar. */
class IdeaFeedbackTool : AssistantTool {
    override val name = "idea_feedback"
    override val description =
        "Emir bir fikre tepki verdiğinde (beğendi, beğenmedi, ilgisiz, sonra bakacak) tepkiyi ve nedenini hafızaya yazar; " +
            "böylece sonraki fikirler onun zevkine göre seçilir. Yalnızca Emir açıkça bir tepki söylediyse çağır."
    override val inputSchema = objectSchema(
        "idea_id" to stringProp("Fikir kimliği (get_ideas'tan)"),
        "reaction" to JSONObject().put("type", "string").put("enum", JSONArray(listOf("begendi", "begenmedi", "sonra_bakacak")))
            .put("description", "Emir'in tepkisi"),
        "reason" to stringProp("İsteğe bağlı: Emir'in nedeni, kendi sözleriyle kısaca"),
        required = listOf("idea_id", "reaction")
    )

    override fun run(input: JSONObject): String {
        val id = input.optString("idea_id")
        val title = IdeaInbox.find(id)?.optString("title") ?: return "Bu kimlikle fikir bulunamadı: $id"
        val reaction = when (input.optString("reaction")) {
            "begendi" -> "beğendi"
            "begenmedi" -> "beğenmedi"
            "sonra_bakacak" -> "sonra bakacak"
            else -> return "Geçersiz tepki."
        }
        return if (IdeaFeedback.record(id, title, reaction, input.optString("reason"))) "Tepki hafızaya yazıldı."
        else "Tepki hafızaya yazılamadı (hafıza dolu olabilir)."
    }
}

/** Bir fikri ilgili repoda GitHub issue'su olarak kaydeder (onay ister). */
class CreateIssueTool : AssistantTool {

    override val name = "create_github_issue"
    override val description =
        "Bir fikri, ait olduğu GitHub reposunda issue olarak açar. Önce kullanıcıdan sesli onay alınır."
    override val inputSchema = objectSchema(
        "idea_id" to stringProp("Fikir kimliği (get_ideas ya da açılış notundaki id)"),
        "note" to stringProp("İsteğe bağlı: Emir'in konuşmada eklediği yorum/değişiklik, issue'ya eklenir"),
        required = listOf("idea_id")
    )
    override val needsConfirmation = true

    override fun confirmationQuestion(input: JSONObject): String {
        val idea = IdeaInbox.find(input.optString("idea_id"))
            ?: return "Bu fikri yapılacaklar listene ekliyorum. Onaylıyor musun?"
        return "${idea.optString("repo").substringAfter('/')} projenin yapılacaklar listesine, yani GitHub'a bir görev " +
            "olarak ekliyorum. Emin misin, onaylıyor musun?"
    }

    override fun run(input: JSONObject): String {
        val id = input.optString("idea_id")
        val idea = IdeaInbox.find(id) ?: return "Bu kimlikle fikir bulunamadı: $id"
        idea.optString("issue_url").takeIf { it.isNotBlank() }?.let { return "Bu fikir için issue zaten açılmış: $it" }
        val token = Keys.github
        if (token.isBlank()) return "GitHub anahtarı girilmemiş (Ana ekran → Anahtarlar); issue açılamadı."

        val steps = idea.optJSONArray("steps")?.let { a -> List(a.length()) { "- [ ] ${a.getString(it)}" }.joinToString("\n") }
        val note = input.optString("note").trim()
        val body = buildString {
            append("> 💡 Fikir Avcısı tarafından önerildi, saatten sesli onayla açıldı.\n\n")
            append("**Fikir:** ${idea.optString("idea")}\n\n")
            append("**Neden şimdi:** ${idea.optString("why_now")}\n\n")
            if (!steps.isNullOrBlank()) append("**Adımlar**\n$steps\n\n")
            append("**Tahmini efor:** ${idea.optString("effort")}\n\n")
            if (idea.optString("risks").isNotBlank()) append("**Dikkat:** ${idea.optString("risks")}\n\n")
            if (note.isNotEmpty()) append("**Emir'in notu:** $note\n\n")
            append("**Kaynak haber:** [${idea.optString("news_title")}](${idea.optString("news_url")}) ")
            append("— ${idea.optString("news_source")}\n\n")
            append("_Puan: ${idea.optDouble("score")}/10 · id: ${idea.optString("id")}_\n")
        }
        val payload = JSONObject()
            .put("title", "💡 ${idea.optString("title")}")
            .put("body", body)

        val conn = (URL("https://api.github.com/repos/${idea.optString("repo")}/issues").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("Content-Type", "application/json")
        }
        return try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            when (val code = conn.responseCode) {
                201 -> {
                    val res = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val url = res.optString("html_url")
                    IdeaInbox.update(id) { it.put("issue_url", url).put("status", "issue") }
                    IdeaFeedback.record(id, idea.optString("title"), "beğendi, issue açıldı", note)
                    "Issue açıldı: #${res.optInt("number")} (${idea.optString("repo")}). Sadece kayıt açıldı, kod yazılmadı. " +
                        "Emir'e 'Kodu da yazmamı ister misin?' diye sor; evet derse delegate_task ile repo=${idea.optString("repo")} " +
                        "ve issue=${res.optInt("number")} vererek başlat."
                }
                403, 404 -> "Bu repoya issue açma yetkim yok (HTTP $code). Token'a bu repo için Issues yazma izni eklenmeli."
                410 -> "Bu repoda issue'lar kapalı (HTTP 410)."
                else -> "Issue açılamadı (HTTP $code)."
            }
        } catch (e: Exception) {
            "Issue açılamadı: ${e.message}"
        } finally {
            conn.disconnect()
        }
    }
}


/** idea-scout'taki "Claude gorevi" iş akışını başlatır: Claude Code bulutta işi yapar, bitince telefon arar. */
internal fun startJob(
    task: String, repo: String = "", issue: Int? = null, title: String = "",
    parentId: String = "", answer: String = ""
): Boolean = try {
    val inputs = JSONObject().put("task", task.take(4000)).put("repo", repo)
        .put("issue", issue?.toString() ?: "").put("title", title.take(70))
        .put("parent_id", parentId).put("answer", answer.take(1000))
    val body = JSONObject().put("ref", "main").put("inputs", inputs)
    val res = GitHub.request("POST", "/repos/${Config.SCOUT_REPO}/actions/workflows/agent.yml/dispatches", body.toString())
    AppLog.log(
        if (res.ok) "İş başlatıldı: ${title.ifBlank { task.take(50) }}"
        else "İş başlatılamadı: HTTP ${res.code} ${res.body.take(150)}"
    )
    if (res.ok) IdeaInbox.watchJobs()
    res.ok
} catch (e: Exception) {
    AppLog.log("İş başlatılamadı: ${e.message}")
    false
}

internal fun startSolver(repo: String, issue: Int): Boolean =
    startJob("Bu issue'yu çöz.", repo, issue, "Issue #$issue")

/** Büyük işleri (kod, rapor, araştırma, plan) bulutta Claude Code'a devreder. */
class DelegateTaskTool : AssistantTool {
    override val name = "delegate_task"
    override val description =
        "Telefonda hemen yapılamayan büyük işleri bulutta Claude Code'a devreder: bir repoda kod yazmak/düzeltmek " +
            "(PR açar, birleştirme Emir'in onayıyla), mevcut bir issue'yu çözmek, ya da repo gerektirmeyen araştırma, " +
            "rapor, plan, karşılaştırma, metin hazırlamak. İş 5-30 dakika sürer; bitince telefon Emir'i otomatik arar. " +
            "task alanının İLK cümlesi Emir'in asıl istediği olsun (ör. 'Cloudflare security-audit-skill aracının alagems'e " +
            "nasıl uygulanacağını ve sonucunu anlatan bir rapor hazırla'); sonra konuşmadaki ayrıntıları ekle. Konuyu " +
            "genişletip başka bir işe dönüştürme. Bilmediğin şeyleri kesin bilgi gibi yazma, 'kontrol et' diye belirt."
    override val inputSchema = objectSchema(
        "task" to stringProp("Yapılacak işin ayrıntılı Türkçe tarifi"),
        "title" to stringProp("Kısa başlık (en fazla 60 karakter), ör. 'MyMood için rakip analizi raporu'"),
        "repo" to stringProp("Kod işi ise owner/name (ör. EmirYoneyler/mymood2); araştırma/rapor işi ise boş bırak"),
        "issue" to intProp("Mevcut bir issue çözülecekse numarası"),
        required = listOf("task", "title")
    )
    override val needsConfirmation = true

    override fun confirmationQuestion(input: JSONObject): String =
        "${input.optString("title")} işini arka planda başlatıyorum, bitince seni ararım. Onaylıyor musun?"

    /** İş henüz sıradaysa (işlenmeye başlamadıysa) iş akışı çalışmasını iptal eder; başladıysa geri alınamaz. */
    override fun undo(entry: ActionJournal.Entry): UndoResult {
        val at = entry.data.optLong("dispatched_at", entry.time)
        val r = GitHub.request("GET", "/repos/${Config.SCOUT_REPO}/actions/workflows/agent.yml/runs?per_page=10")
        if (!r.ok) return UndoResult(false, "İşler okunamadı (HTTP ${r.code}).", retry = true)
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        val runs = JSONObject(r.body).optJSONArray("workflow_runs") ?: JSONArray()
        val mine = (0 until runs.length()).map { runs.getJSONObject(it) }.filter {
            val created = try { iso.parse(it.optString("created_at"))?.time ?: 0L } catch (e: Exception) { 0L }
            created >= at - 60_000L && it.optString("event") == "workflow_dispatch"
        }
        if (mine.isEmpty()) {
            // GitHub kaydı birkaç saniye geç gösterebilir
            return if (System.currentTimeMillis() - at < 120_000L) UndoResult(false, "İş henüz sırada görünmüyor; bir dakika sonra tekrar dene.", retry = true)
            else UndoResult(false, "İş kuyrukta bulunamadı; işlenmiş olabilir. Bu geri alınamaz.")
        }
        val queued = mine.filter { it.optString("status") in setOf("queued", "pending", "waiting", "requested") }
        if (queued.isEmpty()) {
            return if (mine.any { it.optString("status") == "in_progress" })
                UndoResult(false, "İş çalışmaya başladı, bu geri alınamaz. İstersen cancel_task ile durdurabilirsin; PR açıldıysa kapatman gerekir.")
            else UndoResult(false, "İş çoktan işlendi, bu geri alınamaz. Açılan PR'ı birleştirmemen yeter.")
        }
        val ok = queued.count { GitHub.request("POST", "/repos/${Config.SCOUT_REPO}/actions/runs/${it.optLong("id")}/cancel").ok }
        return if (ok > 0) UndoResult(true, "İş kuyruktan çekildi, çalışmayacak.")
        else UndoResult(false, "İş iptal edilemedi; token'da Actions yazma izni olmayabilir.", retry = true)
    }

    override fun run(input: JSONObject): String {
        val repo = input.optString("repo").trim()
        val issue = input.optInt("issue", 0).takeIf { it > 0 }
        val dispatchedAt = System.currentTimeMillis()
        val ok = startJob(input.optString("task"), repo, issue, input.optString("title"))
        if (ok) {
            ActionJournal.shared?.record(
                name, "İş devredildi: ${input.optString("title").take(60)}",
                JSONObject().put("dispatched_at", dispatchedAt).put("title", input.optString("title"))
            )
        }
        return if (ok) "İş başlatıldı. Emir'e bitince arayacağını söyle (genelde 5-30 dakika). " +
            "Daha çalışmaya başlamadıysa 'geri al' ile kuyruktan çekilebilir (undo_last)."
        else "İş başlatılamadı; GitHub ayarlarında bir eksik var (token izinleri ya da secret'lar). Emir'e kısaca söyle."
    }
}

/** Takılıp soru bırakan işe Emir'in sesli cevabını bağlayıp devam işi başlatır. */
class AnswerJobTool : AssistantTool {
    override val name = "answer_job"
    override val description =
        "Bir kararda takılıp soru bırakan arka plan işine (durum=question) Emir'in cevabını iletir; iş kaldığı yerden " +
            "devam eder. Sadece Emir soruyu duyup cevap verdiyse çağır; cevabı kısa ve net yaz."
    override val inputSchema = objectSchema(
        "job_id" to stringProp("Soru bekleyen işin kimliği (ör. job-123); boşsa en son soru"),
        "answer" to stringProp("Emir'in cevabı"),
        required = listOf("answer")
    )
    override val needsConfirmation = true

    override fun confirmationQuestion(input: JSONObject): String =
        "Cevabın: ${input.optString("answer").take(120)}. İşi bu cevapla devam ettiriyorum, onaylıyor musun?"

    override fun run(input: JSONObject): String {
        val answer = input.optString("answer").trim()
        if (answer.isEmpty()) return "Cevap boş; Emir'e sorusunun cevabını yeniden sor."
        IdeaInbox.refreshJobsNow()
        val id = input.optString("job_id").trim()
        val job = IdeaInbox.prs().lastOrNull { it.optString("status") == "question" && (id.isEmpty() || it.optString("id") == id) }
            ?: return "Cevap bekleyen bir soru bulunamadı."
        if (job.optBoolean("answered")) return "Bu soruya zaten cevap verilmiş, devam işi başlatıldı."
        if (job.optBoolean("expired")) {
            return "Bu sorunun süresi doldu (${IdeaInbox.QUESTION_TTL_HOURS} saat), iş kapandı. Emir isterse işi delegate_task ile yeniden başlat."
        }
        if (job.optString("parent_id").isNotBlank()) {
            // İş başına en fazla bir soru: devam işi tekrar soru bıraktıysa yeni zincir açılmaz.
            return "Bu iş zaten bir kez soru sordu; ikinci soru için devam işi açılmaz. Emir isterse işi yeni ayrıntılarla delegate_task ile yeniden başlat."
        }
        val ok = startJob(
            job.optString("task"), job.optString("repo"), job.optInt("issue").takeIf { it > 0 },
            job.optString("title"), parentId = job.optString("id"), answer = answer
        )
        if (!ok) return "Devam işi başlatılamadı; GitHub ayarlarında bir eksik var. Emir'e kısaca söyle."
        IdeaInbox.updatePr(job.optString("id")) { it.put("answered", true) }
        return "Cevap iletildi, iş kaldığı yerden devam ediyor. Emir'e bitince tekrar arayacağını söyle."
    }
}

/** Emir'in GitHub projelerini (repo kartlarını) listeler. */
class ListProjectsTool : AssistantTool {
    override val name = "list_projects"
    override val description =
        "Emir'in GitHub projelerini kısa özetleriyle listeler (owner/name, ne yaptığı, teknolojiler). " +
            "Emir bir projeden adıyla ya da tarifiyle bahsettiğinde doğru repoyu bulmak için kullan."
    override val inputSchema = objectSchema("query" to stringProp("İsteğe bağlı arama kelimesi"))

    override fun run(input: JSONObject): String {
        val res = GitHub.request("GET", "/repos/${Config.SCOUT_REPO}/contents/state/repos.json", raw = true)
        if (!res.ok) return "Proje listesi alınamadı (HTTP ${res.code})."
        val cards = JSONObject(res.body)
        val q = input.optString("query").lowercase().trim()
        val lines = cards.keys().asSequence().mapNotNull { k ->
            val c = cards.getJSONObject(k)
            val line = "- $k [${c.optString("status")}]: ${c.optString("summary")} " +
                "(${c.optJSONArray("stack")?.let { a -> List(minOf(a.length(), 5)) { a.getString(it) }.joinToString() } ?: ""})"
            if (q.isEmpty() || line.lowercase().contains(q)) line else null
        }.toList()
        return if (lines.isEmpty()) "Eşleşen proje yok." else lines.joinToString("\n")
    }
}

/** Biten bir araştırma/rapor işinin raporunu okur. */
class ReadReportTool : AssistantTool {
    override val name = "read_report"
    override val description = "Biten bir rapor işinin tam metnini getirir (job_id verilmezse en son rapor). " +
        "Emir raporu uygulamada nerede bulacağını sorarsa: telefondaki Claude Watch → Ana ekran → Belgeler → Raporlar (dokununca açılır); " +
        "ayrıca Fikir Avcısı → İşler sekmesinde 'Raporu oku'. Rapor bildirimi de gelir; bildirime dokununca açılır."
    override val inputSchema = objectSchema("job_id" to stringProp("İş kimliği (ör. job-123); boşsa en son rapor"))

    override fun run(input: JSONObject): String {
        val id = input.optString("job_id").trim()
        val job = IdeaInbox.prs().lastOrNull { (id.isEmpty() || it.optString("id") == id) && it.optString("report_path").isNotBlank() }
            ?: return "Rapor bulunamadı."
        val res = GitHub.request("GET", "/repos/${Config.SCOUT_REPO}/contents/${job.optString("report_path")}", raw = true)
        if (!res.ok) return "Rapor okunamadı (HTTP ${res.code})."
        return res.body.take(12000)
    }
}

/** Hazır çözümleri (PR'ları) listeler. */
class GetPullRequestsTool : AssistantTool {
    override val name = "get_pull_requests"
    override val description =
        "Arka plandaki işlerin GERÇEK durumunu verir: şu an çalışan işler ve biten işler (PR'lar, raporlar, sonuç özeti). " +
            "Emir 'bitti mi', 'ne durumda' diye sorduğunda tahmin etmeden önce mutlaka bunu kullan."
    override val inputSchema = objectSchema()

    override fun run(input: JSONObject): String {
        IdeaInbox.refreshJobsNow()
        val running = try {
            val r = GitHub.request("GET", "/repos/${Config.SCOUT_REPO}/actions/workflows/agent.yml/runs?per_page=5")
            if (r.ok) {
                val runs = JSONObject(r.body).optJSONArray("workflow_runs")
                List(runs?.length() ?: 0) { runs!!.getJSONObject(it) }
                    .filter { it.optString("status") in setOf("queued", "in_progress", "waiting", "pending") }
                    .map { "- ÇALIŞIYOR: başladı ${it.optString("run_started_at").take(16).replace('T', ' ')} UTC" }
            } else emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        val list = IdeaInbox.prs().takeLast(8).reversed()
        // İş kaydı kaybolsa bile (iki iş aynı anda bitince olmuştu) açık PR'lar doğrudan GitHub'dan okunur
        val repos = (IdeaInbox.prs().map { it.optString("repo") } + Config.UPDATE_REPO).filter { it.contains('/') }.distinct().take(6)
        val open = repos.flatMap { repo ->
            try {
                val r = GitHub.request("GET", "/repos/$repo/pulls?state=open&per_page=10")
                if (!r.ok) emptyList() else {
                    val a = org.json.JSONArray(r.body)
                    List(a.length()) { a.getJSONObject(it) }.map {
                        "- AÇIK PR (birleştirilmeyi bekliyor): repo=$repo pr_number=${it.optInt("number")} '${it.optString("title")}' " +
                            "açıldı ${it.optString("created_at").take(16).replace('T', ' ')} UTC"
                    }
                }
            } catch (e: Exception) { emptyList() }
        }
        if (list.isEmpty() && running.isEmpty() && open.isEmpty()) return "Çalışan ya da bitmiş bir iş yok."
        val openText = if (open.isEmpty()) "Birleştirilmeyi bekleyen açık PR yok.\n"
            else "Birleştirilmeyi bekleyen AÇIK PR'lar (GitHub'dan, kesin bilgi; Emir 'şunu birleştir' derse merge_pull_request ile bunlardan birini birleştir):\n${open.joinToString("\n")}\n"
        val head = if (running.isEmpty()) "Şu an çalışan iş yok.\n" else "Şu an çalışan işler:\n${running.joinToString("\n")}\n"
        return head + openText + "Biten işler (en yeni önce):\n" + list.joinToString("\n") {
            "- job_id=${it.optString("id")} ${it.optString("created_at").take(16)} '${it.optString("title")}' " +
                "repo=${it.optString("repo").ifBlank { "-" }} pr_number=${it.optInt("pr_number")} " +
                "durum=${it.optString("status")}${if (it.optBoolean("merged")) " (birleştirildi)" else ""}: " +
                (if (it.optString("status") == "question") (if (IdeaInbox.isSealQuestion(it)) "[MÜHÜR SORUSU – uyarı tonuyla anlat] " else "SORU: ") + it.optString("question") +
                    (if (it.optBoolean("expired")) " (süresi doldu)" else if (it.optBoolean("answered")) " (cevaplandı)" else "")
                else it.optString("summary"))
        }
    }
}

/** Bir PR'ı ana koda birleştirir (sesli onay ister). */
class MergePullRequestTool : AssistantTool {
    override val name = "merge_pull_request"
    override val description =
        "Görev çözücünün açtığı bir PR'ı ana koda (main) birleştirir. Önce kullanıcıdan sesli onay alınır."
    override val inputSchema = objectSchema(
        "repo" to stringProp("owner/name"),
        "pr_number" to intProp("PR numarası"),
        required = listOf("repo", "pr_number")
    )
    override val needsConfirmation = true

    override fun confirmationQuestion(input: JSONObject): String =
        "${input.optString("repo").substringAfter('/')} projesindeki değişikliği ana koda birleştiriyorum. " +
            "Emin misin, onaylıyor musun?"

    override fun run(input: JSONObject): String {
        val repo = input.optString("repo")
        val n = input.optInt("pr_number")
        if (repo.isBlank() || n <= 0) return "Repo ya da PR numarası eksik."
        val pr = GitHub.request("GET", "/repos/$repo/pulls/$n")
        if (!pr.ok) return "PR okunamadı (HTTP ${pr.code})."
        val info = JSONObject(pr.body)
        if (info.optBoolean("merged")) return "Bu PR zaten birleştirilmiş."
        if (info.optString("state") != "open") return "Bu PR kapalı, birleştirilemez."
        val res = GitHub.request("PUT", "/repos/$repo/pulls/$n/merge", JSONObject().put("merge_method", "squash").toString())
        return when (res.code) {
            200 -> {
                IdeaInbox.prs().filter { it.optString("repo") == repo && it.optInt("pr_number") == n }
                    .forEach { p -> IdeaInbox.updatePr(p.optString("id")) { it.put("merged", true) } }
                "Birleştirildi."
            }
            403, 404 -> "Birleştirme yetkim yok (HTTP ${res.code}); token'a Pull requests ve Contents yazma izni gerekiyor."
            405 -> "GitHub şu an birleştirmeye izin vermiyor (çakışma ya da bekleyen kontroller olabilir)."
            409 -> "Ana kod değişmiş, çakışma var; GitHub'dan bakmak gerekiyor."
            else -> "Birleştirilemedi (HTTP ${res.code})."
        }
    }
}

/** Emir'in konuşmada söylediği bir fikri ilgili repoya görev (issue) olarak kaydeder. */
class SaveIdeaTool : AssistantTool {
    override val name = "save_idea"
    override val description =
        "Emir'in konuşmada söylediği ya da birlikte geliştirdiğiniz bir fikri, ilgili GitHub reposuna görev (issue) " +
            "olarak kaydeder. Yeni proje fikirleri için repo olarak EmirYoneyler/idea-scout kullan. Onay istenir."
    override val inputSchema = objectSchema(
        "repo" to stringProp("owner/name (bilmiyorsan önce list_projects)"),
        "title" to stringProp("Kısa başlık"),
        "body" to stringProp("Fikrin ayrıntısı: ne, neden, olası adımlar, konuşmada Emir'in söyledikleri (Markdown)"),
        required = listOf("repo", "title", "body")
    )
    override val needsConfirmation = true

    override fun confirmationQuestion(input: JSONObject): String =
        "${input.optString("title")} fikrini ${input.optString("repo").substringAfter('/')} projesine görev olarak " +
            "kaydediyorum. Onaylıyor musun?"

    override fun run(input: JSONObject): String {
        val repo = input.optString("repo").trim()
        val body = input.optString("body") + "\n\n> 🎙️ Emir'le saatten yapılan konuşmada kaydedildi."
        val res = GitHub.request(
            "POST", "/repos/$repo/issues",
            JSONObject().put("title", "💡 " + input.optString("title")).put("body", body).toString()
        )
        return when {
            res.code == 201 -> {
                val n = JSONObject(res.body).optInt("number")
                "Kaydedildi: $repo #$n. Hemen yapılmasını isterse delegate_task ile issue=$n vererek başlatabilirsin."
            }
            res.code == 404 || res.code == 403 -> "Bu repoya yazma yetkim yok ya da repo yok (HTTP ${res.code})."
            res.code == 410 -> "Bu repoda issue'lar kapalı."
            else -> "Kaydedilemedi (HTTP ${res.code})."
        }
    }
}

/** Emir'in GitHub hesabında yeni (varsayılan olarak özel) bir repo açar. */
class CreateRepoTool : AssistantTool {
    override val name = "create_repo"
    override val description =
        "Emir'in GitHub hesabında (EmirYoneyler) yeni bir repo oluşturur; içine kısa bir README konur. Emir yeni bir " +
            "proje başlatmak istediğinde kullan; ardından işi yaptırmak için delegate_task'a bu repoyu ver. Onay istenir."
    override val inputSchema = objectSchema(
        "name" to stringProp("Repo adı: küçük harf, rakam ve tire (ör. kasim-fiyat-takip)"),
        "description" to stringProp("Bir cümlelik açıklama (Türkçe)"),
        "public" to JSONObject().put("type", "boolean").put("description", "Herkese açık mı? Emir açıkça istemedikçe false."),
        required = listOf("name", "description")
    )
    override val needsConfirmation = true

    override fun confirmationQuestion(input: JSONObject): String =
        "GitHub'da ${input.optString("name")} adında ${if (input.optBoolean("public")) "herkese açık" else "özel"} " +
            "yeni bir repo açıyorum. Onaylıyor musun?"

    override fun run(input: JSONObject): String {
        val name = input.optString("name").trim().lowercase()
            .replace(Regex("[^a-z0-9._-]+"), "-").trim('-').take(80)
        if (name.isEmpty()) return "Geçerli bir repo adı yok."
        val res = GitHub.request(
            "POST", "/user/repos",
            JSONObject().put("name", name).put("description", input.optString("description"))
                .put("private", !input.optBoolean("public")).put("auto_init", true).toString()
        )
        return when (res.code) {
            201 -> "Oluşturuldu: EmirYoneyler/$name (${JSONObject(res.body).optString("html_url")}). " +
                "İşi başlatmak için delegate_task'a repo=EmirYoneyler/$name ver."
            422 -> "Bu adla bir repo zaten var ya da ad geçersiz: EmirYoneyler/$name."
            401, 403, 404 -> "Repo açma yetkim yok (HTTP ${res.code}). Emir'in GitHub anahtarına 'Administration: Read and write' izni eklemesi gerekiyor."
            else -> "Repo oluşturulamadı (HTTP ${res.code})."
        }
    }
}

/** Emir'in "bunu hatırla" dediği bilgiyi kalıcı hafızaya yazar. */
class RememberTool : AssistantTool {
    override val name = "remember"
    override val description = "Emir'in hatırlamanı istediği bir bilgiyi (tercih, karar, kişisel bilgi) kalıcı hafızaya yazar."
    override val inputSchema = objectSchema("fact" to stringProp("Kısa, tek cümlelik bilgi"), required = listOf("fact"))
    override fun run(input: JSONObject): String {
        com.emir.watchbttest.Memory.remember(input.optString("fact"))
        return "Hafızaya yazıldı."
    }
}

/** Kalıcı hafızadan bilgi siler. */
class ForgetTool : AssistantTool {
    override val name = "forget"
    override val description = "Kalıcı hafızadan, içinde verilen kelime geçen bilgileri siler."
    override val inputSchema = objectSchema("text" to stringProp("Silinecek bilgide geçen kelime"), required = listOf("text"))
    override fun run(input: JSONObject): String {
        val text = input.optString("text")
        val n = com.emir.watchbttest.Memory.forget(text)
        // Silinen bilgi işlem günlüğündeki eski not hâllerinde de yaşamasın
        val t = text.lowercase().trim()
        val j = if (t.isEmpty()) 0 else ActionJournal.shared?.purge("memory") { it.data.toString().lowercase().contains(t) } ?: 0
        return if (n > 0 || j > 0) "$n bilgi silindi." + (if (j > 0) " Günlükteki $j eski not kaydı da temizlendi." else "")
        else "Eşleşen bilgi yok."
    }
}

/** Arka planda çalışan işi (Claude gorevi) durdurur. */
class CancelTaskTool : AssistantTool {
    override val name = "cancel_task"
    override val description = "Şu an arka planda çalışan Claude Code işini durdurur (Emir 'durdur', 'iptal et' derse)."
    override val inputSchema = objectSchema()
    override val needsConfirmation = true
    override fun confirmationQuestion(input: JSONObject) = "Arka planda çalışan işi durduruyorum. Onaylıyor musun?"

    override fun run(input: JSONObject): String {
        val r = GitHub.request("GET", "/repos/${Config.SCOUT_REPO}/actions/workflows/agent.yml/runs?per_page=5")
        if (!r.ok) return "İşler okunamadı (HTTP ${r.code})."
        val runs = JSONObject(r.body).optJSONArray("workflow_runs") ?: return "Çalışan iş yok."
        val active = (0 until runs.length()).map { runs.getJSONObject(it) }
            .filter { it.optString("status") in setOf("queued", "in_progress", "waiting", "pending") }
        if (active.isEmpty()) return "Şu an çalışan bir iş yok."
        val ok = active.count { GitHub.request("POST", "/repos/${Config.SCOUT_REPO}/actions/runs/${it.optLong("id")}/cancel").ok }
        return if (ok > 0) "$ok iş durduruldu." else "Durdurulamadı; token'da Actions yazma izni olmayabilir."
    }
}

/** Görüşmeyi, Claude o anki cevabını bitirdikten sonra kapatır. */
class EndCallTool(private val onEnd: () -> Unit) : AssistantTool {
    override val name = "end_call"
    override val description =
        "Telefon görüşmesini kapatır (Claude'un son cümlesi okunduktan sonra). Sadece kullanıcı açıkça vedalaştığında " +
            "ya da müsait olmadığını söylediğinde kullan. Kullanıcı bir iş istediyse önce o işi yap (ör. delegate_task), " +
            "iş istendiği halde sadece bunu çağırma."
    override val inputSchema = objectSchema()

    override fun run(input: JSONObject): String {
        onEnd()
        return "Görüşme kapanacak. Veda cümlesini zaten söylediysen hiçbir şey yazma; söylemediysen tek kısa cümle yeter."
    }
}

/** Gece "rüya" turunun hafızada yaptığı son değişiklikleri geri alır. */
class UndoDreamTool : AssistantTool {
    override val name = "undo_dream"
    override val description = "Gece hafıza turunun yaptığı son değişiklikleri (eklenen, güncellenen, silinen bilgiler) geri alır. " +
        "Emir sabah 'dün öğrendiklerin yanlış / geri al' derse çağır."
    override val inputSchema = objectSchema()
    override fun run(input: JSONObject): String {
        val n = com.emir.watchbttest.Dream.undoLast()
        return if (n > 0) "Gece yapılan $n değişiklik geri alındı." else "Geri alınacak gece değişikliği yok."
    }
}
