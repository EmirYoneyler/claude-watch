package com.emir.watchbttest.tools

import android.content.Context
import com.emir.watchbttest.hands.Hands
import com.emir.watchbttest.usage.FeatureLog
import com.emir.watchbttest.watches.WatchLogic
import com.emir.watchbttest.watches.WatchStore
import com.emir.watchbttest.watches.WatchWorker
import org.json.JSONObject
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val WHERE = "Nöbetler telefondaki Claude Watch uygulamasında Ana ekran → Nöbet sayfasında; orada okunur, 'şimdi bak' denir ve silinir."

private fun host(url: String) = try { URI(url).host.orEmpty().removePrefix("www.") } catch (e: Exception) { url.take(30) }

private fun ago(t: Long, now: Long): String {
    if (t <= 0) return "henüz bakılmadı"
    val m = (now - t) / 60_000
    return when {
        m < 2 -> "az önce"
        m < 90 -> "$m dakika önce"
        m < 36 * 60 -> "${m / 60} saat önce"
        else -> SimpleDateFormat("d MMM", Locale("tr", "TR")).format(Date(t))
    }
}

/**
 * "Şu olursa haber ver" nöbeti kurar. Claude, Emir'in isteğini tek cümlelik KONTROL EDİLEBİLİR bir ölçüte çevirir;
 * Emir sesle onaylar (onay sorusu ölçütü ve aralığı okur). Kontrolü arka plandaki WatchWorker yapar.
 */
class WatchCreateTool(private val app: Context, private val store: () -> WatchStore, private val journal: () -> ActionJournal) : AssistantTool {

    override val name = "nobet_kur"
    override val description =
        "Emir 'şu olursa haber ver' dediğinde (ör. 'Youthall'da Go stajı çıkarsa haber ver', 'bu ürün 2.000 liranın altına düşerse söyle', " +
            "'hocanın sayfasında not açıklanırsa bildir') bir NÖBET kurar: telefon arka planda belli aralıkla (en az 1 saatte bir) sayfaya bakar, " +
            "küçük bir modelle ölçütü değerlendirir ve YALNIZCA durum gerçekten değişince bildirim yollar (saate de gelir); important=true ise Emir'i arar. " +
            "ÖNCE istenen şeyi tek cümlelik, sayfaya bakınca evet/hayır diye cevaplanabilir bir ölçüte çevir (criterion; ör. 'Youthall staj listesinde başlığında Go ya da Golang geçen yeni bir ilan var') ve belirsizse Emir'e sor; " +
            "onay sorusu bu ölçütü Emir'e sesle okur. yontem=web: telefon HERKESE AÇIK bir sayfayı (https adresi) kendisi okur; giriş/şifre isteyen ya da yalnızca JavaScript ile yüklenen sayfalarda çalışmaz " +
            "ve nöbet bunu 'kontrol edemedim' diye bildirir. Böyle bir sayfa için önce hand_create ile sayfayı okuyan bir el yaz, sonra yontem=el, hedef=elin adı ver. " +
            "Aralık en az ${WatchLogic.MIN_INTERVAL_MIN} dakika (varsayılan ${WatchLogic.DEFAULT_INTERVAL_MIN}), süre varsayılan ${WatchLogic.DEFAULT_DAYS} gün (en çok ${WatchLogic.MAX_DAYS}); en çok ${WatchLogic.MAX_WATCHES} nöbet. " +
            "important=true yalnızca Emir 'önemli', 'ara', 'kaçırmayayım' derse. Kurulunca ilk bakış birkaç dakika içinde yapılır; koşul zaten sağlanıyorsa hemen haber verilir. " +
            "Telefon uykudaysa kontrol gecikebilir; kesin saat sözü verme. $WHERE"
    override val inputSchema = objectSchema(
        "soru" to stringProp("Emir'in isteği kendi sözleriyle, kısa"),
        "criterion" to stringProp("Tek cümlelik, kontrol edilebilir ölçüt (sayfaya bakınca evet/hayır cevaplanır)"),
        "yontem" to stringProp("web (herkese açık sayfa) ya da el (Jarvis'in yazdığı elin çıktısı)"),
        "hedef" to stringProp("web: https:// ile başlayan sayfa adresi; el: elin adı (hand_list'teki)"),
        "aralik_dakika" to intProp("Kaç dakikada bir bakılsın (en az ${WatchLogic.MIN_INTERVAL_MIN}); boşsa ${WatchLogic.DEFAULT_INTERVAL_MIN}"),
        "gun" to intProp("Nöbet kaç gün sürsün (en çok ${WatchLogic.MAX_DAYS}); boşsa ${WatchLogic.DEFAULT_DAYS}"),
        "important" to JSONObject().put("type", "boolean").put("description", "true: koşul olunca Emir'i ara (yalnızca Emir isterse)"),
        required = listOf("soru", "criterion", "yontem", "hedef")
    )
    override val needsConfirmation = true
    override val keepOutputInHistory = false

