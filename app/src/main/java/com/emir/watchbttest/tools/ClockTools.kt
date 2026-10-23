package com.emir.watchbttest.tools

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import org.json.JSONObject
import java.util.Locale

/** Telefonda geri sayım zamanlayıcısı kurar. */
class TimerTool(private val context: Context) : AssistantTool {

    override val name = "set_timer"
    override val description = "Telefonda geri sayım zamanlayıcısı kurar."
    override val inputSchema = objectSchema(
        "seconds" to intProp("Süre, saniye cinsinden"),
        "label" to stringProp("İsteğe bağlı etiket"),
        required = listOf("seconds")
    )

    override fun run(input: JSONObject): String {
        val sec = input.optInt("seconds")
        if (sec <= 0) return "Geçersiz süre."
        context.startActivity(Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, sec)
            putExtra(AlarmClock.EXTRA_MESSAGE, input.optString("label").ifBlank { "Claude" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        return "Zamanlayıcı $sec saniyeye kuruldu."
    }
}

/** Telefonda belirli bir saate alarm kurar. */
class AlarmTool(private val context: Context) : AssistantTool {

    override val name = "set_alarm"
    override val description = "Telefonda belirli bir saate alarm kurar (24 saat biçimi)."
    override val inputSchema = objectSchema(
        "hour" to intProp("Saat (0-23)"),
        "minute" to intProp("Dakika (0-59)"),
        "label" to stringProp("İsteğe bağlı etiket"),
        required = listOf("hour", "minute")
    )

    override fun run(input: JSONObject): String {
        val h = input.optInt("hour", -1)
        val m = input.optInt("minute", -1)
        if (h !in 0..23 || m !in 0..59) return "Geçersiz saat."
        context.startActivity(Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, h)
            putExtra(AlarmClock.EXTRA_MINUTES, m)
            putExtra(AlarmClock.EXTRA_MESSAGE, input.optString("label").ifBlank { "Claude" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        return String.format(Locale.US, "Alarm %02d:%02d için kuruldu.", h, m)
    }
}
