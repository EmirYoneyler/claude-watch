package com.emir.watchbttest

import android.content.Context
import com.emir.watchbttest.ideas.IdeaInbox
import com.emir.watchbttest.notifications.NotificationStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Gece "rüya" turu: günün görüşmelerini, bildirim özetlerini, iş raporlarını ve mevcut hafızayı tek seferde
 * Claude'a verip hafızayı düzenler (ekle / güncelle / sil / çelişki / yarın sor).
 *
 * Güvenlik: her değişiklik filesDir/dream_log.json'a (önceki haliyle) yazılır ve [undoLast] ile geri alınır;
 * değişiklikler sabah ilk görüşmede Emir'e okunur. Bildirimlerden yalnızca "kimden kaç mesaj" özeti gider,
 * metinleri hiçbir yere kopyalanmaz.
 */
object Dream {

    private const val MAX_DELETES = 5
    private const val MAX_LOG = 30
    private const val DAY_KEEP_MS = 36 * 3_600_000L
    private const val MORNING_TTL_MS = 36 * 3_600_000L

    private lateinit var dir: File
    private lateinit var prefs: android.content.SharedPreferences
    private val dayFmt = SimpleDateFormat("d MMM", Locale("tr", "TR"))

    @Synchronized
    fun init(context: Context) {
        if (::dir.isInitialized) return
        dir = context.applicationContext.filesDir
        prefs = context.applicationContext.getSharedPreferences("claude_dream", Context.MODE_PRIVATE)
    }

    private val ready get() = ::dir.isInitialized
    private val dayFile get() = File(dir, "dream_day.json")
    private val logFile get() = File(dir, "dream_log.json")

    // ---------- Günün dökümü ----------

    /** Biten bir görüşmenin/yazışmanın dökümünü gece turu için biriktirir (36 saat sonra silinir). */
    @Synchronized
    fun logTranscript(source: String, text: String) {
        if (!ready || text.isBlank()) return
        val arr = readArr(dayFile)
        val now = System.currentTimeMillis()
        val kept = JSONArray()
        for (i in 0 until arr.length()) arr.getJSONObject(i).let { if (now - it.optLong("t") < DAY_KEEP_MS) kept.put(it) }
        kept.put(JSONObject().put("t", now).put("src", source).put("text", text.take(8000)))
        while (kept.length() > 40) kept.remove(0)
        dayFile.writeText(kept.toString())
    }

    /** Gece turunu bekleyen görüşme dökümü sayısı (arayüzde gösterilir). */
    fun pendingCount(): Int = if (!ready) 0 else readArr(dayFile).length()

    private fun readArr(f: File): JSONArray = try { if (f.exists()) JSONArray(f.readText()) else JSONArray() } catch (e: Exception) { JSONArray() }

    // ---------- Tur ----------

    class Result(val message: String, val changed: Boolean)

    private const val SYSTEM =
        "Sen Jarvis'in gece hafıza düzenleyicisisin. Emir'in kişisel asistanının hafızasını (kalıcı bilgiler F#, görüşme notları N#) " +
            "ve günün kayıtlarını (sesli/yazılı görüşme dökümleri, bildirim özeti, iş raporları) birlikte okursun. Görevin: " +
            "kalıcı olarak hatırlanmaya değer yeni bilgileri eklemek, değişmiş olanları güncellemek, kesin olarak eskimiş/yanlış kalanları silmek, " +
            "birbiriyle çelişen kayıtları işaretlemek ve yarın Emir'e sorulması gereken az sayıda şeyi önermek. " +
            "KURALLAR: Emin değilsen silme, 'celiski' olarak işaretle. Silme için gerekçe şart; bugün hâlâ geçerli olabilecek bilgiyi silme. " +
            "Önemsiz sohbeti, selamlaşmayı ve tek seferlik ayrıntıyı ekleme. Parola, kod, kart numarası gibi gizli şeyleri asla yazma. " +
            "Her metin kısa, tek cümle, Türkçe olsun. Sadece şu şemada tek bir JSON nesnesi döndür, başka hiçbir şey yazma:\n" +
            "{\"ekle\":[\"metin\"],\"guncelle\":[{\"id\":\"F3\",\"metin\":\"yeni metin\"}],\"sil\":[{\"id\":\"F5\",\"neden\":\"...\"}]," +
            "\"celiski\":[{\"idler\":[\"F1\",\"F2\"],\"not\":\"...\"}],\"yarin_sor\":[\"soru\"],\"kullanildi\":[\"F2\"]}\n" +
            "'kullanildi': günün kayıtlarında geçerliliği görülen kayıtların id'leri. Hiçbir şey yoksa boş listeler döndür."

