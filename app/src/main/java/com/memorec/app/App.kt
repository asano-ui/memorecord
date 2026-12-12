package com.memorec.app

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        // the whole app in English (speech language is set separately in Settings)
        androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.forLanguageTags("en"))
        getSharedPreferences("settings", MODE_PRIVATE).let { p ->
            if (p.getString("tape_news", null) == "https://news.google.com/rss?hl=ms&gl=MY&ceid=MY:ms") p.edit().putString("tape_news", Tape.DEFAULT_NEWS).apply()
        }
        Sync.watchSettings(this)
        try { Sync.schedule(this) } catch (_: Exception) {}
        try { Summaries.schedule(this) } catch (_: Exception) {}
        try { Tape.schedule(this) } catch (_: Exception) {}
        ThemeManager.migrate(this)
        // leftover plain copies from a vault video / PDF view
        Thread { try { Vault.clearTemp(this) } catch (_: Exception) {} }.start()
    }
}
