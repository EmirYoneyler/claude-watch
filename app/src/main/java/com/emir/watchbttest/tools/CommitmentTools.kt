package com.emir.watchbttest.tools

import com.emir.watchbttest.commitments.CommitmentLogic
import com.emir.watchbttest.commitments.CommitmentStore
import org.json.JSONArray
import org.json.JSONObject

private const val WHERE = "Söz defteri telefondaki Claude Watch uygulamasında Ana ekran → Söz defteri sayfasında; orada okunur, kapatılır, ertelenir ve silinir."

/** Söz defteri araçlarının ortak yardımcıları: kayıt bulma ve geri alma. */
object CommitmentOps {

    fun line(e: CommitmentStore.Entry, now: Long): String =
        "#${e.id} " + (if (e.to.isNotBlank()) "${e.to}: " else "") + e.what + " — ${CommitmentLogic.dueLabel(e.due, now)}" +
            (if (e.verify) " (teyit et: emin değilim)" else "")

    /** id ya da kişi adıyla tek bir açık söz bulur. Birden çok eşleşirse null döner ve [ask] listeyi anlatır. */
    class Pick(val entry: CommitmentStore.Entry?, val message: String?)

    fun pick(store: CommitmentStore, id: Long, kime: String, now: Long): Pick {
        if (id > 0) {
            val e = store.find(id)?.takeIf { it.open } ?: return Pick(null, "$id numaralı açık bir söz yok.")
            return Pick(e, null)
        }
        val list = if (kime.isBlank()) store.open() else store.openFor(kime)
        return when {
            list.isEmpty() -> Pick(null, if (kime.isBlank()) "Açık söz yok." else "$kime için açık bir söz bulamadım.")
            list.size == 1 -> Pick(list[0], null)
            else -> Pick(null, "Birden çok söz var, hangisi? " + list.take(6).joinToString(" | ") { line(it, now) } + " (numarasıyla söyle)")
        }
    }

    private fun snap(e: CommitmentStore.Entry) = JSONObject().put("id", e.id).put("to", e.to).put("what", e.what).put("due", e.due)
        .put("src", e.source).put("st", e.status).put("verify", e.verify).put("created", e.created).put("closed", e.closedAt)

    private fun fromSnap(o: JSONObject) = CommitmentStore.Entry(o.optLong("id"), o.optString("to"), o.optString("what"), o.optLong("due"),
        o.optString("src"), o.optString("st", CommitmentStore.OPEN), o.optBoolean("verify"), o.optLong("created"), o.optLong("closed"))

    /** Eski halleri günlüğe yazar ("restore" kaydı). */
    fun recordRestore(journal: ActionJournal, tool: String, summary: String, before: List<CommitmentStore.Entry>) =
        journal.record(tool, summary, JSONObject().put("op", "restore").put("items", JSONArray().also { a -> before.forEach { a.put(snap(it)) } }))

    /** Eklenen sözleri günlüğe yazar ("add" kaydı); geri almak onları siler. */
    fun recordAdd(journal: ActionJournal, tool: String, summary: String, ids: List<Long>) =
        journal.record(tool, summary, JSONObject().put("op", "add").put("ids", JSONArray(ids)))

    fun undo(store: CommitmentStore, entry: ActionJournal.Entry): UndoResult {
        val d = entry.data
        return when (d.optString("op")) {
            "add" -> {
                val ids = d.optJSONArray("ids") ?: JSONArray()
                var n = 0
                for (i in 0 until ids.length()) if (store.remove(ids.optLong(i))) n++
                UndoResult(true, if (n > 0) "$n söz defterden silindi." else "Bu sözler zaten silinmiş.")
            }
            "restore" -> {
                val items = d.optJSONArray("items") ?: JSONArray()
                var n = 0
                for (i in 0 until items.length()) if (store.restore(fromSnap(items.getJSONObject(i)))) n++
                UndoResult(true, if (n > 0) "$n söz eski haline döndü." else "Söz defterinde bu kayıt artık yok.")
            }
            else -> UndoResult(false, "Bu kayıt tanınmadı.")
        }
    }
}

class CommitmentListTool(private val store: () -> CommitmentStore, private val now: () -> Long = System::currentTimeMillis) : AssistantTool {
    override val name = "sozlerim"
    override val description =
        "Emir'in verdiği sözleri (kime, ne, son tarih) listeler: 'kime ne söz verdim', 'Ahmet'e ne söz verdim', 'bugün neyi yapacaktım'. " +
            "Sözler Jarvis klavyesiyle yazdıklarından ve söylediklerinden toplanır; 'teyit et' işaretli olanlar Claude'un emin olmadığı " +
            "kayıtlardır, bunları Emir'e 'emin değilim' diye söyle ve doğru mu diye sor. Her sözün numarası vardır (soz_kapat / soz_ertele için). $WHERE"
    override val inputSchema = objectSchema("kime" to stringProp("İsteğe bağlı kişi adı; boşsa bütün açık sözler"))
    override val keepOutputInHistory = false

    override fun run(input: JSONObject): String {
        val s = store()
        val kime = input.optString("kime").trim()
        val list = (if (kime.isBlank()) s.open() else s.openFor(kime)).sortedWith(compareBy({ if (it.due > 0) it.due else Long.MAX_VALUE }, { it.id }))
        if (list.isEmpty()) return if (kime.isBlank()) "Söz defterinde açık söz yok." else "$kime için açık bir söz yok."
        val t = now()
        return "${list.size} açık söz: " + list.take(10).joinToString("; ") { CommitmentOps.line(it, t) } +
            (if (list.size > 10) "; ve ${list.size - 10} tane daha." else ".")
    }
}