    /**
     * Turu çalıştırır (arka plan iş parçacığında çağır). Hata olursa fırlatır.
     * [force]: günün kaydı olmasa da mevcut hafızayı düzenle (tekrarları birleştir, çelişki bul) —
     * elle başlatılan tur için; yoksa "kayıt yok" deyip hiçbir şey yapmadığı için çalışmıyor sanılıyordu.
     */
    fun run(context: Context, claude: ClaudeClient, force: Boolean = false): Result =
        try {
            runInner(context, claude, force).also {
                saveLastRun(it.message, it.changed)
                // Sonuç saatte de görünsün (saat kapalıysa açılınca geçmişle gelir)
                if (it.changed || force) WatchLink.record('C', "Gece rüyası: ${it.message}")
            }
        } catch (e: Exception) {
            saveLastRun("Hata: ${e.message}", false)
            throw e
        }

    /** Son turun zamanı ve sonucu (arayüzde gösterilir). */
    fun lastRun(): Pair<Long, String>? {
        if (!ready) return null
        val o = try { JSONObject(prefs.getString("last_run", null) ?: return null) } catch (e: Exception) { return null }
        return o.optLong("t") to o.optString("msg")
    }

    private fun saveLastRun(msg: String, changed: Boolean) {
        if (!ready) return
        val entry = JSONObject().put("t", System.currentTimeMillis()).put("msg", msg).put("changed", changed)
        val runs = try { JSONArray(prefs.getString("runs", "[]")) } catch (e: Exception) { JSONArray() }
        runs.put(entry)
        while (runs.length() > 40) runs.remove(0)
        prefs.edit().putString("last_run", entry.toString()).putString("runs", runs.toString()).apply()
    }

    /** Bütün rüya turları (değişiklik olsun olmasın), en yenisi önce. */
    fun runHistory(): List<JSONObject> {
        if (!ready) return emptyList()
        val runs = try { JSONArray(prefs.getString("runs", "[]")) } catch (e: Exception) { JSONArray() }
        return List(runs.length()) { runs.getJSONObject(it) }.reversed()
    }

    /** Hafızayı değiştiren turların ayrıntılı kaydı (eklenen/güncellenen/silinen), en yenisi önce. */
    @Synchronized
    fun changeLog(): List<JSONObject> {
        if (!ready) return emptyList()
        val arr = readArr(logFile)
        return List(arr.length()) { arr.getJSONObject(it) }.reversed()
    }

