package com.emir.watchbttest.tools

import com.emir.watchbttest.BuildConfig
import com.emir.watchbttest.ideas.IdeaInbox
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Fikir Avcısı'nın son fikirlerini listeler. */
class GetIdeasTool : AssistantTool {

    override val name = "get_ideas"
    override val description =
        "Fikir Avcısı'nın haberlerden Emir'in GitHub projeleri için ürettiği son fikirleri getirir " +
            "(kimlik, repo, başlık, puan, fikir, adımlar, durum)."
    override val inputSchema = objectSchema(
        "repo" to stringProp("İsteğe bağlı: sadece bu repoya ait fikirler (ör. 'MyMood')"),
        "count" to intProp("Kaç fikir (varsayılan 5)")
    )

    override fun run(input: JSONObject): String {
        val repo = input.optString("repo").trim().lowercase()
        val count = input.optInt("count", 5).coerceIn(1, 15)
        val list = IdeaInbox.ideas()
            .filter { repo.isEmpty() || it.optString("repo").lowercase().contains(repo) }
            .takeLast(count).reversed()
        if (list.isEmpty()) return "Henüz fikir yok." + if (repo.isNotEmpty()) " ('$repo' için)" else ""
        return list.joinToString("\n") { i ->
            val steps = i.optJSONArray("steps")?.let { a -> List(a.length()) { a.getString(it) }.joinToString("; ") }
            "- id=${i.optString("id")} | ${i.optString("created_at").take(16)} | ${i.optString("repo")} | " +
                "puan ${i.optDouble("score")} | durum ${i.optString("status")}${if (i.has("issue_url")) " (issue açıldı)" else ""}\n" +
                "  ${i.optString("title")}: ${i.optString("idea")} Adımlar: ${steps ?: "-"}. " +
                "Haber: ${i.optString("news_title")}"
        }
    }
}

/** Bir fikri ilgili repoda GitHub issue'su olarak kaydeder (onay ister). */
class CreateIssueTool : AssistantTool {

    override val name = "create_github_issue"
    override val description =
        "Bir fikri, ait olduğu GitHub reposunda issue olarak açar. Önce kullanıcıdan sesli onay alınır."
    override val inputSchema = objectSchema(
        "idea_id" to stringProp("Fikir kimliği (get_ideas ya da açılış notundaki id)"),
        "note" to stringProp("İsteğe bağlı: Emir'in konuşmada eklediği yorum/değişiklik, issue'ya eklenir"),
        required = listOf("idea_id")
    )
    override val needsConfirmation = true

    override fun confirmationQuestion(input: JSONObject): String {
        val idea = IdeaInbox.find(input.optString("idea_id"))
            ?: return "Bu fikri yapılacaklar listene ekliyorum. Onaylıyor musun?"
        return "${idea.optString("repo").substringAfter('/')} projenin yapılacaklar listesine, yani GitHub'a bir görev " +
            "olarak ekliyorum. Emin misin, onaylıyor musun?"
    }

    override fun run(input: JSONObject): String {
        val id = input.optString("idea_id")
        val idea = IdeaInbox.find(id) ?: return "Bu kimlikle fikir bulunamadı: $id"
        idea.optString("issue_url").takeIf { it.isNotBlank() }?.let { return "Bu fikir için issue zaten açılmış: $it" }
        val token = BuildConfig.GITHUB_TOKEN
        if (token.isBlank()) return "GitHub token tanımlı değil; issue açılamadı."

        val steps = idea.optJSONArray("steps")?.let { a -> List(a.length()) { "- [ ] ${a.getString(it)}" }.joinToString("\n") }
        val note = input.optString("note").trim()
        val body = buildString {
            append("> 💡 Fikir Avcısı tarafından önerildi, saatten sesli onayla açıldı.\n\n")
            append("**Fikir:** ${idea.optString("idea")}\n\n")
            append("**Neden şimdi:** ${idea.optString("why_now")}\n\n")
            if (!steps.isNullOrBlank()) append("**Adımlar**\n$steps\n\n")
            append("**Tahmini efor:** ${idea.optString("effort")}\n\n")
            if (idea.optString("risks").isNotBlank()) append("**Dikkat:** ${idea.optString("risks")}\n\n")
            if (note.isNotEmpty()) append("**Emir'in notu:** $note\n\n")
            append("**Kaynak haber:** [${idea.optString("news_title")}](${idea.optString("news_url")}) ")
            append("— ${idea.optString("news_source")}\n\n")
            append("_Puan: ${idea.optDouble("score")}/10 · id: ${idea.optString("id")}_\n")
        }
        val payload = JSONObject()
            .put("title", "💡 ${idea.optString("title")}")
            .put("body", body)

        val conn = (URL("https://api.github.com/repos/${idea.optString("repo")}/issues").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("Content-Type", "application/json")
        }
        return try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            when (val code = conn.responseCode) {
                201 -> {
                    val res = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val url = res.optString("html_url")
                    IdeaInbox.update(id) { it.put("issue_url", url).put("status", "issue") }
                    "Issue açıldı: #${res.optInt("number")} (${idea.optString("repo")})."
                }
                403, 404 -> "Bu repoya issue açma yetkim yok (HTTP $code). Token'a bu repo için Issues yazma izni eklenmeli."
                410 -> "Bu repoda issue'lar kapalı (HTTP 410)."
                else -> "Issue açılamadı (HTTP $code)."
            }
        } catch (e: Exception) {
            "Issue açılamadı: ${e.message}"
        } finally {
            conn.disconnect()
        }
    }
}


/** Görüşmeyi, Claude o anki cevabını bitirdikten sonra kapatır. */
class EndCallTool(private val onEnd: () -> Unit) : AssistantTool {
    override val name = "end_call"
    override val description =
        "Telefon görüşmesini kapatır (Claude'un son cümlesi okunduktan sonra). Kullanıcı vedalaştığında, " +
            "müsait olmadığını söylediğinde ya da konuşmanın bittiği belli olduğunda kullan."
    override val inputSchema = objectSchema()

    override fun run(input: JSONObject): String {
        onEnd()
        return "Görüşme kapanacak. Veda cümlesini zaten söylediysen hiçbir şey yazma; söylemediysen tek kısa cümle yeter."
    }
}
