import file from '@system.file';
import { P2pClient, Message, Builder } from '../../common/wearengine.js';

// Telefon uygulamasının paket adı
var PHONE_PKG = 'com.emir.watchbttest';
// Telefon uygulamasının SHA-256 imza parmak izi (Android Studio: gradlew signingReport, debug)
var PHONE_FINGERPRINT = 'FF7E4FDEE8DFE9C30C0486359EFE6FF70BF0F115DC870A857161035002C8FEDA';

var LINE_CHARS = 16;      // balon satırı başına en fazla karakter
var MAX_ROWS = 60;        // saatin belleği küçük: en fazla bu kadar satır tut

var client = null;
var PHOTO_DIR = 'internal://app/';
var photoDir = PHOTO_DIR;
var lastPhoto = '';
// Fotoğraf görünümü (telefon bu bölgeyi çizip gönderiyor)
var photoId = '';
var zoom = 1;
var cx = 50;
var cy = 50;
var photoBack = 'chat';
var galleryIds = [];

// Klavye: iki sayfa, 24'er tuş
var KEY_PAGES = [
    ['a', 'b', 'c', 'ç', 'd', 'e', 'f', 'g', 'ğ', 'h', 'ı', 'i', 'j', 'k', 'l', 'm', 'n', 'o', 'ö', 'p', 'r', 's', 'ş', 't'],
    ['u', 'ü', 'v', 'y', 'z', 'q', 'w', 'x', '.', ',', '?', '!', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', "'", '-']
];
var QUICK = ['Ne kaçırdım?', 'Takvimimde ne var?', 'Özetle', 'Devam et', 'Daha kısa anlat',
    'Beni sonra ara', 'Yeni fikir var mı?', 'Teşekkürler'];
var helloTries = 0;
var MAX_DRAFT = 300;
var draft = '';
var keyPage = 0;

function greetingText() {
    var h = new Date().getHours();
    if (h >= 5 && h < 11) return 'Günaydın Emir';
    if (h >= 11 && h < 17) return 'Merhaba Emir';
    if (h >= 17 && h < 22) return 'İyi akşamlar Emir';
    return 'İyi geceler Emir';
}

function clamp(v, lo, hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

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
        status: 'Bağlanıyor...',
        linked: false,
        costLine: '',
        costBase: '',
        modelTag: '',
        homeHint: 'Telefon bekleniyor',
        rows: [],
        asking: false,
        homeMode: true,
        menuMode: false,
        galleryMode: false,
        panelMode: false,
        panelTitle: 'Jarvis panosu',
        panelBody: 'Henüz pano yok.\nJarvis\'e "ana ekranıma pano kur" de.',
        greeting: 'Merhaba Emir',
        homeSub: 'Bugün ne yapalım?',
        galleryTitle: 'Son fotoğraflar',
        photoInfo: '',
        gv0: false,
        gl0: '',
        gv1: false,
        gl1: '',
        gv2: false,
        gl2: '',
        gv3: false,
        gl3: '',
        gv4: false,
        gl4: '',
        gv5: false,
        gl5: '',
        gv6: false,
        gl6: '',
        gv7: false,
        gl7: '',
        gv8: false,
        gl8: '',
        gv9: false,
        gl9: '',
        gv10: false,
        gl10: '',
        gv11: false,
        gl11: '',
        chatMode: false,
        quickMode: false,
        keysMode: false,
        photoMode: false,
        photoSrc: '',
        draftView: '',
        pageLabel: '123',
        t0: '',
        t1: '',
        t2: '',
        t3: '',
        t4: '',
        t5: '',
        t6: '',
        t7: '',
        t8: '',
        t9: '',
        t10: '',
        t11: '',
        t12: '',
        t13: '',
        t14: '',
        t15: '',
        t16: '',
        t17: '',
        t18: '',
        t19: '',
        t20: '',
        t21: '',
        t22: '',
        t23: '',
    },

    onInit() {
        this.greeting = greetingText();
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
                that.status = 'Telefon bekleniyor';
            },
            onFailure: function () {
                that.status = 'Bağlantı kurulamadı';
            },
            onReceiveMessage: function (data) {
                if (data && data.isFileType) {
                    that.showPhoto(data);
                    return;
                }
                that.handleMessage(String(data));
            }
        });
        // Telefona "açıldım" de; telefon konuşma geçmişini gönderir
        this.sayHello();
    },

    // Telefon cevap vermezse (uygulama uykudaysa) HELLO birkaç kez tekrarlanır
    sayHello() {
        var that = this;
        helloTries++;
        this.sendToPhone('HELLO');
        setTimeout(function () {
            if (!that.linked && helloTries < 4) {
                that.sayHello();
            } else if (!that.linked) {
                that.status = 'Telefona ulaşılamadı';
                that.homeHint = 'Telefon yok · dokun';
            }
        }, 5000);
    },

    markLinked() {
        if (!this.linked) {
            this.linked = true;
            this.homeHint = 'Yukarı: menü · Sola: pano';
        }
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
        this.markLinked();
        if (kind === 'H') {
            this.rows = [];
            this.asking = false;
        } else if (kind === 'U') {
            this.addMessage(true, text);
        } else if (kind === 'C') {
            this.asking = false;
            this.addMessage(false, text);
            this.homeSub = text.length > 70 ? text.substring(0, 68) + '..' : text;
        } else if (kind === 'Q') {
            // Claude onay soruyor: soruyu göster, Evet / Hayır butonlarını aç
            this.addMessage(false, text);
            this.asking = true;
        } else if (kind === 'P') {
            // "dosya|id|zoom|cx|cy"
            var p = text.split('|');
            if (p.length >= 5) {
                photoId = p[1];
                zoom = parseInt(p[2], 10) || 1;
                cx = parseInt(p[3], 10) || 50;
                cy = parseInt(p[4], 10) || 50;
            }
            this.openPhoto(photoDir + p[0]);
        } else if (kind === 'G') {
            this.showGallery(text);
        } else if (kind === 'S') {
            this.status = text;
        } else if (kind === 'K') {
            this.costBase = text;
            this.refreshCost();
        } else if (kind === 'M') {
            this.modelTag = text;
            this.refreshCost();
        } else if (kind === 'B') {
            this.showPanel(text);
        }
    },

    // Ana ekrandaki küçük satır: konuşulan model ("Derin" / "Hızlı") + harcama
    refreshCost() {
        this.costLine = this.modelTag ? this.modelTag + ' · ' + this.costBase : this.costBase;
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

    // ---------- Sessiz mod: hazır cümleler ve klavye ----------

    setMode(m) {
        this.homeMode = m === 'home';
        this.menuMode = m === 'menu';
        this.galleryMode = m === 'gallery';
        this.panelMode = m === 'panel';
        this.chatMode = m === 'chat';
        this.quickMode = m === 'quick';
        this.keysMode = m === 'keys';
        this.photoMode = m === 'photo';
        if (m === 'chat') {
            this.scrollToEnd();
        }
        if (m === 'home') {
            this.greeting = greetingText();
        }
    },

    showPhoto(data) {
        // Dosya olayı: Wear Engine çoğu zaman yalnızca klasörü verir (internal://app/).
        // Dosyanın adı telefondan ayrıca "P|ad" mesajıyla gelir.
        var name = data && data.name ? String(data.name) : '';
        if (name && name.charAt(name.length - 1) !== '/' && name.indexOf('.') > 0) {
            this.openPhoto(name.indexOf('://') > 0 ? name : PHOTO_DIR + name);
            return;
        }
        if (name && name.charAt(name.length - 1) === '/') {
            photoDir = name;
        }
        this.status = 'Foto geliyor...';
    },

    openPhoto(src) {
        // Saatte yer dolmasın: bir önceki fotoğrafı sil
        if (lastPhoto && lastPhoto !== src) {
            try {
                file.delete({ uri: lastPhoto });
            } catch (e) {
            }
        }
        lastPhoto = src;
        this.photoSrc = src;
        this.photoInfo = zoom > 1 ? zoom + 'x' : '';
        this.status = 'Hazır';
        if (!this.photoMode) {
            photoBack = this.galleryMode ? 'gallery' : 'chat';
        }
        this.setMode('photo');
    },

    closePhoto() {
        this.photoSrc = '';
        this.setMode(photoBack);
    },

    // ---------- Zoom / kaydırma (telefon yeniden çiziyor) ----------

    requestView() {
        if (!photoId) {
            return;
        }
        var half = 50 / zoom;
        cx = clamp(cx, half, 100 - half);
        cy = clamp(cy, half, 100 - half);
        this.photoInfo = 'Yükleniyor...';
        this.sendToPhone('VIEW|' + photoId + '|' + zoom + '|' + Math.round(cx) + '|' + Math.round(cy));
    },

    zoomIn() {
        if (zoom >= 8) {
            return;
        }
        zoom = zoom * 2;
        this.requestView();
    },

    zoomOut() {
        if (zoom <= 1) {
            return;
        }
        zoom = zoom / 2;
        if (zoom === 1) {
            cx = 50;
            cy = 50;
        }
        this.requestView();
    },

    onPhotoSwipe(e) {
        if (zoom <= 1) {
            return;
        }
        // Parmağı sola kaydırınca fotoğrafın sağ tarafı görünür
        var step = 50 / zoom;
        if (e.direction === 'left') {
            cx += step;
        } else if (e.direction === 'right') {
            cx -= step;
        } else if (e.direction === 'up') {
            cy += step;
        } else if (e.direction === 'down') {
            cy -= step;
        }
        this.requestView();
    },

    // ---------- Karşılama / menü / galeri ----------

    onHomeSwipe(e) {
        if (e.direction === 'up') {
            this.setMode('menu');
        } else if (e.direction === 'left') {
            this.setMode('panel');
        }
    },

    // Pano: "başlık\netiket\tdeğer\n..." (telefondaki widget ile aynı içerik)
    showPanel(text) {
        var parts = String(text).split('\n');
        var out = [];
        for (var i = 1; i < parts.length; i++) {
            var kv = parts[i].split('\t');
            out.push(kv[0] + ': ' + (kv.length > 1 ? kv[1] : ''));
        }
        this.panelTitle = parts[0] || 'Jarvis panosu';
        if (out.length > 0) {
            this.panelBody = out.join('\n');
        }
    },

    onPanelSwipe(e) {
        if (e.direction === 'right') {
            this.setMode('home');
        }
    },

    onMenuSwipe(e) {
        if (e.direction === 'down') {
            this.setMode('home');
        }
    },

    openMenu() {
        if (!this.linked) {
            helloTries = 0;
            this.homeHint = 'Bağlanıyor...';
            this.sayHello();
        }
        this.setMode('menu');
    },

    openChat() { this.setMode('chat'); },

    openGallery() {
        this.galleryTitle = 'Yükleniyor...';
        this.setMode('gallery');
        this.sendToPhone('GALLERY');
    },

    showGallery(text) {
        galleryIds = [];
        var items = text ? text.split(';') : [];
        for (var i = 0; i < 12; i++) {
            var it = i < items.length ? items[i].split('~') : null;
            galleryIds.push(it ? it[0] : '');
            this['gv' + i] = !!it;
            this['gl' + i] = it ? it[1] : '';
        }
        this.galleryTitle = items.length ? 'Son fotoğraflar' : 'Henüz fotoğraf yok';
    },

    openGalleryItem(i) {
        if (!galleryIds[i]) {
            return;
        }
        photoId = galleryIds[i];
        zoom = 1;
        cx = 50;
        cy = 50;
        this.galleryTitle = 'Yükleniyor...';
        photoBack = 'gallery';
        this.sendToPhone('VIEW|' + photoId + '|1|50|50');
    },

    g0() { this.openGalleryItem(0); },
    g1() { this.openGalleryItem(1); },
    g2() { this.openGalleryItem(2); },
    g3() { this.openGalleryItem(3); },
    g4() { this.openGalleryItem(4); },
    g5() { this.openGalleryItem(5); },
    g6() { this.openGalleryItem(6); },
    g7() { this.openGalleryItem(7); },
    g8() { this.openGalleryItem(8); },
    g9() { this.openGalleryItem(9); },
    g10() { this.openGalleryItem(10); },
    g11() { this.openGalleryItem(11); },


    openQuick() { this.setMode('quick'); },

    openKeys() {
        keyPage = 0;
        this.showKeys();
        this.showDraft();
        this.setMode('keys');
    },

    backToChat() { this.setMode('chat'); },

    q0() { this.sendText(QUICK[0]); },
    q1() { this.sendText(QUICK[1]); },
    q2() { this.sendText(QUICK[2]); },
    q3() { this.sendText(QUICK[3]); },
    q4() { this.sendText(QUICK[4]); },
    q5() { this.sendText(QUICK[5]); },
    q6() { this.sendText(QUICK[6]); },
    q7() { this.sendText(QUICK[7]); },

    showKeys() {
        var keys = KEY_PAGES[keyPage];
        this.t0 = keys[0];
        this.t1 = keys[1];
        this.t2 = keys[2];
        this.t3 = keys[3];
        this.t4 = keys[4];
        this.t5 = keys[5];
        this.t6 = keys[6];
        this.t7 = keys[7];
        this.t8 = keys[8];
        this.t9 = keys[9];
        this.t10 = keys[10];
        this.t11 = keys[11];
        this.t12 = keys[12];
        this.t13 = keys[13];
        this.t14 = keys[14];
        this.t15 = keys[15];
        this.t16 = keys[16];
        this.t17 = keys[17];
        this.t18 = keys[18];
        this.t19 = keys[19];
        this.t20 = keys[20];
        this.t21 = keys[21];
        this.t22 = keys[22];
        this.t23 = keys[23];
        this.pageLabel = keyPage === 0 ? '123' : 'abc';
    },

    showDraft() {
        // Sadece son kısmı göster; ekran dar
        var v = draft.length > 15 ? '..' + draft.substring(draft.length - 14) : draft;
        this.draftView = v.length ? v + '|' : '|';
    },

    k0() { this.press(0); },
    k1() { this.press(1); },
    k2() { this.press(2); },
    k3() { this.press(3); },
    k4() { this.press(4); },
    k5() { this.press(5); },
    k6() { this.press(6); },
    k7() { this.press(7); },
    k8() { this.press(8); },
    k9() { this.press(9); },
    k10() { this.press(10); },
    k11() { this.press(11); },
    k12() { this.press(12); },
    k13() { this.press(13); },
    k14() { this.press(14); },
    k15() { this.press(15); },
    k16() { this.press(16); },
    k17() { this.press(17); },
    k18() { this.press(18); },
    k19() { this.press(19); },
    k20() { this.press(20); },
    k21() { this.press(21); },
    k22() { this.press(22); },
    k23() { this.press(23); },

    press(i) {
        if (draft.length >= MAX_DRAFT) {
            return;
        }
        draft += KEY_PAGES[keyPage][i];
        this.showDraft();
    },

    nextPage() {
        keyPage = (keyPage + 1) % KEY_PAGES.length;
        this.showKeys();
    },

    kSpace() {
        if (draft.length > 0 && draft.charAt(draft.length - 1) !== ' ') {
            draft += ' ';
            this.showDraft();
        }
    },

    kDel() {
        if (draft.length > 0) {
            draft = draft.substring(0, draft.length - 1);
            this.showDraft();
        }
    },

    kSend() {
        var t = draft;
        while (t.length > 0 && t.charAt(t.length - 1) === ' ') {
            t = t.substring(0, t.length - 1);
        }
        if (!t.length) {
            return;
        }
        // İlk harfi büyüt (Türkçe i -> İ)
        var c = t.charAt(0);
        var up = c === 'i' ? 'İ' : (c === 'ı' ? 'I' : c.toUpperCase());
        t = up + t.substring(1);
        draft = '';
        this.sendText(t);
    },

    sendText(text) {
        // Telefon mesajı sohbete ekler ve "U|..." olarak geri gönderir; balonu o çizer
        this.status = 'Gönderiliyor...';
        this.sendToPhone('W|' + text);
        this.setMode('chat');
    },

    onTalk() {
        this.status = 'Claude aranıyor...';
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