    private fun runInner(context: Context, claude: ClaudeClient, force: Boolean): Result {
        init(context)
        Memory.init(context)
        Usage.init(context)
        NotificationStore.init(context)
        IdeaInbox.init(context)

        val started = System.currentTimeMillis()
        // Söz defteri adımı: hata ya da kapalı mod gece turunun geri kalanını etkilemez
        try { extractCommitments(context, claude, started) } catch (e: Exception) { AppLog.log("Söz ayıklama başarısız: ${e.message}") }
        // Yanlış anladım defteri adımı: hata ya da kapalı mod gece turunun geri kalanını etkilemez
        try { learnRules(context, claude, started) } catch (e: Exception) { AppLog.log("Kural önerme başarısız: ${e.message}") }
        val facts = Memory.factEntries()
        val notes = Memory.noteList()
        val day = readArr(dayFile)

        val sb = StringBuilder()
        sb.append("== MEVCUT HAFIZA ==\n")
        facts.forEachIndexed { i, e ->
            sb.append("F${i + 1}: ${e.text} (oluşturuldu ${dayFmt.format(Date(e.created))}, son kullanım ${dayFmt.format(Date(e.lastUsed))})\n")
        }
        notes.forEachIndexed { i, n -> sb.append("N${i + 1}: ${n.take(400)}\n") }

        sb.append("\n== GÜNÜN GÖRÜŞMELERİ ==\n")
        var chars = 0
        var transcripts = 0
        for (i in 0 until day.length()) {
            val o = day.getJSONObject(i)
            val t = o.optString("text")
            if (chars + t.length > 14_000) break
            chars += t.length; transcripts++
            sb.append("--- ${o.optString("src")} (${timeFmt(o.optLong("t"))}) ---\n$t\n")
        }

        val notif = notificationSummary()
        sb.append("\n== KAÇIRILAN BİLDİRİMLERİN ÖZETİ (içerik yok, yalnızca sayı) ==\n").append(notif.ifBlank { "(yok)" }).append('\n')

        val reports = jobReports()
        sb.append("\n== DEVREDİLEN İŞLERİN RAPORLARI ==\n").append(reports.ifBlank { "(yok)" }).append('\n')

        if (transcripts == 0 && notif.isBlank() && reports.isBlank()) {
            if (!force) return Result("İşlenecek yeni kayıt yok; hafıza değişmedi.", false)
            if (facts.isEmpty() && notes.isEmpty()) {
                return Result("Hafızada henüz bir şey yok. Claude ile biraz konuşunca rüya görecek malzeme birikir.", false)
            }
            sb.append("\n(Bugün yeni kayıt yok: yalnızca mevcut hafızayı düzenle — tekrarları birleştir, " +
                "eskimiş olanları işaretle, çelişkileri bul.)\n")
        }

        Usage.beginDream()
        val raw = try {
            claude.complete(Config.MEMORY_MODEL, SYSTEM, sb.toString().take(40_000), 3000)
        } finally {
            Usage.endDream()
        }
        val json = parseJson(raw) ?: throw RuntimeException("Rüya cevabı JSON değil")
        val result = apply(json, facts, notes)
        // İşlenen dökümleri temizle (sonradan eklenenler kalsın)
        synchronized(this) {
            val rest = JSONArray()
            val all = readArr(dayFile)
            for (i in 0 until all.length()) all.getJSONObject(i).let { if (it.optLong("t") > started) rest.put(it) }
            dayFile.writeText(rest.toString())
        }
        return result
    }

    /**
     * Söz defteri adımı: gün içinde klavyeyle yazılan metinlerden süzülmüş söz cümlelerini (yalnızca Emir'in kendi cümleleri;
     * başkasının mesajı yok) Claude'a verir, çıkan sözleri 'teyit et' işaretiyle söz defterine yazar ve işlem günlüğüne kaydeder.
     * Cümle yoksa ya da kayıt dışı mod açıksa Claude çağrılmaz.
     */
    private fun extractCommitments(context: Context, claude: ClaudeClient, now: Long) {
        val inbox = com.emir.watchbttest.commitments.CommitmentInbox.get(context)
        val items = inbox.items().filter { it.time <= now }
        if (items.isEmpty()) return
        if (com.emir.watchbttest.tools.OffRecord.isOn(context)) { inbox.removeUpTo(now); return }
        Usage.beginDream()
        val raw = try {
            claude.complete(Config.MEMORY_MODEL, com.emir.watchbttest.commitments.CommitmentLogic.SYSTEM,
                com.emir.watchbttest.commitments.CommitmentLogic.userPrompt(items.map { it.sentence }, now), 800)
        } finally {
            Usage.endDream()
        }
        val found = com.emir.watchbttest.commitments.CommitmentLogic.parse(raw, now)
        val store = com.emir.watchbttest.commitments.CommitmentStore.get(context)
        val added = found.mapNotNull { store.add(it.to, it.what, it.due, "klavye", it.verify) }
        inbox.removeUpTo(now)
        if (added.isEmpty()) return
        com.emir.watchbttest.tools.CommitmentOps.recordAdd(
            com.emir.watchbttest.tools.ActionJournal.init(context), "soz_ekle",
            "Söz defterine ${added.size} söz eklendi: " + added.joinToString("; ") { it.what }.take(120), added.map { it.id }
        )
        AppLog.log("Söz defteri: ${added.size} yeni söz (${added.count { it.verify }} teyit bekliyor).")
    }

