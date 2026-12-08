package com.memorec.app

import android.content.Context
import android.content.SharedPreferences

/** All user settings in one place. */
object Prefs {
    private fun p(c: Context): SharedPreferences =
        c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    // Phase 2: hands-free
    fun autoStop(c: Context) = p(c).getBoolean("auto_stop", true)
    fun silenceSec(c: Context) = p(c).getInt("silence_sec", 3).coerceIn(1, 30)
    fun shake(c: Context) = p(c).getBoolean("shake", false)
    fun headset(c: Context) = p(c).getBoolean("headset", false)
    fun wakeWord(c: Context) = p(c).getBoolean("wake_word", false)

    // Phase 3 / 4
    fun location(c: Context) = p(c).getBoolean("location", true)
    fun stamp(c: Context) = p(c).getBoolean("stamp", true)

    // Phase 5
    fun favNumber(c: Context) = p(c).getString("fav_number", "") ?: ""
    fun sosEnabled(c: Context) = p(c).getBoolean("sos", false)
    fun sosNumber(c: Context) = p(c).getString("sos_number", "") ?: ""
    fun appLock(c: Context) = p(c).getBoolean("app_lock", false)

    // Floating button was left on by the user (restart after reboot)
    fun bubbleOn(c: Context) = p(c).getBoolean("bubble_on", false)

    fun setBool(c: Context, key: String, v: Boolean) = p(c).edit().putBoolean(key, v).apply()
    fun setString(c: Context, key: String, v: String) = p(c).edit().putString(key, v).apply()
    fun setInt(c: Context, key: String, v: Int) = p(c).edit().putInt(key, v).apply()
}

object Tags {
    val ALL = listOf("Job", "Money", "Fuel", "Car", "Personal")
    /** Tags that carry an RM amount (used by Stats). */
    val WITH_AMOUNT = setOf("Money", "Fuel", "Car")

    fun emoji(tag: String) = when (tag) {
        "Job" -> "📦"
        "Money" -> "💰"
        "Fuel" -> "⛽"
        "Car" -> "🔧"
        "Personal" -> "🏠"
        else -> ""
    }

    fun label(tag: String) = if (tag.isBlank()) "" else "${emoji(tag)} $tag"
}
