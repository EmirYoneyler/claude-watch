package com.emir.watchbttest.tools

import org.json.JSONObject

/**
 * Jarvis klavyesinin günlük kaydı için araç kaydı. Klavye yazıyı kendisi yazar (ime/JarvisKeyboardService);
 * bu araç iki iş görür: (1) günlükteki "keyboard" kayıtlarının sahibi olarak geri alma isteğine cevap verir,
 * (2) Claude'a klavyenin nerede olduğunu söyler. Başka uygulamanın yazı alanına telefon uygulamasından yazılamaz,
 * bu yüzden geri alma yalnızca klavyedeki "geri al" düğmesiyle olur.
 */
class KeyboardTool : AssistantTool {
    override val name = "keyboard"
    override val description =
        "Jarvis klavyesi: Emir'in telefonunda, WhatsApp/LinkedIn/e-posta gibi HER uygulamada yazarken kullanabileceği sesli klavye. " +
            "Mikrofona basıp Türkçe konuşur; dolgu sözcükleri atılır, noktalama düzelir, hafızadaki isimler doğru yazılır, istenirse resmi " +
            "Türkçeye ya da İngilizceye çevrilir, 'daha kısa yap' gibi sözlü düzeltme yapılır. Bu araç yazı YAZMAZ ve çağırman gerekmez; " +
            "Emir klavyeyi sorarsa şunu anlat: kurulum Claude Watch ana ekranı → 'Jarvis klavyesi' kutusu (adım adım anlatılır), " +
            "kullanım için herhangi bir yazı alanında klavye değiştirme düğmesinden 'Jarvis klavyesi' seçilir. Şifre alanlarında kapalıdır. " +
            "Klavyede yapılan metin değişiklikleri geri alınabilir ama yalnızca klavyedeki 'geri al' düğmesiyle."
    override val inputSchema: JSONObject = objectSchema()

    override fun run(input: JSONObject): String =
        "Jarvis klavyesi telefonda kurulu bir klavyedir; yazma işi klavyenin kendisinde olur. Kurulum: ana ekran → Jarvis klavyesi."

    override fun undo(entry: ActionJournal.Entry): UndoResult =
        UndoResult(false, "Klavyeyle yazılan metin yalnızca yazı alanı açıkken klavyedeki 'geri al' düğmesiyle geri alınır.")
}
