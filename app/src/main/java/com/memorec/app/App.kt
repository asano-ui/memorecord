package com.memorec.app

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        Sync.watchSettings(this)
        try { Sync.schedule(this) } catch (_: Exception) {}
        try { Summaries.schedule(this) } catch (_: Exception) {}
        try { Tape.schedule(this) } catch (_: Exception) {}
        ThemeManager.migrate(this)
        // leftover plain copies from a vault video / PDF view
        Thread { try { Vault.clearTemp(this) } catch (_: Exception) {} }.start()
    }
}
