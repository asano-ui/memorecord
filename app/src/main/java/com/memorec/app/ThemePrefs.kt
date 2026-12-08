package com.memorec.app

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import androidx.appcompat.app.AppCompatDelegate

/** Day / Dark / Auto theme setting, shared by the app screens and the floating button. */
object ThemePrefs {
    private const val PREFS = "settings"
    private const val KEY = "night_mode"

    fun get(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

    fun set(ctx: Context, mode: Int) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY, mode).apply()
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    fun apply(ctx: Context) {
        AppCompatDelegate.setDefaultNightMode(get(ctx))
    }

    /** A context that follows the chosen theme. Needed for the overlay, which is not an Activity. */
    fun themedContext(ctx: Context): Context {
        val cfg = Configuration(ctx.resources.configuration)
        val night = when (get(ctx)) {
            AppCompatDelegate.MODE_NIGHT_YES -> Configuration.UI_MODE_NIGHT_YES
            AppCompatDelegate.MODE_NIGHT_NO -> Configuration.UI_MODE_NIGHT_NO
            else -> cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK
        }
        cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        return ContextThemeWrapper(ctx.createConfigurationContext(cfg), R.style.Theme_Memo)
    }
}