    /**
     * Yanlış anladım defteri adımı: son 24 saatin işlenmemiş kayıtlarından en fazla 3 kısa genel kural önerir ve
     * kurallar.md'ye "onay bekliyor" olarak yazar (Emir sabah onaylamadıkça devreye girmez). En az [com.emir.watchbttest.learning.RuleLogic.MIN_EVENTS]
     * kayıt yoksa Claude çağrılmaz; Claude'un 'kanit' sayısı 2'den azsa öneri atılır (tek olaydan kural çıkmaz).
     * Kayıt dışı mod açıksa kayıtlar silinir.
     */
    private fun learnRules(context: Context, claude: ClaudeClient, now: Long) {
        val log = com.emir.watchbttest.learning.MisunderstandingLog.get(context)
        val entries = log.unlearned().filter { it.time <= now }
        if (entries.isEmpty()) return
        if (com.emir.watchbttest.tools.OffRecord.isOn(context)) { log.clear(); return }
        if (entries.size < com.emir.watchbttest.learning.RuleLogic.MIN_EVENTS) return // az kayıt: bekle, yarın birikebilir
        val book = com.emir.watchbttest.learning.RuleBook.get(context)
        if (book.pending().size >= com.emir.watchbttest.learning.RuleBook.MAX_PENDING ||
            book.approved().size >= com.emir.watchbttest.learning.RuleBook.MAX_APPROVED) return
        Usage.beginDream()
        val raw = try {
            claude.complete(Config.MEMORY_MODEL, com.emir.watchbttest.learning.RuleLogic.SYSTEM,
                com.emir.watchbttest.learning.RuleLogic.userPrompt(entries, book.all().map { it.text }), 600)
        } finally {
            Usage.endDream()
        }
        val added = book.propose(com.emir.watchbttest.learning.RuleLogic.parse(raw))
        log.markLearned(entries.map { it.id })
        AppLog.log("Yanlış anladım defteri: ${entries.size} kayıttan ${added.size} kural önerildi (onay bekliyor).")
    }

    private fun timeFmt(t: Long) = SimpleDateFormat("d MMM HH:mm", Locale("tr", "TR")).format(Date(t))

    /** "WhatsApp – Ayşe: 4 mesaj" gibi; mesaj metinleri dahil değildir. */
    private fun notificationSummary(): String {
        val groups = NotificationStore.recent(24).groupBy { it.app to it.title }
        return groups.entries.sortedByDescending { it.value.size }.take(15)
            .joinToString("\n") { (k, v) -> "${k.first} – ${k.second.ifBlank { "(başlıksız)" }}: ${v.size} mesaj" }
    }

    /** Son ~36 saatte gelen iş sonuçları (başlık, durum, kısa özet). */
    private fun jobReports(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val cutoff = fmt.format(Date(System.currentTimeMillis() - DAY_KEEP_MS))
        return IdeaInbox.prs().filter { it.optString("created_at").take(16) >= cutoff }.takeLast(10).joinToString("\n") {
            "- '${it.optString("title")}' (${it.optString("repo").ifBlank { "rapor" }}, durum ${it.optString("status")}): " +
                it.optString("summary").take(300)
        }
    }

    private fun parseJson(raw: String): JSONObject? = try {
        val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
        if (a < 0 || b <= a) null else JSONObject(raw.substring(a, b + 1))
    } catch (e: Exception) { null }

    // ---------- Uygulama ----------

