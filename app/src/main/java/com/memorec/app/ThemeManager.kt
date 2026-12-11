package com.memorec.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.TypedValue
import android.view.ContextThemeWrapper
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** The 4 looks of the app. "Auto" = Daylight Crisp by day, Night Driver at night. */
object ThemeManager {
    const val AUTO = "auto"
    const val NIGHT = "night"
    const val TACTICAL = "tactical"
    const val DAYLIGHT = "daylight"
    const val NEON = "neon"
    const val GLASS = "glass"

    val CHOICES = listOf(
        GLASS to "Glass · frosted glass over a soft green glow",
        AUTO to "Auto · Daylight by day, Night Driver at night",
        NIGHT to "Night Driver · high-contrast dark, anti-glare",
        TACTICAL to "Tactical Logistics · light with navy & orange",
        DAYLIGHT to "Daylight Crisp · clean light with green",
        NEON to "Neon Futuristic · cyan & violet glow"
    )

    fun chosen(c: Context): String =
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("theme", GLASS) ?: GLASS

    fun set(c: Context, v: String) =
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("theme", v).apply()

    fun resolved(c: Context): String {
        val ch = chosen(c)
        if (ch != AUTO) return ch
        val night = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return if (night) NIGHT else DAYLIGHT
    }

    fun style(c: Context): Int = when (resolved(c)) {
        TACTICAL -> R.style.Theme_Memo_Tactical
        DAYLIGHT -> R.style.Theme_Memo_Daylight
        NEON -> R.style.Theme_Memo_Neon
        GLASS -> R.style.Theme_Memo_Glass
        else -> R.style.Theme_Memo_Night
    }

    fun glass(c: Context) = resolved(c) == GLASS

    /** One-time switch to the new Glass look for everyone (version 5.0). */
    fun migrate(c: Context) {
        val p = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (!p.getBoolean("glass_v5", false)) p.edit().putString("theme", GLASS).putBoolean("glass_v5", true).apply()
    }

    fun quickStyle(c: Context): Int = when (resolved(c)) {
        TACTICAL -> R.style.Theme_Memo_Tactical_Quick
        DAYLIGHT -> R.style.Theme_Memo_Daylight_Quick
        NEON -> R.style.Theme_Memo_Neon_Quick
        GLASS -> R.style.Theme_Memo_Glass_Quick
        else -> R.style.Theme_Memo_Night_Quick
    }

    fun themedContext(c: Context): Context = ContextThemeWrapper(c, style(c))

    /** Theme picker dialog, used on the dashboard and in Settings. */
    fun showPicker(a: Activity, onChanged: () -> Unit) {
        val keys = CHOICES.map { it.first }
        val current = keys.indexOf(chosen(a)).coerceAtLeast(0)
        MaterialAlertDialogBuilder(a)
            .setTitle("Theme")
            .setSingleChoiceItems(CHOICES.map { it.second }.toTypedArray(), current) { d, which ->
                set(a, keys[which])
                d.dismiss()
                if (BubbleService.isRunning) {
                    a.startService(
                        Intent(a, BubbleService::class.java).setAction(BubbleService.ACTION_REFRESH)
                            .putExtra(BubbleService.EXTRA_FROM_UI, true)
                    )
                }
                onChanged()
            }
            .setNegativeButton("Close", null)
            .show()
    }
}

/** Reads a colour from the current theme (e.g. R.attr.mrAccent). */
fun Context.themeColor(attr: Int): Int {
    val tv = TypedValue()
    if (!theme.resolveAttribute(attr, tv, true)) return 0xFF888888.toInt()
    return if (tv.resourceId != 0 && tv.type !in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT)
        ContextCompat.getColor(this, tv.resourceId) else tv.data
}

/** Every app screen extends this so it picks up the chosen theme. */
open class ThemedActivity : AppCompatActivity() {
    private var themeKey = ""

    protected open fun themeRes(): Int = ThemeManager.style(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        themeKey = ThemeManager.resolved(this)
        setTheme(themeRes())
        super.onCreate(savedInstanceState)
    }

    override fun onResume() {
        super.onResume()
        if (ThemeManager.resolved(this) != themeKey) recreate()
    }

    fun c(attr: Int) = themeColor(attr)
}
