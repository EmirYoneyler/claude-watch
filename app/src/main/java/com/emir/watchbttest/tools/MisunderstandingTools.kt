package com.emir.watchbttest.tools

import com.emir.watchbttest.learning.MisunderstandingLog
import com.emir.watchbttest.learning.RuleBook
import org.json.JSONObject

private const val WHERE = "Yanlış anladım defteri ve kurallar telefondaki Claude Watch uygulamasında Ana ekran → Hafıza → Kurallar sekmesinde; orada okunur, onaylanır ve silinir."

/** "Bunu yanlış anladın": açık komutla yanlış anlama kaydı yazar. Tek kayıt kalıcı kural yapmaz; gece turu en az iki kayıtta ortak örüntü arar. */
class ReportMisunderstandingTool(private val log: () -> MisunderstandingLog) : AssistantTool {
    override val name = "yanlis_anladim"
    override val description =
        "Emir 'bunu yanlış anladın', 'seni yanlış anladım değil, sen beni yanlış anladın', 'onu demedim' gibi AÇIKÇA senin onu yanlış anladığını " +
            "söylediğinde çağır (sıradan 'hayır' ya da fikir değiştirme için çağırma). Yanlış anlaşılan isteği, çağırdığın aracı ve Emir'in düzeltmesini kısa yaz. " +
            "Kayıt yalnızca yanlış anladım defterine gider; gece hafıza turu birden fazla kayıtta ortak örüntü görürse kısa bir kural ÖNERİR, " +
            "Emir sabah onaylamadıkça devreye girmez. Önce asıl isteği düzelt, sonra çağır; Emir'e 'not aldım' de. $WHERE"
    override val inputSchema = objectSchema(
        "istek" to stringProp("Emir'in yanlış anlaşılan asıl isteği (kısa, kendi sözleriyle)"),
        "duzeltme" to stringProp("Emir'in gerçekte ne istediği / düzeltmesi (kısa)"),
        "arac" to stringProp("Yanlışlıkla çağırdığın aracın adı, bilmiyorsan boş"),
        required = listOf("istek", "duzeltme"),
    )

    override fun run(input: JSONObject): String {
        val e = log().add(MisunderstandingLog.EXPLICIT, input.optString("istek"), input.optString("arac"), input.optString("duzeltme"))
        return if (e == null) "Kayıt eklenmedi (boş ya da az önce aynısı yazıldı)." else "Yanlış anladım defterine yazıldı."
    }
}

/** Sabah brifingindeki "kalsın mı?" sorusuna sesli cevap: onay bekleyen kuralı onaylar ya da siler. */
class RuleDecisionTool(private val rules: () -> RuleBook) : AssistantTool {
    override val name = "kural_karari"
    override val description =
        "Sabah brifinginde ya da bağlamda 'onay bekleyen kural' varken Emir 'kalsın' derse karar=kalsin, 'sil' derse karar=sil ile çağır. " +
            "kural_no boşsa onay bekleyen BÜTÜN kurallara uygulanır; Emir tek bir kuraldan söz ediyorsa onun numarasını ver. " +
            "Onaylanan kural bundan sonraki görüşmelerde devreye girer. Sonucu Emir'e tek cümleyle söyle. $WHERE"
    override val inputSchema = objectSchema(
        "karar" to JSONObject().put("type", "string").put("enum", org.json.JSONArray(listOf("kalsin", "sil"))).put("description", "kalsin = onayla, sil = sil"),
        "kural_no" to intProp("Bağlamdaki kural numarası; boşsa bekleyen hepsi"),
        required = listOf("karar"),
    )

    override fun run(input: JSONObject): String {
        val book = rules()
        val no = input.optInt("kural_no", 0).takeIf { it > 0 }
        if (book.pending().isEmpty()) return "Onay bekleyen kural yok."
        if (no != null && book.pending().none { it.no == no }) return "$no numaralı onay bekleyen kural yok."
        return when (input.optString("karar")) {
            "kalsin" -> try {
                val n = book.approve(no)
                if (n.isEmpty()) "Onaylanacak kural yok." else "Onaylandı, artık devrede: " + n.joinToString(" | ")
            } catch (e: RuleBook.LimitReached) {
                e.message ?: "Kural sınırı dolu."
            }
            "sil" -> "Silindi: " + book.remove(no, onlyPending = true).joinToString(" | ")
            else -> "karar 'kalsin' ya da 'sil' olmalı."
        }
    }
}
