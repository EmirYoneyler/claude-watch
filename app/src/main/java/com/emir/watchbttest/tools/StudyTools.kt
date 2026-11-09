package com.emir.watchbttest.tools

import android.content.Context
import com.emir.watchbttest.ClaudeClient
import com.emir.watchbttest.Config
import com.emir.watchbttest.Usage
import com.emir.watchbttest.study.StudyStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Çalışma deposuna tek erişim noktası (telefonda filesDir/study.json). */
object Study {
    @Volatile private var store: StudyStore? = null
    fun store(app: Context): StudyStore =
        store ?: synchronized(this) { store ?: StudyStore(File(app.applicationContext.filesDir, "study.json")).also { store = it } }

    const val LABEL = "📚 Çalışma"
}

/** Ders ekler: Emir'in söylediği konu listesini Claude'a kavramlara böldürür, notu kaynak olarak saklar. */
class AddCourseTool(private val app: Context, private val claude: () -> ClaudeClient) : AssistantTool {

    override val name = "add_course"
    override val description =
        "Vize/ders çalışması için bir ders ekler. Emir'in söylediği konu listesini ya da ders notunu alıp alt kavramlara böler " +
            "ve kaydeder; sonra 'beni sına' ile sorulur. Konu listesini Emir'in söylediği haliyle ver, kendin ekleme yapma."
    override val inputSchema = objectSchema(
        "course" to stringProp("Ders adı, ör. 'Veri Yapıları'"),
        "topics" to stringProp("Emir'in söylediği konu listesi / ders notu metni, olduğu gibi"),
        required = listOf("course", "topics")
    )

    override fun run(input: JSONObject): String {
        val course = input.optString("course").trim()
        val topics = input.optString("topics").trim()
        if (course.isEmpty() || topics.length < 3) return "Ders adı ve konu listesi lazım."
        val out = try {
            Usage.separate("${Study.LABEL}: ders ekle") {
                claude().complete(Config.MEMORY_MODEL, SPLIT_SYSTEM, topics.take(12_000), 800)
            }
        } catch (e: Exception) {
            return "Konular kavramlara bölünemedi: ${e.message}"
        }
        val concepts = parseList(out)
        if (concepts.isEmpty()) return "Konulardan kavram çıkaramadım, biraz daha ayrıntılı söyler misin?"
        val added = Study.store(app).addCourse(course, topics, concepts)
        return "$course için $added yeni kavram kaydedildi: ${concepts.take(8).joinToString(", ")}" +
            if (concepts.size > 8) " ve ${concepts.size - 8} tane daha." else "."
    }

    companion object {
        private const val SPLIT_SYSTEM =
            "Sana bir dersin konu listesi ya da ders notu verilecek. Bunu sınavda sorulabilecek 5 ile 30 arası kısa alt kavrama böl. " +
                "SADECE verilen metinde geçen konulardan kavram çıkar; metinde olmayan konu ekleme. " +
                "Cevabın yalnızca bir JSON dizisi olsun (ör. [\"Yığın\",\"Kuyruk\"]), başka hiçbir şey yazma."

        internal fun parseList(raw: String): List<String> = try {
            val s = raw.substringAfter('[', "").substringBeforeLast(']', "")
            val arr = JSONArray("[$s]")
            List(arr.length()) { arr.optString(it) }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(40)
        } catch (e: Exception) {
            emptyList()
        }
    }
}

/** 'Beni sına': vakti gelen en zayıf kavram için, ders notuna dayanarak tek kısa soru üretir. */
class QuizMeTool(private val app: Context, private val claude: () -> ClaudeClient) : AssistantTool {

    override val name = "quiz_me"
    override val description =
        "Emir'i çalıştığı derslerden sınar: vakti gelen en zayıf kavram için ders notuna dayanan TEK kısa soru üretir. " +
            "Soruyu Emir'e aynen sesli sor, cevabını bekle; cevabı gelince answer_question ile değerlendir."
    override val inputSchema = objectSchema("course" to stringProp("İsteğe bağlı: sadece bu dersten sor"))

    override fun run(input: JSONObject): String {
        val st = Study.store(app)
        if (st.courses().isEmpty()) return "Henüz ders eklenmemiş. Önce add_course ile konu listesi eklenmeli."
        val course = input.optString("course").trim().ifBlank { null }
        val (c, concept) = st.nextToAsk(course)
            ?: return "Şu an vakti gelmiş soru yok; hepsi aralıklı tekrar bekliyor."
        val q = try {
            Usage.separate("${Study.LABEL}: soru") {
                claude().complete(
                    Config.MEMORY_MODEL, QUESTION_SYSTEM,
                    "Ders: $c\nKavram: ${concept.name}\n\nDERS NOTU:\n${st.notes(c).take(12_000)}", 300
                )
            }.trim().lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        } catch (e: Exception) {
            return "Soru üretilemedi: ${e.message}"
        }
        if (q.isBlank()) return "Soru üretilemedi."
        st.setQuestion(c, concept.name, q)
        return "ders=$c | kavram=${concept.name} | soru: $q (cevabı answer_question'a bu ders ve kavramla ver)"
    }

