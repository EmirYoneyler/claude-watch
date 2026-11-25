package com.emir.watchbttest.tools

import android.content.Context
import com.emir.watchbttest.notifications.SpendParser
import com.emir.watchbttest.notifications.SpendReport
import com.emir.watchbttest.notifications.SpendStore
import org.json.JSONObject

private const val NOTE = "(Bildirimlere göre; nakit ya da bildirimi kapalı harcamalar yoktur.)"

/** Dönem toplamlarını okur; Claude'a ham bildirim ya da tek tek kayıt değil, yalnızca toplamlar gider. */
fun spendSummaryText(store: SpendStore, period: SpendReport.Period, category: String?, merchant: String?, now: Long = System.currentTimeMillis()): String {
    val (from, to) = SpendReport.range(period, now)
    val s = SpendReport.summarize(store.all(), from, to, category, merchant)
    val what = listOfNotNull(category?.takeIf { it.isNotBlank() }, merchant?.takeIf { it.isNotBlank() }).joinToString(" / ")
    if (s.count == 0) return "${period.label.replaceFirstChar { it.uppercase() }}${if (what.isNotEmpty()) " ($what)" else ""} için kayıtlı harcama yok. $NOTE"
    val sb = StringBuilder("${period.label.replaceFirstChar { it.uppercase() }}${if (what.isNotEmpty()) " ($what)" else ""}: toplam ${SpendParser.formatTl(s.totalKurus)} TL, ${s.count} harcama.")
    if (category.isNullOrBlank() && s.byCategory.size > 1) {
        sb.append(" Kategoriler: ").append(s.byCategory.take(5).joinToString(", ") { "${it.first} ${SpendParser.formatTl(it.second)} TL" }).append('.')
    }
    return sb.append(' ').append(NOTE).toString()
}

class SpendSummaryTool(private val app: Context) : AssistantTool {
    override val name = "harcama_ozeti"
    override val description =
        "Emir'in banka/kart bildirimlerinden çıkarılan harcama defterinden dönem toplamını verir: 'bu ay ne harcadım', " +
            "'bu hafta yemeğe ne kadar gitti', 'Netflix bu ay kaç çekti'. Yalnızca toplamlar döner; cevapta mutlaka " +
            "'bildirimlere göre' de (nakit ve bildirimi gelmeyen harcamalar eksiktir). Defter telefondaki Claude Watch " +
            "uygulamasında Ana ekran → Harcama defteri sayfasında; orada okunur ve silinir."
    override val inputSchema = objectSchema(
        "donem" to JSONObject().put("type", "string").put("description", "Dönem (varsayılan ay)")
            .put("enum", org.json.JSONArray(SpendReport.Period.values().map { it.key })),
        "kategori" to stringProp("İsteğe bağlı kategori: yemek, ulaşım, abonelik, diğer"),
        "isyeri" to stringProp("İsteğe bağlı işyeri adından bir parça (ör. netflix)")
    )
    // Para verisi sonraki turlara taşınmasın
    override val keepOutputInHistory = false

    override fun run(input: JSONObject): String {
        val p = SpendReport.Period.of(input.optString("donem")) ?: SpendReport.Period.MONTH
        return spendSummaryText(SpendStore.get(app), p, input.optString("kategori"), input.optString("isyeri"))
    }
}

class SubscriptionsTool(private val app: Context) : AssistantTool {
    override val name = "abonelikler"
    override val description =
        "Aynı işyerinden aylık tekrar eden çekimleri (abonelikleri) listeler: 'hangi aboneliklerim var', " +
            "'her ay ne çekiliyor'. Yalnızca işyeri adı ve aylık tutar döner; 'bildirimlere göre' diye belirt. " +
            "Defter: Claude Watch → Ana ekran → Harcama defteri."
    override val inputSchema = objectSchema()
    override val keepOutputInHistory = false

    override fun run(input: JSONObject): String {
        val subs = SpendReport.subscriptions(SpendStore.get(app).all())
        if (subs.isEmpty()) return "Aylık tekrar eden çekim bulunamadı (en az iki ayrı ayda benzer tutar gerekir). $NOTE"
        return "Tekrar eden çekimler: " + subs.take(10).joinToString("; ") { "${it.merchant} ~${SpendParser.formatTl(it.kurus)} TL (${it.months} ay)" } +
            ". Toplam ~${SpendParser.formatTl(subs.sumOf { it.kurus })} TL/ay. $NOTE"
    }
}
