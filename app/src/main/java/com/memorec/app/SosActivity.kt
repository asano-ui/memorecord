package com.memorec.app

import android.Manifest
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.telephony.SmsManager
import android.view.View
import android.widget.TextView
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Long-press the floating button: 5 s countdown, then SMS your location to the SOS contact. */
class SosActivity : AppCompatActivity() {

    private var location: Location? = null
    private var timer: CountDownTimer? = null
    private var sent = false
    private lateinit var count: TextView
    private lateinit var info: TextView
    private lateinit var cancel: MaterialButton
    private lateinit var whatsApp: MaterialButton
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sos)
        count = findViewById(R.id.count)
        info = findViewById(R.id.info)
        cancel = findViewById(R.id.btnCancel)
        whatsApp = findViewById(R.id.btnWhatsApp)

        val number = Prefs.sosNumber(this)
        info.text = "Sending your location by SMS to\n$number"
        cancel.setOnClickListener { finish() }
        onBackPressedDispatcher.addCallback(this) { finish() }
        whatsApp.setOnClickListener {
            ShareUtil.sendTextToWhatsApp(this, ShareUtil.normalizeNumber(number), message())
        }

        LocationHelper.fetch(this) { loc ->
            val cur = location
            if (cur == null || loc.accuracy <= cur.accuracy || loc.time - cur.time > 30_000) location = loc
        }
        vibrate(longArrayOf(0, 300, 150, 300))

        timer = object : CountDownTimer(5_000, 1_000) {
            override fun onTick(ms: Long) {
                count.text = ((ms + 999) / 1000).toString()
                vibrate(longArrayOf(0, 80))
            }

            override fun onFinish() {
                count.text = "0"
                // give GPS a few more seconds if we still have nothing
                if (location == null) {
                    info.text = "Getting GPS fix…"
                    handler.postDelayed({ send() }, 5_000)
                } else send()
            }
        }.start()
    }

    private fun message(): String {
        val time = SimpleDateFormat("h:mm a, d MMM", Locale.ENGLISH).format(Date())
        val loc = location
        val where = if (loc != null) LocationHelper.mapsUrl(loc.latitude, loc.longitude) +
            String.format(Locale.US, " (±%.0fm)", loc.accuracy)
        else "location unavailable"
        return "SOS! I need help. Sent from Memo Rec at $time.\nMy location: $where"
    }

    private fun send() {
        if (sent || isFinishing) return
        sent = true
        val number = Prefs.sosNumber(this).filter { it.isDigit() || it == '+' }
        val ok = ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED
        val result = if (!ok) "SMS permission missing — use WhatsApp below"
        else try {
            val sms = smsManager()
            val parts = sms.divideMessage(message())
            sms.sendMultipartTextMessage(number, null, parts, null, null)
            "✓ SOS SMS sent to $number"
        } catch (e: Exception) {
            "SMS failed — use WhatsApp below"
        }
        count.text = "!"
        info.text = result
        cancel.text = "CLOSE"
        whatsApp.visibility = View.VISIBLE
        vibrate(longArrayOf(0, 600))
    }

    @Suppress("DEPRECATION")
    private fun smsManager(): SmsManager =
        if (Build.VERSION.SDK_INT >= 31) getSystemService(SmsManager::class.java) else SmsManager.getDefault()

    @Suppress("DEPRECATION")
    private fun vibrator(): Vibrator =
        if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
        else getSystemService(Vibrator::class.java)

    private fun vibrate(pattern: LongArray) {
        try {
            vibrator().vibrate(VibrationEffect.createWaveform(pattern, -1))
        } catch (e: Exception) {
            // no vibrator
        }
    }

    override fun onDestroy() {
        timer?.cancel()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
