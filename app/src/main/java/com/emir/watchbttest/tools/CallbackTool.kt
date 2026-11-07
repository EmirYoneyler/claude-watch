package com.emir.watchbttest.tools

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.emir.watchbttest.AppLog
import com.emir.watchbttest.ideas.IdeaInbox
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** "5 dakika sonra beni ara": belirtilen süre sonra Claude Emir'i saatten arar ve konuyu hatırlatır. */
class ScheduleCallTool(private val context: Context) : AssistantTool {

    override val name = "schedule_call"
    override val description =
        "Emir'i belirtilen dakika sonra saatten ARAR (gerçek Claude araması; zamanlayıcı değil). 'X dakika sonra beni ara', " +
            "'yarım saat sonra hatırlat ve ara' gibi isteklerde kullan. Aradığında konuyu hatırlatırsın."
    override val inputSchema = objectSchema(
        "minutes" to intProp("Kaç dakika sonra aranacak (1-720)"),
        "reason" to stringProp("Aradığında ne konuşulacak / neden aranıyor (Emir'in sözleriyle, kısa)"),
        required = listOf("minutes")
    )

    override fun run(input: JSONObject): String {
        val min = input.optInt("minutes")
        if (min !in 1..720) return "Süre 1 ile 720 dakika arasında olmalı."
        val reason = input.optString("reason").ifBlank { "Emir bu saatte aranmak istedi" }
        val at = System.currentTimeMillis() + min * 60_000L
        val pi = PendingIntent.getBroadcast(
            context, (at / 1000).toInt(),
            Intent(context, CallbackReceiver::class.java).putExtra("reason", reason),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val am = context.getSystemService(AlarmManager::class.java) ?: return "Arama kurulamadı."
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        val t = SimpleDateFormat("HH:mm", Locale("tr", "TR")).format(Date(at))
        AppLog.log("Geri arama kuruldu: $t – $reason")
        return "Kuruldu: saat $t civarında Emir'i arayacaksın (telefon uykudaysa birkaç dakika gecikebilir). Konu: $reason"
    }
}

/** Zamanı gelince Claude aramasını başlatır. */
class CallbackReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reason = intent.getStringExtra("reason").orEmpty()
        IdeaInbox.init(context)
        IdeaInbox.callAbout(
            JSONObject().put("_kind", "callback").put("id", "cb-${System.currentTimeMillis()}").put("title", reason),
            test = true
        )
    }
}
