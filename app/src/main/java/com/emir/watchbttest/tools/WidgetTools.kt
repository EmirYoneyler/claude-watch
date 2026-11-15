package com.emir.watchbttest.tools

import android.content.Context
import com.emir.watchbttest.widgets.Panel
import com.emir.watchbttest.widgets.PanelStore
import org.json.JSONArray
import org.json.JSONObject

private val SOURCE_HELP = PanelStore.Source.values().joinToString("; ") { "${it.key} = ${it.help}" }

private fun rowSchema() = JSONObject().put("type", "object").put(
    "properties", JSONObject()
        .put("label", stringProp("Satırın kısa başlığı, ör. 'Vize'"))
        .put("source", JSONObject().put("type", "string").put("description", "Veri kaynağı")
            .put("enum", JSONArray(PanelStore.Source.values().map { it.key })))
        .put("arg", stringProp("Kaynağa özel değer (bkz. araç açıklaması); gerekmiyorsa boş"))
).put("required", JSONArray(listOf("label", "source")))

private fun parseRow(o: JSONObject): PanelStore.Row? {
    val src = PanelStore.Source.of(o.optString("source")) ?: return null
    return PanelStore.Row(o.optString("label"), src, o.optString("arg"))
}

/** Pano değişince widget'ı hemen tazeler (periyodik iş pil kısıtıyla gecikebilir). */
private fun changed(app: Context) = Panel.refreshNow(app)

/** Ana ekran widget'ının (ve ileride saatin) panosunu baştan kurar. */
class PanelSetTool(private val app: Context) : AssistantTool {
    override val name = "panel_set"
    override val description =
        "Emir'in telefon ana ekranındaki Jarvis panosunu baştan kurar (başlık + en çok ${PanelStore.MAX_ROWS} satır). " +
            "'Ana ekranıma vize geri sayımını, sıradaki dersimi ve işimin durumunu koy' gibi isteklerde kullan. " +
            "Kaynaklar: $SOURCE_HELP. Eski satırlar silinir; yalnızca bir satır eklemek için panel_add_row kullan. " +
            "ÖNEMLİ: Bu pano TELEFONUN ana ekranındaki bir widget'tır, saatte değildir. Emir widget'ı bulamazsa: Claude Watch " +
            "uygulamasında 'Pano' sayfasını açıp 'Ana ekrana ekle' butonuna bassın (Xiaomi'de önce İzinler → Ana ekran kısayolları açılmalı); ya da telefonun ana ekranında " +
            "boş bir yere uzun basıp Widget'lar → Claude Watch → Jarvis panosu'nu sürüklesin."
    override val inputSchema = objectSchema(
        "title" to stringProp("Pano başlığı, ör. 'Bugün'"),
        "rows" to JSONObject().put("type", "array").put("items", rowSchema()),
        required = listOf("title", "rows")
    )

    override fun run(input: JSONObject): String {
        val arr = input.optJSONArray("rows") ?: JSONArray()
        val rows = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::parseRow) }
        val (spec, dropped) = Panel.store(app).set(input.optString("title"), rows)
        changed(app)
        return "Pano kuruldu: '${spec.title}', ${spec.rows.size} satır." +
            (if (dropped > 0 || arr.length() > rows.size) " Geçersiz ya da fazla satırlar atıldı." else "") +
            " Widget birkaç saniye içinde tazelenir; Emir ana ekrana 'Jarvis panosu' widget'ını bir kez eklemiş olmalı."
    }
}

class PanelAddRowTool(private val app: Context) : AssistantTool {
    override val name = "panel_add_row"
    override val description =
        "Mevcut panoya tek satır ekler (aynı etiketli satır varsa günceller). Kaynaklar: $SOURCE_HELP."
    override val inputSchema = objectSchema(
        "label" to stringProp("Satırın kısa başlığı"),
        "source" to JSONObject().put("type", "string").put("description", "Veri kaynağı")
            .put("enum", JSONArray(PanelStore.Source.values().map { it.key })),
        "arg" to stringProp("Kaynağa özel değer; gerekmiyorsa boş"),
        required = listOf("label", "source")
    )

    override fun run(input: JSONObject): String {
        val row = parseRow(input) ?: return "Bilinmeyen kaynak. Geçerli kaynaklar: $SOURCE_HELP"
        if (row.label.isBlank()) return "Satır başlığı boş olamaz."
        if (!Panel.store(app).addRow(row)) return "Pano dolu (en çok ${PanelStore.MAX_ROWS} satır). Önce panel_clear ya da panel_set kullan."
        changed(app)
        return "'${row.label}' satırı panoya eklendi."
    }
}

class PanelClearTool(private val app: Context) : AssistantTool {
    override val name = "panel_clear"
    override val description = "Ana ekran panosunu boşaltır ('panomu temizle', 'widget'ı kaldır')."
    override val inputSchema = objectSchema()

    override fun run(input: JSONObject): String {
        Panel.store(app).clear()
        changed(app)
        return "Pano boşaltıldı."
    }
}
