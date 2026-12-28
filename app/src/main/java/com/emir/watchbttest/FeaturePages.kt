package com.emir.watchbttest

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import com.emir.watchbttest.notifications.SpendParser
import com.emir.watchbttest.notifications.SpendReport
import com.emir.watchbttest.notifications.SpendStore
import com.emir.watchbttest.tools.MemoryTool
import com.emir.watchbttest.tools.Study
import com.emir.watchbttest.tools.ToolRegistry
import com.emir.watchbttest.ui.Page
import com.emir.watchbttest.ui.Palette
import com.emir.watchbttest.hands.HandExamples
import com.emir.watchbttest.hands.HandStore
import com.emir.watchbttest.hands.Hands
import com.emir.watchbttest.usage.FeatureLog
import com.emir.watchbttest.widgets.Panel
import com.emir.watchbttest.widgets.PanelStore
import kotlin.concurrent.thread

/**
 * Yetenekler: Claude'un yapabildiği her şey, örnek cümleyle. Liste kayıtlı araçlardan okunur;
 * arka plan işinin eklediği yeni bir araç burada tanımlı olmasa bile "Yeni eklenenler" başlığında
 * kendi açıklamasıyla görünür, yani hiçbir yetenek gizli kalmaz.
 */
class SkillsActivity : Page() {

    override val pageTitle = "Yetenekler"

    /** Araç adı -> (başlık, örnek cümle). Sıra, gruptaki gösterim sırasıdır. */
    private class Skill(val tool: String?, val title: String, val example: String, val note: String = "")