class CommitmentAddTool(
    private val store: () -> CommitmentStore,
    private val journal: () -> ActionJournal,
    private val clock: () -> Long = System::currentTimeMillis,
) : AssistantTool {
    override val name = "soz_ekle"
    override val description =
        "Emir 'Ahmet'e yarın dosyayı atacağıma söz verdim', 'akşam annemi arayacağım, not et' gibi bir söz verdiğini söylediğinde " +
            "söz defterine yazar. Geri alınabilir. $WHERE"
    override val inputSchema = objectSchema(
        "kime" to stringProp("Sözün verildiği kişi (bilinmiyorsa boş)"),
        "ne" to stringProp("Ne söz verildi, kısa: 'dosyayı göndermek'"),
        "son_tarih" to stringProp("yyyy-MM-dd ya da 'yyyy-MM-dd HH:mm'; belli değilse boş"),
        required = listOf("ne")
    )

    override fun run(input: JSONObject): String {
        val what = input.optString("ne").trim()
        if (what.isEmpty()) return "Ne söz verildiğini anlayamadım."
        val dueRaw = input.optString("son_tarih").trim()
        val due = if (dueRaw.isEmpty()) 0L else CommitmentLogic.parseDue(dueRaw)
        val e = store().add(input.optString("kime"), what, due, "sesli", verify = false)
            ?: return "Bu söz zaten defterde."
        CommitmentOps.recordAdd(journal(), name, "Söz defterine eklendi: ${CommitmentOps.line(e, clock())}".take(190), listOf(e.id))
        return "Söz defterine yazıldı: " + CommitmentOps.line(e, clock()) + (if (dueRaw.isNotEmpty() && due == 0L) " (tarihi okuyamadım, tarihsiz yazıldı)" else "")
    }

    override fun undo(entry: ActionJournal.Entry) = CommitmentOps.undo(store(), entry)
}

class CommitmentCloseTool(
    private val store: () -> CommitmentStore,
    private val journal: () -> ActionJournal,
    private val clock: () -> Long = System::currentTimeMillis,
) : AssistantTool {
    override val name = "soz_kapat"
    override val description =
        "Bir sözü kapatır: 'Ahmet'e verdiğim sözü kapat', 'dosyayı attım, sözü kapat' (durum=yapildi); ya da yanlış yakalanmış / artık geçersiz " +
            "söz için 'bu söz yanlış, sil' (durum=vazgecildi). Kişiye ait birden çok söz varsa hangisi olduğunu Emir'e sor ve numarasıyla çağır. " +
            "Geri alınabilir ('geri al'). $WHERE"
    override val inputSchema = objectSchema(
        "kime" to stringProp("Kişi adı"),
        "id" to intProp("sozlerim'deki söz numarası (varsa kişiden önce bu kullanılır)"),
        "durum" to JSONObject().put("type", "string").put("description", "yapildi (varsayılan) ya da vazgecildi")
            .put("enum", JSONArray(listOf(CommitmentStore.DONE, CommitmentStore.DROPPED)))
    )

    override fun run(input: JSONObject): String {
        val s = store()
        val now = clock()
        val p = CommitmentOps.pick(s, input.optLong("id", 0L), input.optString("kime").trim(), now)
        val e = p.entry ?: return p.message!!
        val status = if (input.optString("durum") == CommitmentStore.DROPPED) CommitmentStore.DROPPED else CommitmentStore.DONE
        s.close(e.id, status)
        val word = if (status == CommitmentStore.DONE) "yapıldı" else "vazgeçildi"
        CommitmentOps.recordRestore(journal(), name, "Söz kapatıldı ($word): ${CommitmentOps.line(e, now)}".take(190), listOf(e))
        return "Söz kapatıldı ($word): ${CommitmentOps.line(e, now)}"
    }

    override fun undo(entry: ActionJournal.Entry) = CommitmentOps.undo(store(), entry)
}

class CommitmentPostponeTool(
    private val store: () -> CommitmentStore,
    private val journal: () -> ActionJournal,
    private val clock: () -> Long = System::currentTimeMillis,
) : AssistantTool {
    override val name = "soz_ertele"
    override val description =
        "Bir sözün tarihini erteler: 'bunu yarına ertele', 'Ahmet'e sözümü haftaya ertele'. Birden çok söz varsa hangisi olduğunu Emir'e sor " +
            "ve numarasıyla çağır. Geri alınabilir. $WHERE"
    override val inputSchema = objectSchema(
        "kime" to stringProp("Kişi adı"),
        "id" to intProp("sozlerim'deki söz numarası"),
        "tarih" to stringProp("'bugun', 'yarin', 'obur_gun', 'haftaya' ya da yyyy-MM-dd"),
        required = listOf("tarih")
    )

    override fun run(input: JSONObject): String {
        val s = store()
        val now = clock()
        val day = CommitmentLogic.parseDay(input.optString("tarih"), now) ?: return "Tarihi anlayamadım; 'yarın' ya da yyyy-MM-dd ver."
        val p = CommitmentOps.pick(s, input.optLong("id", 0L), input.optString("kime").trim(), now)
        val e = p.entry ?: return p.message!!
        val newDue = CommitmentLogic.postponeTo(e.due, day)
        s.update(e.id) { it.copy(due = newDue, verify = false) }
        CommitmentOps.recordRestore(journal(), name, "Söz ertelendi: ${CommitmentOps.line(e, now)} → ${CommitmentLogic.dueLabel(newDue, now)}".take(190), listOf(e))
        return "Söz ertelendi: ${CommitmentOps.line(e.copy(due = newDue, verify = false), now)}"
    }

    override fun undo(entry: ActionJournal.Entry) = CommitmentOps.undo(store(), entry)
}
