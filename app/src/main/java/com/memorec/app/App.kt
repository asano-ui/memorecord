package com.memorec.app

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        ThemePrefs.apply(this)
    }
}
