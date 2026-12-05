package com.emir.watchbttest.voice

import com.emir.watchbttest.ClaudeClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Canlı modelin tek aracı "jarvis_yap"ın arkası: isteği bugünkü Claude araç döngüsüne (ClaudeClient + tools/) verir,
 * basit komutları önce Reflex'e sorar, sonucu metin olarak canlı modele döndürür. Android'e bağlı değildir
 * (Claude ve refleks işlevle verilir), bu yüzden birim testle denenir. [handle] arka plan iş parçacığında çağrılmalı.
 *
 * Onay gerektiren işlemlerde Claude'un sorusu canlı modele metin olarak döner; Emir "evet/hayır" deyince model
 * aynı aracı yine çağırır ve burada asıl istek onayla birlikte yeniden çalıştırılır.
 */
class LiveBridge(
    /** Refleks: eşleşirse (cevap metni, ölçüm için not), eşleşmezse/başarısızsa null. */
    private val reflex: (String) -> String?,
    /** Claude döngüsü: geçmiş + dinleyici; yapılan işlemlerin kısa kaydını döndürür. */
    private val askClaude: (JSONArray, ClaudeClient.Listener) -> List<String>,
    private val isYes: (String) -> Boolean,
    private val isConfirmAnswer: (String) -> Boolean = { true }
) {

    /** [text] canlı modelin söyleyeceği Jarvis cevabı; [longJob] uzun iş başladıysa bağlantı kapanacak. */
    class Result(val text: String, val ok: Boolean = true, val longJob: Boolean = false, val asked: Boolean = false)

    private val convo = ArrayList<JSONObject>()
    private var pendingRequest: String? = null

    /** Konuşma geçmişinin kopyası (görüşme sonunda hafıza özeti için). */
    @Synchronized
    fun transcript(): List<JSONObject> = ArrayList(convo)

    @Synchronized
    fun reset() {
        convo.clear()
        pendingRequest = null
    }

    fun handle(request: String): Result {
        val req = request.trim()
        if (req.isEmpty()) return Result("İstek boş geldi; Emir'den tekrar etmesini iste.", ok = false)

        // Önceki işlem onay bekliyordu ve bu kısa bir evet/hayır ise: asıl isteği onayla birlikte yeniden çalıştır
        val pending = synchronized(this) { pendingRequest }
        if (pending != null && isConfirmAnswer(req)) {
            synchronized(this) { pendingRequest = null }
            return run(pending, confirmAnswer = isYes(req))
        }
        synchronized(this) { pendingRequest = null }

        val reflexReply = try { reflex(req) } catch (e: Exception) { null }
        if (reflexReply != null) {
            remember(req, reflexReply)
            return Result(reflexReply)
        }
        return run(req, confirmAnswer = null)
    }

    private fun run(req: String, confirmAnswer: Boolean?): Result {
        val msgs = JSONArray()
        synchronized(this) { convo.forEach { msgs.put(it) } }
        msgs.put(JSONObject().put("role", "user").put("content", req))

        val answer = StringBuilder()
        val tools = LinkedHashSet<String>()
        var question: String? = null
        val listener = object : ClaudeClient.Listener {
            override fun onSentence(text: String) { answer.append(text).append(' ') }
            override fun onToolStart(name: String) { tools += name }
            override fun onRetryWait(seconds: Int) {}
            override fun confirm(question0: String): Boolean {
                if (confirmAnswer != null) return confirmAnswer
                question = question0
                return false
            }
        }
        val actions = try {
            askClaude(msgs, listener)
        } catch (e: Exception) {
            return Result("Jarvis'in beyni şu an cevap vermedi (${e.message?.take(80).orEmpty()}). Emir'e sade biçimde söyle.", ok = false)
        }

        val q = question
        if (q != null) {
            synchronized(this) { pendingRequest = req }
            return Result(
                "Jarvis onay istiyor, işlem henüz YAPILMADI. Emir'e şu soruyu aktar: $q " +
                    "Emir'in evet/hayır cevabını aynen jarvis_yap ile ilet.",
                asked = true
            )
        }

        val reply = answer.toString().replace(Regex("\\[İşlem kaydı:[^\\]]*\\]?"), "").trim()
        val note = if (actions.isEmpty()) "" else "\n[İşlem kaydı: ${actions.joinToString(" | ")}]"
        remember(req, reply.ifEmpty { "Tamam." } + note)
        val long = tools.any { it in LONG_JOB_TOOLS }
        val text = when {
            long -> "UZUN İŞ BAŞLADI. Emir'e yalnızca şunu söyle: 'Başladım, bitince haber veririm.' ${reply.take(200)}"
            reply.isEmpty() -> "İş yapıldı ama söylenecek bir cevap yok; kısaca 'Tamam' de."
            else -> reply
        }
        return Result(text, longJob = long)
    }

    @Synchronized
    private fun remember(req: String, reply: String) {
        convo.add(JSONObject().put("role", "user").put("content", req))
        convo.add(JSONObject().put("role", "assistant").put("content", reply))
        while (convo.size > MAX_MESSAGES) convo.removeAt(0)
        while (convo.isNotEmpty() && convo[0].optString("role") != "user") convo.removeAt(0)
    }

    companion object {
        /** Bitince telefonun Emir'i aradığı uzun işler (IdeaTools.DelegateTaskTool, WebTools.StartWebJobTool). */
        val LONG_JOB_TOOLS = setOf("delegate_task", "start_web_job")
        private const val MAX_MESSAGES = 20

        fun normalizeYesNo(s: String) = s.lowercase(Locale("tr", "TR")).trim()
    }
}
