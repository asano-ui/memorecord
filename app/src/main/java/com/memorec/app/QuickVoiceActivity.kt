package com.memorec.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import java.io.File
import java.lang.ref.WeakReference

class QuickVoiceActivity : QuickBaseActivity() {

    companion object {
        /** True while this screen is open (pauses the wake word listener). */
        @Volatile
        var isActive = false
        private var current: WeakReference<QuickVoiceActivity>? = null

        /** Used by shake / headset button: stop and save the running recording. */
        fun stopAndSave(): Boolean {
            val a = current?.get() ?: return false
            a.runOnUiThread { a.finishRecording(QuickBaseActivity.Action.SAVE) }
            return true
        }
    }

    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var savedDuration = 0L
    private var startAt = 0L
    private var lastLoudAt = 0L
    private var heardSound = false
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var timer: TextView
    private lateinit var status: TextView
    private lateinit var note: EditText
    private lateinit var pulse: View

    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startRecording()
            else {
                Toast.makeText(this, "Microphone permission is needed", Toast.LENGTH_LONG).show()
                finish()
            }
        }

    private var autoText = false

    /** Google speech: returns the words and (on most phones) the audio too. */
    private val transcribe = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        val words = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!words.isNullOrBlank()) {
            val cur = note.text.toString()
            note.setText(if (cur.isBlank()) words else "$cur $words")
        }
        val audio: Uri? = data?.data
        if (audio != null) {
            try {
                val f = File(MemoDb.memoDir(this), "voice_${System.currentTimeMillis()}.amr")
                contentResolver.openInputStream(audio)?.use { input -> f.outputStream().use { input.copyTo(it) } }
                file?.delete()
                file = f
                savedDuration = ImageUtil.mediaDuration(f.absolutePath)
                timer.text = ShareUtil.formatDuration(savedDuration)
            } catch (e: Exception) {
                // audio not available; keep the words only
            }
        }
        status.text = if (file != null) "✓ recorded + transcribed" else "✓ transcribed (text only)"
        if (autoText) {
            autoText = false
            if (words.isNullOrBlank() && file == null) {
                status.text = "recording…"
                startRecording()   // nothing heard / speech closed: record normally
            } else handler.postDelayed({ if (!isFinishing) finishRecording(Action.SAVE) }, 900)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val ms = elapsed()
            timer.text = ShareUtil.formatDuration(ms)
            val amp = try {
                recorder?.maxAmplitude ?: 0
            } catch (e: Exception) {
                0
            }
            val now = SystemClock.elapsedRealtime()
            if (amp > 2500) {
                lastLoudAt = now
                heardSound = true
            }
            val scale = 1f + (amp / 32767f).coerceAtMost(1f) * 0.5f
            pulse.animate().scaleX(scale).scaleY(scale).setDuration(110).start()

            // Phase 2: stop by itself after a few seconds of silence
            if (Prefs.autoStop(this@QuickVoiceActivity) && heardSound && ms > 1500 &&
                now - lastLoudAt > Prefs.silenceSec(this@QuickVoiceActivity) * 1000L
            ) {
                finishRecording(Action.SAVE)
                return
            }
            handler.postDelayed(this, 120)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isActive = true
        current = WeakReference(this)
        setContentView(R.layout.activity_quick_voice)
        timer = findViewById(R.id.timer)
        status = findViewById(R.id.status)
        note = findViewById(R.id.note)
        pulse = findViewById(R.id.pulse)

        setupExtras { action -> finishRecording(action) }
        findViewById<View>(R.id.btnTranscribe).setOnClickListener { startTranscribe() }
        onBackPressedDispatcher.addCallback(this) { onCancel() }

        if (Prefs.autoStop(this)) status.text = "● REC · auto-stop after ${Prefs.silenceSec(this)}s silence"

        // Let the wake word listener release the mic first
        if (BubbleService.isRunning) {
            startService(Intent(this, BubbleService::class.java).setAction(BubbleService.ACTION_PAUSE_WAKE))
        }
        if (savedInstanceState == null) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED
            ) {
                handler.postDelayed({
                    // speech-to-text first (gives text + audio on most phones); plain recording if that fails
                    if (Prefs.voiceToText(this) && Speech.available(this)) { autoText = true; startTranscribe() } else startRecording()
                }, if (Prefs.wakeWord(this)) 400 else 0)
            } else micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun elapsed() = SystemClock.elapsedRealtime() - startAt

    @Suppress("DEPRECATION")
    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()

    private fun startRecording() {
        if (isFinishing) return
        val f = File(MemoDb.memoDir(this), "voice_${System.currentTimeMillis()}.m4a")
        val r = newRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(96_000)
            r.setAudioSamplingRate(44_100)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
        } catch (e: Exception) {
            r.release()
            f.delete()
            Toast.makeText(this, "Can't start recording", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        recorder = r
        file = f
        startAt = SystemClock.elapsedRealtime()
        lastLoudAt = startAt
        handler.post(tick)
        BubbleService.setRecording(true, startAt)
    }

    /** Stops the recorder and keeps the length in [savedDuration]. */
    private fun stopRecording() {
        handler.removeCallbacks(tick)
        BubbleService.setRecording(false, 0)
        val r = recorder ?: return
        savedDuration = elapsed()
        try {
            r.stop()
        } catch (e: Exception) {
            file?.delete()
            file = null
        }
        r.release()
        recorder = null
    }

    private fun startTranscribe() {
        // free the mic for Google speech
        stopRecording()
        file?.delete()
        file = null
        val i = Speech.intent(this, "Speak your memo")
            .putExtra("android.speech.extra.GET_AUDIO_FORMAT", "audio/AMR")
            .putExtra("android.speech.extra.GET_AUDIO", true)
        try {
            transcribe.launch(i)
            status.text = "listening…"
        } catch (e: Exception) {
            Toast.makeText(this, "Speech-to-text isn't available on this phone", Toast.LENGTH_LONG).show()
        }
    }

    fun finishRecording(action: Action) {
        if (isFinishing) return
        if (recorder != null) stopRecording()
        val f = file
        val text = note.text.toString().trim()
        if (f == null || !f.exists() || savedDuration < 700) {
            f?.delete()
            file = null
            if (text.isNotBlank()) {
                complete(Memo(type = MemoType.TEXT, text = text), action)
            } else {
                Toast.makeText(this, "Recording too short", Toast.LENGTH_SHORT).show()
                finish()
            }
            return
        }
        file = null
        complete(Memo(type = MemoType.VOICE, path = f.absolutePath, durationMs = savedDuration, text = text), action)
    }

    override fun onCancel() {
        stopRecording()
        file?.delete()
        file = null
        finish()
    }

    override fun onDestroy() {
        if (recorder != null) {
            stopRecording()
            file?.delete()
        }
        handler.removeCallbacksAndMessages(null)
        isActive = false
        BubbleService.setRecording(false, 0)
        if (current?.get() === this) current = null
        super.onDestroy()
    }
}
