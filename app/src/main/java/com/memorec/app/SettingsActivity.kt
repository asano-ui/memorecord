package com.memorec.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.biometric.BiometricManager
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import java.io.File

class SettingsActivity : AppCompatActivity() {

    private var changed = false
    private var pendingSwitch: MaterialSwitch? = null
    private var pendingKey = ""

    /** Asks for permissions; if refused, the switch goes back off. */
    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val ok = res.values.any { it }
        if (!ok) {
            pendingSwitch?.isChecked = false
            Prefs.setBool(this, pendingKey, false)
            Toast.makeText(this, "Permission needed for this feature", Toast.LENGTH_LONG).show()
        }
        pendingSwitch = null
    }

    private val restorePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val n = BackupUtil.restore(this, uri)
            Toast.makeText(this, "Restored $n memo(s)", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Restore failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scroll)
        findViewById<TextView>(R.id.screenTitle).text = "SETTINGS"
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        val root = findViewById<LinearLayout>(R.id.container)

        // ---- Theme ----
        Ui.heading(root, "// THEME")
        themeToggle(Ui.card(root))

        // ---- Phase 2: hands-free ----
        Ui.heading(root, "// HANDS-FREE")
        val hf = Ui.card(root)
        Ui.switch(hf, "Auto-stop voice memo on silence", Prefs.autoStop(this)) { set("auto_stop", it) }
        Ui.field(hf, "Seconds of silence before stopping (default 3)", Prefs.silenceSec(this).toString(), number = true) {
            it.toIntOrNull()?.let { s -> Prefs.setInt(this, "silence_sec", s.coerceIn(1, 30)) }
        }
        Ui.switch(hf, "Shake phone to start / stop recording", Prefs.shake(this)) { set("shake", it) }
        Ui.hint(hf, "Shake hard 3 times. Off by default so bumps on the road don't trigger it.")
        Ui.switch(hf, "Headset / Bluetooth button starts recording", Prefs.headset(this)) { set("headset", it) }
        Ui.hint(hf, "Works best when no music app is playing.")
        lateinit var wake: MaterialSwitch
        wake = Ui.switch(hf, "Wake word: say \"record memo\" (beta)", Prefs.wakeWord(this)) { on ->
            set("wake_word", on)
            if (on) need(wake, "wake_word", Manifest.permission.RECORD_AUDIO)
        }
        Ui.hint(hf, "Listens all the time while the floating button is on. Uses more battery, and some phones beep each time it restarts listening.")

        // ---- Phase 3 / 4 ----
        Ui.heading(root, "// LOCATION & CAMERA")
        val lc = Ui.card(root)
        lateinit var loc: MaterialSwitch
        loc = Ui.switch(lc, "Save GPS location with each memo", Prefs.location(this)) { on ->
            set("location", on)
            if (on) need(loc, "location", Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        Ui.switch(lc, "Stamp date, time & GPS on photos", Prefs.stamp(this)) { set("stamp", it) }

        // ---- Phase 5: sending & safety ----
        Ui.heading(root, "// SENDING")
        val sd = Ui.card(root)
        Ui.hint(sd, "Favourite WhatsApp number (for the ★ button)")
        Ui.field(sd, "e.g. 012-345 6789", Prefs.favNumber(this), phone = true) { Prefs.setString(this, "fav_number", it.trim()) }

        Ui.heading(root, "// SOS")
        val sos = Ui.card(root)
        lateinit var sosSw: MaterialSwitch
        sosSw = Ui.switch(sos, "Long-press floating button = SOS", Prefs.sosEnabled(this)) { on ->
            set("sos", on)
            if (on) need(sosSw, "sos", Manifest.permission.SEND_SMS, Manifest.permission.ACCESS_FINE_LOCATION)
        }
        Ui.field(sos, "SOS phone number (gets an SMS)", Prefs.sosNumber(this), phone = true) { Prefs.setString(this, "sos_number", it.trim()) }
        Ui.hint(sos, "5-second countdown you can cancel, then an SMS with your Google Maps location. Normal SMS rates apply.")
        Ui.button(sos, "Test SOS screen", outlined = true) {
            if (Prefs.sosNumber(this).isBlank()) Toast.makeText(this, "Enter an SOS number first", Toast.LENGTH_SHORT).show()
            else startActivity(Intent(this, SosActivity::class.java))
        }

        Ui.heading(root, "// PRIVACY")
        val pv = Ui.card(root)
        lateinit var lock: MaterialSwitch
        lock = Ui.switch(pv, "Lock app with fingerprint / screen lock", Prefs.appLock(this)) { on ->
            val auth = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            if (on && BiometricManager.from(this).canAuthenticate(auth) != BiometricManager.BIOMETRIC_SUCCESS) {
                lock.isChecked = false
                Toast.makeText(this, "Set up a fingerprint or screen lock on your phone first", Toast.LENGTH_LONG).show()
            } else Prefs.setBool(this, "app_lock", on)
        }
        Ui.hint(pv, "The memo list needs unlocking. Quick capture from the floating button still works.")

        Ui.heading(root, "// BACKUP")
        val bk = Ui.card(root)
        Ui.hint(bk, "Makes one .zip with all memos, photos, videos and recordings. Choose Google Drive in the share list to keep it safe.")
        Ui.button(bk, "Back up to Google Drive") { backup() }
        Ui.button(bk, "Restore from backup", outlined = true) {
            restorePicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }

        Ui.heading(root, "// ABOUT")
        Ui.hint(Ui.card(root), "Memo Rec 2.0 · all memos stay on this phone unless you send or back them up.")
    }

    private fun set(key: String, v: Boolean) {
        Prefs.setBool(this, key, v)
        changed = true
    }

    private fun need(sw: MaterialSwitch, key: String, vararg p: String) {
        val missing = p.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return
        pendingSwitch = sw
        pendingKey = key
        perms.launch(missing.toTypedArray())
    }

    private fun themeToggle(card: LinearLayout) {
        val group = layoutInflater.inflate(R.layout.theme_toggle, card, false) as MaterialButtonToggleGroup
        card.addView(group)
        group.check(
            when (ThemePrefs.get(this)) {
                AppCompatDelegate.MODE_NIGHT_YES -> R.id.btnDark
                AppCompatDelegate.MODE_NIGHT_NO -> R.id.btnDay
                else -> R.id.btnAuto
            }
        )
        group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val mode = when (id) {
                R.id.btnDark -> AppCompatDelegate.MODE_NIGHT_YES
                R.id.btnDay -> AppCompatDelegate.MODE_NIGHT_NO
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            if (mode != ThemePrefs.get(this)) {
                changed = true
                refreshBubble()
                ThemePrefs.set(this, mode)
            }
        }
    }

    private fun backup() {
        val btnText = "Preparing backup…"
        Toast.makeText(this, btnText, Toast.LENGTH_SHORT).show()
        Thread {
            val result: File? = try {
                BackupUtil.export(this)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (result == null) {
                    Toast.makeText(this, "Backup failed", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val uri = AppFiles.uri(this, result)
                val i = Intent(Intent.ACTION_SEND).setType("application/zip")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(i, "Save backup (choose Drive)"))
            }
        }.start()
    }

    private fun refreshBubble() {
        if (BubbleService.isRunning) {
            startService(
                Intent(this, BubbleService::class.java)
                    .setAction(BubbleService.ACTION_REFRESH)
                    .putExtra(BubbleService.EXTRA_FROM_UI, true)
            )
        }
    }

    override fun onPause() {
        super.onPause()
        if (changed) {
            changed = false
            refreshBubble()
        }
    }
}