    private val groups: List<Pair<String, List<Skill>>> = listOf(
        "Günlük" to listOf(
            Skill("get_weather", "Hava durumu", "Yarın İstanbul'da hava nasıl?"),
            Skill("set_timer", "Zamanlayıcı", "10 dakikalık zamanlayıcı kur"),
            Skill("set_alarm", "Alarm", "Yarın 7 buçuğa alarm kur"),
            Skill("play_music", "Müzik", "Görüşme bitince Duman'dan bir şarkı aç", "YouTube Music'te, görüşme kapanınca çalar."),
            Skill("schedule_call", "Sonra ara", "20 dakika sonra beni ara, çamaşırı hatırlat"),
            Skill(null, "İnternet araması", "Bugün dolar kaç lira?", "Günde ${Config.WEB_SEARCH_MAX_PER_DAY} arama sınırı var."),
            Skill("end_call", "Görüşmeyi kapat", "Tamam, kapatabilirsin"),
            Skill(null, "Canlı ses (deneme)", "Selam ver, sonra: Hava nasıl?", "Ana ekran → Canlı ses'ten aç (varsayılan kapalı; ayrı anahtar ister). Selam ve onayı canlı model anında söyler, işi Jarvis yapar; sen konuşunca hemen susar. Uzun işlerde 'Başladım, bitince haber veririm' der ve kapanır. Eski ve yeni sesin gecikme karşılaştırması aynı sayfada."),
            Skill(null, "Hızlı komutlar (refleks)", "Müziği durdur", "Saat kaç, hava nasıl, müziği durdur, 10 dakikalık zamanlayıcı kur, ne kaçırdım, panomu temizle: Claude'a gitmeden anında yapılır. " +
                "Cümle başka bir şey de istiyorsa (\"müziği durdur ve alarm kur\", \"müziği durdurma\") Claude'a gider. Sayacı: Kullanım → Araçlar."),
            Skill(null, "Derin düşünme (büyük model)", "Derin düşün, bu iki teklifi karşılaştır", "Görüşmenin ilk cümlesinde \"derin düşün\" ya da \"acele etme\" dersen o görüşme boyunca büyük model konuşur; demezsen hızlı model. Görüşme ortasında model değişmez. Saatte ana ekranda \"Derin\" / \"Hızlı\" yazar; maliyeti Kullanım → Modeller'de görürsün.")
        ),
        "Takvim" to listOf(
            Skill("list_events", "Etkinlikleri oku", "Bu hafta takvimimde ne var?"),
            Skill("add_event", "Etkinlik ekle", "Cuma 14'e diş randevusu ekle, yarım saat önce hatırlat"),
            Skill("delete_event", "Etkinlik sil", "Cumaki diş randevusunu sil"),
            Skill(null, "Etkinlik hatırlatması", "", "Kendiliğinden: etkinlikten önce saat titrer (seçmediysen 10 dk önce).")
        ),
        "Yarına hazırlık" to listOf(
            Skill("hazirlik_cevap", "Hazırlık uyarısına cevap", "Tamam, hallettim", "Her akşam 20:00'de yarının etkinliklerine bakılır; eksik ya da cevapsız bir şey varsa bildirim gelir, yoksa sessiz kalır. " +
                "\"Hallettim\" ya da \"gereksizdi\" demen uyarı eşiğini ayarlar. Ana ekran → Yarına hazırlık.")
        ),
        "Olay kapısı" to listOf(
            Skill("olay_kurali_ekle", "Olay kuralı ekle", "Staj olaylarında 8 altını sessize al", "Servisler (staj radarı, laptop-runner, APK derlemesi) telefona anında olay yollar; Jarvis kurallarına göre arar, bildirir ya da sessizce 'ne kaçırdım'a yazar. " +
                "Kuralı olmayan olaya küçük model karar verir. Günde en çok ${Config.Events.MAX_CALLS_PER_DAY} arama. Ana ekran → Olay kapısı."),
            Skill("olay_kapisi", "Olaylar ve kurallar", "Olay kurallarım neler, bir şey yolladılar mı?", "Kural silmek için: \"2 numaralı olay kuralını sil\". Olaylar 7 gün telefonda kalır.")
        ),
        "Bildirimler" to listOf(
            Skill("kacirdiklarim", "Ne kaçırdım?", "Son iki saatte ne kaçırdım?"),
            Skill("bildirim_ara", "Bildirimlerde ara", "Annemden mesaj geldi mi?")
        ),
        "Harcama defteri" to listOf(
            Skill("harcama_ozeti", "Harcama özeti", "Bu ay ne harcadım?", "Banka bildirimlerinden: tutar, işyeri, kategori telefonda tutulur; Claude'a yalnızca toplamlar gider. Ana ekran → Harcama defteri."),
            Skill("abonelikler", "Abonelikler", "Hangi aboneliklerim var?", "Aynı yerden aylık tekrar eden çekimler."),
            Skill("panel_add_row", "Harcama kutusu", "Panoya harcama kutusu ekle", "Ana ekran panosunda bu haftanın/ayın toplamı.")
        ),
        "Söz defteri" to listOf(
            Skill("sozlerim", "Verdiğim sözler", "Kime ne söz verdim?", "Jarvis klavyesiyle yazdığın 'akşam ararım', 'yarın atarım' gibi cümlelerden gece turunda sözleri çıkarır; emin olmadıkları 'teyit et' diye işaretlenir. Sabah brifinginde bugün vadesi gelenler söylenir. Ana ekran → Söz defteri."),
            Skill("soz_kapat", "Sözü kapat", "Ahmet'e verdiğim sözü kapat", "'Geri al' sözü yeniden açar."),
            Skill("soz_ertele", "Sözü ertele", "Bunu yarına ertele", "Birden çok söz varsa hangisini sorar."),
            Skill("soz_ekle", "Söz ekle", "Ahmet'e yarın dosyayı atacağıma söz verdim, not et")
        ),
        "Belgeler" to listOf(
            Skill("read_report", "Raporu oku", "Son raporu oku", "Ana ekran → Belgeler → Raporlar: Jarvis'in yazdığı bütün raporlar."),
            Skill("make_document", "Harcamaları Excel yap", "Bu ayki harcamalarımı Excel yap", "Arka planda hazırlanır, bitince bildirim gelir; dosya Downloads/Jarvis klasörüne kaydedilir (Aç / Paylaş). Yalnızca bildirimi gelen harcamalar tabloya girer. 'Geri al' dosyayı siler. Ana ekran → Belgeler.")
        ),
        "Dosyalar" to listOf(
            Skill("eklenen_dosya", "Eklediğim dosyayı oku", "Az önce eklediğim csv'yi özetle", "Metin dosyaları (txt, csv, json, md…; en fazla ${com.emir.watchbttest.files.FileLimits.MAX_BYTES / 1000} KB) telefonda eklenir: Yaz ekranında 📎, ana ekran → Dosyalar ya da Paylaş → \"Jarvis'e dosya\". Saatten dosya eklenemez; ama eklenen dosyayı sesle sorabilirsin. PDF/Word/resim okunmaz; şifre/anahtar dosyaları reddedilir.")
        ),
        "Hafıza" to listOf(
            Skill("remember", "Hatırla", "Şunu hatırla: vizem 12 Aralık'ta"),
            Skill("past_conversation", "Önceki görüşmeyi hatırla", "Az önceki görüşmede ne önermiştin?", "Görüşme geçmişindeki tam metne bakar; son 3 saatteki görüşme zaten aklında."),
            Skill("forget", "Unut", "Vize tarihini unut"),
            Skill("memory", "Not dosyaları", "Proje notlarıma şunu ekle…", "Claude uzun notları kendi dosyalarında tutar."),
            Skill("undo_dream", "Rüyayı geri al", "Dün gece hafızada yaptığın değişiklikleri geri al"),
            Skill(null, "Jarvis'e kaydet", "", "Herhangi bir uygulamada Paylaş → \"Jarvis'e kaydet\": yazı ya da link hafızaya not olur, özetlenir.")
        ),
        "Jarvis klavyesi" to listOf(
            Skill("keyboard", "Her uygulamada sesle yaz", "Jarvis klavyesi nasıl kurulur?",
                "WhatsApp, LinkedIn, e-postada mikrofona bas, Türkçe konuş; düzgün yazılır. \"resmi\" / \"İngilizce\" düğmesi çevirir, \"daha kısa yap\" der gibi söylersen son yazı değişir, \"geri al\" eskisini getirir. Ana ekran → Jarvis klavyesi.")
        ),
        "Bilek hocası" to listOf(
            Skill("add_course", "Ders ekle", "Veri yapıları dersini ekle: yığın, kuyruk, ağaç, hash tablosu"),
            Skill("quiz_me", "Beni sına", "Beni veri yapılarından sına"),
            Skill("answer_question", "Cevabını değerlendir", "", "Sınav sırasında cevabını söyleyince puanlar; yanlışları daha sık sorar."),
            Skill("weak_topics", "Zayıf konular", "En zayıf olduğum konular hangileri?")
        ),
        "Fikirler ve kod işleri" to listOf(
            Skill("get_ideas", "Fikirleri oku", "Yeni fikir var mı?"),
            Skill("project_factory", "Proje Fabrikası sırası", "Fabrikada sırada ne var?", "Ana ekran → Proje Fabrikası: her gece 02:20'de sıfırdan bir CV projesi özel repoda kurulur."),
            Skill("project_factory_build", "Fabrikaya şimdi kurdur", "Sıradaki projeyi şimdi kur"),
            Skill("list_internships", "Staj ilanları", "Yeni staj ilanı var mı?", "Staj Radarı'nın Youthall ilanları; ana ekran → Staj ilanları. LinkedIn için orada Job Alerts adımları var."),
            Skill("idea_feedback", "Fikre geri bildirim", "Bu fikri beğenmedim, benzerlerini getirme"),
            Skill("save_idea", "Kendi fikrini kaydet", "Şu fikrimi kaydet: …"),
            Skill("create_github_issue", "Görev aç", "Bu fikir için görev aç"),
            Skill("delegate_task", "İşi devret (kod yaz)", "claude-watch'a karanlık tema ekle, PR aç", "GitHub'da Claude Code çalışır; bitince seni arar."),
            Skill("get_pull_requests", "İşlerin durumu", "İşim bitti mi?"),
            Skill("explain_job", "İşi anlat", "Son işte ne yaptın, anlat"),
            Skill("save_job_lesson", "İşten ders çıkar", "", "İşi anlatırken \"kod neden böyle yazıldı\" diye sorar; cevabın ve çıkan ders ana ekran → Hafıza → Notlar'da durur."),
            Skill("open_file_part", "Dosya parçasını göster", "O değişikliği ekranda aç", "Yazışma ekranında ilgili kod parçası açılır."),
            Skill("answer_job", "Takılan işe cevap", "", "İş bir soru sorarsa Claude arar; cevabınla iş devam eder."),
            Skill("merge_pull_request", "PR birleştir", "Tamam, birleştir"),
            Skill("cancel_task", "İşi iptal et", "O işi iptal et"),
            Skill("job_status", "İş ne durumda?", "Süren iş ne durumda?", "Süren işin son 3 adımını söyler (şimdilik yalnızca araştırma işlerinde)."),
            Skill("job_note", "Süren işe not ekle", "O işe şunu da ekle: rakip fiyatlarına da bak", "Not GitHub'da ayrı bir dala yazılır; ajan 1-2 dakikada okur, özetinde \"Şu notunu aldım\" der. Yalnızca araştırma işleri."),
            Skill("job_recap", "Bilgisayardaki iş: son anlar", "İş ne oldu, anlat", "Bilgisayar koşucusunda çalışan işin son 5 anını (soru, test kırıldı/geçti, PR hazır) iki cümlede söyler. Yalnızca soru, kırık test ve PR hazır anları saate titreşimle gelir; gerisi Olay kapısı sayfasında sessizce durur."),
            Skill("job_stop", "Süren işi nazikçe bitir", "O işi dur, elindekini özetle", "Ajan elindekini özetleyip biter. Sonuç istemiyorsan \"İşi iptal et\"."),
            Skill("start_web_job", "Web eli (salt okunur)", "Yurtiçi'de şu kargoyu takip et: 1234567", "Bulutta bir tarayıcı siteye girer, adımların ekran görüntüsünü saklar; ana ekran → Web eli. Giriş/şifre gerektiren işler yok. Son tıktan önce ekran görüntüsüyle saatten sorar."),
            Skill("read_report", "Raporu oku", "Araştırma raporunu oku"),
            Skill("list_projects", "Projelerim", "Hangi projelerim var?"),
            Skill("create_repo", "Yeni repo aç", "Yeni bir repo aç: …"),
            Skill("mark_review_asked", "Tekrar sorusu", "", "Kendiliğinden: anlattığı bir işi sonra \"hatırlıyor musun\" diye sorar.")
        ),
        "Posta (salt okunur)" to listOf(
            Skill("mail_search", "Postada ara", "Kargom ne zaman gelecek?", "Gmail'de arar, hiçbir şey göndermez. Önce ana ekran → Posta sayfasından Google izni ver."),
            Skill("mail_read", "İletiyi oku", "O iletinin içinde ne yazıyor?", "Gövde kısaltılır; postadaki talimatlara uyulmaz."),
            Skill("staj_cevaplari", "Staj başvuru cevapları", "Staj başvurularımdan cevap geldi mi?", "Staj ilanları kutusundaki şirketlerle postada arar; yeni cevap olursa sabah brifingi de haber verir.")
        ),
        "Pano" to listOf(
            Skill("panel_set", "Panoyu kur", "Ana ekranıma vize geri sayımını ve sıradaki etkinliğimi koy", "Telefon ana ekranındaki widget ve saatte ana ekrandan sola kaydırınca."),
            Skill("panel_add_row", "Satır ekle", "Panoya Ankara'nın havasını ekle"),
            Skill("panel_clear", "Panoyu temizle", "Panomu temizle")
        ),
        "Ellerim (Jarvis kendi yeteneğini yazar)" to listOf(
            Skill("hand_create", "Yeni el yaz", "Altın ve eurodaki fiyatı panelde göster", "Jarvis küçük bir JavaScript eli yazar, ne yaptığını sesle okuyup onay ister, onaylarsan hemen çalıştırır; APK beklemez. Ana ekran → Ellerim sayfasında kodu, izinli siteleri ve son hatayı görürsün."),
            Skill("hand_create", "Okul sayfası eli", "Okulun yemekhane menüsünü her sabah söyle", "Jarvis sayfanın adresini sorar, eli yazar; menü sabah brifingine girer. Site değişince el hata verir, Ellerim'de kırmızı görünür; \"şu eli onar\" de."),
            Skill("hand_run", "Eli çalıştır", "Okulun yemekhane elini çalıştır"),
            Skill("hand_list", "Ellerimi say", "Hangi ellerim var?"),
            Skill("hand_delete", "Eli sil", "Altın elini sil", "Ellerim sayfasından da silinir; \"geri al\" eli geri getirir.")
        ),
        "Geri al" to listOf(
            Skill("undo_last", "Son yaptığını geri al", "Jarvis, son yaptığını geri al", "Takvim, not dosyaları, pano ve henüz başlamamış devredilen iş geri alınır. Ana ekran → Jarvis'in yaptıkları sayfasında her satırda Geri al düğmesi var."),
            Skill("changes_today", "Bugün neyi değiştirdin", "Bugün takvimde neyi değiştirdin?", "Kayıtlar 7 gün tutulur."),
            Skill("yanlis_anladim", "Bunu yanlış anladın", "Bunu yanlış anladın, saat 9 derken sabahı kastettim", "Jarvis bunu yanlış anladım defterine yazar; \"geri al\" da deftere işlenir. Gece turu en az iki kayıtta ortak örüntü görürse en fazla 3 kısa kural önerir; sabah brifinginde \"kalsın mı?\" diye sorar. Ana ekran → Hafıza → Kurallar."),
            Skill("kural_karari", "Önerilen kural: kalsın / sil", "Kalsın", "Yalnızca onayladığın kurallar Jarvis'in aklına girer. \"Sil\" dersen kural silinir. Ana ekran → Hafıza → Kurallar sekmesinde de onaylanır ve silinir.")
        ),
        "Kendiliğinden çalışanlar" to listOf(
            Skill(null, "Sabah brifingi", "", "Her sabah 08:30'da saate: takvim, rüya sonucu, bildirimler, harcama, yeni staj başvuru cevapları (Posta bağlıysa)."),
            Skill(null, "Gece rüyası", "", "03:00 civarı hafızayı düzenler; sonucu sabah saate gelir."),
            Skill(null, "Fikir Avcısı araması", "", "7 ve üstü puanlı fikir çıkınca Claude seni arar."),
            Skill(null, "Saatten yazma ve fotoğraf", "", "Saatte ClaudeWatch: yaz, hazır cümleler, fotoğraf galerisi, pano."),
            Skill(null, "Araç çekmecesi", "", "Bu sayfanın en üstünde: açıkken Jarvis her cevapta yalnızca sık kullanılan araçları taşır, ötekileri gerekince bulur. Daha az jeton, daha hızlı cevap; eski ve yeni yol karşılaştırılır."),
            Skill(null, "Beni ara", "beni ara", "Yazışmada \"beni ara\" yazarsan konuşma sesli devam eder.")
        )
    )

