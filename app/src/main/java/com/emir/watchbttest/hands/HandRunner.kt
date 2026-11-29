package com.emir.watchbttest.hands

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Bir JavaScript metnini yalıtılmış ortamda çalıştırıp son ifadesinin değerini (metin) döndürür. Engelleyici çağrı. */
fun interface JsEngine {
    fun evaluate(script: String): String
}

/**
 * Eli çalıştırır. Betik ağa, dosyaya ya da uygulamaya DOĞRUDAN erişemez (motor ayrı süreçte, köprü yok);
 * `jarvis` nesnesi betiğin kendi içinde yaşar ve yalnızca bu üç şeyi yapar:
 *  - jarvis.httpGet(url): betik adresi isterse çalışması durdurulur, adres [HandStore.hostAllowed] ile
 *    denetlenir, TELEFON (Kotlin) indirir ve betik baştan, yanıt hazır olarak yeniden çalışır (en çok [MAX_FETCHES] adres).
 *  - jarvis.panel(etiket, değer): pano satırı (en çok [HandStore.MAX_PANEL]).
 *  - jarvis.store.get/set: elin kendi küçük deposu.
 * Bildirim, posta, harcama verisi, takvim vb. için köprü YOKTUR. Betik, adres istemeden önce yan etki
 * yapmamalı (her yeniden çalışmada baştan başlar; panel/depo yalnızca son turda geçerlidir).
 *
 * Zaman aşımı: her JS turu [timeoutMs] (5 sn) içinde bitmezse engelleyici çağrı kesilir ve el durdurulur.
 */
class HandRunner(
    private val engine: JsEngine,
    /** (adres, izinli alan adları) -> gövde. Yönlendirmede alan adını yeniden denetlemek bunun işidir. */
    private val fetch: (String, List<String>) -> String,
    private val timeoutMs: Long = TIMEOUT_MS,
) {

    class Result(
        val ok: Boolean,
        val value: String = "",
        val error: String = "",
        val panel: List<Pair<String, String>>? = null,
        val store: Map<String, String>? = null,
    )

    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "el-js").apply { isDaemon = true } }

    fun run(hand: HandStore.Hand, input: JSONObject, store: Map<String, String>): Result {
        val http = JSONObject()
        var fetches = 0
        repeat(MAX_FETCHES + 1) {
            val script = HandScript.build(hand.code, JSONObject().put("input", input).put("store", JSONObject(store)).put("http", http))
            val raw = try {
                evaluateWithTimeout(script)
            } catch (e: TimeoutException) {
                return Result(false, error = "El ${timeoutMs / 1000} saniyede bitmedi, durduruldu.")
            } catch (e: Exception) {
                return Result(false, error = "Betik çalışmadı: ${e.message ?: e.javaClass.simpleName}".take(300))
            }
            val o = try { JSONObject(raw) } catch (e: Exception) {
                return Result(false, error = "Betikten anlaşılmaz yanıt döndü.")
            }
            val need = o.optString("need")
            if (need.isNotEmpty()) {
                if (++fetches > MAX_FETCHES) return Result(false, error = "El en çok $MAX_FETCHES adres okuyabilir.")
                val denied = check(need, hand.domains)
                if (denied != null) return Result(false, error = denied)
                http.put(need, try {
                    JSONObject().put("body", fetch(need, hand.domains))
                } catch (e: Exception) {
                    JSONObject().put("err", "okunamadı: ${e.message}".take(120))
                })
                return@repeat
            }
            return if (o.optBoolean("ok")) parse(o) else Result(false, error = o.optString("error", "bilinmeyen hata").take(300))
        }
        return Result(false, error = "El adres okuma döngüsünden çıkamadı.")
    }

    /** Adres izinli değilse Türkçe neden, değilse null. */
    private fun check(url: String, domains: List<String>): String? {
        val uri = try { URI(url) } catch (e: Exception) { return "Geçersiz adres: ${url.take(80)}" }
        if (uri.scheme != "https" && uri.scheme != "http") return "Yalnızca http/https adresleri okunabilir."
        val host = uri.host ?: return "Geçersiz adres: ${url.take(80)}"
        if (uri.userInfo != null) return "Adreste kullanıcı bilgisi olamaz."
        if (!HandStore.hostAllowed(host, domains)) return "İzinsiz alan adı: $host (bu elin izinli siteleri: ${domains.joinToString().ifEmpty { "yok" }})."
        return null
    }

    private fun evaluateWithTimeout(script: String): String {
        val f = pool.submit<String> { engine.evaluate(script) }
        try {
            return f.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            f.cancel(true) // motor iş parçacığı kesilince yalıtılmış ortamı kapatır
            throw e
        } catch (e: ExecutionException) {
            throw (e.cause as? Exception) ?: e
        }
    }

    private fun parse(o: JSONObject): Result {
        val pa = o.optJSONArray("panel") ?: JSONArray()
        val panel = (0 until pa.length()).mapNotNull { i ->
            val p = pa.optJSONArray(i) ?: return@mapNotNull null
            p.optString(0).trim().takeIf { it.isNotEmpty() }?.let { it.take(30) to p.optString(1).take(80) }
        }.take(HandStore.MAX_PANEL)
        val so = o.optJSONObject("store")
        val store = so?.keys()?.asSequence()?.take(HandStore.MAX_STORE_KEYS)?.associateWith { so.optString(it).take(HandStore.MAX_STORE_VALUE) }
        return Result(true, value = o.optString("value").take(HandStore.MAX_VALUE), panel = panel, store = store)
    }

    companion object {
        const val TIMEOUT_MS = 5_000L
        const val MAX_FETCHES = 4
    }
}

/** Betiği `jarvis` nesnesiyle sarar. Çıktı: tek satır JSON metni. */
object HandScript {

    fun build(code: String, env: JSONObject): String {
        // JSON, JS metni olarak da geçerli; yalnızca satır ayırıcı karakterler kaçırılır
        val envJs = env.toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
        return """
(function () {
  var env = $envJs;
  var need = null, panel = [], store = {};
  for (var k in env.store) { store[k] = env.store[k]; }
  var jarvis = {
    httpGet: function (url) {
      url = String(url);
      var r = env.http[url];
      if (r === undefined) { if (need === null) { need = url; } throw new Error("__bekle__"); }
      if (r.err) { throw new Error(r.err); }
      return r.body;
    },
    panel: function (label, value) { panel.push([String(label), String(value)]); },
    store: {
      get: function (key) { key = String(key); return Object.prototype.hasOwnProperty.call(store, key) ? store[key] : null; },
      set: function (key, value) { store[String(key)] = String(value); }
    }
  };
  function el(jarvis, input) {
$code
  }
  try {
    var r = el(jarvis, env.input);
    if (need !== null) { return JSON.stringify({ need: need }); }
    var v = (r === undefined || r === null) ? "" : (typeof r === "string" ? r : JSON.stringify(r));
    return JSON.stringify({ ok: true, value: v, panel: panel, store: store });
  } catch (e) {
    if (need !== null) { return JSON.stringify({ need: need }); }
    return JSON.stringify({ ok: false, error: String(e && e.message ? e.message : e) });
  }
})()
""".trimIndent()
    }
}