    /** Cevabı hafızaya uygular, günlüğe yazar, sabah notunu hazırlar. [facts]/[notes]: modelin gördüğü sıra. */
    internal fun apply(json: JSONObject, facts: List<Memory.Entry>, notes: List<String>): Result {
        val now = System.currentTimeMillis()
        val curFacts = facts.map { it.text }.toMutableList()
        val curNotes = notes.toMutableList()
        val created = HashMap<String, Long>().apply { facts.forEach { put(it.text, it.created) } }
        val applied = JSONArray()
        val newMeta = HashMap<String, Long>()

        fun idx(id: String): Pair<Char, Int>? {
            val m = Regex("^([FN])(\\d+)$").find(id.trim().uppercase()) ?: return null
            return m.groupValues[1][0] to m.groupValues[2].toInt() - 1
        }

        // Güncelle
        val updates = json.optJSONArray("guncelle") ?: JSONArray()
        for (i in 0 until updates.length()) {
            val u = updates.optJSONObject(i) ?: continue
            val (kind, k) = idx(u.optString("id")) ?: continue
            val text = u.optString("metin").trim().take(300)
            if (text.isEmpty()) continue
            val list = if (kind == 'F') facts else null
            if (kind == 'F' && k in facts.indices) {
                val old = facts[k].text
                val pos = curFacts.indexOf(old)
                if (pos >= 0 && text != old) {
                    curFacts[pos] = text; newMeta[text] = created[old] ?: now
                    applied.put(op("guncelle", "F", old, text, created[old]))
                }
            } else if (kind == 'N' && k in notes.indices) {
                val old = notes[k]
                val pos = curNotes.indexOf(old)
                if (pos >= 0 && text != old) { curNotes[pos] = text; applied.put(op("guncelle", "N", old, text, null)) }
            }
            if (list == null) continue
        }

        // Sil (en fazla MAX_DELETES, gerekçeli)
        val dels = json.optJSONArray("sil") ?: JSONArray()
        var deleted = 0
        for (i in 0 until dels.length()) {
            if (deleted >= MAX_DELETES) break
            val d = dels.optJSONObject(i) ?: continue
            if (d.optString("neden").isBlank()) continue
            val (kind, k) = idx(d.optString("id")) ?: continue
            if (kind == 'F' && k in facts.indices) {
                val old = facts[k].text
                if (curFacts.remove(old)) { deleted++; applied.put(op("sil", "F", old, "", created[old]).put("neden", d.optString("neden").take(200))) }
            } else if (kind == 'N' && k in notes.indices) {
                val old = notes[k]
                if (curNotes.remove(old)) { deleted++; applied.put(op("sil", "N", old, "", null).put("neden", d.optString("neden").take(200))) }
            }
        }

        // Ekle
        val adds = json.optJSONArray("ekle") ?: JSONArray()
        for (i in 0 until adds.length()) {
            val t = adds.optString(i).trim().take(300)
            if (t.isEmpty() || curFacts.any { it.equals(t, true) }) continue
            curFacts.add(t); newMeta[t] = now
            applied.put(op("ekle", "F", "", t, now))
        }
        val trimmed = curFacts.size - 40
        if (trimmed > 0) curFacts.subList(0, trimmed).clear() // Memory.MAX_FACTS ile uyumlu: en eskiler düşer

        // Kullanım tarihi
        val used = json.optJSONArray("kullanildi") ?: JSONArray()
        val usedTexts = HashSet<String>()
        for (i in 0 until used.length()) {
            val (kind, k) = idx(used.optString(i)) ?: continue
            if (kind == 'F' && k in facts.indices) usedTexts.add(facts[k].text)
        }

        val conflicts = ArrayList<String>()
        val cs = json.optJSONArray("celiski") ?: JSONArray()
        for (i in 0 until cs.length()) {
            val c = cs.optJSONObject(i) ?: continue
            val ids = c.optJSONArray("idler") ?: JSONArray()
            val texts = (0 until ids.length()).mapNotNull { j ->
                idx(ids.optString(j))?.let { (kind, k) -> if (kind == 'F') facts.getOrNull(k)?.text else notes.getOrNull(k)?.take(120) }
            }
            conflicts.add((if (texts.isNotEmpty()) texts.joinToString(" ↔ ") + ": " else "") + c.optString("not").take(200))
        }
        val ask = (0 until (json.optJSONArray("yarin_sor")?.length() ?: 0)).map { json.optJSONArray("yarin_sor")!!.optString(it).trim() }
            .filter { it.isNotEmpty() }.take(3)

        val changed = applied.length() > 0
        if (changed) {
            // Günlük önce yazılır: yazılamazsa hafızaya dokunulmaz
            val entry = JSONObject().put("time", now).put("ops", applied).put("undone", false)
            appendLog(entry)
            Memory.replaceAll(curFacts, curNotes)
            curFacts.forEach { f -> Memory.setMeta(f, newMeta[f] ?: created[f] ?: now, if (f in usedTexts || f in newMeta) now else facts.firstOrNull { it.text == f }?.lastUsed ?: now) }
        } else {
            usedTexts.forEach { Memory.touch(it) }
        }

        val morning = morningText(applied, conflicts, ask)
        if (morning.isNotBlank()) prefs.edit().putString("morning", JSONObject().put("t", now).put("text", morning).toString()).apply()
        AppLog.log("Rüya bitti: ${applied.length()} değişiklik, ${conflicts.size} çelişki, ${ask.size} soru.")
        return Result(if (morning.isBlank()) "Rüya bitti; değişiklik yok." else "Rüya bitti. $morning", changed)
    }