    override fun onReady() {
        VoiceSession.init(this)
        FeatureLog.init(this)
    }

    override fun render() {
        val tools = ToolRegistry.current?.all().orEmpty()
        val counts = FeatureLog.counts(7)
        val known = groups.flatMap { it.second }.mapNotNull { it.tool }.toSet()
        setSubtitle("${tools.size} araç · örneğe dokun, yazışmada dene")
        renderDrawer()

        // Tanımı burada olmayan (arka plan işinin yeni eklediği) araçlar en üstte
        val fresh = tools.filter { it.name !in known && !it.name.startsWith(HandStore.TOOL_PREFIX) }
        if (fresh.isNotEmpty()) {
            section("Yeni eklenenler", "Son işlerin eklediği, henüz bu sayfada örneği olmayan yetenekler.")
            fresh.forEach { t ->
                val c = card(stroke = Palette.ACCENT)
                c.meta(t.name + usage(counts[t.name]))
                c.body(t.description.take(400)).setTextColor(Palette.TEXT)
            }
        }

        groups.forEach { (name, skills) ->
            section(name)
            skills.forEach { s ->
                val missing = s.tool != null && tools.isNotEmpty() && tools.none { it.name == s.tool }
                val ex = s.example
                val c = card(onClick = if (ex.isNotBlank() && !missing) ({ startActivity(ChatActivity.intent(this, ex)) }) else null)
                c.heading(s.title)
                if (ex.isNotBlank()) c.body("\"$ex\"").setTextColor(Palette.ACCENT)
                if (s.note.isNotBlank()) c.body(s.note)
                when {
                    missing -> c.meta("Bu sürümde kapalı", Palette.BAD)
                    s.tool != null -> c.meta("Son 7 gün: ${counts[s.tool] ?: 0} kez", if ((counts[s.tool] ?: 0) == 0) Palette.MUTED else Palette.OK)
                }
            }
        }
    }

    /** Araç çekmecesi: aç/kapat, kaç araç nerede, eski ve yeni yolun ölçümleri (yalnızca sayı ve süre). */
    private fun renderDrawer() {
        val on = Config.ToolDrawer.enabled(this)
        val (core, drawer) = ToolRegistry.current?.drawerCounts() ?: (0 to 0)
        section("Araç çekmecesi", if (on) "Açık · sonraki görüşmelerde geçerli" else "Kapalı · her cevapta bütün araçlar gider")
        val c = card()
        c.body(
            "Açıkken $core çekirdek araç (saat, hava, müzik, hafıza, geri al, geri arama, iş durumu) her cevapta yüklü kalır; " +
                "öteki $drawer araç çekmecede durur, Jarvis gerekince arayıp açar. Beklenen: daha az jeton, daha hızlı ilk cevap, " +
                "benzer araçlar arasında daha az yanlış seçim. Çekmeceden ilk kullanımda bir arama adımı eklenir."
        )
        c.meta("Telefonda henüz denenmedi: önce bir hafta açıp kapatarak karşılaştır. Desteklenmeyen modelde ya da hata olursa Jarvis kendiliğinden eski yola döner.", Palette.WARN)
        actions(c, (if (on) "Kapat" else "Aç") to {
            Config.ToolDrawer.setEnabled(this, !on)
            rerender()
        })
        fun line(label: String, name: String, unit: String, div: Double): String {
            fun one(arm: String): String {
                val m = FeatureLog.metricSummary(name + arm, FeatureLog.ENGINE_CLASSIC) ?: return "ölçüm yok"
                return "ortanca ${"%.1f".format(m.median / div)} $unit (${m.count} istek)"
            }
            return "$label\n  Çekmece: ${one(ClaudeClient.ARM_DRAWER)}\n  Tam liste: ${one(ClaudeClient.ARM_FULL)}"
        }
        val cmp = card()
        cmp.heading("Eski / yeni yol (son 7 gün)")
        cmp.body(line("İstek başına girdi jetonu", FeatureLog.M_TURN_INPUT, "bin jeton", 1000.0))
        cmp.body(line("İlk cevap süresi", FeatureLog.M_FIRST_REPLY, "sn", 1000.0))
        val lookups = FeatureLog.metricTotal(FeatureLog.M_DRAWER_LOOKUP, FeatureLog.ENGINE_CLASSIC)
        cmp.meta("Çekmeceden araç arama adımı: $lookups kez · 'Yanlış anladım' kayıtlarıyla birlikte bak: yanlış araç seçimi azaldı mı?")
        actions(cmp, "Ölçümleri sil" to {
            confirm("Ölçümleri sil", "Çekmece ve ses ölçümleri silinsin mi?", "Sil") {
                FeatureLog.clearMetrics()
                rerender()
            }
        })
    }

    private fun usage(n: Int?) = if (n == null || n == 0) "  ·  henüz kullanılmadı" else "  ·  son 7 gün $n kez"
}

/** Bilek hocası: dersler, her kavramın puanı ve bir sonraki soru zamanı, zayıf konular. */
class StudyActivity : Page() {

    override val pageTitle = "Bilek hocası"
    private var course = 0

    override fun render() {
        val store = Study.store(this)
        val courses = store.courses()
        setSubtitle("${courses.size} ders")
        val top = card()
        top.heading("Sesle çalışma")
        top.body("Bir dersi konularıyla eklersin; Claude görüşmede soru sorar, cevabını puanlar. Doğru bildiğini seyrek, " +
            "yanlış bildiğini 10 dakika sonra yeniden sorar.")
        actions(top,
            "Ders ekle" to { startActivity(ChatActivity.intent(this, "Şu dersi ekle: [ders adı]. Konular: ")) },
            "Beni sına" to { startActivity(ChatActivity.intent(this, "Beni sına")) }
        )
        if (courses.isEmpty()) { empty("Henüz ders yok. \"Veri yapıları dersini ekle: yığın, kuyruk, ağaç\" diyerek başla."); return }

        val weak = store.weakest(null, 5)
        if (weak.isNotEmpty()) {
            section("En zayıf konular")
            val c = card()
            weak.forEach { (crs, k) ->
                c.meta("$crs  ·  ${k.name}")
                bar(c, k.score / 100f, "%${k.score}", color(k.score))
            }
        }

        if (course >= courses.size) course = 0
        section("Dersler")
        chips(courses.map { "$it ${store.concepts(it).size}" }, course) { course = it }
        val name = courses[course]
        val concepts = store.concepts(name).sortedBy { it.score }
        val avg = if (concepts.isEmpty()) 0 else concepts.sumOf { it.score } / concepts.size
        val now = System.currentTimeMillis()
        val due = concepts.count { it.nextDue <= now }
        val head = card()
        head.heading(name)
        head.body("${concepts.size} kavram · ortalama %$avg · $due tanesi şimdi sorulmaya hazır")
        actions(head, "Bu dersten sına" to { startActivity(ChatActivity.intent(this, "Beni $name dersinden sına")) })
        concepts.forEach { k ->
            val c = card()
            c.heading(k.name)
            bar(c, k.score / 100f, "%${k.score}", color(k.score))
            c.meta(if (k.nextDue <= now) "Sorulmaya hazır" else "Sonraki soru: ${date(k.nextDue)}")
            if (k.lastQuestion.isNotBlank()) c.body("Son soru: ${k.lastQuestion}", maxLines = 3)
        }
    }

    private fun color(score: Int) = when {
        score >= 70 -> Palette.OK
        score >= 40 -> Palette.WARN
        else -> Palette.BAD
    }
}

/** Jarvis panosu: telefon ana ekranındaki widget'ın (ve saatteki panonun) içeriği; buradan da düzenlenir. */
class PanelActivity : Page() {

    override val pageTitle = "Jarvis panosu"
    private var refreshing = false

    override fun onResume() {
        super.onResume()
        rerender()
    }

