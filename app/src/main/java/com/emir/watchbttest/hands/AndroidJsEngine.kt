package com.emir.watchbttest.hands

import android.content.Context
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import androidx.javascriptengine.IsolateStartupParameters
import com.emir.watchbttest.AppLog
import java.util.concurrent.TimeUnit

/**
 * Jetpack JavaScriptEngine: JS, WebView'in kum havuzunda (AYRI SÜREÇTE) çalışır; ağ, dosya ve uygulama
 * nesnelerine erişimi yoktur. Her el kendi geçici "isolate"inde çalışır ve bitince/kesilince kapatılır.
 * Cihazın WebView'i desteklemiyorsa [isSupported] false olur ve eller çalışmaz (Ellerim sayfası bunu söyler).
 */
class AndroidJsEngine(context: Context) : JsEngine {

    private val app = context.applicationContext

    @Volatile private var sandbox: JavaScriptSandbox? = null

    private fun sandbox(): JavaScriptSandbox = synchronized(this) {
        sandbox ?: JavaScriptSandbox.createConnectedInstanceAsync(app).get(10, TimeUnit.SECONDS).also { sandbox = it }
    }

    private fun reset() = synchronized(this) {
        try { sandbox?.close() } catch (e: Exception) { /* zaten kapalı */ }
        sandbox = null
    }

    override fun evaluate(script: String): String {
        var isolate: JavaScriptIsolate? = null
        try {
            val sb = sandbox()
            val params = IsolateStartupParameters().apply {
                if (sb.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) maxHeapSizeBytes = MAX_HEAP
                maxEvaluationReturnSizeBytes = MAX_RETURN
            }
            isolate = sb.createIsolate(params)
            // Süreyi çağıran (HandRunner) yönetir: kesilirse InterruptedException ile buradan çıkılır, finally isolate'i kapatır
            return isolate.evaluateJavaScriptAsync(script).get()
        } catch (e: java.util.concurrent.ExecutionException) {
            // Kum havuzu ölmüşse bir sonraki çalışma yenisini kursun
            if (e.cause?.javaClass?.simpleName?.contains("Sandbox") == true) reset()
            throw RuntimeException(e.cause?.message ?: "JS hatası")
        } finally {
            try { isolate?.close() } catch (e: Exception) { /* sessiz */ }
        }
    }

    companion object {
        private const val MAX_HEAP = 32L * 1024 * 1024
        private const val MAX_RETURN = 64 * 1024

        /** Bu telefonun WebView'i JavaScriptSandbox'ı destekliyor mu? */
        fun isSupported(): Boolean = android.os.Build.VERSION.SDK_INT >= 26 && try { JavaScriptSandbox.isSupported() } catch (e: Throwable) {
            AppLog.log("JavaScriptSandbox desteği okunamadı: ${e.message}")
            false
        }
    }
}
