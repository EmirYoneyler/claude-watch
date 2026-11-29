package com.emir.watchbttest.tools

import org.json.JSONArray
import org.json.JSONObject

/**
 * Claude'un kullanabileceği bir yetenek (araç).
 *
 * Yeni bir yetenek eklemek için bu arayüzü uygulayan bir sınıf yazıp
 * VoiceSession içindeki araç listesine eklemek yeterli.
 */
interface AssistantTool {

    /** Claude'un aracı çağırırken kullandığı ad (ör. "get_weather"). */
    val name: String

    /** Claude'a aracın ne işe yaradığını anlatan açıklama. */
    val description: String

    /** Girdi şeması (JSON Schema). */
    val inputSchema: JSONObject

    /**
     * true ise araç çalışmadan önce kullanıcıdan sesli onay istenir.
     * Para, mesaj gönderme, satın alma gibi geri alınamaz işlemler için true yap.
     */
    val needsConfirmation: Boolean get() = false

    /**
     * false ise aracın çıktısı sohbet geçmişine "[İşlem kaydı]" olarak yazılmaz (posta gibi özel ve
     * güvenilmeyen içerik sonraki turlara taşınmasın). Claude sonucu o turda yine görür.
     */
    val keepOutputInHistory: Boolean get() = true

    /** Onay istenirken kullanıcıya okunacak soru. */
    fun confirmationQuestion(input: JSONObject): String = "Bunu yapmamı onaylıyor musun?"

    /** Aracı çalıştırır ve sonucu Claude'a gidecek düz metin olarak döndürür. Arka planda çağrılır. */
    fun run(input: JSONObject): String

    /**
     * Bir şeyi değiştiren araç, işlemden önceki durumu [ActionJournal]'a kendisi yazar (kayıtta kendi adı olur)
     * ve burada o kaydı tersine çevirir. Okuma yapan araçlar bunu boş bırakır.
     */
    fun undo(entry: ActionJournal.Entry): UndoResult = UndoResult(false, "Bu işlem geri alınamaz.")

    fun definition(): JSONObject = JSONObject()
        .put("name", name)
        .put("description", description)
        .put("input_schema", inputSchema)
}

/** Araçların listesi ve Claude'a gönderilecek tanımları. */
class ToolRegistry(
    private val staticTools: List<AssistantTool>,
    private val webSearchMaxUses: Int,
    /** Çalışırken değişen araçlar (Jarvis'in elleri); her istekte yeniden sorulur. Sabit araçlarla aynı adlıysa sabit olan kazanır. */
    private val dynamicTools: () -> List<AssistantTool> = { emptyList() }
) {
    private val tools: List<AssistantTool>
        get() {
            val dyn = try { dynamicTools() } catch (e: Exception) { emptyList() }
            if (dyn.isEmpty()) return staticTools
            val taken = staticTools.map { it.name }.toSet()
            return staticTools + dyn.filter { it.name !in taken }
        }

    fun find(name: String): AssistantTool? = tools.firstOrNull { it.name == name }

    fun names(): List<String> = tools.map { it.name }

    /** Kayıtlı bütün araçlar ("Yetenekler" sayfası buradan okur; yeni eklenen araç kendiliğinden görünür). */
    fun all(): List<AssistantTool> = tools

    init { current = this }

    companion object {
        /** Uygulamanın etkin araç listesi (VoiceSession kurunca dolar). */
        @Volatile var current: ToolRegistry? = null
    }

    /** API isteğindeki "tools" alanı: bizim araçlar + Anthropic'in internet araması. */
    fun definitions(only: Set<String>? = null): JSONArray {
        val arr = JSONArray()
        if (only == null && webSearchMaxUses > 0 && !com.emir.watchbttest.Usage.webSearchLimitReached()) {
            arr.put(
                JSONObject()
                    .put("type", "web_search_20250305")
                    .put("name", "web_search")
                    .put("max_uses", webSearchMaxUses)
                    .put("allowed_callers", JSONArray().put("direct"))
                    .put(
                        "user_location", JSONObject()
                            .put("type", "approximate")
                            .put("country", "TR")
                            .put("city", "Istanbul")
                            .put("region", "Istanbul")
                            .put("timezone", "Europe/Istanbul")
                    )
            )
        }
        tools.filter { only == null || it.name in only }.forEach { arr.put(it.definition()) }
        // Araç tanımları her istekte aynı: önbelleğe al (sistem talimatıyla birlikte ucuza okunur)
        if (arr.length() > 0) arr.getJSONObject(arr.length() - 1).put("cache_control", JSONObject().put("type", "ephemeral"))
        return arr
    }
}

/** Şema yazmayı kısaltan küçük yardımcılar. */
internal fun objectSchema(vararg props: Pair<String, JSONObject>, required: List<String> = emptyList()): JSONObject {
    val p = JSONObject()
    props.forEach { (k, v) -> p.put(k, v) }
    return JSONObject().put("type", "object").put("properties", p).put("required", JSONArray(required))
}

internal fun stringProp(description: String): JSONObject =
    JSONObject().put("type", "string").put("description", description)

internal fun intProp(description: String): JSONObject =
    JSONObject().put("type", "integer").put("description", description)
