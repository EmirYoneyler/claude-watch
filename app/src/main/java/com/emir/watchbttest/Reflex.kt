package com.emir.watchbttest

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import com.emir.watchbttest.tools.MissedNotificationsTool
import com.emir.watchbttest.tools.PanelClearTool
import com.emir.watchbttest.tools.TimerTool
import com.emir.watchbttest.tools.WeatherTool
import com.emir.watchbttest.usage.FeatureLog
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Refleks katmanı: tek adımlık, net komutlar ("saat kaç", "müziği durdur", "hava nasıl") Claude'a gitmeden
 * doğrudan çalıştırılır ve hemen cevaplanır. Emin olunmayan her şey (olumsuz, birleşik, ayrıntılı cümle) null döner
 * ve her zamanki gibi Claude'a gider. Bilerek KÜÇÜK tutulur: kalıp listesi büyürse ikinci bir beyin olur.
 *
 * Eşleştirme saf Kotlin ([match]); çalıştırma [run] ağ gerektirebileceği için arka plan iş parçacığında çağrılmalı.
 */
object Reflex {

    enum class Kind(val label: String) {
        TIME("saat"),
        WEATHER("hava"),
        MUSIC_PAUSE("müzik durdur"),
        TIMER("zamanlayıcı"),
        MISSED("ne kaçırdım"),
        PANEL_CLEAR("pano temizle")
    }

    /** [seconds] yalnızca [Kind.TIMER] için. */
    class Match(val kind: Kind, val seconds: Int = 0)

    /** Refleksin cevabı: [speech] sesli/yazılı okunacak metin, [tool] ölçüm için çağrılan araç (yoksa null). */
    class Reply(val speech: String, val tool: String?, val ok: Boolean = true)

    private val tr = Locale("tr", "TR")

    /** Çok kelimeli ya da başka niyet taşıyan cümleleri Claude'a bırakmak için: bunlardan biri varsa refleks yok. */
    private val BLOCKERS = listOf(
        // olumsuzluk
        "durdurma", "kapatma", "yapma", "değil", "istemiyorum", "söyleme", "kurma", "açma", "gösterme", "silme", "temizleme",
        // birleşik istek / ayrıntı
        " ve ", " ama ", " sonra ", " ardından ", " ayrıca ", " hem ", " ya da ", " yoksa ", ",",
        // başka gün / yer / ayrıntı: Claude yersin
        "yarın", "dün", "haftaya", "hafta", "pazartesi", "salı", "çarşamba", "perşembe", "cuma", "cumartesi", "pazar ",
        "ankara", "izmir", "bursa", "antalya", "nerede", "kaçta", "kaça", "alarm", "hatırlat", "kaydet"
    )

    /** Metni küçük harfe, noktalamasız ve tek boşluğa indirir. Başa/sona boşluk koyar ki " ve " gibi engelleyiciler yakalansın. */
    internal fun norm(raw: String): String {
        val lower = raw.lowercase(tr).replace('â', 'a').replace('î', 'i').replace('û', 'u')
        // ',' engelleyicisi için virgülü koru; diğer noktalamayı at
        val keepComma = lower.replace(",", " , ")
        val cleaned = keepComma.replace(Regex("[^a-zçğıöşü0-9 ,]"), " ").replace(Regex("\\s+"), " ").trim()
        return " $cleaned "
    }

    /**
     * @return net bir kalıba uyuyorsa [Match], aksi halde null. Eşik yüksektir: cümlenin TAMAMI kalıbı
     * oluşturmalı (nazik ek sözcüklere izin var), fazladan içerik varsa Claude'a bırakılır.
     */
    fun match(raw: String): Match? {
        val t = norm(raw)
        val words = t.trim().split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 7) return null
        if (BLOCKERS.any { t.contains(it) }) return null
        val core = words.filter { it !in FILLERS }.joinToString(" ")

