import app from '@system.app';
import { P2pClient, Message, Builder } from '../../common/wearengine.js';

// Telefon uygulamasının paket adı
var PHONE_PKG = 'com.emir.watchbttest';
// Telefon uygulamasının SHA-256 imza parmak izi (Android Studio: gradlew signingReport, debug)
var PHONE_FINGERPRINT = 'FF7E4FDEE8DFE9C30C0486359EFE6FF70BF0F115DC870A857161035002C8FEDA';

var LINE_CHARS = 17;      // satır başına en fazla karakter
var LINES_PER_PAGE = 5;   // ekrana sığan satır
var MAX_PAGES = 30;       // saatin belleği küçük: en fazla bu kadar sayfa tut

var client = null;
var clockTimer = null;
var pages = [];           // { who, text } - her biri ekranda bir sayfa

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
        clock: '',
        who: 'Claude',
        body: 'Konuşmak için\naşağıdaki butona bas',
        pos: '',
        index: -1
    },

    onInit() {
        // Üstte saat: GitHub'dan otomatik derlenen ilk yenilik
        var that = this;
        this.tick();
        clockTimer = setInterval(function () { that.tick(); }, 15000);
        try {
            this.connect();
        } catch (e) {
            this.status = 'HATA: ' + e;
        }
    },

    connect() {
        var that = this;
        pages = [];
        client = new P2pClient();
        client.setPeerPkgName(PHONE_PKG);
        client.setPeerFingerPrint(PHONE_FINGERPRINT);
        client.registerReceiver({
            onSuccess: function () {
                that.status = 'Telefon dinleniyor';
            },
            onFailure: function () {
                that.status = 'Bağlantı kurulamadı';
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

    tick() {
        var d = new Date();
        var h = d.getHours();
        var m = d.getMinutes();
        this.clock = (h < 10 ? '0' + h : '' + h) + ':' + (m < 10 ? '0' + m : '' + m);
    },

    onDestroy() {
        if (clockTimer) {
            clearInterval(clockTimer);
            clockTimer = null;
        }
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
            pages = [];
            this.index = -1;
            this.show();
        } else if (kind === 'U') {
            this.addMessage('Sen', text);
        } else if (kind === 'C') {
            this.addMessage('Claude', text);
        } else if (kind === 'S') {
            this.status = text;
        }
    },

    addMessage(who, text) {
        var lines = wrapLines(text, LINE_CHARS);
        var firstNew = pages.length;
        for (var i = 0; i < lines.length; i += LINES_PER_PAGE) {
            pages.push({
                who: who,
                text: lines.slice(i, i + LINES_PER_PAGE).join('\n')
            });
        }
        // Eski sayfaları at
        var extra = pages.length - MAX_PAGES;
        if (extra > 0) {
            pages.splice(0, extra);
            firstNew = Math.max(0, firstNew - extra);
        }
        // Yeni mesajın ilk sayfasına git
        this.index = firstNew;
        this.show();
    },

    show() {
        if (this.index < 0 || pages.length === 0) {
            this.who = 'Claude';
            this.body = 'Konuşmak için\naşağıdaki butona bas';
            this.pos = '';
            return;
        }
        var p = pages[this.index];
        this.who = p.who;
        this.body = p.text;
        this.pos = (this.index + 1) + ' / ' + pages.length;
    },

    onSwipe(e) {
        if (e.direction === 'up') {
            if (this.index < pages.length - 1) {
                this.index = this.index + 1;
                this.show();
            }
        } else if (e.direction === 'down') {
            if (this.index > 0) {
                this.index = this.index - 1;
                this.show();
            }
        } else if (e.direction === 'right') {
            app.terminate();
        }
    },

    onTalk() {
        this.status = 'Claude aranıyor...';
        this.sendToPhone('TALK');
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
                that.status = 'Telefona ulaşılamadı';
            },
            onSendResult: function (result) {
                if (result && result.code === 206) {
                    that.status = 'Telefona ulaşılamadı';
                }
            },
            onSendProgress: function () {}
        });
    }
}
