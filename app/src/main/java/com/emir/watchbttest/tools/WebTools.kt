package com.emir.watchbttest.tools

import android.content.Context
import com.emir.watchbttest.AppLog
import com.emir.watchbttest.Config
import com.emir.watchbttest.PhotoToWatch
import com.emir.watchbttest.ideas.GitHub
import org.json.JSONObject
import java.net.URI

/**
 * Jarvis'in web eli (ilk sürüm: yalnızca salt okunan işler).
 *
 * İş, idea-scout'taki "Claude gorevi" akışına normal bir iş olarak gider; görev metni [MARKER] ile başlar.
 * Böylece telefon bir işin web işi olduğunu jobs.json'daki "task" alanından tanır. Bulutta tarayıcıyı süren
 * taraf docs/web-eli/README.md'de anlatılır. Şifre, oturum ya da çerez bu metne HİÇBİR zaman girmez.
 */
object WebJobs {

    const val MARKER = "[WEB-ELİ]"

    fun isWeb(job: JSONObject) = job.optString("task").startsWith(MARKER)

    /** Giriş/şifre/oturum ya da geri dönüşsüz işlem isteyen metinleri ilk sürümde reddetmek için. */
    private val BLOCKED = listOf(
        "şifre", "sifre", "parola", "password", "çerez", "cerez", "cookie", "oturum aç", "oturum ac", "giriş yap",
        "giris yap", "login", "token", "otp", "sms kodu", "kart numara", "cvv", "iban",
        "iptal et", "aboneliği iptal", "öde", "satın al", "sipariş ver", "gönder", "formu doldur", "kayıt ol", "üye ol"
    )

    /** Hata mesajı döner; sorun yoksa null. Yalnızca http(s) ve açık adres kabul edilir. */
    fun check(url: String, what: String): String? {
        val low = (url + " " + what).lowercase(java.util.Locale("tr"))
        BLOCKED.firstOrNull { low.contains(it) }?.let {
            return "Web eli ilk sürümde yalnızca salt okunan işler yapar; giriş, şifre, form gönderme, ödeme ya da iptal içeremez ('$it'). " +
                "Emir'e bunu söyle ve istersen sadece bilgiye bakmayı öner."
        }
        val u = try { URI(url.trim()) } catch (e: Exception) { return "Adres geçersiz." }
        if (u.scheme !in setOf("http", "https") || u.host.isNullOrBlank()) return "Adres https:// ile başlayan bir site olmalı."
        if (u.userInfo != null) return "Adreste kullanıcı adı/şifre olamaz."
        val h = u.host.lowercase()
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".internal") || Regex("^[0-9.]+$").matches(h) || h.contains(":")) {
            return "Yalnızca genel internet siteleri açılır."
        }
        return null
    }

    /** Bulutta çalışacak Claude Code'a verilen görev: kurallar sabit, Emir'in isteği altında. */
    fun buildTask(url: String, what: String): String =
        "$MARKER Bir internet sitesine gir ve SALT OKUNAN bir işi yap: $what\n" +
            "Site: $url\n\n" +
            "Kurallar (kesin):\n" +
            "1) Tarayıcıyı (Playwright) kullan. Her adımdan sonra ekran görüntüsü al ve out/shots/ altına adım sırasıyla (01.png, 02.png ...) kaydet; en kritik görüntünün yolunu özetinde ver.\n" +
            "2) Giriş yapma, şifre ya da çerez isteme/yazma, kayıt olma. Site giriş istiyorsa dur ve özet dosyasına 'giriş gerekiyor' yaz.\n" +
            "3) Form gönderme, iptal, ödeme, sipariş, satın alma gibi geri dönüşsüz bir tık GEREKİYORSA o tıktan ÖNCE dur: ekran görüntüsü al, soru dosyasına 'şunu yapayım mı?' diye tek kısa soru yaz (ekran görüntüsünün yolunu soru dosyasına ve iş kaydına koy) ve çık. " +
            "Devam işinde Emir'in cevabı açıkça 'evet' değilse o tıkı YAPMA.\n" +
            "4) Şifre, oturum, çerez, kişisel bilgi (TC no, kart, adres) rapora, özete, soruya ya da ekran görüntüsü dosya adına yazılmasın; ekran görüntüsünde böyle bir alan varsa o görüntüyü kaydetme.\n" +
            "5) Site seni engellerse (403, bot koruması, doğrulama kutusu/captcha, yurt dışı adresi reddi) aşmaya çalışma; ne gördüğünü ve ekran görüntüsünü özette anlat ve dur.\n" +
            "6) Sonucu (ör. kargonun durumu, boş randevu saatleri) sade Türkçe yaz; bulamadıysan uydurma."

    /** İşin sorusuna eşlik eden ekran görüntüsünü (jobs.json'daki "screenshot" yolu) indirip saate yollar. Arka planda çağır. */
    fun sendShotToWatch(context: Context, job: JSONObject): Boolean {
        val path = job.optString("screenshot").trim().trimStart('/')
        if (path.isEmpty() || path.contains("..")) return false
        val bytes = try { GitHub.requestBytes("/repos/${Config.SCOUT_REPO}/contents/$path") } catch (e: Exception) { null }
        if (bytes == null) {
            AppLog.log("Web eli: ekran görüntüsü indirilemedi.")
            return false
        }
        val ok = PhotoToWatch.sendBytes(context, bytes)
        AppLog.log(if (ok) "Web eli: ekran görüntüsü saate gönderildi." else "Web eli: saat bağlı değil, ekran görüntüsü gitmedi.")
        return ok
    }
}

