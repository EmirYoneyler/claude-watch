package com.emir.watchbttest.tools

import com.emir.watchbttest.prep.PrepStore
import com.emir.watchbttest.usage.FeatureLog
import org.json.JSONObject

/**
 * Akşam hazırlık turunun uyarısına Emir'in cevabını kaydeder ("tamam, hallettim" / "boşa uyarıydı").
 * Cevaplar uyarı eşiğini ayarlar: boşa uyarı çoksa Jarvis daha az ve daha emin olduğunda uyarır.
 * Yalnızca bu sayacı günceller; mesaj göndermez, arama yapmaz, başka hiçbir şeyi değiştirmez.
 */
class PrepAnswerTool(private val store: () -> PrepStore) : AssistantTool {

    override val name = "hazirlik_cevap"
    override val description =
        "Akşam 20:00'deki 'Yarına hazır mısın?' bildirimine Emir'in cevabını kaydeder. Emir o uyarı için 'tamam, hallettim' / 'hallettim' derse " +
            "sonuc=hallettim; 'gereksizdi', 'boşuna uyardın', 'zaten biliyordum' derse sonuc=bosa. Son bekleyen uyarıya uygulanır; bekleyen yoksa söyler. " +
            "Yarına hazırlık tur kaydı, uyarılar ve kapatma düğmesi telefondaki Claude Watch uygulamasında Ana ekran → Yarına hazırlık sayfasında."
    override val inputSchema = objectSchema(
        "sonuc" to stringProp("hallettim (uyarı işe yaradı, iş halloldu) ya da bosa (uyarı gereksizdi)"),
        required = listOf("sonuc")
    )

    override fun run(input: JSONObject): String {
        val s = store()
        val answer = when (input.optString("sonuc").trim().lowercase()) {
            "hallettim" -> PrepStore.HANDLED
            "bosa" -> PrepStore.WASTED
            else -> return "sonuc 'hallettim' ya da 'bosa' olmalı."
        }
        val p = s.pending() ?: return "Cevap bekleyen bir hazırlık uyarısı yok."
        s.answer(p.id, answer) ?: return "Uyarı kaydı bulunamadı."
        FeatureLog.record(if (answer == PrepStore.HANDLED) "prep_hallettim" else "prep_bosa", true, FeatureLog.VOICE)
        return if (answer == PrepStore.HANDLED) "Tamam, işe yaradığını not ettim." else "Tamam, boşa uyarı olarak not ettim; ona göre daha seçici olacağım."
    }
}