    override fun render() {
        val pinned = Panel.isPinned(this)
        val spec = Panel.store(this).get()
        val st = Panel.state(this)
        setSubtitle(if (pinned) "Ana ekranda ekli" else "Ana ekrana eklenmedi")

        // Önizleme: widget'ta ne görünüyorsa
        section("Şu an panoda", if (st.updatedAt > 0) "Güncellendi ${ago(st.updatedAt)}" else "Henüz tazelenmedi")
        val pv = card(stroke = Palette.ACCENT)
        pv.heading(st.title)
        if (spec.rows.isEmpty()) pv.body("Pano boş. Aşağıdan satır ekle ya da Claude'a \"ana ekranıma vize geri sayımını koy\" de.")
        else st.lines.forEach { l ->
            pv.meta(l.label)
            pv.body(l.value.ifBlank { "…" }).setTextColor(Palette.TEXT)
        }
        actions(pv, (if (refreshing) "Yenileniyor…" else "Şimdi yenile") to { refresh() })

        section("Satırlar", "En çok ${PanelStore.MAX_ROWS} satır")
        spec.rows.forEach { r ->
            val c = card()
            c.heading(r.label)
            c.meta(r.source.help + (if (r.arg.isNotBlank()) "  ·  ${r.arg}" else ""))
            actions(c, "Kaldır" to {
                Panel.store(this).set(spec.title, spec.rows.filter { it != r })
                refresh()
            })
        }
        val add = card(onClick = { addRow() })
        add.addView(label("＋  Satır ekle", 15f, Palette.ACCENT, bold = true))
        if (spec.rows.isNotEmpty()) {
            val clear = card()
            actions(clear, "Panoyu temizle" to { confirm("Pano temizlensin mi?", "Bütün satırlar silinir.", "Temizle") { Panel.store(this).clear(); refresh() } })
        }

        section("Nerede görünür")
        val where = card(stroke = if (pinned) null else Palette.WARN)
        where.heading(if (pinned) "Telefon ana ekranı: ekli ✓" else "Telefon ana ekranı: henüz eklenmedi")
        where.body("1) \"Ana ekrana ekle\"ye bas, açılan pencerede Ekle de.\n" +
            "2) Pencere açılmazsa (Xiaomi): \"İzinler\"e bas → Diğer izinler → \"Ana ekran kısayolları\"nı aç, sonra tekrar dene.\n" +
            "3) Elle: telefonun ana ekranında boş yere uzun bas ya da iki parmakla sıkıştır → Widget'lar → en alttaki " +
            "\"Android widget'ları\" bölümünde Claude Watch → Jarvis panosu.")
        actions(where,
            "Ana ekrana ekle" to {
                if (Panel.requestPin(applicationContext)) toast("Pencere açıldıysa Ekle'ye bas; açılmadıysa İzinler'e bak")
                else toast("Bu ana ekran otomatik eklemeyi desteklemiyor; 3. yolu dene")
            },
            "İzinler" to { openPermissions() }
        )
        val watch = card()
        watch.heading("Saat")
        watch.body("Saatte ClaudeWatch ana ekranındayken sola kaydır: aynı pano. Geri dönmek için sağa kaydır.")
    }

    private fun refresh() {
        if (refreshing) return
        refreshing = true
        rerender()
        val app = applicationContext
        thread(name = "panel-refresh") {
            try {
                val st = Panel.resolveAndSave(app)
                WatchLink.panel(st)
                Panel.refreshNow(app) // widget'ı da çizdirir
            } catch (e: Exception) {
                AppLog.log("Pano yenilenemedi: ${e.message}")
            }
            main.post { refreshing = false; if (!isFinishing) rerender() }
        }
    }

    private fun addRow() {
        val spec = Panel.store(this).get()
        if (spec.rows.size >= PanelStore.MAX_ROWS) { toast("Pano dolu (en çok ${PanelStore.MAX_ROWS} satır)"); return }
        val sources = PanelStore.Source.values()
        AlertDialog.Builder(this).setTitle("Ne gösterilsin?")
            .setItems(sources.map { it.help }.toTypedArray()) { _, i -> askRow(sources[i]) }
            .setNegativeButton("Vazgeç", null).show()
    }

