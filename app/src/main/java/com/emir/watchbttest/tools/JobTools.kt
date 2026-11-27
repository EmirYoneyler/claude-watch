package com.emir.watchbttest.tools

import android.content.Context
import android.content.Intent
import com.emir.watchbttest.AppLog
import com.emir.watchbttest.ChatActivity
import com.emir.watchbttest.ClaudeClient
import com.emir.watchbttest.Config
import com.emir.watchbttest.Memory
import com.emir.watchbttest.ideas.GitHub
import com.emir.watchbttest.ideas.IdeaInbox
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Ne yaptım" turu: devredilen kod işi bitince PR'ın değişen dosyalarından kısa bir sesli anlatım
 * (5 cümle + 1 anlama sorusu) üretir; anlaşılmayan yerde ilgili dosya parçasını ChatActivity'de gösterir.
 */
object JobTour {

    class FileChange(val name: String, val status: String, val additions: Int, val deletions: Int, val patch: String)

    class Tour(
        val key: String, val title: String, val narration: String, val question: String,
        val whyQuestion: String, val files: List<FileChange>
    )

    private val tours = HashMap<String, Tour>()

    /** ChatActivity'de gösterilecek parça (başlık, metin). */
    @Volatile
    var shown: Pair<String, String>? = null

    /** Tek bir PR'a harcanacak en fazla patch metni; aşılırsa Claude'a yalnızca dosya özetleri gider. */
    private const val PATCH_BUDGET = 12_000
    private const val PATCH_PER_FILE = 800
    private const val MAX_FILES = 40

    private const val SYSTEM =
        "Bir yazılım değişikliğini (pull request) öğrenci konumundaki Emir'e sesli anlatacaksın. Sana değişen dosyaların " +
            "özeti verilecek. Tam olarak şu biçimde Türkçe yaz:\n" +
            "ANLATIM: tam 5 kısa, sade cümle; sırayla neyi neden değiştirdiğini, hangi dosyalara dokunulduğunu ve " +
            "nelere dikkat edilmesi gerektiğini anlat. Madde işareti, kod, markdown, emoji kullanma; dosya adlarını " +
            "sadece adıyla söyle.\n" +
            "SORU: tek bir anlama sorusu; 'sence bu değişiklik neden gerekliydi?' anlamında, değişikliğe özgü olsun.\n" +
            "NEDEN: tek bir soru; yazılan kodun BELİRLİ bir yerinin neden o şekilde yazıldığını Emir'e sor (ör. 'X'i neden Y " +
            "yerine Z ile yaptık, sence?'). Değişiklikte gerçekten görünen bir tercihe dayansın; görünmüyorsa 'yok' yaz.\n" +
            "Verilmeyen şeyi uydurma; emin olmadığın yeri 'belli değil' diye belirt."

    fun get(repo: String, pr: Int): Tour? = synchronized(this) { tours["$repo#$pr"] }

    /** PR dosyalarını çekip anlatımı üretir (arka planda çağrılır). Hata olursa mesajıyla birlikte null. */
    fun build(claude: ClaudeClient, job: JSONObject): Pair<Tour?, String> {
        val repo = job.optString("repo")
        val pr = job.optInt("pr_number")
        if (repo.isBlank() || pr <= 0) return null to "Bu işte PR yok (rapor ya da değişiklik gerekmeyen iş)."
        get(repo, pr)?.let { return it to "" }
        val res = GitHub.request("GET", "/repos/$repo/pulls/$pr/files?per_page=100")
        if (!res.ok) return null to "PR dosyaları okunamadı (HTTP ${res.code})."
        val arr = JSONArray(res.body)
        val files = List(arr.length()) { arr.getJSONObject(it) }.map {
            FileChange(
                it.optString("filename"), it.optString("status"),
                it.optInt("additions"), it.optInt("deletions"), it.optString("patch")
            )
        }
        if (files.isEmpty()) return null to "PR'da değişen dosya yok."

        val totalPatch = files.sumOf { it.patch.length }
        val withPatch = totalPatch <= PATCH_BUDGET
        val sb = StringBuilder()
        sb.append("İş: ${job.optString("title")}\nİstek: ${job.optString("task").take(400)}\n")
        sb.append("Çözücünün özeti: ${job.optString("summary").take(600)}\n")
        sb.append("Değişen dosya sayısı: ${files.size}\n")
        if (!withPatch) sb.append("(Değişiklik büyük; yalnızca dosya özetleri veriliyor.)\n")
        files.take(MAX_FILES).forEach {
            sb.append("\n- ${it.name} [${it.status}] +${it.additions} -${it.deletions}\n")
            if (withPatch && it.patch.isNotBlank()) sb.append(it.patch.take(PATCH_PER_FILE)).append('\n')
        }
        if (files.size > MAX_FILES) sb.append("\n(… ${files.size - MAX_FILES} dosya daha)\n")

        val out = claude.complete(Config.MEMORY_MODEL, SYSTEM, sb.toString(), 900)
        val narration = out.substringAfter("ANLATIM:", out).substringBefore("SORU:").trim()
        val question = out.substringAfter("SORU:", "").substringBefore("NEDEN:").trim()
            .ifBlank { "Sence bu değişiklik neden gerekliydi?" }
        val why = out.substringAfter("NEDEN:", "").trim().takeUnless { it.isBlank() || it.lowercase().startsWith("yok") } ?: ""
        val tour = Tour("$repo#$pr", job.optString("title"), narration, question, why, files)
        synchronized(this) { tours[tour.key] = tour }
        return tour to ""
    }

