package com.emir.watchbttest.tools

import com.emir.watchbttest.AppLog
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Canlı hava durumu: Open-Meteo (ücretsiz, anahtarsız).
 * Konum önce Open-Meteo'nun yer listesinde, bulunamazsa OpenStreetMap'te aranır
 * (Haramidere, Florya gibi semtler için).
 */
class WeatherTool : AssistantTool {

    override val name = "get_weather"
    override val description =
        "Bir yerin anlık hava durumunu (sıcaklık, hissedilen, rüzgar, nem, UV indeksi) ve " +
                "16 güne kadar günlük tahminini (tarih ve gün adıyla) getirir. Canlı veridir; hava durumu sorularında her zaman bunu kullan."
    override val inputSchema = objectSchema(
        "place" to stringProp("Semt veya şehir, ör. 'Florya' ya da 'Ankara'. Belirtilmezse 'İstanbul'."),
        "days" to intProp("Kaç günlük tahmin (1-16, bugün dahil). Sorulan güne yetecek kadar ver; varsayılan 3."),
        required = listOf("place")
    )

    override fun run(input: JSONObject): String {
        val place = input.optString("place").ifBlank { "İstanbul" }
        val loc = geocode(place)
        val note = if (loc.found) "" else "('$place' bulunamadı, İstanbul geneli verildi) "
        val days = input.optInt("days", 3).coerceIn(1, 16)

        val w = JSONObject(
            httpGet(
                "https://api.open-meteo.com/v1/forecast?latitude=${loc.lat}&longitude=${loc.lon}" +
                        "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m,relative_humidity_2m,uv_index" +
                        "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,uv_index_max" +
                        "&timezone=Europe%2FIstanbul&forecast_days=$days"
            )
        )
        val cur = w.getJSONObject("current")
        val d = w.getJSONObject("daily")
        val inFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val outFmt = SimpleDateFormat("d MMMM EEEE", Locale("tr", "TR"))

        val sb = StringBuilder(note)
        val hour = cur.optString("time").substringAfter('T', "")
        sb.append("Canlı veri, ölçüm saati $hour. ")
        sb.append("${loc.name} şu an: ${cur.getDouble("temperature_2m").toInt()}°C, ")
            .append("hissedilen ${cur.getDouble("apparent_temperature").toInt()}°C, ")
            .append(weatherText(cur.getInt("weather_code")))
            .append(", rüzgar ${cur.getDouble("wind_speed_10m").toInt()} km/sa, ")
            .append("nem %${cur.getInt("relative_humidity_2m")}, ")
            .append("şu anki UV ${fmt(cur.optDouble("uv_index", 0.0))} (güneş batınca UV sıfıra iner). ")
        val dates = d.getJSONArray("time")
        val n = minOf(days, dates.length())
        for (i in 0 until n) {
            val label = try {
                outFmt.format(inFmt.parse(dates.getString(i))!!)
            } catch (e: Exception) {
                dates.getString(i)
            }
            val rel = when (i) { 0 -> " (bugün)"; 1 -> " (yarın)"; else -> "" }
            sb.append("$label$rel: ")
            // Uzak günlerde bazı değerler boş gelebilir; boşları atla
            val lo = d.getJSONArray("temperature_2m_min").optDouble(i)
            val hi = d.getJSONArray("temperature_2m_max").optDouble(i)
            if (!lo.isNaN() && !hi.isNaN()) sb.append("${lo.toInt()} ile ${hi.toInt()}°C arası")
            d.getJSONArray("weather_code").optInt(i, -1).takeIf { it >= 0 }?.let { sb.append(", ${weatherText(it)}") }
            d.getJSONArray("precipitation_probability_max").optDouble(i).takeIf { !it.isNaN() }
                ?.let { sb.append(", yağış ihtimali %${it.toInt()}") }
            d.getJSONArray("uv_index_max").optDouble(i).takeIf { !it.isNaN() }
                ?.let { sb.append(", günün en yüksek UV'si ${fmt(it)}") }
            sb.append(". ")
        }
        return sb.toString()
    }

    private data class Location(val name: String, val lat: Double, val lon: Double, val found: Boolean)

    private fun geocode(place: String): Location {
        // 1) Open-Meteo yer listesi (şehirler ve büyük yerler)
        try {
            val g = JSONObject(
                httpGet("https://geocoding-api.open-meteo.com/v1/search?count=1&language=tr&name=${urlEncode(place)}")
            )
            g.optJSONArray("results")?.optJSONObject(0)?.let { r ->
                val label = listOfNotNull(r.optString("name"), r.optString("admin1").ifBlank { null })
                    .joinToString(", ")
                return Location(label, r.getDouble("latitude"), r.getDouble("longitude"), true)
            }
        } catch (e: Exception) {
            AppLog.log("Open-Meteo konum araması başarısız: ${e.message}")
        }
        // 2) OpenStreetMap (semt ve mahalleler)
        try {
            val arr = JSONArray(
                httpGet(
                    "https://nominatim.openstreetmap.org/search?format=json&limit=1&countrycodes=tr&q=${urlEncode(place)}",
                    // Nominatim kuralları gereği uygulamayı tanıtan User-Agent zorunlu
                    mapOf("User-Agent" to "ClaudeWatch/1.0 (personal assistant)", "Accept-Language" to "tr")
                )
            )
            if (arr.length() > 0) {
                val o = arr.getJSONObject(0)
                return Location(place, o.getString("lat").toDouble(), o.getString("lon").toDouble(), true)
            }
        } catch (e: Exception) {
            AppLog.log("OpenStreetMap konum araması başarısız: ${e.message}")
        }
        return Location("İstanbul", 41.01, 28.98, false)
    }

    private fun fmt(v: Double) = String.format(Locale.US, "%.1f", v)

    private fun weatherText(code: Int) = when (code) {
        0 -> "açık"
        1 -> "çoğunlukla açık"
        2 -> "parçalı bulutlu"
        3 -> "kapalı"
        45, 48 -> "sisli"
        51, 53, 55, 56, 57 -> "çiseleyen yağmur"
        61, 63, 65, 66, 67 -> "yağmurlu"
        71, 73, 75, 77 -> "karlı"
        80, 81, 82 -> "sağanak yağışlı"
        85, 86 -> "kar sağanaklı"
        95, 96, 99 -> "gök gürültülü fırtına"
        else -> "bilinmiyor"
    }
}