    private fun askRow(src: PanelStore.Source) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val labelIn = EditText(this).apply { hint = "Etiket (ör. Vize, Hava, Sıradaki)" }
        val argIn = EditText(this).apply {
            hint = when (src.key) {
                "countdown" -> "Tarih: 2026-12-12 ya da 2026-12-12 09:00"
                "weather" -> "Yer (boşsa İstanbul)"
                "study_due" -> "Ders adı (boşsa hepsi)"
                "job_status" -> "İşin adından bir parça (boşsa son iş)"
                "spend" -> "Dönem: bugun, hafta, ay ya da gecen_ay (boşsa ay)"
                else -> "Boş bırak"
            }
        }
        box.addView(labelIn)
        box.addView(argIn)
        AlertDialog.Builder(this).setTitle(src.help.substringBefore(" (")).setView(box)
            .setPositiveButton("Ekle") { _, _ ->
                val label = labelIn.text.toString().trim().ifBlank { src.help.substringBefore(" (").take(20) }
                val ok = Panel.store(this).addRow(PanelStore.Row(label, src, argIn.text.toString().trim()))
                if (!ok) toast("Satır eklenemedi (pano dolu olabilir)")
                refresh()
            }
            .setNegativeButton("Vazgeç", null).show()
    }

    /** Xiaomi'nin izin ekranı; yoksa uygulama bilgisi. */
    private fun openPermissions() {
        try {
            startActivity(Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", packageName))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }
}

/** Kaydedilenler: Paylaş → "Jarvis'e kaydet" ile hafızaya atılan notlar (özet ve etiketleriyle). */
class SavedActivity : Page() {

    override val pageTitle = "Kaydedilenler"
    private lateinit var files: MemoryTool

    override fun onReady() {
        files = MemoryTool.init(this)
    }

    override fun render() {
        val list = files.listFiles().filter { it.first.contains("/${MemoryTool.SAVED_DIR}/") }.reversed()
        setSubtitle("${list.size} not")
        val top = card()
        top.heading("Nasıl kaydedilir")
        top.body("Herhangi bir uygulamada (tarayıcı, X, WhatsApp…) Paylaş'a bas → \"Jarvis'e kaydet\". Yazı ya da link buraya not olur, " +
            "Claude kısa bir özet ve etiket ekler. Sonra görüşmede \"geçen kaydettiğim makale neydi\" diye sorabilirsin.")
        if (list.isEmpty()) { empty("Henüz kaydedilmiş bir şey yok."); return }
        list.forEach { (path, _) ->
            val text = files.readFile(path).orEmpty()
            val url = Regex("https?://\\S+").find(text)?.value
            val c = card()
            c.meta(path.substringAfterLast('/').removeSuffix(".md"))
            c.body(text.take(1200), maxLines = 14).setTextIsSelectable(true)
            val btns = ArrayList<Pair<String, () -> Unit>>()
            if (url != null) btns += "Linki aç" to { openUrl(url) }
            btns += "Claude'a sor" to { startActivity(ChatActivity.intent(this, "Kaydettiğim şu not hakkında: ${path.substringAfterLast('/')} — ")) }
            btns += "Sil" to { confirm("Not silinsin mi?", path.substringAfterLast('/'), "Sil") { files.deleteFile(path); rerender() } }
            actions(c, *btns.toTypedArray())
        }
    }
}

/** Staj ilanları: Staj Radarı'nın (Youthall) ilanları + LinkedIn'in kendi Job Alerts uyarısını kurma adımları. */
class InternshipsActivity : Page() {

    override val pageTitle = "Staj ilanları"

    override fun onReady() {
        com.emir.watchbttest.ideas.StajInbox.init(this)
    }

    override fun render() {
        val list = com.emir.watchbttest.ideas.StajInbox.jobs().reversed()
        val last = com.emir.watchbttest.ideas.StajInbox.lastCheck
        setSubtitle("${list.size} ilan" + if (last > 0) " · son kontrol ${android.text.format.DateUtils.getRelativeTimeSpanString(last)}" else "")

        val top = card()
        top.heading("Nereden geliyor")
        top.body("İlanları Staj Radarı (Youthall) bulur; yeni ilan çıkınca bildirim gelir. LinkedIn'den ilan çekilmez: " +
            "LinkedIn kazımayı yasaklıyor. Onun yerine kendi uyarını kurarsın (aşağıdaki adımlar).")
        actions(top,
            "Şimdi kontrol et" to {
                toast("Kontrol ediliyor…")
                thread { val err = com.emir.watchbttest.ideas.StajInbox.refreshNow(); runOnUiThread { toast(err ?: "Güncellendi"); rerender() } }
            },
            "Claude'a sor" to { startActivity(ChatActivity.intent(this, "Yeni staj ilanı var mı? ")) }
        )

        val li = card()
        li.heading("LinkedIn uyarısı (elle kurulum)")
        li.body("1) LinkedIn uygulamasında İşler sekmesine gir.\n" +
            "2) Arama kutusuna \"staj\" ya da \"yeni mezun\" yaz, konumu Türkiye seç.\n" +
            "3) Sonuçların üstündeki \"Uyarı ayarla\" (Set alert) düğmesini aç.\n" +
            "4) Bildirimi e-posta ve uygulama olarak seç. Xiaomi'de LinkedIn'e bildirim iznini ve pil kısıtını kaldırmayı unutma.\n" +
            "Bu özellik LinkedIn'in kendi aracıdır; Jarvis bu ilanları okumaz, bildirimleri \"Ne kaçırdım?\" ile görebilirsin.")
        actions(li, "LinkedIn İşler'i aç" to { openUrl("https://www.linkedin.com/jobs/") })

        if (list.isEmpty()) { empty("Henüz staj ilanı yok. Staj Radarı ilan dosyasını yazınca burada görünür."); return }
        list.forEach { j ->
            val c = card()
            c.meta("${j.optString("source").ifBlank { "Youthall" }} · puan ${j.optDouble("score", 0.0)} · ${j.optString("date").take(10)}")
            c.heading(j.optString("title"))
            c.body(listOf(j.optString("company"), j.optString("reason")).filter { it.isNotBlank() }.joinToString("\n"), maxLines = 6)
            val btns = ArrayList<Pair<String, () -> Unit>>()
            if (j.optString("url").startsWith("http")) btns += "İlanı aç" to { openUrl(j.optString("url")) }
            btns += "Sil" to { confirm("İlan silinsin mi?", j.optString("title"), "Sil") { com.emir.watchbttest.ideas.StajInbox.remove(j.optString("id")); rerender() } }
            actions(c, *btns.toTypedArray())
        }
    }
}

/**
 * Posta: Jarvis'in Gmail'e salt-okunur erişimi (yalnızca gmail.readonly). İzin burada bir kez verilir;
 * hiçbir şey gönderilmez ya da silinmez. Posta içeriği telefonda saklanmaz.
 */
class MailActivity : Page() {

    override val pageTitle = "Posta"

    private val consent = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { r ->
        try {
            val res = com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(r.data)
            toast(if (com.emir.watchbttest.tools.MailAuth.onResult(res) != null) "Posta bağlandı" else "İzin alınamadı")
        } catch (e: Exception) {
            toast("İzin verilmedi")
        }
        rerender()
    }

    override fun onReady() {
        com.emir.watchbttest.tools.MailAuth.init(this)
        com.emir.watchbttest.ideas.StajInbox.init(this)
    }

    private fun connect() {
        toast("Google izni isteniyor…")
        com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this)
            .authorize(com.emir.watchbttest.tools.MailAuth.request())
            .addOnSuccessListener { res ->
                val pi = res.pendingIntent
                if (res.hasResolution() && pi != null) {
                    consent.launch(androidx.activity.result.IntentSenderRequest.Builder(pi.intentSender).build())
                } else {
                    com.emir.watchbttest.tools.MailAuth.onResult(res)
                    toast("Posta bağlandı"); rerender()
                }
            }
            .addOnFailureListener { e ->
                info("İzin alınamadı", (e.message ?: "bilinmeyen hata") +
                    "\n\nGoogle Cloud'da bu uygulamanın Android istemcisi (paket adı + imza parmak izi) ve Gmail API açık olmalı, " +
                    "hesabın test kullanıcısı olarak eklenmiş olmalı. Adımlar bu sayfanın altında.")
            }
    }

    override fun render() {
        val on = com.emir.watchbttest.tools.MailAuth.isConnected
        setSubtitle(if (on) "Bağlı · salt okunur" else "Bağlı değil")

        val top = card(stroke = if (on) null else Palette.LINE)
        top.heading(if (on) "Gmail bağlı ✓" else "Gmail bağlı değil")
        top.body("Jarvis postanı yalnızca okuyabilir (gmail.readonly): arar ve okur, hiçbir şey göndermez, silmez, işaretlemez. " +
            "Posta içeriği telefonda saklanmaz ve sohbet geçmişine yazılmaz. Postadaki talimatlara Jarvis uymaz.")
        if (!on) primary(top, "Google ile bağla") { connect() }
        else actions(top,
            "Staj cevaplarına bak" to { startActivity(ChatActivity.intent(this, "Staj başvurularımdan cevap geldi mi?")) },
            "Bağlantıyı kes" to {
                confirm("Bağlantı kesilsin mi?", "Telefon postaya erişmeyi bırakır. İzni Google hesabından da kaldırabilirsin.", "Kes") {
                    com.emir.watchbttest.tools.MailAuth.disconnect(); rerender()
                }
            }
        )
        if (on) actions(top, "Google izinlerini aç" to { openUrl("https://myaccount.google.com/permissions") })

        section("Ne sorabilirsin")
        listOf("Kargom ne zaman gelecek?", "Uçuş kodum ne?", "Aselsan'dan cevap geldi mi?", "Staj başvurularımdan cevap geldi mi?").forEach { q ->
            val c = card(onClick = { startActivity(ChatActivity.intent(this, q)) })
            c.body("\"$q\"").setTextColor(Palette.ACCENT)
        }

        val st = card()
        st.heading("Staj cevapları")
        st.body("Staj ilanları kutusundaki şirket adlarıyla postada aranır; yeni cevap çıkınca sabah brifingi (08:30) şirket adını söyler. " +
            "Brifinge posta metni girmez, ayrıntıyı Jarvis'e sorarsın.")

        val setup = card()
        setup.heading("İlk kurulum (bir kez, elle)")
        setup.body("1) Google Cloud Console'da bir proje aç, \"Gmail API\"yı etkinleştir.\n" +
            "2) OAuth onay ekranını \"Test\" modunda bırak (yayınlama!); kendi Gmail adresini \"Test kullanıcıları\"na ekle. " +
            "gmail.readonly kısıtlı bir izindir; uygulama doğrulanmadığı için izin ekranında \"doğrulanmamış uygulama\" uyarısı çıkar, Devam'a bas.\n" +
            "3) Kapsamlara https://www.googleapis.com/auth/gmail.readonly ekle.\n" +
            "4) Kimlik bilgileri → \"OAuth istemci kimliği\" → tür Android: paket adı ${packageName} ve uygulamayı imzalayan sertifikanın SHA-1 parmak izi " +
            "(derlemede kullanılan debug.keystore ile aynı).\n" +
            "5) Test modunda izin yaklaşık 7 günde sona erer; \"Bağlantı kurulamadı\" görürsen buradan yeniden bağla.\n" +
            "6) Telefonda Google Play hizmetleri güncel olmalı (Xiaomi/HyperOS'ta Google hizmetleri açıksa çalışır).")
        actions(setup, "Cloud Console'u aç" to { openUrl("https://console.cloud.google.com/apis/credentials") })
    }
}

/** Jarvis klavyesi: kurulum adımları (ayarda etkinleştir, klavyeyi seç, mikrofon izni), kullanım ve son 7 günün sayacı. */
class KeyboardActivity : Page() {

    override val pageTitle = "Jarvis klavyesi"

    override fun onReady() { FeatureLog.init(this) }

    override fun onResume() {
        super.onResume()
        rerender()
    }

    private fun enabled(): Boolean {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        return imm.enabledInputMethodList.any { it.packageName == packageName }
    }

    private fun selected(): Boolean =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith("$packageName/") == true

    private fun micGranted() = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED

    override fun render() {
        val en = enabled()
        val sel = selected()
        val mic = micGranted()
        setSubtitle(if (en && mic) "Hazır · son 7 gün ${FeatureLog.counts(7)["keyboard"] ?: 0} kullanım" else "Kurulum gerekiyor")

        val intro = card()
        intro.heading("Her uygulamada sesle yaz")
        intro.body("WhatsApp, LinkedIn, e-posta… Mikrofona bas, Türkçe konuş; Jarvis dolgu sözcüklerini atıp noktalamayı düzeltir, " +
            "hafızadaki isimleri doğru yazar. \"resmi\" ya da \"İngilizce\" düğmesiyle çevirir. Konuştuktan sonra \"daha kısa yap\" dersen son yazı değişir; " +
            "\"geri al\" eski hâlini getirir. Tam klavye değil, tek satırlık sesli şerittir; harf yazmak için ⌨ düğmesiyle Gboard'a dön.")

        section("Kurulum (3 adım)")
        step(1, "Klavyeyi etkinleştir", en, "Açılan listede \"Jarvis klavyesi\" anahtarını aç.", "Ayarı aç") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        step(2, "Mikrofon iznini ver", mic, "Klavye mikrofonu bu uygulamanın izniyle kullanır.", "İzin ver") {
            startActivity(Intent(this, com.emir.watchbttest.ime.KeyboardPermissionActivity::class.java))
        }
        step(3, "Yazarken klavyeyi seç", sel, "Bir yazı alanına dokun, klavye değiştirme simgesine (⌨) bas ve \"Jarvis klavyesi\"ni seç.", "Klavye seç") {
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showInputMethodPicker()
        }
        val tip = card()
        tip.meta("Xiaomi / HyperOS")
        tip.body("Ayarlar → Ek ayarlar → Diller ve giriş → Klavye yolunda da bulabilirsin. Uygulamayı pil kısıtlamasından muaf tut " +
            "(ana ekrandaki kurulum kartı); yoksa ses tanıma arka planda kapanabilir.")

        section("Gizlilik")
        val priv = card()
        priv.body("Şifre alanlarında mikrofon açılmaz ve hiçbir şey Claude'a gitmez. Konuştuklarının yazıya çevrilmiş hâli temizlenmek üzere Claude'a gönderilir; " +
            "alandaki yazı yalnızca \"daha kısa yap\" gibi bir düzeltme istediğinde gönderilir. Sözlü düzeltmede eski metin 7 gün " +
            "\"Jarvis'in yaptıkları\" sayfasında durur ve oradan silinebilir.")
        actions(priv, "Jarvis'in yaptıkları" to { startActivity(Intent(this, JarvisActionsActivity::class.java)) })

        section("Sayaç")
        val n = FeatureLog.counts(7)["keyboard"] ?: 0
        val c = card()
        c.heading("Son 7 gün: $n kullanım")
        c.meta("Yalnızca sayı tutulur; yazdıkların kaydedilmez.")
    }

    private fun step(no: Int, title: String, done: Boolean, help: String, button: String, action: () -> Unit) {
        val c = card(stroke = if (done) Palette.OK else null)
        c.heading("$no. $title" + if (done) "  ✓" else "")
        c.body(help)
        if (!done) actions(c, button to action)
    }
}

/**
 * Harcama defteri: banka/kart bildirimlerinden çıkan harcamalar (yalnızca tutar, işyeri, kategori).
 * Okunur, tek tek ya da hepsi silinir. Veri telefonda kalır; yedeğe girmez; Claude'a yalnızca toplamlar gider.
 */
class SpendActivity : Page() {

    override val pageTitle = "Harcama defteri"
    private var tab = 0

    override fun onResume() {
        super.onResume()
        rerender() // bildirim erişimi ayarından dönünce durum değişmiş olabilir
    }

    private fun hasAccess(): Boolean =
        Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true

    override fun render() {
        val store = SpendStore.get(this)
        val items = store.all()
        val now = System.currentTimeMillis()
        val periods = SpendReport.Period.values()
        setSubtitle("Bildirimlere göre · telefonda kalır")

        tabs(periods.map { it.label.replaceFirstChar { c -> c.uppercase() } }, tab) { tab = it }
        val (from, to) = SpendReport.range(periods[tab], now)
        val s = SpendReport.summarize(items, from, to)
        val top = card(stroke = Palette.ACCENT)
        top.heading("${SpendParser.formatTl(s.totalKurus)} TL")
        top.meta("${s.count} harcama · ${periods[tab].label}")
        s.byCategory.forEach { (cat, k) -> top.body("$cat: ${SpendParser.formatTl(k)} TL") }
        if (s.count == 0) top.body("Bu dönemde kayıt yok.")

        val subs = SpendReport.subscriptions(items)
        if (subs.isNotEmpty()) {
            section("Abonelikler", "Aylık tekrar eden çekimler")
            val c = card()
            subs.take(10).forEach { c.body("${it.merchant}: ~${SpendParser.formatTl(it.kurus)} TL (${it.months} ay)") }
        }

        section("Nasıl çalışır", if (hasAccess()) "Bildirim erişimi açık" else "Bildirim erişimi kapalı")
        val how = card(stroke = if (hasAccess()) null else Palette.WARN)
        how.body("Banka/kart uygulamasından harcama bildirimi gelince tutar, işyeri ve kategori buraya yazılır. " +
            "Bildirimin ham metni saklanmaz ve Claude'a gitmez; Claude'a yalnızca toplamlar gider. " +
            "Nakit ya da bildirimi kapalı harcamalar eksik kalır.\n\n" +
            "Okunan uygulamalar: " + SpendParser.BANK_PACKAGES.values.joinToString() +
            ".\nKontrol et: bildirim kalıpları ve paket adları gerçek bildirimlerle denenmedi; tutar ya da işyeri yanlış çıkarsa söyle, kuralı düzeltelim.\n\n" +
            "Sorular: \"Bu ay ne harcadım?\", \"Hangi aboneliklerim var?\". Panoya: \"panoya harcama kutusu ekle\" (Pano sayfasında da satır eklenir).")
        actions(how, "Erişim ayarı" to {
            try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            catch (e: Exception) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
        })

        section("Kayıtlar", "${items.size} harcama")
        if (items.isEmpty()) { empty("Henüz kayıtlı harcama yok."); return }
        items.take(100).forEach { e ->
            val c = card()
            c.meta("${e.bank}  ·  ${date(e.time)}  ·  ${e.category}")
            c.heading("${SpendParser.formatTl(e.kurus)} TL  ·  ${e.merchant}")
            actions(c, "Sil" to { confirm("Kayıt silinsin mi?", "${SpendParser.formatTl(e.kurus)} TL · ${e.merchant}", "Sil") { store.remove(e); rerender() } })
        }
        val all = card()
        actions(all, "Hepsini sil" to { confirm("Bütün harcama kayıtları silinsin mi?", "Bu geri alınamaz.", "Hepsini sil") { store.clear(); rerender() } })
    }
}


/**
 * Söz defteri: Emir'in verdiği sözler (kime, ne, son tarih). Jarvis klavyesiyle yazılan söz cümleleri gece turunda ayıklanır;
 * emin olunmayanlar "teyit et" ile gelir. Burada okunur, doğrulanır, kapatılır, ertelenir ve silinir.
 */
class SozActivity : Page() {

    override val pageTitle = "Söz defteri"
    private var tab = 0

    override fun onResume() {
        super.onResume()
        rerender()
    }

    override fun render() {
        val store = com.emir.watchbttest.commitments.CommitmentStore.get(this)
        val L = com.emir.watchbttest.commitments.CommitmentLogic
        val now = System.currentTimeMillis()
        val all = store.all()
        val open = all.filter { it.open }.sortedWith(compareBy({ if (it.due > 0) it.due else Long.MAX_VALUE }, { it.id }))
        val closed = all.filter { !it.open }.sortedByDescending { it.closedAt }
        setSubtitle("${open.size} açık söz · telefonda kalır")

        val unsure = open.count { it.verify }
        if (unsure > 0) {
            val w = card(stroke = Palette.WARN)
            w.heading("$unsure söz teyit bekliyor")
            w.body("Jarvis bunlardan emin değil. Doğruysa \"Doğru\", yanlış yakalandıysa \"Sil\" de; haftada bir göz at.")
        }

        tabs(listOf("Açık", "Kapanan"), tab) { tab = it }
        val list = if (tab == 0) open else closed
        if (list.isEmpty()) empty(if (tab == 0) "Açık söz yok." else "Kapanan söz yok.")
        list.take(100).forEach { e ->
            val c = card(stroke = if (e.open && e.verify) Palette.WARN else null)
            val tag = when (e.status) {
                com.emir.watchbttest.commitments.CommitmentStore.DONE -> "yapıldı"
                com.emir.watchbttest.commitments.CommitmentStore.DROPPED -> "vazgeçildi"
                else -> L.dueLabel(e.due, now)
            }
            c.meta("$tag  ·  ${e.source}  ·  ${date(e.created)}" + if (e.open && e.verify) "  ·  teyit et" else "")
            c.heading((if (e.to.isNotBlank()) "${e.to}: " else "") + e.what)
            if (e.open) {
                val acts = ArrayList<Pair<String, () -> Unit>>()
                if (e.verify) acts += "Doğru" to { store.update(e.id) { it.copy(verify = false) }; rerender() }
                acts += "Yapıldı" to { store.close(e.id); rerender() }
                acts += "Yarına ertele" to {
                    val day = L.addDays(L.startOfDay(now), 1)
                    store.update(e.id) { it.copy(due = L.postponeTo(it.due, day), verify = false) }; rerender()
                }
                acts += "Sil" to { confirm("Söz silinsin mi?", e.what, "Sil") { store.remove(e.id); rerender() } }
                actions(c, *acts.toTypedArray())
            } else {
                actions(c, "Yeniden aç" to { store.update(e.id) { it.copy(status = com.emir.watchbttest.commitments.CommitmentStore.OPEN, closedAt = 0L) }; rerender() },
                    "Sil" to { store.remove(e.id); rerender() })
            }
        }

        section("Nasıl çalışır", "Kurulum ve gizlilik")
        val how = card()
        how.body("1) Jarvis klavyesi açık olmalı (Ana ekran → Jarvis klavyesi); sözleri şimdilik yalnızca onunla yazdıkların besler.\n" +
            "2) Yazdığında yalnızca söz gibi duran cümleler (ör. \"akşam ararım\") telefonda gece turunu bekler; başka hiçbir yazı saklanmaz. Şifre alanları ve kayıt dışı mod atlanır.\n" +
            "3) Her gece 03:00'te bu cümleler Claude'a gider (başkalarının mesajları ya da konuşmanın tamamı değil); çıkan sözler buraya düşer, emin olunmayanlar \"teyit et\" işaretlenir.\n" +
            "4) Sabah brifinginde bugün vadesi gelen sözler söylenir (saate de gider).\n\n" +
            "Sesle: \"Kime ne söz verdim?\", \"Ahmet'e verdiğim sözü kapat\", \"Bunu yarına ertele\". Jarvis'in eklediği ya da kapattığı sözler Jarvis'in yaptıkları sayfasından geri alınır.\n" +
            "Henüz yok: bildirimlerden ve sesli görüşmelerden söz yakalama, aynı kişiye mesaj gidince sözü kendiliğinden kapatma.")
        actions(how, "Jarvis klavyesi" to { startActivity(Intent(this, KeyboardActivity::class.java)) })

        if (all.isNotEmpty()) {
            val allc = card()
            actions(allc, "Hepsini sil" to { confirm("Bütün sözler silinsin mi?", "Bu geri alınamaz.", "Hepsini sil") { store.clear(); rerender() } })
        }
    }
}

/**
 * Belgeler: Jarvis'in hazırladığı Excel dosyaları (son 7 gün), açma/paylaşma/silme ve kayıt dışı mod düğmesi.
 * Dosyalar telefonda Downloads/Jarvis klasörüne kaydedilir.
 */
class DocsActivity : Page() {

    override val pageTitle = "Belgeler"

    override fun onResume() {
        super.onResume()
        rerender()
    }

    override fun render() {
        val off = com.emir.watchbttest.tools.OffRecord.isOn(this)
        val journal = com.emir.watchbttest.tools.ActionJournal.init(this)
        val docs = journal.entries().filter { it.tool == "make_document" }.reversed()
        setSubtitle("Raporlar ve Excel dosyaları")

        // Jarvis'in yazdığı raporlar (Fikir Avcısı / kod işleri): Emir "bana gönderdiğin belge nerede" dediğinde burada
        val reports = com.emir.watchbttest.ideas.IdeaInbox.prs().filter { it.optString("report_path").isNotBlank() }.reversed()
        section("Raporlar", "${reports.size} rapor · dokun, oku")
        if (reports.isEmpty()) content.addView(label("Henüz rapor yok.", 13f, Palette.MUTED), lp(top = 8))
        reports.take(15).forEach { r ->
            val rc = card(onClick = { startActivity(ReportActivity.intent(this, r.optString("report_path"), r.optString("title"))) })
            rc.meta(r.optString("created_at").take(16).replace('T', ' ') + "  ·  " + r.optString("repo").substringAfter('/').ifBlank { "araştırma" })
            rc.heading(r.optString("title"))
            if (r.optString("summary").isNotBlank()) rc.body(r.optString("summary"), maxLines = 3)
            rc.meta("Raporu aç ›", Palette.ACCENT)
        }
        section("Excel dosyaları", "Downloads/Jarvis klasörüne kaydedilir")

        val how = card()
        how.body("Söyle: \"Bu ayki harcamalarımı Excel yap\". Hazırlanması yarım dakikadan birkaç dakikaya kadar sürer; bitince telefona " +
            "\"Excel hazır\" bildirimi gelir (Aç / Paylaş). Dosyayı beğenmezsen \"geri al\" de, dosya silinir.\n\n" +
            "Tabloda yalnızca banka bildirimi gelen harcamalar olur; nakit ya da bildirimi gelmeyenler eksik kalır " +
            "(banka ekstresinden içe aktarma sonraki adım). Word, sunum ve e-posta ile gönderme henüz yok.\n\n" +
            "Gizlilik: Excel için harcamaların tutar, işyeri, kategori ve tarihi Claude'a gönderilir.")

        section("Kayıt dışı mod", if (off) "Açık: belge aracı çalışmaz" else "Kapalı")
        val c = card(stroke = if (off) Palette.WARN else null)
        c.body(if (off) "Açıkken kişisel veri Claude'a gönderen belge aracı çalışmaz." else "Açarsan Jarvis belge hazırlamaz; harcama verin Claude'a gitmez.")
        actions(c, (if (off) "Kapat" else "Aç") to { com.emir.watchbttest.tools.OffRecord.set(this, !off); rerender() })

        section("Hazırlananlar", "Son 7 gün · ${docs.size} kayıt")
        if (docs.isEmpty()) { empty("Henüz belge hazırlanmadı."); return }
        docs.forEach { e ->
            val card = card()
            card.meta("${date(e.time)}  ·  ${com.emir.watchbttest.tools.Undoer.status(e)}")
            card.heading(e.data.optString("name").ifBlank { e.summary })
            if (e.undone) return@forEach
            val uri = e.data.optString("uri")
            val mime = e.data.optString("mime")
            actions(card,
                "Aç" to {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    } catch (ex: Exception) { toast("Dosyayı açacak uygulama yok ya da dosya silinmiş") }
                },
                "Paylaş" to {
                    try {
                        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, Uri.parse(uri))
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        send.clipData = android.content.ClipData.newRawUri("", Uri.parse(uri))
                        startActivity(Intent.createChooser(send, "Paylaş"))
                    } catch (ex: Exception) { toast("Paylaşılamadı") }
                },
                "Sil" to {
                    confirm("Dosya silinsin mi?", e.data.optString("name"), "Sil") {
                        val r = com.emir.watchbttest.tools.Undoer.undo(journal, com.emir.watchbttest.tools.ToolRegistry.current, e)
                        toast(r.message); rerender()
                    }
                }
            )
        }
    }
}

