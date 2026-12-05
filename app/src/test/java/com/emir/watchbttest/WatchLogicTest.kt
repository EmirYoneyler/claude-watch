package com.emir.watchbttest

import com.emir.watchbttest.watches.WatchEngine
import com.emir.watchbttest.watches.WatchEngine.Kind
import com.emir.watchbttest.watches.WatchJudged
import com.emir.watchbttest.watches.WatchLogic
import com.emir.watchbttest.watches.WatchPage
import com.emir.watchbttest.watches.WatchStore
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WatchLogicTest {

    @get:Rule val tmp = TemporaryFolder()

    private var now = 1_765_000_000_000L
    private lateinit var store: WatchStore
    private val hour = 3_600_000L

    // Sahte sayfa ve sahte "küçük model"
    private var page = WatchPage(true, "Youthall staj ilanları: Java Stajyeri, Python Stajyeri, Go Backend Stajyeri, yeni ilan listesi burada")
    private var modelSays = """{"okunabildi":true,"saglandi":true,"degisti":true,"ozet":"Go Backend Stajyeri ilanı var","fark":"Youthall'da Go Backend Stajyeri ilanı çıktı."}"""
    private var modelCalls = 0
    private var modelTokens = 1500L

    private fun engine() = WatchEngine(store, { page }, { _, _ -> modelCalls++; WatchJudged(modelSays, modelTokens) }, { now })

    @Before fun setUp() {
        store = WatchStore(tmp.newFile("watches.json"), { now })
    }

    private fun add(interval: Int = 60, important: Boolean = false) =
        store.add("Go stajı çıkarsa haber ver", "Youthall listesinde Go stajı ilanı var", WatchStore.WEB, "https://youthall.com/staj", interval, 30, important)

    // ---- Aralık ve bitiş ----

    @Test fun aralikEnAz60DakikaVeSureSinirli() {
        assertEquals(60, WatchLogic.clampInterval(5))
        assertEquals(60, WatchLogic.clampInterval(30))
        assertEquals(120, WatchLogic.clampInterval(0))
        assertEquals(180, WatchLogic.clampInterval(180))
        assertEquals(1440, WatchLogic.clampInterval(99_999))
        assertEquals(30, WatchLogic.clampDays(0))
        assertEquals(180, WatchLogic.clampDays(1000))
        assertEquals(60, add(interval = 10).intervalMin)
    }

    @Test fun zamaniGelinceBakilirSureDolunca_bakilmaz() {
        val w = add()
        assertTrue(WatchLogic.isDue(w, now))              // hiç bakılmadı
        store.update(w.id) { it.copy(lastCheck = now) }
        assertFalse(WatchLogic.isDue(store.get(w.id)!!, now + 20 * 60_000L))
        assertTrue(WatchLogic.isDue(store.get(w.id)!!, now + hour - 4 * 60_000L)) // 5 dk pay
        val late = now + 31 * 24 * hour
        assertTrue(WatchLogic.isExpired(store.get(w.id)!!, late))
        assertFalse(WatchLogic.isDue(store.get(w.id)!!, late))
    }

    // ---- Koşul değerlendirme ----

    @Test fun cevabiOkur() {
        val v = WatchLogic.parse("Tamam: " + modelSays + " bitti")!!
        assertTrue(v.readable && v.met && v.changed)
        assertEquals("Youthall'da Go Backend Stajyeri ilanı çıktı.", v.diff)
        assertNull(WatchLogic.parse("anlamadım"))
        assertNull(WatchLogic.parse("{\"x\":1}"))
        assertFalse(WatchLogic.parse("""{"okunabildi":false,"saglandi":false}""")!!.readable)
    }

    @Test fun kosulSaglaninca_bildirir() {
        val w = add()
        val o = engine().check(w.id)
        assertEquals(Kind.MET, o.kind)
        assertEquals("Youthall'da Go Backend Stajyeri ilanı çıktı.", o.message)
        val u = store.get(w.id)!!
        assertEquals(1, u.triggers); assertTrue(u.lastMet); assertEquals(WatchStore.OK, u.lastStatus)
        assertEquals("Go Backend Stajyeri ilanı var", u.lastValue)
    }

    @Test fun kosulSaglanmiyorsaSessiz() {
        val w = add()
        modelSays = """{"okunabildi":true,"saglandi":false,"degisti":true,"ozet":"Go ilanı yok","fark":""}"""
        val o = engine().check(w.id)
        assertEquals(Kind.QUIET, o.kind)
        assertEquals(0, store.get(w.id)!!.triggers)
    }

    // ---- Tekrar bildirmeme ----

    @Test fun ayniDurumIkinciKezBildirilmez_icerikAyniysaModelCagrilmaz() {
        val w = add()
        assertEquals(Kind.MET, engine().check(w.id).kind)
        now += hour
        assertEquals(Kind.UNCHANGED, engine().check(w.id).kind)
        assertEquals(1, modelCalls)
        assertEquals(1, store.get(w.id)!!.triggers)
    }

    @Test fun icerikDegisseDeAnlamliFarkYoksaBildirilmez() {
        val w = add()
        assertEquals(Kind.MET, engine().check(w.id).kind)
        now += hour
        page = WatchPage(true, page.text + " (güncellendi: bugün 14:05)")
        modelSays = """{"okunabildi":true,"saglandi":true,"degisti":false,"ozet":"Go Backend Stajyeri ilanı var","fark":""}"""
        assertEquals(Kind.QUIET, engine().check(w.id).kind)
        assertEquals(2, modelCalls)
        assertEquals(1, store.get(w.id)!!.triggers)
    }

    @Test fun durumAnlamliDegisirseYenidenBildirir() {
        val w = add()
        modelSays = """{"okunabildi":true,"saglandi":true,"degisti":true,"ozet":"Fiyat 1.950 TL","fark":"Fiyat 1.950 liraya düştü."}"""
        assertEquals(Kind.MET, engine().check(w.id).kind)
        now += hour
        page = WatchPage(true, "Ürün sayfası: şimdi fiyat 1.800 TL, stokta var, kargo bedava, bu satır uzun olsun diye")
        modelSays = """{"okunabildi":true,"saglandi":true,"degisti":true,"ozet":"Fiyat 1.800 TL","fark":"Fiyat 1.800 liraya düştü."}"""
        assertEquals(Kind.MET, engine().check(w.id).kind)
        assertEquals(2, store.get(w.id)!!.triggers)
    }

    @Test fun kosulBozulupYenidenSaglanirsaBildirir() {
        val w = add()
        assertEquals(Kind.MET, engine().check(w.id).kind)
        now += hour
        page = WatchPage(true, "Go ilanı kalktı. Java Stajyeri, Python Stajyeri, Rust Stajyeri ve diğer ilanlar listede duruyor")
        modelSays = """{"okunabildi":true,"saglandi":false,"degisti":true,"ozet":"Go ilanı kalktı","fark":""}"""
        assertEquals(Kind.QUIET, engine().check(w.id).kind)
        assertFalse(store.get(w.id)!!.lastMet)
        now += hour
        page = WatchPage(true, "Yeni: Go Developer Stajyeri geri geldi. Java Stajyeri, Python Stajyeri ilanları da listede duruyor")
        modelSays = """{"okunabildi":true,"saglandi":true,"degisti":false,"ozet":"Go ilanı tekrar var","fark":"Go ilanı yeniden çıktı."}"""
        assertEquals(Kind.MET, engine().check(w.id).kind) // önceki kontrolde sağlanmıyordu: 'degisti' false olsa da bildirilir
    }

    // ---- Okunamama: sessizce başarısız olma ----

    @Test fun girisSayfasiKontrolEdemedimDerVeBirKezBildirir() {
        val w = add()
        page = WatchPage(true, "Giriş yap. E-posta ve şifrenizi girin. Şifremi unuttum. Üye değil misiniz? Kayıt olun ve giriş yapın.")
        val o1 = engine().check(w.id)
        assertEquals(Kind.FAILED_NOTIFY, o1.kind)
        assertEquals(0, modelCalls)                      // boşa model çağrılmadı
        assertEquals(WatchStore.ERROR, store.get(w.id)!!.lastStatus)
        now += hour
        assertEquals(Kind.FAILED, engine().check(w.id).kind) // aynı hata serisinde ikinci bildirim yok
    }

    @Test fun http403KaliciHataIlkSeferdeBildirilir() {
        val w = add()
        page = WatchPage(false, error = WatchLogic.classifyError("HTTP 403").first, fatal = WatchLogic.classifyError("HTTP 403").second)
        assertEquals(Kind.FAILED_NOTIFY, engine().check(w.id).kind)
        assertTrue(store.get(w.id)!!.lastError.contains("giriş"))
    }

    @Test fun gecicihataUcuncuSeridenSonraBildirilir() {
        val w = add()
        page = WatchPage(false, error = "Sayfa okunamadı (zaman aşımı).")
        assertEquals(Kind.FAILED, engine().check(w.id).kind); now += hour
        assertEquals(Kind.FAILED, engine().check(w.id).kind); now += hour
        assertEquals(Kind.FAILED_NOTIFY, engine().check(w.id).kind); now += hour
        assertEquals(Kind.FAILED, engine().check(w.id).kind)
    }

    @Test fun duzelinceHataSerisiSifirlanir() {
        val w = add()
        page = WatchPage(false, error = "ağ", fatal = true)
        assertEquals(Kind.FAILED_NOTIFY, engine().check(w.id).kind); now += hour
        page = WatchPage(true, "Youthall staj ilanları: Java Stajyeri, Python Stajyeri, Go Backend Stajyeri, yeni ilan listesi burada")
        assertEquals(Kind.MET, engine().check(w.id).kind)
        val u = store.get(w.id)!!
        assertEquals(0, u.failStreak); assertFalse(u.failNotified)
    }

    @Test fun modelOkunamadiDerseKontrolEdemedim() {
        val w = add()
        modelSays = """{"okunabildi":false,"saglandi":false,"degisti":false,"ozet":"","fark":""}"""
        val o = engine().check(w.id)
        assertEquals(Kind.FAILED_NOTIFY, o.kind)
        assertEquals(0, store.get(w.id)!!.triggers)
    }

    @Test fun bozukModelCevabiHataSayilir() {
        val w = add()
        modelSays = "bilmiyorum"
        assertEquals(Kind.FAILED, engine().check(w.id).kind)
    }

    @Test fun sayfaMetniAyiklanirVeBosSayfaYakalanir() {
        val html = "<html><head><style>a{}</style><script>var x=1;</script></head><body><h1>Staj&nbsp;İlanları</h1><p>Go Stajyeri</p><!-- gizli --></body></html>"
        assertEquals("Staj İlanları Go Stajyeri", WatchLogic.pageText(html))
        assertEquals(WatchLogic.PAGE_MAX, WatchLogic.pageText("a ".repeat(20_000)).length.coerceAtMost(WatchLogic.PAGE_MAX))
        assertNotNull(WatchLogic.looksBlocked("<div id=app></div>"))
        assertNull(WatchLogic.looksBlocked("Go Backend Stajyeri, Java Stajyeri, Python Stajyeri ve başka ilanlar bu listede yer alıyor"))
    }

    // ---- Maliyet freni ----

    @Test fun gunlukKontrolSiniri() {
        val w = add()
        repeat(com.emir.watchbttest.Usage.WATCH_MAX_CHECKS_PER_DAY) {
            page = WatchPage(true, "içerik numarası $it: Java Stajyeri, Python Stajyeri ve başka ilanlar bu listede yer alıyor")
            modelSays = """{"okunabildi":true,"saglandi":false,"degisti":true,"ozet":"yok","fark":""}"""
            assertEquals(Kind.QUIET, engine().check(w.id, force = true).kind)
        }
        assertEquals(Kind.SKIPPED, engine().check(w.id, force = true).kind)
        assertEquals(WatchStore.LIMIT, store.get(w.id)!!.lastStatus)
        now += 24 * hour // ertesi gün sayaç sıfırlanır
        page = WatchPage(true, "yeni gün içeriği: Java Stajyeri, Python Stajyeri ve başka ilanlar bu listede yer alıyor")
        assertEquals(Kind.QUIET, engine().check(w.id).kind)
    }

    @Test fun gunlukTokenSiniri() {
        val w = add()
        modelTokens = com.emir.watchbttest.Usage.WATCH_MAX_TOKENS_PER_DAY + 1
        modelSays = """{"okunabildi":true,"saglandi":false,"degisti":true,"ozet":"yok","fark":""}"""
        assertEquals(Kind.QUIET, engine().check(w.id, force = true).kind)
        page = WatchPage(true, "başka içerik: Java Stajyeri, Python Stajyeri ve başka ilanlar bu listede yer alıyor")
        assertEquals(Kind.SKIPPED, engine().check(w.id, force = true).kind)
        assertEquals(1, modelCalls)
    }

    // ---- Kayıt ----

    @Test fun kayitDosyadanGeriYuklenirVeGeriAlinir() {
        val w = add(important = true)
        engine().check(w.id)
        val again = WatchStore(tmp.root.resolve("watches.json"), { now })
        val r = again.get(w.id)!!
        assertTrue(r.important); assertEquals(1, r.triggers); assertEquals("Go Backend Stajyeri ilanı var", r.lastValue)
        assertNotNull(again.remove(w.id))
        assertTrue(again.all().isEmpty())
        assertTrue(again.restore(r))
        assertFalse(again.restore(r))
        assertEquals(1, again.all().size)
    }

    @Test fun suresiDolanVeEskiNobetTemizlenir() {
        val w = add()
        now += (30 + 15) * 24 * hour
        assertEquals(1, store.prune(now))
        assertTrue(store.all().isEmpty())
    }
}
