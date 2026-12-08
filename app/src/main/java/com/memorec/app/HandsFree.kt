package com.memorec.app

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.KeyEvent
import kotlin.math.sqrt

/**
 * Phase 2 triggers that start (or stop + save) a voice memo without touching the screen:
 * shake, headset / Bluetooth button and the "record memo" wake word.
 */
class HandsFree(private val ctx: Context) {

    private val handler = Handler(Looper.getMainLooper())
    private var sensorManager: SensorManager? = null
    private var session: MediaSession? = null
    private var wake: WakeWord? = null
    private var lastTrigger = 0L

    fun start() {
        stop()
        if (Prefs.shake(ctx)) startShake()
        if (Prefs.headset(ctx)) startHeadset()
        if (Prefs.wakeWord(ctx)) wake = WakeWord(ctx) { toggleVoice() }.also { it.start() }
    }

    fun stop() {
        sensorManager?.unregisterListener(shakeListener)
        sensorManager = null
        session?.let {
            it.isActive = false
            it.release()
        }
        session = null
        wake?.stop()
        wake = null
        handler.removeCallbacksAndMessages(null)
    }

    fun pauseWake() = wake?.pause()

    /** Start a voice memo, or stop and save the one that is recording. */
    fun toggleVoice() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTrigger < 1500) return
        lastTrigger = now
        if (QuickVoiceActivity.isActive && QuickVoiceActivity.stopAndSave()) return
        ctx.startActivity(Intent(ctx, QuickVoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ---- shake ----

    private val shakeListener = object : SensorEventListener {
        private var lastPeak = 0L
        private var firstPeak = 0L
        private var peaks = 0

        override fun onSensorChanged(e: SensorEvent) {
            val x = e.values[0]
            val y = e.values[1]
            val z = e.values[2]
            val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
            if (g < 2.6f) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastPeak < 200) return
            if (now - firstPeak > 1200) {
                firstPeak = now
                peaks = 0
            }
            lastPeak = now
            peaks++
            if (peaks >= 3) {
                peaks = 0
                toggleVoice()
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private fun startShake() {
        val sm = ctx.getSystemService(SensorManager::class.java) ?: return
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sm.registerListener(shakeListener, acc, SensorManager.SENSOR_DELAY_GAME)
        sensorManager = sm
    }

    // ---- headset / Bluetooth button ----

    private fun startHeadset() {
        val s = MediaSession(ctx, "MemoRec")
        s.setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                val ev = keyEvent(mediaButtonIntent) ?: return false
                if (ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0 && ev.keyCode in listOf(
                        KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                        KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE
                    )
                ) {
                    toggleVoice()
                    return true
                }
                return ev.keyCode == KeyEvent.KEYCODE_HEADSETHOOK
            }
        })
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)
                .setState(PlaybackState.STATE_PAUSED, 0, 1f)
                .build()
        )
        s.isActive = true
        session = s
        playSilence() // makes Android send media buttons to us
    }

    @Suppress("DEPRECATION")
    private fun keyEvent(i: Intent): KeyEvent? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        else i.getParcelableExtra(Intent.EXTRA_KEY_EVENT)

    private fun playSilence() {
        try {
            val rate = 8000
            val buf = ShortArray(rate / 4)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
                )
                .setAudioFormat(
                    AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                )
                .setBufferSizeInBytes(buf.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(buf, 0, buf.size)
            track.play()
            handler.postDelayed({ track.release() }, 800)
        } catch (e: Exception) {
            // no audio output
        }
    }
}

/** Listens for "record memo" / "rekod memo" using the phone's speech recogniser. */
class WakeWord(private val ctx: Context, private val onWake: () -> Unit) : RecognitionListener {

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var running = false

    fun start() {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) return
        running = true
        recognizer = SpeechRecognizer.createSpeechRecognizer(ctx).also { it.setRecognitionListener(this) }
        listen()
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        try {
            recognizer?.destroy()
        } catch (e: Exception) {
        }
        recognizer = null
    }

    /** Releases the mic for a while (voice screen opening). */
    fun pause() {
        handler.removeCallbacksAndMessages(null)
        try {
            recognizer?.cancel()
        } catch (e: Exception) {
        }
        again(2000)
    }

    private fun listen() {
        if (!running) return
        if (QuickVoiceActivity.isActive) {
            again(2000); return
        }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        try {
            recognizer?.startListening(i)
        } catch (e: Exception) {
            again(3000)
        }
    }

    private fun again(delay: Long) {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ listen() }, delay)
    }

    private fun heard(b: Bundle?): Boolean {
        val list = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return false
        return list.any {
            val s = it.lowercase()
            "memo" in s && ("record" in s || "rekod" in s || "rakam" in s || "start" in s)
        }
    }

    private fun fire() {
        try {
            recognizer?.cancel()
        } catch (e: Exception) {
        }
        onWake()
        again(2500)
    }

    override fun onResults(results: Bundle?) = if (heard(results)) fire() else again(250)
    override fun onPartialResults(partialResults: Bundle?) {
        if (heard(partialResults)) fire()
    }

    override fun onError(error: Int) = again(
        when (error) {
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> 1500L
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> 30_000L
            else -> 300L
        }
    )

    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onEvent(eventType: Int, params: Bundle?) {}
}