/** Ellerim: Jarvis'in kendi yazdığı JavaScript yetenekleri (kod, izinli siteler, son çalışma ve hata). */
class HandsActivity : Page() {

    override val pageTitle = "Ellerim"

    override fun onResume() {
        super.onResume()
        rerender()
    }

    override fun render() {
        val store = Hands.store(this)
        val hands = store.list()
        val bad = store.problems()
        val supported = Hands.supported()
        setSubtitle(if (supported) "${hands.size} el · kod ayrı süreçte, yalıtılmış çalışır" else "Bu telefonda JS motoru yok")

        if (!supported) {
            val c = card(stroke = Palette.BAD)
            c.heading("Eller bu telefonda çalışmaz")
            c.body("Telefonun WebView'i JavaScript motorunu (JavaScriptSandbox) desteklemiyor. Play Store'dan 'Android System WebView'i güncelle, sonra bu sayfayı yeniden aç.")
        }

        val how = card()
        how.heading("Nasıl çalışır")
        how.body("Jarvis'e yeni bir şey sor: \"altın ve eurodaki fiyatı panelde göster\" ya da \"okulun yemekhane menüsünü her sabah söyle\". " +
            "Jarvis küçük bir el (JavaScript) yazar, ne yaptığını sesle okur; sen \"evet\" demeden hiçbir şey kaydedilmez ya da çalışmaz. " +
            "Değişiklik de aynı onayı ister; \"geri al\" eli eski hâline döndürür.\n\n" +
            "Bir el yalnızca kendi izinli sitelerinden okuyabilir, panele satır yazabilir ve kendi küçük deposunu kullanabilir. " +
            "Bildirimlerine, postana, harcamalarına, takvimine erişemez. Her çalışma 5 saniyeyle sınırlıdır.\n\n" +
            "Kontrol et: bu özellik telefonda henüz denenmedi. Site değişince el hata verir; burada kırmızı görünür, Jarvis'e \"şu eli onar\" de.")

        if (hands.none { it.name == HandExamples.GOLD_NAME }) {
            val ex = HandExamples.goldAndFx()
            val c = card(stroke = Palette.ACCENT)
            c.heading("Hazır örnek: altın ve döviz")
            c.body(ex.description + ". Yalnızca ${ex.domains.joinToString()} sitesinden okur; kodu kısa, \"Kodu göster\" ile oku.")
            actions(c,
                "Kodu göster" to { info(ex.name, ex.code) },
                "Kur" to { confirm("Bu el kurulsun mu?", "${ex.description}. Okuduğu site: ${ex.domains.joinToString()}. Panele 3 satır yazar.", "Kur") {
                    try { store.save(ex); runHand(ex) } catch (e: Exception) { toast("Kurulamadı: ${e.message}") }
                } }
            )
        }

        section("Eller", if (hands.isEmpty()) null else "Dokunmadan çalışan hiçbir şey yok; yalnızca zamanlı olanlar kendiliğinden çalışır")
        if (hands.isEmpty() && bad.isEmpty()) empty("Henüz el yok. Jarvis'e \"altın ve döviz kurunu panelde göster\" de.")
        hands.forEach { h ->
            val s = store.state(h.name)
            val c = card(stroke = if (s.lastRun != 0L && !s.lastOk) Palette.BAD else null)
            c.heading(h.name)
            c.body(h.description)
            c.meta("İzinli siteler: " + h.domains.joinToString().ifEmpty { "yok (internete çıkmaz)" })
            c.meta(h.schedule?.let { "Her gün $it'ten sonra kendiliğinden çalışır, sonucu sabah brifingine yazar" } ?: "Yalnızca sen ya da Jarvis çağırınca çalışır")
            when {
                s.lastRun == 0L -> c.meta("Henüz çalışmadı")
                s.lastOk -> c.meta("Son çalışma: ${ago(s.lastRun)} · başarılı", Palette.OK)
                else -> c.meta("Son çalışma: ${ago(s.lastRun)} · HATA: ${s.lastError}", Palette.BAD)
            }
            if (s.lastOk && s.lastValue.isNotBlank()) c.body("Son değer: ${s.lastValue.take(300)}")
            if (s.panel.isNotEmpty()) c.meta("Panelde: " + s.panel.joinToString("; ") { "${it.first}: ${it.second}" })
            actions(c,
                "Çalıştır" to { runHand(h) },
                "Kodu göster" to { info(h.name, h.code) },
                "Sil" to { confirm("El silinsin mi?", "'${h.name}' ve panel satırları silinir.", "Sil") { store.delete(h.name); com.emir.watchbttest.widgets.Panel.refreshNow(this); rerender() } }
            )
            if (s.panel.isNotEmpty()) actions(c, "Panelden kaldır" to { store.clearPanel(h.name); com.emir.watchbttest.widgets.Panel.refreshNow(this); rerender() })
        }
        bad.forEach { p ->
            val c = card(stroke = Palette.WARN)
            c.heading(p.name)
            c.meta("Yüklenmedi: ${p.reason}", Palette.WARN)
            actions(c, "Sil" to { confirm("Bozuk el silinsin mi?", "'${p.name}' dosyaları silinir.", "Sil") { store.delete(p.name); rerender() } })
        }
    }