    private class Spec(val soru: String, val criterion: String, val method: String, val target: String, val interval: Int, val days: Int, val important: Boolean)

    private fun spec(i: JSONObject) = Spec(
        i.optString("soru").trim(), i.optString("criterion").trim(), i.optString("yontem").trim().lowercase(Locale.ROOT),
        i.optString("hedef").trim(), WatchLogic.clampInterval(i.optInt("aralik_dakika", 0)), WatchLogic.clampDays(i.optInt("gun", 0)),
        i.optBoolean("important")
    )

    /** Sorun varsa Claude'a/Emir'e söylenecek neden; yoksa null. */
    private fun problem(s: Spec): String? {
        if (s.criterion.length < 8) return "Ölçüt çok kısa; Emir'e tam olarak neyin olmasını beklediğini sor."
        if (s.method != WatchStore.WEB && s.method != WatchStore.HAND) return "yontem 'web' ya da 'el' olmalı."
        if (s.method == WatchStore.WEB) {
            WebJobs.check(s.target, "")?.let { return it }
        } else if (Hands.store(app).get(s.target.removePrefix("el_")) == null) {
            return "'${s.target}' adında el yok. Önce hand_create ile sayfayı okuyan bir el yaz (hand_list ile var olanlara bak)."
        }
        if (store().all().count { !WatchLogic.isExpired(it, System.currentTimeMillis()) } >= WatchLogic.MAX_WATCHES) {
            return "En çok ${WatchLogic.MAX_WATCHES} nöbet olur; Emir'e önce birini kaldırmayı öner (nobetleri_listele)."
        }
        return null
    }

    override fun confirmationQuestion(input: JSONObject): String {
        val s = spec(input)
        problem(s)?.let { return "Nöbet kurulamıyor gibi görünüyor: ${it.take(160)} Yine de deneyeyim mi?" }
        val where = if (s.method == WatchStore.WEB) "${host(s.target)} sayfasına" else "'${s.target}' elinin çıktısına"
        return "Nöbet kuruyorum: ${s.criterion.trimEnd('.')}. $where ${WatchLogic.intervalLabel(s.interval)} bakacağım, " +
            "${s.days} gün sürecek. Olunca " + (if (s.important) "seni ararım ve bildirim gönderirim" else "bildirim gönderirim") + ". Onaylıyor musun?"
    }

    override fun undo(entry: ActionJournal.Entry): UndoResult {
        val id = entry.data.optLong("id")
        return if (store().remove(id) != null) UndoResult(true, "Nöbet kaldırıldı.") else UndoResult(true, "Bu nöbet zaten yok.")
    }

    override fun run(input: JSONObject): String {
        val s = spec(input)
        problem(s)?.let { return "Nöbet kurulmadı: $it" }
        val w = store().add(s.soru.ifBlank { s.criterion }, s.criterion, s.method, s.target, s.interval, s.days, s.important)
        journal().record(name, "Nöbet kuruldu: ${s.criterion.take(80)}", JSONObject().put("op", "add").put("id", w.id))
        FeatureLog.record("nobet_kuruldu", true, FeatureLog.VOICE)
        try { WatchWorker.schedule(app); WatchWorker.runSoon(app) } catch (e: Exception) { /* kayıt yapıldı; periyodik iş sonra da kurulur */ }
        return "Nöbet kuruldu (#${w.id}): ${s.criterion}. ${WatchLogic.intervalLabel(w.intervalMin)} bakılacak, ${s.days} gün sürecek" +
            (if (s.important) "; olunca Emir aranacak" else "; olunca bildirim gelecek") +
            ". İlk bakış birkaç dakika içinde yapılır; sayfa okunamazsa (giriş isteyen ya da JavaScript ile yüklenen sayfa) Emir'e 'kontrol edemedim' bildirimi gelir. " +
            "Telefon uykuda ya da pil kısıtındaysa kontrol gecikebilir. $WHERE"
    }

}

