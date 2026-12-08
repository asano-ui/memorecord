package com.memorec.app

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.io.File

class QuickVoiceActivity : AppCompatActivity() {

    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var timer: TextView
    private lateinit var pulse: View

    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startRecording()
            else {
                Toast.makeText(this, "Microphone permission is needed", Toast.LENGTH_LONG).show()
                finish()
            }
        }

    private val tick = object : Runnable {
        override fun run() {
            timer.text = ShareUtil.formatDuration(elapsed())
            val amp = try {
                recorder?.maxAmplitude ?: 0
            } catch (e: Exception) {
                0
            }
            val scale = 1f + (amp / 32767f).coerceAtMost(1f) * 0.5f
            pulse.animate().scaleX(scale).scaleY(scale).setDuration(110).start()
            handler.postDelayed(this, 120)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quick_voice)
        timer = findViewById(R.id.timer)
        pulse = findViewById(R.id.pulse)

        findViewById<View>(R.id.scrim).setOnClickListener { cancel() }
        findViewById<View>(R.id.btnCancel).setOnClickListener { cancel() }
        findViewById<View>(R.id.btnSave).setOnClickListener { finishRecording(send = false) }
        findViewById<View>(R.id.btnSend).setOnClickListener { finishRecording(send = true) }
        onBackPressedDispatcher.addCallback(this) { cancel() }

        if (savedInstanceState == null) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED
            ) startRecording()
            else micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun elapsed() = SystemClock.elapsedRealtime() - startAt

    @Suppress("DEPRECATION")
    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()

    private fun startRecording() {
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
        handler.post(tick)
    }

    /** Stops the recorder and returns the length in ms. */
    private fun stopRecording(): Long {
        handler.removeCallbacks(tick)
        val r = recorder ?: return 0
        val duration = elapsed()
        try {
            r.stop()
        } catch (e: Exception) {
            file?.delete()
            file = null
        }
        r.release()
        recorder = null
        return duration
    }

    private fun finishRecording(send: Boolean) {
        if (recorder == null) {
            finish()
            return
        }
        val duration = stopRecording()
        val f = file
        if (f == null || duration < 700) {
            f?.delete()
            file = null
            Toast.makeText(this, "Recording too short", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val memo = MemoDb(this).insert(
            Memo(type = MemoType.VOICE, path = f.absolutePath, durationMs = duration)
        )
        file = null
        if (send) ShareUtil.send(this, memo)
        else Toast.makeText(this, "Voice memo saved", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun cancel() {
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
        super.onDestroy()
    }
}