    /** Dosya adının bir parçasına göre değişen dosyayı bulur. */
    fun findFile(tour: Tour, query: String): FileChange? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return tour.files.firstOrNull { it.patch.isNotBlank() }
        return tour.files.firstOrNull { it.name.lowercase().endsWith(q) }
            ?: tour.files.firstOrNull { it.name.lowercase().contains(q) }
    }
}

private fun findJob(id: String): JSONObject? {
    IdeaInbox.refreshJobsNow()
    val list = IdeaInbox.prs().filter { it.optInt("pr_number") > 0 }
    return list.lastOrNull { id.isNotBlank() && it.optString("id") == id } ?: list.lastOrNull()
}

/** Biten kod işini 1 dakikalık sesli turla anlatır ("anlat"). */
class ExplainJobTool(private val claude: () -> ClaudeClient) : AssistantTool {
    override val name = "explain_job"
    override val description =
        "Arka planda biten kod işinin (PR) değişikliğini sesli tura çevirir: 5 cümlelik anlatım ve 1 anlama sorusu. " +
            "Emir 'anlat', 'ne yaptın', 'ne değişti' dediğinde kullan. Emir 'kısa geç' / 'anlatma' derse short=true ver."
    override val inputSchema = objectSchema(
        "job_id" to stringProp("İş kimliği (ör. job-123); boşsa en son kod işi"),
        "short" to JSONObject().put("type", "boolean").put("description", "true ise uzun anlatım yok, tek cümlelik özet"),
    )

    override fun run(input: JSONObject): String {
        val job = findJob(input.optString("job_id").trim()) ?: return "Anlatılacak bir kod işi (PR) bulunamadı."
        if (input.optBoolean("short")) {
            return "KISA GEÇ: Anlatımı atla. Şu özeti en fazla tek cümleyle söyle ve 'Birleştireyim mi?' diye sor: " +
                job.optString("summary") +
                " (repo=${job.optString("repo")}, pr_number=${job.optInt("pr_number")})"
        }
        val (tour, err) = try {
            JobTour.build(claude(), job)
        } catch (e: Exception) {
            AppLog.log("Anlatım hazırlanamadı: ${e.message}")
            null to "Anlatım hazırlanamadı: ${e.message}"
        }
        if (tour == null) return err
        Memory.learn("${job.optString("title")} (${job.optString("repo").substringAfter('/')} PR #${job.optInt("pr_number")}): " +
            tour.narration.take(220))
        return "SESLİ TUR. Sırayla: 1) Aşağıdaki anlatımı kendi sade cümlelerinle, kısa tutarak oku (yeni bilgi ekleme). " +
            "2) Tek soruyu sor ve cevabı bekle. 3) Cevabı anlatıma göre değerlendir: doğruysa kısaca onayla, eksikse bir " +
            "cümleyle tamamla (azarlama). Emir 'şunu aç' derse open_file_part kullan. 4) Emir anladıktan sonra 'Birleştireyim " +
            "mi?' diye sor; evet derse merge_pull_request (repo=${job.optString("repo")}, pr_number=${job.optInt("pr_number")}). " +
            "Anlamadıysa birleştirme önermeden önce ayrıntıyı anlat.\n" +
            (if (tour.whyQuestion.isBlank()) "" else
                "NEDEN SORUSU (3. adımdan önce, yalnızca bir kez): 'Bir şey daha sorayım' de ve NEDEN sorusunu sor; Emir " +
                    "'atla' ya da 'bilmiyorum' derse zorlama, save_job_lesson çağırma. Cevap verirse kodun gerçek nedenini " +
                    "anlatıma göre bir cümleyle söyle, sonra save_job_lesson aracını çağır (job_id=${job.optString("id")}, " +
                    "question=sorduğun soru, answer=Emir'in cevabı, lesson=bu işten çıkan tek cümlelik ders). Dersi uydurma; " +
                    "emin değilsen lesson'a 'kontrol et' yaz.\n") +
            "ANLATIM: ${tour.narration}\nSORU: ${tour.question}\n" +
            (if (tour.whyQuestion.isBlank()) "" else "NEDEN: ${tour.whyQuestion}\n") +
            "Dokunulan dosyalar: ${tour.files.take(15).joinToString { it.name.substringAfterLast('/') }}"
    }
}