    private fun op(kind: String, what: String, before: String, after: String, created: Long?): JSONObject =
        JSONObject().put("op", kind).put("kind", what).put("before", before).put("after", after).put("created", created ?: 0L)

    private fun morningText(applied: JSONArray, conflicts: List<String>, ask: List<String>): String {
        val parts = ArrayList<String>()
        fun ops(name: String) = (0 until applied.length()).map { applied.getJSONObject(it) }.filter { it.optString("op") == name }
        ops("ekle").take(4).forEach { parts.add("Yeni öğrendim: ${it.optString("after")}.") }
        ops("guncelle").take(3).forEach { parts.add("Güncelledim: '${it.optString("before").take(80)}' yerine '${it.optString("after").take(120)}'.") }
        ops("sil").take(3).forEach { parts.add("Eskidi diye sildim: '${it.optString("before").take(100)}' (${it.optString("neden")}).") }
        conflicts.take(2).forEach { parts.add("Çelişki var, hangisi doğru: $it") }
        ask.take(2).forEach { parts.add("Sormak istediğim: $it") }
        return parts.joinToString(" ")
    }

    /** Sabah notu bir kez verilir (36 saat içinde); alınınca silinir. */
    fun takeMorningNote(): String? {
        if (!ready) return null
        val raw = prefs.getString("morning", null) ?: return null
        val o = try { JSONObject(raw) } catch (e: Exception) { return null }
        prefs.edit().remove("morning").apply()
        if (System.currentTimeMillis() - o.optLong("t") > MORNING_TTL_MS) return null
        return o.optString("text").ifBlank { null }
    }

    // ---------- Değişiklik günlüğü ve geri alma ----------

    @Synchronized
    private fun appendLog(entry: JSONObject) {
        val arr = readArr(logFile)
        val out = JSONArray()
        val start = maxOf(0, arr.length() - (MAX_LOG - 1))
        for (i in start until arr.length()) out.put(arr.get(i))
        out.put(entry)
        logFile.writeText(out.toString())
    }

    /** En son geri alınmamış gece değişikliklerini tersine çevirir; geri alınan işlem sayısını döndürür. */
    @Synchronized
    fun undoLast(): Int {
        if (!ready) return 0
        val arr = readArr(logFile)
        var target = -1
        for (i in arr.length() - 1 downTo 0) if (!arr.getJSONObject(i).optBoolean("undone")) { target = i; break }
        if (target < 0) return 0
        val entry = arr.getJSONObject(target)
        val ops = entry.getJSONArray("ops")
        val facts = Memory.factEntries().map { it.text }.toMutableList()
        val notes = Memory.noteList().toMutableList()
        val restoreMeta = HashMap<String, Long>()
        var n = 0
        for (i in ops.length() - 1 downTo 0) {
            val o = ops.getJSONObject(i)
            val list = if (o.optString("kind") == "F") facts else notes
            val before = o.optString("before"); val after = o.optString("after")
            when (o.optString("op")) {
                "ekle" -> if (list.remove(after)) n++
                "guncelle" -> { val p = list.indexOf(after); if (p >= 0) { list[p] = before; n++ } }
                "sil" -> if (before !in list) { list.add(before); n++ }
            }
            if (o.optString("kind") == "F" && o.optLong("created") > 0 && before.isNotEmpty()) restoreMeta[before] = o.optLong("created")
        }
        Memory.replaceAll(facts, notes)
        restoreMeta.forEach { (f, c) -> if (f in facts) Memory.setMeta(f, c, System.currentTimeMillis()) }
        entry.put("undone", true)
        logFile.writeText(arr.toString())
        prefs.edit().remove("morning").apply()
        AppLog.log("Rüya değişiklikleri geri alındı ($n işlem).")
        return n
    }

    // ---------- Zamanlama ----------

    /** Bir sonraki 03:00'e kadar kalan süre (ms). */
    fun delayUntilThree(now: Long = System.currentTimeMillis()): Long {
        val c = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 3); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis - now
    }
}
