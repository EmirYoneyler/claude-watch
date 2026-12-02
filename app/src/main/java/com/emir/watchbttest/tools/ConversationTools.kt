package com.emir.watchbttest.tools

import com.emir.watchbttest.Conversations
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private val TRL = Locale("tr", "TR")
private fun stamp(t: Long) = SimpleDateFormat("d MMMM HH:mm", TRL).apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }.format(Date(t))

/**
 * Geçmiş görüşmelerin TAM metnini okur (Görüşme geçmişi arşivi, telefonda, son 60 görüşme).
 * Hafıza notları yalnızca kısa özet; Emir "az önce / geçen görüşmede şunu demiştin" dediğinde
 * cevap buradadır. Claude kendi söylediğini notlarda bulamayınca inkâr etmesin diye var.
 */
class PastConversationTool : AssistantTool {
    override val name = "past_conversation"
    override val description =
        "Geçmiş sesli görüşmelerin ve yazışmaların TAM metnini okur (telefondaki Görüşme geçmişi arşivi). Hafıza notların " +
            "yalnızca kısa özettir. Emir 'az önce / geçen görüşmede / dün şunu demiştin, şunu önermiştin' dediğinde, ya da " +
            "bir önceki konuşmada ne konuşulduğunu sorduğunda MUTLAKA önce bunu çağır; notlarında bulamadın diye 'öyle bir şey " +
            "söylemedim' deme. 'query' ile metinde geçen kelimeyi ara (ör. 'Apple', 'takvim'); 'back' ile kaç görüşme önceki " +
            "(1 = en son biten) görüşmeyi tam oku. İkisi de boşsa son 5 görüşmenin listesini verir."
    override val inputSchema = objectSchema(
        "query" to stringProp("Aranacak kelime ya da kelimeler (isteğe bağlı)"),
        "back" to intProp("Kaç görüşme önce: 1 = en son biten görüşme (isteğe bağlı)")
    )

    override fun run(input: JSONObject): String {
        val all = Conversations.list() // en yenisi önce
        if (all.isEmpty()) return "Arşivde kayıtlı görüşme yok."
        val back = input.optInt("back", 0)
        val query = input.optString("query").trim()

        if (back > 0) {
            val c = all.getOrNull(back - 1) ?: return "Arşivde o kadar eski görüşme yok (toplam ${all.size})."
            return full(c, 6000)
        }
        if (query.isNotEmpty()) {
            val words = query.lowercase(TRL).split(' ').filter { it.length >= 3 }
            val hits = all.filter { c -> val t = text(c).lowercase(TRL); words.any { t.contains(it) } }.take(3)
            if (hits.isEmpty()) return "'$query' geçen görüşme bulunamadı. Son görüşmeyi okumak için back=1 dene."
            return hits.joinToString("\n\n---\n\n") { full(it, 3000) }
        }
        return "Son görüşmeler (en yenisi önce):\n" + all.take(5).mapIndexed { i, c ->
            val msgs = c.optJSONArray("msgs")
            val first = msgs?.let { m -> (0 until m.length()).map { m.getJSONObject(it) }.firstOrNull { it.optBoolean("u") }?.optString("text") }
            "back=${i + 1}: ${stamp(c.optLong("t"))} (${c.optString("src")}) — ${first?.take(80) ?: "Claude'un araması"}"
        }.joinToString("\n")
    }

    private fun text(c: JSONObject): String {
        val m = c.optJSONArray("msgs") ?: return ""
        return (0 until m.length()).joinToString("\n") { m.getJSONObject(it).optString("text") }
    }

    private fun full(c: JSONObject, max: Int): String {
        val m = c.optJSONArray("msgs") ?: return ""
        val body = (0 until m.length()).joinToString("\n") {
            val x = m.getJSONObject(it)
            (if (x.optBoolean("u")) "Emir: " else "Sen (Claude): ") + x.optString("text")
        }
        return "${stamp(c.optLong("t"))} (${c.optString("src")} görüşme) tam metin:\n" +
            (if (body.length > max) "…" + body.takeLast(max) else body)
    }
}
