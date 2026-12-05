package com.emir.watchbttest

import com.emir.watchbttest.usage.FeatureLog

/**
 * Bir görüşmenin hangi modelle yürüyeceği. Karar görüşmenin BAŞINDA verilir ve görüşme boyunca değişmez:
 * model ortada değişirse önceki turların önbelleği boşa gider (daha pahalı ve yavaş olur).
 *
 * Kural: görüşmenin ilk Claude turundan önce söylenen cümlede "derin düşün" / "acele etme" geçerse büyük model,
 * aksi halde hızlı model. İlk Claude turundan sonra söylenen ifade modeli değiştirmez.
 */
class ModelChoice {

    /** Şu anki görüşmenin modeli. */
    var model: String = Config.MODEL_FAST
        private set

    /** İlk Claude turu başladıysa true: artık değişmez. */
    var locked = false
        private set

    /** Yeni görüşme: hızlı modele dön ve kilidi aç. [startLocked]: konuşma bir yazışmadan devraldıysa baştan kilitli. */
    fun reset(startLocked: Boolean = false) {
        model = Config.MODEL_FAST
        locked = startLocked
    }

    /**
     * Claude'a gidecek bir kullanıcı cümlesi için modeli döndürür; ilk çağrıda karar verir ve kilitler.
     * Hızlıdan derine geçişte FeatureLog'a "model_switch" yazılır (görüşme başına en çok bir kez).
     */
    fun forTurn(text: String, channel: String): String {
        if (!locked) {
            locked = true
            if (Reflex.wantsDeep(text)) {
                model = Config.MODEL_DEEP
                FeatureLog.record(FeatureLog.MODEL_SWITCH, true, channel)
                log("Model: görüşme başında büyük modele geçildi (${Config.MODEL_DEEP})")
            }
        } else if (model == Config.MODEL_FAST && Reflex.wantsDeep(text)) {
            log("Model: görüşme ortasında 'derin düşün' duyuldu; geçilmedi (önbellek boşa gitmesin), sonraki görüşmede geçerli.")
        }
        return model
    }

    /** Günlük yazılamazsa (ör. birim testi) asıl işi bozma. */
    private fun log(msg: String) { try { AppLog.log(msg) } catch (e: Throwable) { } }

    companion object {
        /** Saatteki model etiketi ("M|..."): kısa, 22 px'te sığar. */
        fun watchLabel(model: String): String = if (model == Config.MODEL_DEEP) "Derin" else "Hızlı"
    }
}
