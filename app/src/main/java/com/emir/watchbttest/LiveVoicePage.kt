package com.emir.watchbttest

import android.text.InputType
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import com.emir.watchbttest.ui.Page
import com.emir.watchbttest.ui.Palette
import com.emir.watchbttest.usage.FeatureLog

/**
 * Canlı ses (deneme): ayar sayfası. Aç/kapa, ayrı API anahtarı, kurulum adımları ve eski döngüyle canlı ses
 * karşılaştırması (sen sustun → Jarvis'in ilk sesi, araya girme). Varsayılan KAPALI; kapalıyken görüşme her zamanki gibi.
 */
class LiveVoicePage : Page() {

    override val pageTitle = "Canlı ses (deneme)"

    override fun onReady() {
        FeatureLog.init(this)
    }

    override fun onResume() {
        super.onResume()
        rerender()
    }

    override fun render() {
        val on = Config.Live.enabled(this)
        val key = Config.Live.apiKey(this)
        setSubtitle(
            when {
                on && key.isNotBlank() -> "Açık · sonraki görüşme canlı sesle"
                on -> "Açık ama anahtar yok · görüşme eski sesle"
                else -> "Kapalı · görüşme eski sesle"
            }
        )

        val head = card()
        head.heading("Jarvis'in hızlı ağzı")
        head.body(
            "Açıkken telefon görüşmesinde sesini doğrudan duyup konuşan canlı bir model araya girilebilir şekilde anında cevap verir " +
                "(selam, onay, \"bir saniye bakıyorum\"). İş isteklerini tek bir aktarma aracıyla bugünkü Jarvis'e (Claude ve araçlar) verir " +
                "ve cevabı kendi sesiyle söyler. Basit komutlar (saat, hava, müziği durdur…) yine anında karşılanır. " +
                "Uzun işlerde \"Başladım, bitince haber veririm\" der ve kapanır; iş bitince telefon seni arar."
        )
        head.meta("Gizlilik: açıkken görüşme sesin ayrıca canlı ses sağlayıcısına (Google) gider. Kapalıyken gitmez.", Palette.WARN)
        actions(head,
            (if (on) "Kapat" else "Aç") to { toggle(!on) },
            (if (key.isBlank()) "Anahtar gir" else "Anahtarı değiştir") to { askKey() })
        if (key.isNotBlank()) {
            head.meta("Anahtar kayıtlı: …${key.takeLast(4)} (yalnızca bu telefonda saklanır)")
        }

        section("Kurulum", "Elle yapılacaklar")
        val steps = card()
        steps.body(
            "1) Canlı ses sağlayıcısından (Google AI Studio) ayrı bir API anahtarı al. Claude anahtarından farklıdır.\n" +
                "2) Yukarıdan \"Anahtar gir\" ile yapıştır; \"Aç\"a bas.\n" +
                "3) Telefondan \"Claude'u ara\" ile konuş. Saatten arama ilk sürümde denenmedi; önce telefonda dene.\n" +
                "4) Kulaklık ya da saat hoparlörü yoksa telefon hoparlöründe kendi sesini araya girme sanabilir; sorun olursa kulaklıkla dene.\n" +
                "Xiaomi/HyperOS: Jarvis için pil kısıtlamasını \"Kısıtlama yok\" yap ve mikrofon iznini ver; yoksa görüşme arka planda kesilir."
        )

        section("Karşılaştırma", "Son 7 gün · yalnızca süre ve sayı tutulur, konuşma içeriği tutulmaz")
        val cmp = card()
        cmp.heading("Sen sustun → Jarvis'in ilk sesi")
        cmp.body(
            "Eski döngü: " + firstSound(FeatureLog.ENGINE_CLASSIC) + "\n" +
                "Canlı ses: " + firstSound(FeatureLog.ENGINE_LIVE)
        )
        val tries = FeatureLog.metricTotal(FeatureLog.M_BARGE_TRY, FeatureLog.ENGINE_LIVE)
        val oks = FeatureLog.metricTotal(FeatureLog.M_BARGE_OK, FeatureLog.ENGINE_LIVE)
        cmp.meta("Araya girme (canlı ses): $tries deneme · $oks kabul edildi")
        cmp.meta("Eski döngüde Jarvis konuşurken mikrofon kapalı olduğu için araya girilemez.")
        if (FeatureLog.metricCount() > 0) {
            actions(cmp, "Ölçümleri sil" to {
                confirm("Ölçümleri sil", "Süre ve araya girme kayıtları silinsin mi?", "Sil") {
                    FeatureLog.clearMetrics()
                    rerender()
                }
            })
        }

        if (key.isNotBlank()) {
            section("Saklananlar")
            val data = card()
            data.body("Canlı ses anahtarı bu telefonda saklı. Görüşme metni ayrıca saklanmaz; hafıza özeti her zamanki gibi çıkar.")
            actions(data, "Anahtarı sil" to {
                confirm("Anahtarı sil", "Canlı ses anahtarı silinsin mi? Canlı ses çalışmaz olur.", "Sil") {
                    Config.Live.setApiKey(this, "")
                    rerender()
                }
            })
        }
    }

    private fun firstSound(engine: String): String {
        val s = FeatureLog.metricSummary(FeatureLog.M_FIRST_SOUND, engine) ?: return "henüz ölçüm yok"
        return "ortanca %.1f sn · en uzun %.1f sn · %d ölçüm".format(s.median / 1000.0, s.max / 1000.0, s.count)
    }

    private fun toggle(on: Boolean) {
        Config.Live.setEnabled(this, on)
        if (on && Config.Live.apiKey(this).isBlank()) {
            toast("Önce anahtar gir")
            askKey()
        }
        rerender()
    }

    private fun askKey() {
        val input = EditText(this).apply {
            hint = "Canlı ses API anahtarı"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle("Canlı ses anahtarı")
            .setView(input)
            .setPositiveButton("Kaydet") { _, _ ->
                Config.Live.setApiKey(this, input.text.toString())
                rerender()
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }
}
