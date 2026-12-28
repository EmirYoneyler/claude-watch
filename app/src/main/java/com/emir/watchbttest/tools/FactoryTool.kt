package com.emir.watchbttest.tools

import android.content.Context
import com.emir.watchbttest.ProjectFactory
import org.json.JSONObject

/** Sesli: "fabrikada sırada ne var", "şu fikri şimdi kur". Uygulamada: Ana ekran → Proje Fabrikası. */
class FactoryTool(private val app: Context) : AssistantTool {
    override val name = "project_factory"
    override val description =
        "Proje Fabrikası: her gece Fikir Avcısı'nın sıfırdan proje fikirlerinden en iyisini özel bir GitHub reposunda Claude Code'a " +
            "kurdurur (Emir'in CV'si için). action='list' sırayı ve kurulanları verir; action='skip' bir fikri sıradan çıkarır. " +
            "Şimdi kurmak için project_factory_build kullan. Uygulamada: telefondaki Claude Watch → Ana ekran → Proje Fabrikası."
    override val inputSchema = objectSchema(
        "action" to stringProp("list | skip"),
        "idea_id" to stringProp("skip için fikir kimliği")
    )

    override fun run(input: JSONObject): String = when (input.optString("action")) {
        "skip" -> { ProjectFactory.skip(app, input.optString("idea_id")); "Sıradan çıkarıldı." }
        else -> {
            val q = ProjectFactory.queue(app).take(5)
            val h = ProjectFactory.history(app).take(5)
            "Fabrika ${if (ProjectFactory.isEnabled(app)) "açık (her gece 02:20)" else "kapalı"}.\nSıradakiler:\n" +
                (if (q.isEmpty()) "- yok\n" else q.joinToString("\n", postfix = "\n") { "- [${it.optString("id")}] ${it.optString("title")} (${it.optDouble("score")})" }) +
                "Son kurulanlar:\n" + (if (h.isEmpty()) "- yok" else h.joinToString("\n") { "- ${it.optString("title")}: ${it.optString("msg")}" })
        }
    }
}

/** Fabrikaya şimdi bir proje kurdurur (özel repo açar). */
class FactoryBuildTool(private val app: Context) : AssistantTool {
    override val name = "project_factory_build"
    override val description =
        "Proje Fabrikası'nda şimdi bir sıfırdan proje kurdurur: özel GitHub reposu açar ve Claude Code'a ilk sürümü yazdırır. " +
            "idea_id boşsa sıradaki en iyi fikir. Emir 'şu fikri kur / fabrikaya ver' derse kullan."
    override val inputSchema = objectSchema("idea_id" to stringProp("Fikir kimliği (boşsa sıradaki)"))
    override val needsConfirmation = true
    override fun confirmationQuestion(input: JSONObject): String = "Fabrika şimdi yeni bir özel repo açıp projeyi kursun mu?"
    override fun run(input: JSONObject): String = ProjectFactory.buildNext(app, input.optString("idea_id").ifBlank { null })
}
