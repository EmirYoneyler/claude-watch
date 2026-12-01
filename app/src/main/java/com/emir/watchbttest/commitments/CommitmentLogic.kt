package com.emir.watchbttest.commitments

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Söz defterinin saf mantığı (Android'e bağlı değil, birim testle denenir): cümle süzme, istem, cevap ayrıştırma, brifing satırı. */
object CommitmentLogic {

    private val TR = Locale("tr", "TR")
    val ISTANBUL: TimeZone = TimeZone.getTimeZone("Europe/Istanbul")

    /** Kişi adını eşleştirmek için: küçük harf, aksansız, "Ahmet'e" -> "ahmet". */
    fun norm(s: String): String {
        val base = s.trim().substringBefore('\'').substringBefore('’')
        return base.lowercase(TR)
            .replace('ı', 'i').replace('ş', 's').replace('ğ', 'g').replace('ü', 'u').replace('ö', 'o').replace('ç', 'c')
            .replace(Regex("\\s+"), " ").trim()
    }

    // "ararım", "atarım", "bakarım", "yaparım", "göndereceğim", "getireyim"... (birinci tekil gelecek/geniş zaman) ve "söz"
    private val PROMISE = Regex(
        "(ar[ıi]m|er[ıi]m|[ıiuü]r[ıiuü]m|ay[ıi]m|ey[ıi]m|aca[ğg][ıi]m|ece[ğg]im)(?![\\p{L}])|söz\\s+ver|söz\\p{L}*\\s+ver|sana\\s+söz",
        RegexOption.IGNORE_CASE
    )

    /**
     * [text] içinden söz gibi duran cümleler. Ön eleme kaba ve bilerek geniştir; asıl kararı Claude verir.
     * Amaç: söz gibi durmayan cümleler hiçbir yere kaydedilmesin ve Claude'a gitmesin.
     */
    fun promiseSentences(text: String): List<String> =
        text.split(Regex("(?<=[.!?])\\s+|\\n+")).map { it.trim() }
            .filter { it.length in 6..300 && PROMISE.containsMatchIn(it.lowercase(TR)) }
            .distinct().take(10)

    const val SYSTEM =
        "Sen Jarvis'in söz defteri yardımcısısın. Sana Emir'in KENDİ yazdığı cümleler verilir. Görevin: Emir'in başkasına ya da kendine " +
            "VERDİĞİ somut sözleri ('akşam ararım', 'yarın dosyayı atarım') çıkarmak. KURALLAR: Yalnızca Emir'in yapacağı bir şeyi söylediği " +
            "cümleler söz sayılır; dilek, soru, genel konuşma, başkasının yapacağı şey ve geçmişte yapılmış işler söz DEĞİLDİR. Emin " +
            "olmadığın her kaydı 'teyit':true yap (kime belli değilse, ne belirsizse, söz mü şaka mı belli değilse). Hiç söz yoksa boş liste döndür. " +
            "Parola, kart numarası gibi gizli şeyleri yazma. 'ne' kısa, Türkçe, mastar ya da kısa öbek olsun ('dosyayı göndermek'). " +
            "'kime' kişinin adı; bilinmiyorsa boş bırak. 'son_tarih' yyyy-MM-dd ya da 'yyyy-MM-dd HH:mm' (bugünün tarihi verilir; " +
            "'akşam' = 19:00, 'yarın' = bugün+1); belirtilmediyse boş bırak. Sadece şu şemada tek JSON nesnesi döndür, başka hiçbir şey yazma:\n" +
            "{\"sozler\":[{\"kime\":\"Ahmet\",\"ne\":\"dosyayı göndermek\",\"son_tarih\":\"2025-01-31\",\"teyit\":false}]}"

    fun userPrompt(sentences: List<String>, now: Long): String {
        val day = SimpleDateFormat("yyyy-MM-dd EEEE", TR).apply { timeZone = ISTANBUL }.format(now)
        return "Bugün: $day\n\nEmir'in yazdığı cümleler:\n" + sentences.joinToString("\n") { "- $it" }
    }

    class Candidate(val to: String, val what: String, val due: Long, val verify: Boolean)

    /** Claude cevabından sözleri çıkarır; kime boşsa ya da tarih okunamıyorsa "teyit et" işaretlenir. En fazla 5. */
    fun parse(raw: String, now: Long): List<Candidate> {
        val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
        if (a < 0 || b <= a) return emptyList()
        val arr = try { JSONObject(raw.substring(a, b + 1)).optJSONArray("sozler") } catch (e: Exception) { null } ?: return emptyList()
        val out = ArrayList<Candidate>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val what = o.optString("ne").trim()
            if (what.isEmpty()) continue
            val to = o.optString("kime").trim()
            val dueRaw = o.optString("son_tarih").trim()
            val due = if (dueRaw.isEmpty()) 0L else parseDue(dueRaw)
            val verify = o.optBoolean("teyit") || to.isEmpty() || (dueRaw.isNotEmpty() && due == 0L)
            out += Candidate(to, what, due, verify)
            if (out.size >= 5) break
        }
        return out
    }

    /** "yyyy-MM-dd" (günün başı) ya da "yyyy-MM-dd HH:mm"; okunamazsa 0. */
    fun parseDue(s: String): Long {
        val t = s.trim().replace('T', ' ')
        for (p in listOf("yyyy-MM-dd HH:mm", "yyyy-MM-dd")) {
            try {
                val f = SimpleDateFormat(p, Locale.US).apply { timeZone = ISTANBUL; isLenient = false }
                return f.parse(t.take(p.length))!!.time
            } catch (e: Exception) { /* sıradaki biçim */ }
        }
        return 0L
    }

    /** "yarin", "bugun", "obur_gun" ya da yyyy-MM-dd -> günün başlangıcı; okunamazsa null. */
    fun parseDay(s: String, now: Long): Long? {
        val k = norm(s).replace(' ', '_')
        val today = startOfDay(now)
        return when (k) {
            "bugun" -> today
            "yarin" -> addDays(today, 1)
            "obur_gun", "ertesi_gun" -> addDays(today, 2)
            "haftaya", "gelecek_hafta" -> addDays(today, 7)
            else -> parseDue(s).takeIf { it > 0 }?.let { startOfDay(it) }
        }
    }

    fun startOfDay(t: Long): Long = Calendar.getInstance(ISTANBUL).apply {
        timeInMillis = t
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun addDays(t: Long, n: Int): Long = Calendar.getInstance(ISTANBUL).apply { timeInMillis = t; add(Calendar.DAY_OF_YEAR, n) }.timeInMillis

    /** Ertelerken: tarih saatsiz günse gün başı; saatli sözde saat korunur. */
    fun postponeTo(old: Long, dayStart: Long): Long {
        if (old <= 0L) return dayStart
        val offset = old - startOfDay(old)
        return dayStart + offset
    }

    fun dueLabel(due: Long, now: Long): String {
        if (due <= 0L) return "tarihsiz"
        val d = (startOfDay(due) - startOfDay(now)) / 86_400_000L
        val hasTime = due != startOfDay(due)
        val clock = if (hasTime) " " + SimpleDateFormat("HH:mm", TR).apply { timeZone = ISTANBUL }.format(due) else ""
        return when {
            d == 0L -> "bugün$clock"
            d == 1L -> "yarın$clock"
            d == -1L -> "dün$clock"
            d < 0 -> "${-d} gün gecikmiş"
            else -> SimpleDateFormat("d MMM", TR).apply { timeZone = ISTANBUL }.format(due) + clock
        }
    }

    /** "Ahmet'e dosyayı göndermek" gibi tek öbek. */
    fun phrase(e: CommitmentStore.Entry): String =
        (if (e.to.isNotBlank()) "${e.to} için " else "") + e.what + (if (e.verify) " (emin değilim)" else "")

    /**
     * Sabah brifingi bölümü: bugün vadesi gelenler, gecikenler ve teyit bekleyenlerin sayısı. Hiçbiri yoksa null.
     * Dırdırcı olmasın diye en fazla 4 söz anılır.
     */
    fun briefingLine(open: List<CommitmentStore.Entry>, now: Long): String? {
        val today = startOfDay(now)
        val tomorrow = addDays(today, 1)
        val due = open.filter { it.due in today until tomorrow }.sortedBy { it.due }
        val late = open.filter { it.due in 1 until today }.sortedBy { it.due }
        val unsure = open.count { it.verify }
        val parts = ArrayList<String>()
        if (due.isNotEmpty()) parts += "Bugün vadesi gelen sözlerin: " + due.take(4).joinToString("; ") { phrase(it) } + "."
        if (late.isNotEmpty()) parts += "Vadesi geçmiş ${late.size} söz var: " + late.take(2).joinToString("; ") { phrase(it) } + "."
        if (unsure > 0 && parts.isNotEmpty()) parts += "$unsure söz teyit bekliyor (Ana ekran → Söz defteri)."
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }
}
