package com.emir.watchbttest

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Uygulama günlüğü. Her yerden çağrılabilir; son 300 satırı tutar,
 * böylece ekran kapanıp açılsa da geçmiş kaybolmaz.
 */
object AppLog {

    private const val MAX_LINES = 300
    private val main = Handler(Looper.getMainLooper())
    private val lines = ArrayDeque<String>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    /** Ekrandaki günlük görünümü buna abone olur (ana iş parçacığında çağrılır). */
    var listener: ((String) -> Unit)? = null

    fun log(message: String) {
        Log.i("ClaudeWatch", message)
        val line = "${timeFmt.format(Date())}  $message"
        main.post {
            lines.addLast(line)
            while (lines.size > MAX_LINES) lines.removeFirst()
            listener?.invoke(line)
        }
    }

    fun all(): List<String> = lines.toList()

    fun clear() = main.post { lines.clear() }
}
