package com.emir.watchbttest.events

import android.content.Intent
import com.emir.watchbttest.AssistantService
import com.emir.watchbttest.Config
import com.emir.watchbttest.KeysPage
import com.emir.watchbttest.usage.FeatureLog
import com.emir.watchbttest.ui.Page
import com.emir.watchbttest.ui.Palette

/**
 * Olay kapısı sayfası: bağlantı durumu, kurulum adımları, kurallar (silinebilir), son olaylar (silinebilir) ve
 * kaynak başına arama sayısı. Olay metni dış veridir; burada yalnızca düz metin olarak gösterilir.
 */
class EventsActivity : Page() {

    override val pageTitle = "Olay kapısı"

    override fun onResume() {
        super.onResume()
        if (Config.Events.configured()) EventGate.start(this)
        rerender()
    }

    override fun render() {
        FeatureLog.init(this)
        val store = EventStore.get(this)
        val rules = EventRules.get(this)
        val ok = Config.Events.configured()
        setSubtitle("Servisler anında haber verir · Jarvis ayıklar")

        val top = card(stroke = if (ok) null else Palette.ACCENT)
        top.heading(if (ok) "Kapı açık: ${EventGate.status()}" else "Kapı kapalı")
        top.body(
            "Staj radarı, laptop-runner ya da APK derlemesi kısa bir olay yollar; Jarvis kurallarına göre seni arar, " +
                "saate bildirim gönderir ya da sessizce 'ne kaçırdım' özetine yazar. İmzası doğrulanmayan hiçbir olay işlenmez."
        )
        if (ok) {
            top.meta("Sunucu: ${Config.Events.SERVER} · reddedilen ileti: ${EventGate.rejected}")
            actions(top, "Şimdi bağlan" to { AssistantService.start(this); EventGate.start(this); toast("Bağlanılıyor"); main.postDelayed({ rerender() }, 1500) })
        } else {
            top.body(
                "Kurulum (bir kez):\n1) Tahmin edilemez uzun bir konu adı ve rastgele bir gizli anahtar üret.\n" +
                    "2) İkisini (ve kendi sunucun varsa adresini) Anahtarlar sayfasına gir.\n" +
                    "3) Gönderen servise aynılarını ver. Gönderen tarafın örneği: docs/olay-kapisi/README.md."
            ).setTextColor(Palette.SOFT)
            actions(top, "Anahtarları gir" to { startActivity(Intent(this, KeysPage::class.java)) })
        }

        val calls = FeatureLog.eventCallsToday()
        stats(
            Triple("Bugün arama", "$calls / ${Config.Events.MAX_CALLS_PER_DAY}", "günlük sınır"),
            Triple("Ayıklama", "${com.emir.watchbttest.Usage.eventTriagesToday()} / ${Config.Events.MAX_TRIAGE_PER_DAY}", "küçük model")
        )
        val perSource = FeatureLog.eventCallCounts(7)
        if (perSource.isNotEmpty()) top.meta("Son 7 gün arama: " + perSource.entries.joinToString { "${it.key} ${it.value}" })

        section("Kurallarım", "Sesle ekle: \"staj olaylarında 8 altını sessize al\"")
        val mine = rules.all()
        if (mine.isEmpty()) empty("Kuralın yok; kuralı olmayan olaya küçük model karar verir.")
        mine.forEachIndexed { i, r ->
            val c = card()
            c.heading(r.describe())
            actions(c, "Sil" to { confirm("Kural silinsin mi?", r.describe(), "Sil") { rules.removeAt(i); rerender() } })
        }
        val b = card()
        b.meta("Hazır kurallar: " + EventTriage.BUILT_IN.joinToString { "${it.type} → ${it.decision.label}" })

        val items = store.recent(168)
        section("Son olaylar", "${items.size} olay · 7 gün telefonda kalır")
        if (items.isEmpty()) empty("Henüz olay gelmedi.")
        items.take(50).forEach { i ->
            val c = card()
            c.meta("${i.event.source} / ${i.event.type}  ·  ${date(i.handledAt)}  ·  ${i.decision.label} (${i.by})")
            if (i.event.text.isNotBlank()) c.body(i.event.text, maxLines = 4)
            if (i.note.isNotBlank()) c.meta(i.note)
        }
        if (items.isNotEmpty()) {
            actions(card(), "Tüm olayları sil" to { confirm("Olaylar silinsin mi?", "Olay geçmişi telefondan silinir.", "Sil") { store.clear(); rerender() } })
        }
    }
}