    private companion object {
        const val QUESTION_SYSTEM =
            "Sen bir ders hocasısın. Verilen kavram hakkında, YALNIZCA verilen ders notuna dayanan tek bir kısa soru sor " +
                "(sesle cevaplanacak, 20 saniyede cevaplanabilir). Notta olmayan bilgiyi sorma, uydurma. " +
                "Cevabı soruya yazma. Türkçe, tek cümle, emojisiz; sadece soruyu yaz."
    }
}

/** Emir'in sesli cevabını ders notuna göre doğru/kısmen/yanlış diye değerlendirir, puanı ve sonraki tarihi günceller. */
class AnswerQuestionTool(private val app: Context, private val claude: () -> ClaudeClient) : AssistantTool {

    override val name = "answer_question"
    override val description =
        "quiz_me ile sorulan sorunun Emir'in cevabını değerlendirir (doğru/kısmen/yanlış + tek cümle açıklama) ve puanı günceller. " +
            "Sonucu Emir'e kısaca söyle."
    override val inputSchema = objectSchema(
        "course" to stringProp("quiz_me sonucundaki ders"),
        "concept" to stringProp("quiz_me sonucundaki kavram"),
        "answer" to stringProp("Emir'in cevabı, söylediği gibi"),
        required = listOf("course", "concept", "answer")
    )

    override fun run(input: JSONObject): String {
        val st = Study.store(app)
        val course = input.optString("course")
        val concept = input.optString("concept")
        val answer = input.optString("answer").trim()
        val known = st.concepts(course).firstOrNull { it.name == concept }
            ?: return "Bu ders ve kavram kayıtlı değil."
        if (known.lastQuestion.isBlank()) return "Bu kavram için sorulmuş soru yok; önce quiz_me çağır."
        val out = try {
            Usage.separate("${Study.LABEL}: değerlendirme") {
                claude().complete(
                    Config.MEMORY_MODEL, GRADE_SYSTEM,
                    "Kavram: $concept\nSoru: ${known.lastQuestion}\nEmir'in cevabı: ${answer.take(1000)}\n\n" +
                        "DERS NOTU:\n${st.notes(course).take(12_000)}", 200
                )
            }
        } catch (e: Exception) {
            return "Değerlendirilemedi: ${e.message}"
        }
        val verdict = parseVerdict(out) ?: return "Değerlendirme anlaşılamadı, puan değişmedi."
        val note = out.lines().drop(1).joinToString(" ").trim().ifBlank { out.substringAfter(' ', "").trim() }
        val c = st.applyVerdict(course, concept, verdict) ?: return "Kayıt güncellenemedi."
        val tr = when (verdict) {
            StudyStore.Verdict.CORRECT -> "doğru"; StudyStore.Verdict.PARTIAL -> "kısmen doğru"; StudyStore.Verdict.WRONG -> "yanlış"
        }
        val next = if (verdict == StudyStore.Verdict.WRONG) "10 dakika sonra tekrar sorulacak" else "daha geç bir zamanda tekrar sorulacak"
        return "Sonuç: $tr. Açıklama: ${note.take(300)} Yeni puan ${c.score}/100; $next."
    }

    companion object {
        private const val GRADE_SYSTEM =
            "Sen bir ders hocasısın. Öğrencinin cevabını YALNIZCA verilen ders notuna göre değerlendir; notta olmayanı doğru sayma. " +
                "Birinci satıra sadece DOGRU, KISMEN ya da YANLIS yaz. İkinci satıra tek cümlelik Türkçe açıklama yaz."

        internal fun parseVerdict(raw: String): StudyStore.Verdict? {
            val first = raw.trim().lineSequence().firstOrNull().orEmpty().uppercase().replace('İ', 'I').replace('Ş', 'S').replace('Ğ', 'G')
            return when {
                first.startsWith("DOGRU") -> StudyStore.Verdict.CORRECT
                first.startsWith("KISMEN") -> StudyStore.Verdict.PARTIAL
                first.startsWith("YANLIS") -> StudyStore.Verdict.WRONG
                else -> null
            }
        }
    }
}

/** 'Hangi konuda zayıfım': Claude çağrısı yok, doğrudan depodan okur. */
class WeakTopicsTool(private val app: Context) : AssistantTool {

    override val name = "weak_topics"
    override val description = "Emir'in çalıştığı derslerde en zayıf kavramları (puanıyla) söyler: 'hangi konuda zayıfım'."
    override val inputSchema = objectSchema("course" to stringProp("İsteğe bağlı: sadece bu ders"))

    override fun run(input: JSONObject): String {
        val st = Study.store(app)
        if (st.courses().isEmpty()) return "Henüz ders eklenmemiş."
        val list = st.weakest(input.optString("course").trim().ifBlank { null }, 5)
        if (list.isEmpty()) return "Bu ders için kavram yok."
        return list.joinToString("\n") { (c, k) -> "- $c | ${k.name} | puan ${k.score}/100" }
    }
}
