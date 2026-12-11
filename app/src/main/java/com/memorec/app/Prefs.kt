package com.memorec.app

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.speech.RecognizerIntent
import java.util.Locale

/** All user settings in one place. */
object Prefs {
    private fun p(c: Context): SharedPreferences =
        c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    // hands-free
    fun autoStop(c: Context) = p(c).getBoolean("auto_stop", true)
    fun silenceSec(c: Context) = p(c).getInt("silence_sec", 3).coerceIn(1, 30)
    fun shake(c: Context) = p(c).getBoolean("shake", false)
    fun headset(c: Context) = p(c).getBoolean("headset", false)
    fun wakeWord(c: Context) = p(c).getBoolean("wake_word", false)

    // location & camera
    fun location(c: Context) = p(c).getBoolean("location", true)
    fun stamp(c: Context) = p(c).getBoolean("stamp", true)
    fun autoTag(c: Context) = p(c).getBoolean("auto_tag", true)

    // sending & safety
    fun favNumber(c: Context) = p(c).getString("fav_number", "") ?: ""
    fun sosEnabled(c: Context) = p(c).getBoolean("sos", false)
    fun sosNumber(c: Context) = p(c).getString("sos_number", "") ?: ""
    fun appLock(c: Context) = p(c).getBoolean("app_lock", false)

    /** "" = phone default, "ms-MY" = Bahasa Melayu, "en-US" = English */
    fun speechLang(c: Context) = p(c).getString("speech_lang", "") ?: ""

    /** Floating menu order, e.g. "voice,job,-text" ("-" = hidden) */
    fun bubbleMenu(c: Context) = p(c).getString("bubble_menu", "") ?: ""

    /** Idle animation on the floating button (magnet particles + breathing). */
    fun idleAnim(c: Context) = p(c).getBoolean("idle_anim", true)
    /** "slow" | "normal" | "fast" */
    fun idleSpeed(c: Context) = p(c).getString("idle_speed", "normal") ?: "normal"

    /** Chosen idle animation styles (see IdleFx.STYLES). */
    fun idleStyles(c: Context): Set<String> =
        (p(c).getString("idle_styles", IdleFx.DEFAULT) ?: IdleFx.DEFAULT).split(",").filter { it.isNotBlank() }.toSet()

    /** Delivery / transport features (Job, Proof, Trip, Driving mode). Off on a fresh install. */
    fun driver(c: Context) = p(c).getBoolean("driver_features", false)

    /** Secret settings shown after tapping About 20 times. */
    fun secretUnlocked(c: Context) = p(c).getBoolean("secret_unlocked", false)

    /** Wallet used for the last expense. */
    fun lastWallet(c: Context) = p(c).getString("last_wallet", "") ?: ""

    /** Read bank / e-wallet payment notifications. */
    fun payReader(c: Context) = p(c).getBoolean("pay_reader", false)
    /** Save detected payments without asking. */
    fun payAuto(c: Context) = p(c).getBoolean("pay_auto", false)
    /** 10 pm "anything missed?" notification. */
    fun dailyCheck(c: Context) = p(c).getBoolean("daily_check", true)

    /** Read dates like "esok 3 petang" in memos. */
    fun smartDates(c: Context) = p(c).getBoolean("smart_dates", true)
    /** Voice memos: Google speech-to-text first (text + audio). */
    fun voiceToText(c: Context) = p(c).getBoolean("voice_text", true)

    fun playSpeed(c: Context) = p(c).getFloat("play_speed", 1f)
    fun skipSilence(c: Context) = p(c).getBoolean("skip_silence", false)

    fun bubbleOn(c: Context) = p(c).getBoolean("bubble_on", false)

    fun setBool(c: Context, key: String, v: Boolean) = p(c).edit().putBoolean(key, v).apply()
    fun setString(c: Context, key: String, v: String) = p(c).edit().putString(key, v).apply()
    fun setInt(c: Context, key: String, v: Int) = p(c).edit().putInt(key, v).apply()
}

object Speech {
    fun available(c: Context): Boolean = try {
        android.speech.SpeechRecognizer.isRecognitionAvailable(c)
    } catch (e: Exception) {
        false
    }

    /** Google speech-to-text intent in the chosen language. */
    fun intent(c: Context, prompt: String): Intent {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
        apply(c, i)
        return i
    }

    fun apply(c: Context, i: Intent) {
        val lang = Prefs.speechLang(c)
        if (lang.isNotBlank()) {
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
        }
    }

    fun locale(c: Context): Locale {
        val lang = Prefs.speechLang(c)
        return if (lang.isBlank()) Locale.getDefault() else Locale.forLanguageTag(lang)
    }
}
