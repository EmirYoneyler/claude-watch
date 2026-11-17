package com.emir.watchbttest.tools

import com.emir.watchbttest.ideas.StajInbox
import org.json.JSONObject

/** Staj Radarı'nın (Youthall) günlük en iyi staj ilanlarını okur. LinkedIn'den veri çekmez. */
class ListInternshipsTool : AssistantTool {

    override val name = "list_internships"
    override val description =
        "Staj Radarı'nın (Youthall verisi) bulduğu son staj ilanlarını getirir (başlık, şirket, puan, neden uygun). " +
            "Emir 'yeni staj ilanı var mı' diye sorunca kullan. İlanlar telefonda ana ekrandaki 'Staj ilanları' sayfasında da " +
            "görünür; LinkedIn ilanları buraya düşmez, onlar için Emir LinkedIn'de kendi Job Alerts uyarısını kurar " +
            "(adımlar aynı sayfada)."
    override val inputSchema = objectSchema(
        "refresh" to JSONObject().put("type", "boolean").put("description", "true (varsayılan) ise önce GitHub'daki güncel dosyayı oku"),
        "count" to intProp("Kaç ilan (varsayılan 5)")
    )

    override fun run(input: JSONObject): String {
        val err = if (input.optBoolean("refresh", true)) StajInbox.refreshNow() else null
        val list = StajInbox.jobs().takeLast(input.optInt("count", 5).coerceIn(1, 15)).reversed()
        if (list.isEmpty()) return "Henüz staj ilanı yok." + (err?.let { " ($it)" } ?: "")
        return list.joinToString("\n") { j ->
            "- ${j.optString("title")} | ${j.optString("company").ifBlank { "şirket belli değil" }} | " +
                "puan ${j.optDouble("score", 0.0)} | ${j.optString("source").ifBlank { "Youthall" }} | ${j.optString("url")}\n" +
                "  ${j.optString("reason")}"
        } + (err?.let { "\n(Tazeleme uyarısı: $it)" } ?: "")
    }
}