        if (core in TIME_PHRASES) return Match(Kind.TIME)
        if (core in WEATHER_PHRASES) return Match(Kind.WEATHER)
        if (core in MUSIC_PHRASES) return Match(Kind.MUSIC_PAUSE)
        if (core in MISSED_PHRASES) return Match(Kind.MISSED)
        if (core in PANEL_PHRASES) return Match(Kind.PANEL_CLEAR)
        timer(core)?.let { return Match(Kind.TIMER, it) }
        return null
    }

    // ---------- Model seçimi ("derin düşün" / "acele etme") ----------

    /** Büyük modeli isteyen ifadeler (sözcük dizisi olarak; "derin düşünme" gibi olumsuzlar eşleşmez). */
    private val DEEP_PHRASES = listOf(
        listOf("derin", "düşün"), listOf("derin", "düşünerek"), listOf("iyice", "düşün"), listOf("iyi", "düşün"),
        listOf("uzun", "uzun", "düşün"), listOf("dikkatlice", "düşün"), listOf("acele", "etme"), listOf("acele", "etmeden")
    )

    /**
     * Cümlede "derin düşün", "acele etme" gibi bir ifade var mı? Refleks komutu değildir ([match] bunu
     * eşleştirmez); görüşmenin ilk cümlesinde söylenirse o görüşme büyük modelle yürür ([ModelChoice]).
     */
    fun wantsDeep(raw: String): Boolean {
        val words = norm(raw).trim().split(' ').filter { it.isNotEmpty() && it != "," }
        return DEEP_PHRASES.any { p -> (0..words.size - p.size).any { i -> words.subList(i, i + p.size) == p } }
    }

    /** Anlamı değiştirmeyen nazik sözcükler: çıkarılınca kalan kalıp tam eşleşmeli. */
    private val FILLERS = setOf("lütfen", "hey", "jarvis", "bi", "bir", "şunu", "bana", "şimdi", "rica", "ediyorum", "eder", "misin", "musun", "mısın", "müsün", "acaba")

    private val TIME_PHRASES = setOf(
        "saat kaç", "saat kaç oldu", "saati söyle", "saat ne", "saat kaçmış", "şu an saat kaç", "saat kaçtı"
    )
    private val WEATHER_PHRASES = setOf(
        "hava nasıl", "hava durumu", "hava durumunu söyle", "hava durumu nasıl", "bugün hava nasıl", "hava nasıl olmuş",
        "dışarıda hava nasıl", "hava nasıl bugün", "bugün hava durumu"
    )
    private val MUSIC_PHRASES = setOf(
        "müziği durdur", "müziği kapat", "müzik durdur", "müziği duraklat", "şarkıyı durdur", "şarkıyı kapat", "müzik dur",
        "şarkıyı duraklat", "müziği kes", "müzik kapat"
    )
    private val MISSED_PHRASES = setOf(
        "ne kaçırdım", "bir şey kaçırdım", "neler kaçırdım", "bildirimlerim neler"
    )
    private val PANEL_PHRASES = setOf("panomu temizle", "panoyu temizle", "panoyu boşalt", "paneli temizle", "panomu boşalt")

    // "10 dakikalık zamanlayıcı kur", "5 dakika zamanlayıcı", "30 saniye sayaç kur"
    private val TIMER_RE = Regex("^(\\d{1,3}) (dakika|dakikalık|dk|saniye|saniyelik|sn) (zamanlayıcı|sayaç|zamanlayıcıyı|sayacı)( kur| başlat| aç)?$")

    private fun timer(core: String): Int? {
        val m = TIMER_RE.find(core) ?: return null
        val n = m.groupValues[1].toInt()
        if (n <= 0) return null
        val seconds = if (m.groupValues[2].startsWith("sa") || m.groupValues[2] == "sn") n else n * 60
        return seconds.takeIf { it in 1..(3 * 3600) }
    }

    // ---------- Çalıştırma ----------

    /**
     * Eşleşen komutu çalıştırır. Başarısızlıkta null döner (Claude'a düşülür).
     * Başarılı komut FeatureLog'a hem gerçek araç adıyla hem de "refleks" sayacıyla yazılır.
     */
    fun run(app: Context, m: Match, channel: String): Reply? {
        val reply = try {
            when (m.kind) {
                Kind.TIME -> Reply(timeSpeech(Date()), null)
                Kind.WEATHER -> {
                    val out = WeatherTool().run(JSONObject().put("place", "İstanbul").put("days", 1))
                    Reply(weatherSpeech(out) ?: return null, "get_weather")
                }
                Kind.MUSIC_PAUSE -> {
                    pauseMusic(app)
                    Reply("Müzik durduruldu.", null)
                }
                Kind.TIMER -> {
                    val out = TimerTool(app).run(JSONObject().put("seconds", m.seconds))
                    if (out.startsWith("Geçersiz")) return null
                    Reply(timerSpeech(m.seconds), "set_timer")
                }
                Kind.MISSED -> {
                    val out = MissedNotificationsTool(app).run(JSONObject().put("saat", 2))
                    Reply(missedSpeech(out), "kacirdiklarim")
                }
                Kind.PANEL_CLEAR -> {
                    PanelClearTool(app).run(JSONObject())
                    Reply("Pano boşaltıldı.", "panel_clear")
                }
            }
        } catch (e: Exception) {
            AppLog.log("Refleks hatası (${m.kind.label}): ${e.message}")
            return null
        }
        reply.tool?.let { FeatureLog.record(it, reply.ok, channel) }
        FeatureLog.record(FeatureLog.REFLEX, true, channel)
        AppLog.log("Refleks (${m.kind.label}): ${reply.speech}")
        return reply
    }

    /** Claude'un bir sonraki turda görmesi için asistan mesajına eklenen not (tekrar işlem yapmasın). */
    fun actionNote(m: Match, reply: Reply) = "\n[İşlem kaydı: refleks ${m.kind.label} -> ${reply.speech.take(120)}]"

    /** Medya duraklat tuşunu gönderir (YouTube Music dahil çalan uygulama durur). */
    private fun pauseMusic(app: Context) {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
    }

    // ---------- Cevap metinleri (saf, test edilebilir) ----------

    internal fun timeSpeech(now: Date): String = "Saat ${SimpleDateFormat("HH:mm", tr).format(now)}."

    internal fun timerSpeech(seconds: Int): String = when {
        seconds % 60 != 0 -> "$seconds saniyelik zamanlayıcı kuruldu."
        else -> "${seconds / 60} dakikalık zamanlayıcı kuruldu."
    }

    /** WeatherTool çıktısından yalnızca "şu an" cümlesini ve bugünün özetini alır. */
    internal fun weatherSpeech(out: String): String? {
        val start = out.indexOf(" şu an: ")
        if (start < 0) return null
        val place = out.substring(0, start).substringAfterLast(". ").trim()
        val now = out.substring(start + " şu an: ".length).substringBefore(", rüzgar").trim()
        if (place.isEmpty() || now.isEmpty()) return null
        val today = Regex("\\(bugün\\): ([^.]*)\\.").find(out)?.groupValues?.get(1)?.substringBefore(", günün en yüksek")?.trim()
        return "$place şu an $now." + if (today.isNullOrEmpty()) "" else " Bugün $today."
    }

    /** Bildirim listesinden kısa sesli özet: sayı + en yeni üç satır. */
    internal fun missedSpeech(out: String): String {
        val lines = out.lines().filter { it.startsWith("- ") }
        if (lines.isEmpty()) return "Son iki saatte kaçırdığın bir bildirim yok."
        val items = lines.take(3).map { l ->
            val p = l.removePrefix("- ").split(" | ")
            if (p.size >= 3) "${p[1]}: ${p[2].take(80)}" else l.removePrefix("- ").take(80)
        }
        return "Son iki saatte ${lines.size} bildirim var. " + items.joinToString(". ") +
            if (lines.size > 3) ". Gerisini istersen anlatırım." else "."
    }
}
