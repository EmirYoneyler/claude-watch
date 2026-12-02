package com.emir.watchbttest

import com.emir.watchbttest.ideas.IdeaInbox
import com.emir.watchbttest.tools.WebJobs
import com.emir.watchbttest.ui.Page
import com.emir.watchbttest.ui.Palette
import kotlin.concurrent.thread

/** Web eli: Jarvis'in sitelerde yaptığı salt okunan işler, soruları ve ekran görüntüleri. */
class WebActivity : Page() {

    override val pageTitle = "Web eli"

    override fun onResume() {
        super.onResume()
        thread(name = "web-refresh") { IdeaInbox.refreshJobsNow(); runOnUiThread { rerender() } }
        rerender()
    }

    override fun render() {
        val jobs = IdeaInbox.prs().filter { WebJobs.isWeb(it) && !it.optBoolean("web_hidden") }.reversed()
        setSubtitle("${jobs.size} web işi · yalnızca salt okunan")

        val how = card()
        how.heading("Nasıl çalışır")
        how.body("Sesle söyle: \"Yurtiçi'de şu kargoyu takip et: 1234567\". Bulutta bir tarayıcı siteye girer, adımların ekran görüntüsünü saklar ve sonucu seni arayıp söyler.\n\n" +
            "• Giriş, şifre, form gönderme, iptal ve ödeme yok; Jarvis şifre ya da oturum bilgisi almaz.\n" +
            "• Geri dönüşsüz bir tık gerekirse iş durur, ekran görüntüsünü saate yollar ve sana sorar; sen \"evet\" demedikçe tıklamaz.\n" +
            "• Bazı siteler (özellikle yurt dışı sunucuları ya da otomatik tarayıcıları engelleyenler) iş yapılamadı diyebilir; doğrulama kutusu çıkarsa Jarvis aşmaya çalışmaz.")

        if (jobs.isEmpty()) empty("Henüz web işi yok.")
        jobs.take(30).forEach { j ->
            val status = when (j.optString("status")) {
                "question" -> if (j.optBoolean("expired")) "soru süresi doldu" else if (j.optBoolean("answered")) "cevaplandı, devam ediyor" else "sana soru soruyor"
                "report", "ready", "nochange" -> "bitti"
                "running" -> "çalışıyor"
                else -> j.optString("status").ifBlank { "çalışıyor" }
            }
            val c = card(stroke = if (j.optString("status") == "question" && !j.optBoolean("expired") && !j.optBoolean("answered")) Palette.WARN else null)
            c.meta("$status  ·  ${j.optString("created_at").take(16).replace('T', ' ')}")
            c.heading(j.optString("title"))
            val text = if (j.optString("status") == "question") "Soru: " + j.optString("question") else j.optString("summary")
            if (text.isNotBlank()) c.body(text, 8)
            val acts = ArrayList<Pair<String, () -> Unit>>()
            if (j.optString("screenshot").isNotBlank()) {
                acts += "Ekran görüntüsü → saat" to {
                    toast("Ekran görüntüsü gönderiliyor...")
                    thread(name = "web-shot") { if (!WebJobs.sendShotToWatch(this, j)) runOnUiThread { toast("Gönderilemedi (saat bağlı mı?)") } }
                }
            }
            acts += "Listeden sil" to {
                confirm("Kayıt silinsin mi?", "Yalnızca telefondaki liste temizlenir.", "Sil") {
                    IdeaInbox.updatePr(j.optString("id")) { it.put("web_hidden", true) }; rerender()
                }
            }
            actions(c, *acts.toTypedArray())
        }
    }
}