/** Bir internet sitesinde salt okunan iş başlatır (kargo takibi, sayfadaki fiyat/randevu boşluğu). */
class StartWebJobTool : AssistantTool {
    override val name = "start_web_job"
    override val description =
        "Bulutta gerçek bir tarayıcıyla bir internet sitesine girip SALT OKUNAN bir işi yapar (ör. kargo takip sayfasına bakmak, " +
            "bir sayfadaki fiyat ya da randevu boşluğunu okumak). Her adımın ekran görüntüsü kaydedilir; 5-30 dakikada biter, telefon arar. " +
            "Giriş/şifre gerektiren işler, form gönderme, iptal ve ödeme YAPILAMAZ (şimdilik); Emir isterse bunu söyle. " +
            "Bir geri dönüşsüz tık gerekirse iş durur, ekran görüntüsünü saate yollar ve Emir'e sorar (answer_job ile cevaplanır). " +
            "Türk siteleri bot koruması koyabilir; engellenirse iş bunu söyler. Sonuçlar ana ekran → Web eli sayfasında durur. " +
            "Şifre ya da oturum bilgisini ASLA task'a yazma."
    override val inputSchema = objectSchema(
        "url" to stringProp("Girilecek sitenin tam adresi (https://...)"),
        "what" to stringProp("Sitede yapılacak salt okunan iş, sade Türkçe (ör. 'şu takip numaralı kargonun durumunu oku')"),
        required = listOf("url", "what")
    )
    override val needsConfirmation = true

    override fun confirmationQuestion(input: JSONObject): String =
        "${input.optString("url").substringAfter("://").substringBefore('/').take(40)} sitesine bakıp işi yapmak için " +
            "arka planda başlatıyorum, bitince seni ararım. Onaylıyor musun?"

    override fun run(input: JSONObject): String {
        val url = input.optString("url").trim()
        val what = input.optString("what").trim().take(500)
        if (what.isEmpty()) return "İş tarifi boş; Emir'e sitede ne yapılacağını sor."
        WebJobs.check(url, what)?.let { return it }
        val host = try { URI(url).host.removePrefix("www.") } catch (e: Exception) { url.take(30) }
        val ok = startJob(WebJobs.buildTask(url, what), title = "Web: ${host.take(30)} · ${what.take(25)}")
        return if (ok) "Web işi başlatıldı. Emir'e bitince arayacağını söyle; ekran görüntüleri ana ekran → Web eli sayfasında. " +
            "Site giriş isterse ya da engellerse iş bunu bildirir."
        else "İş başlatılamadı; GitHub ayarlarında bir eksik var (token izinleri ya da secret'lar). Emir'e kısaca söyle."
    }
}