class WatchListTool(private val store: () -> WatchStore, private val now: () -> Long = System::currentTimeMillis) : AssistantTool {
    override val name = "nobetleri_listele"
    override val description =
        "Emir'in kurduğu nöbetleri listeler (numara, ölçüt, hangi sayfa, aralık, son kontrol, son durum, kaç kez haber verdi, okunamayanlar). " +
            "'Hangi nöbetlerim var', 'nöbet işe yarıyor mu', 'Youthall nöbeti ne durumda' soruları için. $WHERE"
    override val inputSchema = objectSchema()
    override val keepOutputInHistory = false

    override fun run(input: JSONObject): String {
        val t = now()
        val list = store().all()
        if (list.isEmpty()) return "Hiç nöbet yok. Emir 'şu olursa haber ver' derse nobet_kur ile kurulur."
        return list.joinToString("\n") { w ->
            val status = when {
                WatchLogic.isExpired(w, t) -> "süresi doldu"
                w.lastStatus == WatchStore.ERROR -> "KONTROL EDİLEMİYOR: ${w.lastError}"
                w.lastStatus == WatchStore.LIMIT -> "günlük sınır doldu, yarın devam"
                w.lastStatus == WatchStore.OK -> "son durum: ${w.lastValue.ifBlank { "özet yok" }} (ölçüt ${if (w.lastMet) "sağlanıyor" else "sağlanmıyor"})"
                else -> "ilk bakış bekleniyor"
            }
            "#${w.id} ${w.criterion} | ${if (w.method == WatchStore.WEB) host(w.target) else "el: ${w.target}"} | ${WatchLogic.intervalLabel(w.intervalMin)} | " +
                "son kontrol ${ago(w.lastCheck, t)} | $status | ${w.triggers} kez haber verdi" + if (w.important) " | önemli (arar)" else ""
        }
    }
}

class WatchRemoveTool(private val store: () -> WatchStore, private val journal: () -> ActionJournal) : AssistantTool {
    override val name = "nobeti_kaldir"
    override val description =
        "Bir nöbeti kaldırır (numarasıyla ya da ölçütünden bir sözcükle). 'Youthall nöbetini kaldır', 'artık bakma' için. " +
            "Birden çok eşleşirse hangisi olduğunu sorar. 'Geri al' nöbeti geri getirir. $WHERE"
    override val inputSchema = objectSchema(
        "id" to intProp("nobetleri_listele'deki numara"),
        "ara" to stringProp("Numara yoksa ölçütte geçen sözcük"),
    )

    override fun undo(entry: ActionJournal.Entry): UndoResult {
        val w = entry.data.optJSONObject("before")?.let(WatchStore::fromJson) ?: return UndoResult(false, "Kayıt eksik.")
        return if (store().restore(w)) UndoResult(true, "Nöbet geri geldi.") else UndoResult(true, "Bu numaralı bir nöbet zaten var.")
    }

    override fun run(input: JSONObject): String {
        val s = store()
        val id = input.optLong("id", 0L)
        val q = input.optString("ara").trim().lowercase(Locale("tr"))
        val hits = when {
            id > 0 -> listOfNotNull(s.get(id))
            q.isNotEmpty() -> s.all().filter { (it.criterion + " " + it.question + " " + it.target).lowercase(Locale("tr")).contains(q) }
            else -> return "Hangi nöbet? Numara ya da bir sözcük ver (nobetleri_listele)."
        }
        if (hits.isEmpty()) return "Böyle bir nöbet bulamadım."
        if (hits.size > 1) return "Birden çok nöbet var, hangisi? " + hits.joinToString(" | ") { "#${it.id} ${it.criterion.take(60)}" } + " (numarasıyla söyle)"
        val w = hits[0]
        s.remove(w.id)
        journal().record(name, "Nöbet kaldırıldı: ${w.criterion.take(80)}", JSONObject().put("op", "remove").put("before", WatchStore.toJson(w)))
        return "Nöbet kaldırıldı: ${w.criterion}."
    }
}
