package com.emir.watchbttest

import android.graphics.Typeface
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.emir.watchbttest.tools.MemoryTool

/**
 * Hafıza notları: Claude'un telefonda (filesDir/memories) tuttuğu düz metin notlar.
 * Gizlilik ve hata ayıklama için dosyaları listeler, içeriğini gösterir, tek tek ya da hepsini siler.
 */
class MemoryActivity : AppCompatActivity() {

    private lateinit var root: LinearLayout
    private lateinit var memory: MemoryTool

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight)
        super.onCreate(savedInstanceState)
        title = "Hafıza"
        memory = MemoryTool.init(this)
        val pad = dp(16)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        setContentView(ScrollView(this).apply { addView(root) })
        render()
    }

    private fun render() {
        root.removeAllViews()
        val files = memory.listFiles()
        root.addView(TextView(this).apply {
            text = "Claude'un görüşmelerden tuttuğu notlar. Sadece bu telefonda durur, yedeklenmez."
            textSize = 13f
            setPadding(0, 0, 0, dp(8))
        })
        if (files.isEmpty()) {
            root.addView(TextView(this).apply { text = "Henüz not yok."; textSize = 15f })
            return
        }
        val total = files.sumOf { it.second }
        root.addView(TextView(this).apply {
            text = "${files.size} dosya, ${total / 1000.0} KB (sınır ${MemoryTool.MAX_TOTAL_BYTES / 1000} KB)"
            textSize = 13f
            setPadding(0, 0, 0, dp(8))
        })
        files.forEach { (path, size) ->
            root.addView(TextView(this).apply {
                text = "$path  ($size bayt)"
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(12), 0, dp(2))
            })
            root.addView(TextView(this).apply {
                text = (memory.readFile(path) ?: "").take(PREVIEW_CHARS)
                textSize = 13f
                setTextIsSelectable(true)
            })
            root.addView(Button(this).apply {
                text = "Sil"
                isAllCaps = false
                setOnClickListener { confirmDelete("$path dosyası silinsin mi?") { memory.deleteFile(path) } }
            })
        }
        root.addView(Button(this).apply {
            text = "Hepsini sil"
            isAllCaps = false
            setOnClickListener { confirmDelete("Bütün hafıza notları silinsin mi?") { memory.deleteAll() } }
        })
    }

    private fun confirmDelete(question: String, action: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(question)
            .setPositiveButton("Sil") { _, _ -> action(); render() }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object {
        const val PREVIEW_CHARS = 1500
    }
}