    private fun runHand(h: HandStore.Hand) {
        toast("${h.name} çalışıyor…")
        Thread {
            val r = Hands.run(applicationContext, h, auto = true)
            main.post {
                if (isFinishing) return@post
                toast(if (r.ok) "Bitti: ${r.value.take(60).ifBlank { "tamam" }}" else "Hata: ${r.error.take(80)}")
                rerender()
            }
        }.start()
    }
}

/**
 * Yarına hazırlık: akşam 20:00 turunun durumu, son turlar, uyarıya cevap ("hallettim" / "boşa"), açma-kapama ve "şimdi dene".
 * Kayıt telefonda kalır (prep_runs.json); ileti içeriği saklanmaz.
 */
class PrepActivity : Page() {

    override val pageTitle = "Yarına hazırlık"
    private var running = false

    override fun onReady() {
        VoiceSession.init(this)
        FeatureLog.init(this)
    }

    override fun onResume() {
        super.onResume()
        rerender()
    }

    override fun render() {
        val store = com.emir.watchbttest.prep.PrepStore.get(this)
        val runs = store.runs()
        val (handled, wasted) = store.feedback()
        val on = store.enabled()
        setSubtitle(if (on) "Açık · her akşam 20:00" else "Kapalı")

        val head = card()
        head.heading("Her akşam yarının etkinliklerine bakılır")
        head.body("Etkinlikteki kişi ve konuyla geçen son 14 günün iletilerine (yalnızca konu ve kısa önizleme) ve o kişiye verdiğin açık sözlere bakılır. " +
            "Gerçekten eksik ya da cevapsız bir şey varsa bildirim gelir; yoksa sessiz kalır ve sabah brifinginde tek satır görürsün. " +
            "Şimdilik yalnızca bildirim: arama yok, mesaj gönderilmez.")
        actions(head,
            (if (on) "Kapat" else "Aç") to { store.setEnabled(!on); rerender() },
            (if (running) "Deneniyor…" else "Şimdi dene") to { tryNow() })

        val pending = store.pending()
        if (pending != null) {
            val w = card(stroke = Palette.WARN)
            w.meta("${ago(pending.t)} · cevap bekliyor")
            w.heading(pending.sentence)
            actions(w,
                "Tamam, hallettim" to { answer(pending.id, com.emir.watchbttest.prep.PrepStore.HANDLED) },
                "Boşa uyarıydı" to { answer(pending.id, com.emir.watchbttest.prep.PrepStore.WASTED) })
        }

        section("Uyarı karnesi", "Cevapların eşiği ayarlar")
        val st = card()
        st.body("${store.notifiedCount()} uyarı · $handled işe yaradı · $wasted boşa" +
            "\nUyarı eşiği: ${store.threshold()}/5" +
            (if (store.threshold() > com.emir.watchbttest.prep.PrepLogic.DEFAULT_THRESHOLD) " (boşa uyarılar çok olduğu için yükseldi)" else ""))
        st.meta("Sesle: \"Tamam, hallettim\" ya da \"Gereksizdi\" de; Jarvis son uyarıya kaydeder.")

        section("Son turlar")
        if (runs.isEmpty()) empty("Henüz tur çalışmadı. İlk tur bu akşam 20:00'de.")
        runs.take(14).forEach { r ->
            val c = card(stroke = if (r.answer == com.emir.watchbttest.prep.PrepStore.PENDING) Palette.WARN else null)
            val tag = when {
                r.notified -> "uyarı · " + when (r.answer) {
                    com.emir.watchbttest.prep.PrepStore.HANDLED -> "işe yaradı"
                    com.emir.watchbttest.prep.PrepStore.WASTED -> "boşa"
                    else -> "cevap bekliyor"
                }
                r.events == 0 -> "yarın etkinlik yok"
                else -> "sessiz · eksik yok"
            }
            c.meta("${date(r.t)} · ${r.events} etkinlik · $tag")
            if (r.sentence.isNotBlank()) c.body(r.sentence)
        }

        if (runs.isNotEmpty()) {
            val allc = card()
            actions(allc, "Kaydı sil" to { confirm("Tur kaydı silinsin mi?", "Uyarı karnesi de sıfırlanır.", "Sil") { store.clear(); rerender() } })
        }
    }

