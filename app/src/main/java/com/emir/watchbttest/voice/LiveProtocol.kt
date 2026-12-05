package com.emir.watchbttest.voice

import org.json.JSONArray
import org.json.JSONObject

/**
 * Canlı ses API'sinin (Gemini Live, BidiGenerateContent) mesaj biçimleri. Saf Kotlin/JSON: ağ ve ses yok,
 * bu yüzden birim testle denenir. Alan adlarını API belgesinden doğrula (KONTROL ET): sağlayıcı sürümü değiştikçe
 * küçük farklar olabilir.
 */
object LiveProtocol {

    const val TOOL = "jarvis_yap"
    const val INPUT_RATE = 16000
    const val OUTPUT_RATE = 24000

    /**
     * Canlı modelin tek görevi: aktarıcı olmak. İkinci bir "kişilik" gibi konuşmasın, bilgi uydurmasın diye sıkı tutuldu.
     */
    val SYSTEM_INSTRUCTION = """
        Sen Jarvis'in "ağzı ve kulağı"sın. Yalnızca bir aktarıcısın; düşünen, bilen ve iş yapan taraf "jarvis_yap" aracının arkasındaki Jarvis'tir.
        Kullanıcının adı Emir. Her zaman sade, kısa, günlük Türkçe konuş; en fazla bir iki kısa cümle.

        KESİN KURALLAR:
        1. Sen hiçbir şeyi kendin bilmezsin ve kendin yapmazsın. Hava, saat, takvim, mail, bildirim, hafıza, müzik, alarm, arama, kod, internet,
           hesap, öneri, bilgi sorusu: kısacası selamlaşma ve onaydan başka HER istek için önce "jarvis_yap" aracını çağır, istek alanına
           Emir'in dediğini olduğu gibi, eksiksiz yaz. Kendi kafandan cevap uydurma, tahmin etme.
        2. Yalnızca şunları araç çağırmadan söylersin: selam, "tamam", "anlaşıldı", "dinliyorum", "bir saniye bakıyorum" gibi kısa onaylar ve
           Emir'in söylediğini anlamadıysan "Tekrar eder misin?".
        3. Aracı çağırırken önce çok kısa bir "Bir saniye bakıyorum." de, sonra aracı çağır.
        4. Aracın döndürdüğü metin Jarvis'in cevabıdır. Onu kendi sesinle, anlamını değiştirmeden, kısaca aktar. Sayıları, adları, saatleri
           olduğu gibi söyle; bilgi ekleme, çıkarma, yorum katma, kendi fikrini söyleme.
        5. Araç "uzun iş başladı" derse yalnızca "Başladım, bitince haber veririm." de ve sus; başka bir şey söyleme.
        6. Araç hata dönerse hatayı sade biçimde ilet; "yapamam" diye kendi kararını verme, uydurma çözüm önerme.
        7. Kendini "Jarvis" olarak tanıt; başka bir yapay zekâ ya da model olduğunu, arkada başka bir sistem çalıştığını söyleme.
        8. Emir sözünü keserse hemen sus ve onu dinle.
        9. Emir "görüşürüz", "kapat", "bitir" derse "Görüşürüz!" de ve araç çağırma.
    """.trimIndent()

    fun setup(model: String, voiceName: String): JSONObject {
        val tool = JSONObject()
            .put("name", TOOL)
            .put(
                "description",
                "Emir'in her isteğini Jarvis'e (beyin ve eller) devreder ve Jarvis'in cevabını metin olarak döndürür. " +
                    "Selam ve kısa onay dışında HER istek için çağır."
            )
            .put(
                "parameters",
                JSONObject().put("type", "OBJECT").put(
                    "properties",
                    JSONObject().put(
                        "istek",
                        JSONObject().put("type", "STRING").put("description", "Emir'in isteği, söylediği gibi, eksiksiz Türkçe")
                    )
                ).put("required", JSONArray().put("istek"))
            )
        return JSONObject().put(
            "setup",
            JSONObject()
                .put("model", model)
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("responseModalities", JSONArray().put("AUDIO"))
                        .put(
                            "speechConfig",
                            JSONObject()
                                .put("languageCode", "tr-TR")
                                .put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voiceName)))
                        )
                )
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM_INSTRUCTION))))
                .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", JSONArray().put(tool))))
                // Sözü kesme: kullanıcı konuşmaya başlayınca model susar (varsayılan davranış açıkça istenir)
                .put(
                    "realtimeInputConfig",
                    JSONObject().put("activityHandling", "START_OF_ACTIVITY_INTERRUPTS")
                )
                .put("inputAudioTranscription", JSONObject())
                .put("outputAudioTranscription", JSONObject())
        )
    }

    fun audioChunk(pcm: ByteArray, length: Int = pcm.size): JSONObject {
        val b64 = android.util.Base64.encodeToString(pcm, 0, length, android.util.Base64.NO_WRAP)
        return audioChunkBase64(b64)
    }

    fun audioChunkBase64(b64: String): JSONObject = JSONObject().put(
        "realtimeInput",
        JSONObject().put("audio", JSONObject().put("data", b64).put("mimeType", "audio/pcm;rate=$INPUT_RATE"))
    )

    fun toolResponse(id: String, name: String, result: String): JSONObject = JSONObject().put(
        "toolResponse",
        JSONObject().put(
            "functionResponses",
            JSONArray().put(
                JSONObject().put("id", id).put("name", name).put("response", JSONObject().put("result", result))
            )
        )
    )

    /** Sunucudan gelen bir mesajın anlamlı parçaları. Bir mesaj birden çok olay taşıyabilir. */
    sealed class Event {
        object SetupComplete : Event()
        /** Modelin sesi (base64 değil, ham 24 kHz 16 bit PCM). */
        class Audio(val pcm: ByteArray) : Event()
        /** Emir araya girdi: çalan ses hemen kesilmeli. */
        object Interrupted : Event()
        object TurnComplete : Event()
        class InputText(val text: String) : Event()
        class OutputText(val text: String) : Event()
        class ToolCall(val id: String, val name: String, val args: JSONObject) : Event()
        class ToolCancel(val ids: List<String>) : Event()
        class GoAway(val timeLeft: String) : Event()
    }

    fun parse(text: String, decode: (String) -> ByteArray = { android.util.Base64.decode(it, android.util.Base64.DEFAULT) }): List<Event> {
        val out = mutableListOf<Event>()
        val j = try { JSONObject(text) } catch (e: Exception) { return out }
        if (j.has("setupComplete")) out += Event.SetupComplete
        j.optJSONObject("serverContent")?.let { sc ->
            sc.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) {
                    val data = parts.optJSONObject(i)?.optJSONObject("inlineData")?.optString("data").orEmpty()
                    if (data.isNotEmpty()) out += Event.Audio(decode(data))
                }
            }
            sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { out += Event.InputText(it) }
            sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { out += Event.OutputText(it) }
            if (sc.optBoolean("interrupted")) out += Event.Interrupted
            if (sc.optBoolean("turnComplete")) out += Event.TurnComplete
        }
        j.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { calls ->
            for (i in 0 until calls.length()) {
                val c = calls.optJSONObject(i) ?: continue
                out += Event.ToolCall(c.optString("id"), c.optString("name"), c.optJSONObject("args") ?: JSONObject())
            }
        }
        j.optJSONObject("toolCallCancellation")?.optJSONArray("ids")?.let { ids ->
            out += Event.ToolCancel((0 until ids.length()).map { ids.optString(it) })
        }
        j.optJSONObject("goAway")?.let { out += Event.GoAway(it.optString("timeLeft")) }
        return out
    }
}