/** "Şunu aç": değişen dosyanın ilgili parçasını ChatActivity'de gösterir. */
class OpenFilePartTool(private val app: Context) : AssistantTool {
    override val name = "open_file_part"
    override val description =
        "Anlatılan PR'daki bir dosyanın değişen parçasını (diff) telefonda ekranda gösterir. Emir 'şunu aç', " +
            "'o dosyayı göster' dediğinde kullan. Önce explain_job çalışmış olmalı."
    override val inputSchema = objectSchema(
        "file" to stringProp("Dosya adı ya da bir parçası (ör. 'IdeaInbox.kt'); boşsa ilk değişen dosya"),
        "repo" to stringProp("owner/name; boşsa son anlatılan iş"),
        "pr_number" to intProp("PR numarası; boşsa son anlatılan iş"),
    )

    override fun run(input: JSONObject): String {
        val job = findJob("")
        val repo = input.optString("repo").ifBlank { job?.optString("repo").orEmpty() }
        val pr = input.optInt("pr_number", 0).takeIf { it > 0 } ?: job?.optInt("pr_number") ?: 0
        val tour = JobTour.get(repo, pr) ?: return "Önce bu işi anlatmam gerek (explain_job)."
        val f = JobTour.findFile(tour, input.optString("file")) ?: return "Bu isimde değişen dosya yok."
        if (f.patch.isBlank()) return "${f.name} için gösterilecek metin yok (ikili ya da çok büyük dosya)."
        val text = f.patch.take(6000) + if (f.patch.length > 6000) "\n… (devamı GitHub'da)" else ""
        JobTour.shown = "${f.name}  (+${f.additions} -${f.deletions})" to text
        return try {
            app.startActivity(Intent(app, ChatActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            "${f.name} dosyasının değişen parçası telefonun ekranında açıldı. Emir'e bunu kısaca söyle."
        } catch (e: Exception) {
            AppLog.log("Dosya parçası açılamadı: ${e.message}")
            "${f.name} parçası hazır ama ekran açılamadı; uygulamayı açıp Claude'a yaz ekranına bakması gerek."
        }
    }
}

/** Haftalık tekrar sorusu sorulunca çağrılır; bir hafta bir daha sorulmaz. */
class MarkReviewAskedTool : AssistantTool {
    override val name = "mark_review_asked"
    override val description = "Hafızadaki haftalık tekrar sorusunu Emir'e sorduktan sonra çağır."
    override val inputSchema = objectSchema()
    override fun run(input: JSONObject): String {
        Memory.reviewAsked()
        return "Kaydedildi."
    }
}

/** Devredilen işin kodunun "neden böyle yazıldı" sorusuna Emir'in cevabını ve çıkan dersi kaydeder. */
class SaveJobLessonTool : AssistantTool {
    override val name = "save_job_lesson"
    override val description =
        "explain_job turunda sorulan 'kod neden böyle yazıldı' sorusunu, Emir'in cevabını ve bu işten çıkan dersi telefona " +
            "kaydeder. Ders, ana ekran → Hafıza → Notlar sekmesinde 'Devrettiğin işlerden dersler' bölümünde okunur ve silinir; " +
            "sonraki görüşmelerde hatırlanır. Emir cevap vermediyse (atla/bilmiyorum) çağırma."
    override val inputSchema = objectSchema(
        "job_id" to stringProp("İş kimliği (ör. job-123); boş olabilir"),
        "question" to stringProp("Emir'e sorulan soru"),
        "answer" to stringProp("Emir'in cevabı, kısa"),
        "lesson" to stringProp("Bu işten çıkan tek cümlelik ders"),
        required = listOf("question", "answer", "lesson")
    )

    override fun run(input: JSONObject): String {
        val q = input.optString("question").trim()
        val a = input.optString("answer").trim()
        val l = input.optString("lesson").trim()
        if (q.isEmpty() || a.isEmpty() || l.isEmpty()) return "Soru, cevap ve ders boş olamaz; kaydedilmedi."
        val id = input.optString("job_id").trim()
        val title = if (id.isEmpty()) "" else IdeaInbox.prs().lastOrNull { it.optString("id") == id }?.optString("title").orEmpty()
        Memory.addLesson(title, q, a, l)
        return "Ders kaydedildi. Emir'e kısaca söyle; Hafıza sayfasında görebileceğini belirt."
    }
}
