import { P2pClient, Message, Builder } from '../../common/wearengine.js';

// Telefon uygulamasının paket adı
var PHONE_PKG = 'com.emir.watchbttest';
// Telefon uygulamasının SHA-256 imza parmak izi (Android Studio: gradlew signingReport, debug)
var PHONE_FINGERPRINT = 'FF7E4FDEE8DFE9C30C0486359EFE6FF70BF0F115DC870A857161035002C8FEDA';

var LINE_CHARS = 16;      // balon satırı başına en fazla karakter
var MAX_ROWS = 60;        // saatin belleği küçük: en fazla bu kadar satır tut

var client = null;

function wrapLines(text, maxChars) {
    // Düzenli ifade (regex) yok: eski saatlerin JS motoru derlenmiş regex'i yükleyemeyebiliyor
    var src = String(text);
    var words = [];
    var cur = '';
    for (var k = 0; k < src.length; k++) {
        var ch = src.charAt(k);
        if (ch === ' ' || ch === '\n' || ch === '\t' || ch === '\r') {
            if (cur) { words.push(cur); cur = ''; }
        } else {
            cur += ch;
        }
    }
    if (cur) words.push(cur);
    var lines = [];
    var line = '';
    for (var i = 0; i < words.length; i++) {
        var w = words[i];
        // Satıra sığmayacak kadar uzun kelimeyi böl
        while (w.length > maxChars) {
            if (line) { lines.push(line); line = ''; }
            lines.push(w.substring(0, maxChars));
            w = w.substring(maxChars);
        }
        var test = line ? line + ' ' + w : w;
        if (test.length > maxChars && line) {
            lines.push(line);
            line = w;
        } else {
            line = test;
        }
    }
    if (line) lines.push(line);
    return lines;
}

export default {
    data: {
        status: 'Baglaniyor...',
        rows: [],
        asking: false
    },

    onInit() {
        try {
            this.connect();
        } catch (e) {
            this.status = 'HATA: ' + e;
        }
    },

    connect() {
        var that = this;
        client = new P2pClient();
        client.setPeerPkgName(PHONE_PKG);
        client.setPeerFingerPrint(PHONE_FINGERPRINT);
        client.registerReceiver({
            onSuccess: function () {
                that.status = 'Telefon dinleniyor';
            },
            onFailure: function () {
                that.status = 'Baglanti kurulamadi';
            },
            onReceiveMessage: function (data) {
                if (data && data.isFileType) {
                    return;
                }
                that.handleMessage(String(data));
            }
        });
        // Telefona "açıldım" de; telefon konuşma geçmişini gönderir
        this.sendToPhone('HELLO');
    },

    onDestroy() {
        if (client) {
            client.unregisterReceiver({
                onSuccess: function () {}
            });
        }
    },

    handleMessage(msg) {
        var sep = msg.indexOf('|');
        if (sep < 0) {
            return;
        }
        var kind = msg.substring(0, sep);
        var text = msg.substring(sep + 1);
        if (kind === 'H') {
            this.rows = [];
            this.asking = false;
        } else if (kind === 'U') {
            this.addMessage(true, text);
        } else if (kind === 'C') {
            this.asking = false;
            this.addMessage(false, text);
        } else if (kind === 'Q') {
            // Claude onay soruyor: soruyu göster, Evet / Hayır butonlarını aç
            this.addMessage(false, text);
            this.asking = true;
        } else if (kind === 'S') {
            this.status = text;
        }
    },

    addMessage(mine, text) {
        var lines = wrapLines(text, LINE_CHARS);
        var rows = this.rows.slice(0);
        if (rows.length > 0) {
            rows.push({ t: '', ai: false, me: false });   // mesajlar arası boşluk
        }
        for (var i = 0; i < lines.length; i++) {
            rows.push({ t: lines[i], ai: !mine, me: mine });
        }
        if (rows.length > MAX_ROWS) {
            rows.splice(0, rows.length - MAX_ROWS);
        }
        this.rows = rows;
        this.scrollToEnd();
    },

    scrollToEnd() {
        var that = this;
        setTimeout(function () {
            try {
                that.$refs.chat.scrollTo({ index: that.rows.length - 1 });
            } catch (e) {
            }
        }, 50);
    },

    onTalk() {
        this.status = 'Claude araniyor...';
        this.sendToPhone('TALK');
    },

    onYes() {
        this.asking = false;
        this.addMessage(true, 'Evet');
        this.sendToPhone('YES');
    },

    onNo() {
        this.asking = false;
        this.addMessage(true, 'Hayır');
        this.sendToPhone('NO');
    },

    sendToPhone(text) {
        var that = this;
        if (!client) {
            return;
        }
        var builder = new Builder();
        builder.setDescription(text);
        var message = new Message();
        message.builder = builder;
        client.send(message, {
            onSuccess: function () {},
            onFailure: function () {
                that.status = 'Telefona ulasilamadi';
            },
            onSendResult: function (result) {
                if (result && result.code === 206) {
                    that.status = 'Telefona ulasilamadi';
                }
            },
            onSendProgress: function () {}
        });
    }
}
