package com.emir.watchbttest

import com.emir.watchbttest.Reflex.Kind
import com.emir.watchbttest.usage.FeatureLog
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Calendar

class ReflexTest {

    private fun kind(s: String) = Reflex.match(s)?.kind

    @Test fun matchesRealSentences() {
        val cases = listOf(
            "saat kaç" to Kind.TIME,
            "Saat kaç?" to Kind.TIME,
            "saat kaç oldu" to Kind.TIME,
            "lütfen saati söyle" to Kind.TIME,
            "şu an saat kaç" to Kind.TIME,
            "hava nasıl" to Kind.WEATHER,
            "Hava nasıl?" to Kind.WEATHER,
            "bugün hava nasıl" to Kind.WEATHER,
            "hava durumu" to Kind.WEATHER,
            "hey Jarvis hava durumunu söyle" to Kind.WEATHER,
            "müziği durdur" to Kind.MUSIC_PAUSE,
            "Müziği durdur." to Kind.MUSIC_PAUSE,
            "müziği kapat" to Kind.MUSIC_PAUSE,
            "şarkıyı durdur" to Kind.MUSIC_PAUSE,
            "lütfen müziği durdur" to Kind.MUSIC_PAUSE,
            "müziği duraklat" to Kind.MUSIC_PAUSE,
            "10 dakikalık zamanlayıcı kur" to Kind.TIMER,
            "5 dakika zamanlayıcı" to Kind.TIMER,
            "30 saniye sayaç kur" to Kind.TIMER,
            "ne kaçırdım" to Kind.MISSED,
            "ne kaçırdım?" to Kind.MISSED,
            "panomu temizle" to Kind.PANEL_CLEAR
        )
        cases.forEach { (text, k) -> assertEquals("'$text'", k, kind(text)) }
    }

    @Test fun timerSeconds() {
        assertEquals(600, Reflex.match("10 dakikalık zamanlayıcı kur")?.seconds)
        assertEquals(30, Reflex.match("30 saniye sayaç kur")?.seconds)
        assertNull(Reflex.match("0 dakika zamanlayıcı"))
        assertNull(Reflex.match("999 dakika zamanlayıcı")) // 3 saati aşan Claude'a kalır
    }

    @Test fun negativesAndCompoundsGoToClaude() {
        val cases = listOf(
            "müziği durdurma",
            "müziği kapatma",
            "müziği durdur ve yarın 9'a alarm kur",
            "müziği durdur sonra hava nasıl",
            "saat kaç ve hava nasıl",
            "yarın hava nasıl",
            "Ankara'da hava nasıl",
            "hafta sonu hava nasıl olacak",
            "saati söyleme",
            "10 dakikalık zamanlayıcı kurma",
            "10 dakika sonra beni ara",
            "yarın 7 buçuğa alarm kur",
            "müziği durdur ama sesi açık bırak",
            "hava nasıl olursa olsun bugün dışarı çıkacağım"
        )
        cases.forEach { assertNull("'$it' Claude'a gitmeliydi", Reflex.match(it)) }
    }

    @Test fun unrelatedSentencesAreNotMatched() {
        val cases = listOf(
            "bana bir fikir ver",
            "saat kaçta toplantım var",
            "Tarkan'dan bir şarkı çal",
            "ne yapıyorsun",
            "kim yazdı",           // bildirim araması Claude'a: kişi/uygulama gerekebilir
            "bugün ne kadar harcadım",
            "kapat"
        )
        // "kim yazdı" refleks değil: kalıp listesinde yok
        cases.forEach { assertNull("'$it' eşleşmemeli", Reflex.match(it)) }
    }

    @Test fun emptyAndLongInputs() {
        assertNull(Reflex.match(""))
        assertNull(Reflex.match("   "))
        assertNull(Reflex.match("saat kaç " + "bir iki üç dört beş altı yedi sekiz"))
    }

    @Test fun speechTexts() {
        val c = Calendar.getInstance().apply { set(2026, 10, 20, 9, 5, 0) }
        assertEquals("Saat 09:05.", Reflex.timeSpeech(c.time))
        assertEquals("10 dakikalık zamanlayıcı kuruldu.", Reflex.timerSpeech(600))
        assertEquals("30 saniyelik zamanlayıcı kuruldu.", Reflex.timerSpeech(30))
    }

    @Test fun weatherSpeechTakesNowAndToday() {
        val out = "Canlı veri, ölçüm saati 14:00. İstanbul şu an: 18°C, hissedilen 17°C, parçalı bulutlu, rüzgar 12 km/sa, nem %60, " +
            "şu anki UV 2 (güneş batınca UV sıfıra iner). 20 Kasım Cuma (bugün): 12 ile 19°C arası, parçalı bulutlu, yağış ihtimali %10, günün en yüksek UV'si 3. "
        assertEquals(
            "İstanbul şu an 18°C, hissedilen 17°C, parçalı bulutlu. Bugün 12 ile 19°C arası, parçalı bulutlu, yağış ihtimali %10.",
            Reflex.weatherSpeech(out)
        )
        assertNull(Reflex.weatherSpeech("beklenmeyen çıktı"))
    }

    @Test fun missedSpeechSummarises() {
        val out = "Son 2 saatte 4 bildirim:\n- 20 Kas 10:00 | WhatsApp | Ayşe: Nerdesin\n- 20 Kas 09:50 | Gmail | Okul: Duyuru\n" +
            "- 20 Kas 09:40 | Kargo | Yolda: Paketin\n- 20 Kas 09:30 | X | Y: Z"
        val s = Reflex.missedSpeech(out)
        assertTrue(s.startsWith("Son iki saatte 4 bildirim var."))
        assertTrue(s.contains("WhatsApp: Ayşe: Nerdesin"))
        assertTrue(s.contains("Gerisini istersen"))
        assertEquals("Son iki saatte kaçırdığın bir bildirim yok.", Reflex.missedSpeech("Son 2 saatte kayıtlı bildirim yok."))
    }

    @Test fun reflexCounterIsSeparateFromToolCounts() {
        val dir = createTempDir("reflex")
        FeatureLog.init(File(dir, "log.tsv"), File(dir, "tools.txt"))
        FeatureLog.record("get_weather", true, FeatureLog.VOICE)
        FeatureLog.record(FeatureLog.REFLEX, true, FeatureLog.VOICE)
        FeatureLog.record(FeatureLog.REFLEX, true, FeatureLog.TEXT)
        assertEquals(2, FeatureLog.reflexCount())
        assertEquals(mapOf("get_weather" to 1), FeatureLog.counts())
        assertEquals(mapOf("voice" to 1), FeatureLog.channelCounts())
    }
}
