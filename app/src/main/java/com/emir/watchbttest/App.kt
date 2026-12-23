package com.emir.watchbttest

import android.app.Application

/** Ekran, servis ya da arka plan işi hangisi önce başlarsa başlasın anahtarlar hazır olsun. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Keys.init(this)
    }
}