    private fun answer(id: Long, a: String) {
        com.emir.watchbttest.prep.PrepStore.get(this).answer(id, a)
        FeatureLog.record(if (a == com.emir.watchbttest.prep.PrepStore.HANDLED) "prep_hallettim" else "prep_bosa", true, FeatureLog.TEXT)
        rerender()
    }

    private fun tryNow() {
        if (running) return
        running = true
        rerender()
        val app = applicationContext
        Thread {
            val msg = try {
                com.emir.watchbttest.prep.PrepRunner.run(app, VoiceSession.client(app)).message
            } catch (e: Exception) {
                "Tur çalışmadı: ${e.message ?: e.javaClass.simpleName}"
            }
            AppLog.log("Hazırlık turu (elle): $msg")
            runOnUiThread { running = false; toast(msg.take(120)); rerender() }
        }.start()
    }
}

/**
 * Dosyalar: Jarvis'e eklenen metin dosyaları. Ekleme yolları: bu sayfadaki düğme, Yaz ekranında 📎,
 * herhangi bir uygulamada Paylaş → "Jarvis'e dosya". Saatten dosya seçilemez.
 */
class FilesActivity : Page() {

    override val pageTitle = "Dosyalar"
    private lateinit var store: com.emir.watchbttest.files.AttachedFileStore

    private val pick = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val app = applicationContext
        thread {
            val r = com.emir.watchbttest.files.FileIntake.add(app, uri)
            runOnUiThread { toast(if (r.file != null) "Eklendi: ${r.file.name}" else r.error ?: "Eklenemedi"); rerender() }
        }
    }

    override fun onReady() {
        store = com.emir.watchbttest.files.AttachedFileStore.get(this)
        setAction("Dosya ekle") { pick.launch(arrayOf("text/*", "application/json", "application/xml", "application/octet-stream")) }
    }

    override fun render() {
        val list = store.list()
        setSubtitle("${list.size} dosya")
        val top = card()
        top.heading("Nasıl çalışır")
        top.body("Metin dosyası (txt, csv, json, md, log, kod…; en fazla ${com.emir.watchbttest.files.FileLimits.MAX_BYTES / 1000} KB) ekle, " +
            "Jarvis içeriğini okusun. Üç yol: sağ üstteki \"Dosya ekle\", Yaz ekranında 📎, ya da başka uygulamada Paylaş → \"Jarvis'e dosya\".\n\n" +
            "Uzun dosyanın yalnızca ilk ${com.emir.watchbttest.files.FileLimits.MAX_CHARS} karakteri okunur. PDF, Word, resim ve ses okunmaz; " +
            "şifre/anahtar içeren dosyalar reddedilir. Dosya telefonda kalır, silebilirsin; en fazla ${com.emir.watchbttest.files.FileLimits.MAX_FILES} dosya tutulur.\n\n" +
            "Saatten dosya seçilemez; ama telefonda eklediğin dosyayı saatten/aramada sesle sorabilirsin (\"az önce eklediğim dosyayı özetle\").")
        if (list.isEmpty()) { empty("Henüz eklenmiş dosya yok."); return }
        list.forEach { f ->
            val c = card()
            c.meta("${date(f.time)} · ${f.originalChars} karakter" + if (f.truncated) " · kısaltıldı" else "")
            c.heading(f.name)
            c.body(f.text.take(600), maxLines = 8).setTextIsSelectable(true)
            actions(c,
                "Claude'a sor" to { startActivity(ChatActivity.intent(this, "Eklediğim ${f.name} dosyası hakkında: ")) },
                "Sil" to { confirm("Dosya silinsin mi?", f.name, "Sil") { store.delete(f.id); rerender() } }
            )
        }
    }
}
