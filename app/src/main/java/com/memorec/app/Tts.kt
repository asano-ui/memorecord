package com.memorec.app

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Reads memos aloud (in Bahasa Melayu or English, from Settings). */
object Tts : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private var locale: Locale = Locale.getDefault()

    fun speak(ctx: Context, text: String) {
        locale = Speech.locale(ctx)
        val t = tts
        when {
            t == null -> {
                pending = text
                tts = TextToSpeech(ctx.applicationContext, this)
            }
            ready -> say(text)
            else -> pending = text
        }
    }

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        if (!ready) return
        pending?.let { say(it) }
        pending = null
    }

    private fun say(text: String) {
        val t = tts ?: return
        try {
            if (t.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) t.language = locale
        } catch (e: Exception) {
        }
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "memo")
    }

    fun stop() {
        tts?.stop()
    }

    /** What to say for a memo. */
    fun spoken(ctx: Context, m: Memo): String {
        val parts = mutableListOf<String>()
        val cat = Categories.find(ctx, m.tag)?.name
        parts += listOfNotNull(cat, MemoType.label(m.type)).distinct().joinToString(" ")
        when (m.type) {
            MemoType.TRIP -> parts += String.format(Locale.US, "%.1f kilometres", m.distanceKm)
            else -> if (m.text.isNotBlank()) parts += m.text.replace("→", " to ").replace("👤", "customer ")
        }
        m.amount?.let { parts += String.format(Locale.US, "%s %.2f ringgit", if (m.flow > 0) "income" else "amount", it) }
        return parts.joinToString(". ")
    }
}
