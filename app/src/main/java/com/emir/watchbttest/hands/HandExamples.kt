package com.emir.watchbttest.hands

import org.json.JSONObject

/** Ellerim sayfasındaki hazır örnek: Emir onaylayınca kaydedilir (yazılı onay = ekrandaki "Kur" ve "Evet"). */
object HandExamples {

    const val GOLD_NAME = "altin_doviz"

    /** Altın ve döviz kurunu panele yazar. Kaynak: finans.truncgil.com (herkese açık JSON). */
    fun goldAndFx() = HandStore.Hand(
        GOLD_NAME,
        "Gram altın, dolar ve euro satış fiyatını panele yazar",
        JSONObject().put("type", "object").put("properties", JSONObject()),
        listOf("truncgil.com"),
        null,
        """
var d = JSON.parse(jarvis.httpGet('https://finans.truncgil.com/v4/today.json'));
function f(x) { return x && x.Selling ? Number(x.Selling).toFixed(2).replace('.', ',') : '?'; }
var altin = f(d['GRA']), usd = f(d['USD']), eur = f(d['EUR']);
jarvis.panel('Gram altın', altin + ' TL');
jarvis.panel('Dolar', usd + ' TL');
jarvis.panel('Euro', eur + ' TL');
return 'Gram altın ' + altin + ' lira, dolar ' + usd + ', euro ' + eur + '.';
""".trim()
    )
}
