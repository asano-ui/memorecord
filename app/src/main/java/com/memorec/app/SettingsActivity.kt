package com.memorec.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import java.io.File

class SettingsActivity : ThemedActivity() {

    private var changed = false
    private var pendingSwitch: MaterialSwitch? = null
    private var pendingKey = ""

    /** Asks for permissions; if refused, the switch goes back off. */
    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.none { it }) {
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
            val note = Vault.lastRestoreNote?.let { "\n$it" } ?: ""
            Toast.makeText(this, "Restored $n memo(s)$note", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Restore failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            Prefs.setString(this, "backup_tree", uri.toString())
            Toast.makeText(this, "Daily backups will go to that folder", Toast.LENGTH_LONG).show()
            recreate()
        } catch (e: Exception) {
            Toast.makeText(this, "Can't use that folder. Pick another one.", Toast.LENGTH_LONG).show()
        }
    }

    private val syncPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            Prefs.setBool(this, "sync_on", true)
            Sync.setFolder(this, uri)
            Toast.makeText(this, "Sync is on. Pick the same folder on your other phones.", Toast.LENGTH_LONG).show()
            Partner.askWho(this) { recreate() }
        } catch (e: Exception) {
            Toast.makeText(this, "Can't use that folder. Pick another one.", Toast.LENGTH_LONG).show()
        }
    }

    private val calPerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.all { it }) pickCalendar() else Toast.makeText(this, "Calendar permission is needed", Toast.LENGTH_LONG).show()
    }

    private fun pickCalendar() {
        val cals = CalendarSync.calendars(this)
        if (cals.isEmpty()) { Toast.makeText(this, "No calendar found on this phone", Toast.LENGTH_LONG).show(); return }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("Add tasks to which calendar?")
            .setItems(cals.map { it.second }.toTypedArray()) { _, i ->
                getSharedPreferences("settings", MODE_PRIVATE).edit().putLong("cal_id", cals[i].first).apply()
                Thread {
                    val n = CalendarSync.syncAll(this)
                    runOnUiThread { Toast.makeText(this, "Calendar on · $n upcoming task(s) added", Toast.LENGTH_LONG).show(); recreate() }
                }.start()
            }.show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scroll)
        findViewById<TextView>(R.id.screenTitle).text = "Settings"
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        BottomNav.setup(this, BottomNav.SETTINGS)
        val root = findViewById<LinearLayout>(R.id.container)

        // ---- Theme ----
        Ui.heading(root, "Theme")
        themePicker(Ui.card(root))

        // ---- Floating menu ----
        Ui.button(root, "📰 News tape on Home", outlined = true) { startActivity(Intent(this, TapeSettingsActivity::class.java)) }
        Ui.heading(root, "Floating menu")
        val fm = Ui.card(root)
        Ui.text(fm, BubbleMenu.visible(this).joinToString(" → ") { it.label.substringBefore(" memo") }, 14f)
        Ui.button(fm, "Sort & choose buttons", icon = R.drawable.ic_drag) {
            startActivity(Intent(this, BubbleMenuActivity::class.java))
        }
        Ui.switch(fm, "Idle animation", Prefs.idleAnim(this)) { set("idle_anim", it) }
        Ui.hint(fm, "Pick one or more. Breathing, Heartbeat and Float move the whole button, so only one of them at a time. Eyes and Snow globe go inside the button, also one at a time.")
        idlePicker(fm)
        Ui.hint(fm, "Animation speed")
        toggle(fm, listOf("slow" to "Slow", "normal" to "Normal", "fast" to "Fast"), Prefs.idleSpeed(this)) {
            Prefs.setString(this, "idle_speed", it); changed = true
        }

        // ---- Categories ----
        Ui.heading(root, "Categories")
        val cat = Ui.card(root)
        Ui.text(cat, Categories.all(this).joinToString("   ") { it.label }, 15f)
        Ui.button(cat, "Manage categories", icon = R.drawable.ic_category) {
            startActivity(Intent(this, CategoriesActivity::class.java))
        }
        Ui.switch(cat, "Auto-pick category by place", Prefs.autoTag(this)) { set("auto_tag", it) }
        Ui.hint(cat, "Memo Rec learns where you use each category (e.g. ⛽ Fuel at your usual petrol station) and picks it for you next time.")

        // ---- AI ----
        Ui.heading(root, "AI assistant")
        val ai = Ui.card(root)
        Ui.hint(ai, if (Ai.ready(this)) "✓ Free Gemini key added · model: ${Ai.model(this)}" else "Ask questions about your memos, tasks and money, and turn speech into tasks. Free with your own Google key.")
        Ui.button(ai, if (Ai.ready(this)) "Open AI assistant" else "Set up free AI (2 min)", icon = R.drawable.ic_ai) {
            startActivity(Intent(this, AssistantActivity::class.java))
        }
        Ui.switch(ai, "Read receipts with AI (more accurate)", Ai.receiptAi(this)) { Prefs.setBool(this, "ai_receipt", it) }

        // ---- Tasks & productivity ----
        Ui.heading(root, "Tasks & productivity")
        val tk = Ui.card(root)
        Ui.switch(tk, "Read dates in memos (\"esok 3 petang …\")", Prefs.smartDates(this)) { Prefs.setBool(this, "smart_dates", it) }
        Ui.hint(tk, "Writing \"esok 3 petang ambil barang\" sets a reminder for tomorrow 3:00 PM and adds it to Today.")
        Ui.switch(tk, "Voice memos become text automatically", Prefs.voiceToText(this)) { Prefs.setBool(this, "voice_text", it) }
        Ui.hint(tk, "Uses Google speech-to-text. Most phones keep the recording too.")
        val mm = Summaries.morningMin(this)
        Ui.switch(tk, "Morning summary at " + String.format(java.util.Locale.US, "%d:%02d %s", if (mm / 60 % 12 == 0) 12 else mm / 60 % 12, mm % 60, if (mm < 720) "AM" else "PM"), Summaries.morningOn(this)) {
            Prefs.setBool(this, "morning", it); Summaries.schedule(this)
        }
        Ui.button(tk, "Change morning summary time", outlined = true) {
            android.app.TimePickerDialog(this, { _, h, m ->
                getSharedPreferences("settings", MODE_PRIVATE).edit().putInt("morning_min", h * 60 + m).apply()
                Summaries.schedule(this); recreate()
            }, mm / 60, mm % 60, false).show()
        }
        Ui.switch(tk, "Weekly summary (Sunday 8 PM)", Summaries.weeklyOn(this)) { Prefs.setBool(this, "weekly", it); Summaries.schedule(this) }
        Ui.switch(tk, "Add tasks to Google / phone calendar", CalendarSync.on(this)) { on ->
            if (on) {
                if (CalendarSync.allowed(this)) pickCalendar()
                else calPerm.launch(arrayOf(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR))
            } else {
                getSharedPreferences("settings", MODE_PRIVATE).edit().putLong("cal_id", -1).apply()
                Toast.makeText(this, "New tasks won't be added to the calendar", Toast.LENGTH_SHORT).show()
            }
        }
        Ui.hint(tk, "Tasks with a date show up in your Google Calendar on every device.")
        Ui.button(tk, "Focus timer", outlined = true, icon = R.drawable.ic_alarm) { startActivity(Intent(this, FocusActivity::class.java)) }
        Ui.button(tk, "Projects", outlined = true, icon = R.drawable.ic_category) { startActivity(Intent(this, ProjectsActivity::class.java)) }

        // ---- Money ----
        Ui.heading(root, "Money")
        val mo = Ui.card(root)
        lateinit var pay: MaterialSwitch
        pay = Ui.switch(mo, "Catch payments from bank & e-wallet notifications", Prefs.payReader(this)) { on ->
            Prefs.setBool(this, "pay_reader", on)
            if (on && !PayReader.enabled(this)) {
                Toast.makeText(this, "Find \"Memo Rec payments\" and allow it", Toast.LENGTH_LONG).show()
                try { startActivity(PayReader.settingsIntent()) } catch (e: Exception) {}
            }
        }
        Ui.hint(mo, "Touch 'n Go, MAE, CIMB, GrabPay, ShopeePay, Boost, bank SMS… When you pay, Memo Rec asks \"Save RM 8.50 · Food?\". It reads the notification on your phone only and never sends it anywhere.")
        if (Prefs.payReader(this) && !PayReader.enabled(this)) {
            Ui.button(mo, "Allow notification access", outlined = true) { try { startActivity(PayReader.settingsIntent()) } catch (e: Exception) {} }
        }
        Ui.switch(mo, "Save found payments without asking", Prefs.payAuto(this)) { Prefs.setBool(this, "pay_auto", it) }
        Ui.switch(mo, "10 pm daily check (\"anything missed?\")", Prefs.dailyCheck(this)) {
            Prefs.setBool(this, "daily_check", it); DailyCheck.schedule(this)
        }
        Ui.button(mo, "Budgets, wallets, bills, goals, debts", outlined = true, icon = R.drawable.ic_wallet) {
            startActivity(Intent(this, MoneyActivity::class.java))
        }

        // ---- Hands-free ----
        Ui.heading(root, "Hands-free")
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
        Ui.hint(hf, "Listens all the time while the floating button is on. Uses more battery; some phones beep when it restarts listening.")

        // ---- Speech ----
        Ui.heading(root, "Speech language")
        val sp = Ui.card(root)
        Ui.hint(sp, "Used for voice-to-text, the Speak button, the wake word and Read aloud.")
        toggle(sp, listOf("" to "Phone default", "ms-MY" to "Bahasa Melayu", "en-US" to "English"), Prefs.speechLang(this)) {
            Prefs.setString(this, "speech_lang", it); changed = true
        }

        // ---- Location & camera ----
        Ui.heading(root, "Location & camera")
        val lc = Ui.card(root)
        lateinit var loc: MaterialSwitch
        loc = Ui.switch(lc, "Save GPS location with each memo", Prefs.location(this)) { on ->
            set("location", on)
            if (on) need(loc, "location", Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        Ui.switch(lc, "Stamp date, time & GPS on photos", Prefs.stamp(this)) { set("stamp", it) }

        // ---- Sending ----
        Ui.heading(root, "Sending")
        val sd = Ui.card(root)
        Ui.hint(sd, "Favourite WhatsApp number (for the ★ button)")
        Ui.field(sd, "e.g. 012-345 6789", Prefs.favNumber(this), phone = true) { Prefs.setString(this, "fav_number", it.trim()) }

        // ---- SOS ----
        Ui.heading(root, "SOS")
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

        // ---- Privacy ----
        Ui.heading(root, "Privacy")
        val pv = Ui.card(root)
        lateinit var lock: MaterialSwitch
        lock = Ui.switch(pv, "Lock app with fingerprint / screen lock", Prefs.appLock(this)) { on ->
            val auth = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            if (on && BiometricManager.from(this).canAuthenticate(auth) != BiometricManager.BIOMETRIC_SUCCESS) {
                lock.isChecked = false
                Toast.makeText(this, "Set up a fingerprint or screen lock on your phone first", Toast.LENGTH_LONG).show()
            } else Prefs.setBool(this, "app_lock", on)
        }
        Ui.hint(pv, "The dashboard needs unlocking. Quick capture from the floating button still works.")
        if (!Vault.hidden(this) && Features.on(this, Features.VAULT)) {
            Ui.button(pv, "Secret vault", icon = R.drawable.ic_lock) {
                startActivity(Intent(this, VaultActivity::class.java))
            }
            Ui.hint(pv, "Passwords, photos, documents and seed phrases with AES-256 encryption. Password + fingerprint, recovery code on paper, screenshots blocked.")
        }
        // hidden vault: long-press the title
        findViewById<TextView>(R.id.screenTitle).setOnLongClickListener {
            if (Vault.hidden(this)) { startActivity(Intent(this, VaultActivity::class.java)); true } else false
        }

        // ---- Shortcuts ----
        Ui.heading(root, "Shortcuts")
        val sc = Ui.card(root)
        Ui.hint(sc, "Home-screen widget: long-press your home screen → Widgets → Memo Rec.\nQuick Settings tile: pull down the notification panel → edit (✏️) → drag \"Voice memo\" in.")

        // ---- Backup ----
        Ui.heading(root, "Backup & export")
        val sy = Ui.card(root)
        Ui.text(sy, "🔄 Sync between your phones", 16f, bold = true)
        if (Sync.folder(this) == null) {
            Ui.hint(sy, "Keeps memos, tasks, money, photos, recordings, settings and the secret vault (still encrypted) the same on all your phones, automatically.\n\n" +
                "1. Tap the button and pick (or make) a folder in Google Drive, e.g. \"MemoRec Sync\".\n2. Do the same on your other phone and pick the SAME folder.\n" +
                "Needs the Google Drive app on each phone.")
            Ui.button(sy, "Choose sync folder", icon = R.drawable.ic_download) { syncPicker.launch(null) }
        } else {
            val last = Sync.last(this)
            Ui.hint(sy, (if (last > 0) "Last sync: " + java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.ENGLISH).format(java.util.Date(last)) else "Not synced yet") +
                (Sync.devices(this).takeIf { it.isNotBlank() }?.let { "\nPhones: $it" } ?: "") +
                (getSharedPreferences("settings", MODE_PRIVATE).getString("sync_found", "")?.takeIf { it.isNotBlank() }?.let { "\n$it" } ?: "") +
                Sync.errorText(this).let { if (it.isNotBlank()) "\n⚠️ $it" else "" } +
                "\nSyncs every 15 minutes and when you open the app. If the vault was changed on two phones, the newest one wins.")
            if (Sync.lostAccess(this) || !Sync.hasAccess(this)) Ui.button(sy, "Reconnect folder") { syncPicker.launch(null) }
            Ui.switch(sy, "Automatic sync", Sync.on(this)) { on -> Prefs.setBool(this, "sync_on", on); Sync.schedule(this) }
            Ui.button(sy, "Sync now", icon = R.drawable.ic_download) {
                Toast.makeText(this, "Syncing…", Toast.LENGTH_SHORT).show()
                Thread {
                    val msg = try { val r = Sync.run(this); "Synced · ${r.pulled} changes from ${r.devices - 1} other phone(s)" }
                        catch (e: Exception) { CrashLog.report(this, "sync now", e)
                        if (e is SecurityException) { getSharedPreferences("settings", MODE_PRIVATE).edit().putString("sync_error", Sync.NO_ACCESS).apply(); "Lost access to the sync folder — tap Reconnect folder" }
                        else "Sync failed: ${e.message}" }
                    runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); recreate() }
                }.start()
            }
            Ui.text(sy, "💞 Sharing with your partner", 15f, bold = true).setPadding(0, Ui.dp(this, 14), 0, 0)
            val ps = Partner.partners(this)
            Ui.hint(sy, "You: " + Partner.myName(this).ifBlank { "(no name yet)" } +
                (if (ps.isEmpty()) "\nNo partner yet." else "\nPartner: " + ps.values.joinToString(", ") { it.ifBlank { "Partner" } }) +
                "\n\nShared: memos, voice, photos, tasks, checklists, and shared savings goals. Not shared: money (your partner can only look), settings, the secret vault, and memos marked 🔒 Only me." +
                "\n\nTo add your partner: in the Google Drive app, share this sync folder with your partner's Google account (Editor). On their phone: Drive → Shared with me → the folder → Add shortcut to Drive. Then in Memo Rec: Choose sync folder → pick it → \"Someone else — my partner\"." +
                "\n\nNote: \"Only me\" memos are hidden in your partner's app, but the sync file in Drive is not encrypted.")
            Ui.switch(sy, "Pop-up when my partner changes something", Partner.notifyOn(this)) { Prefs.setBool(this, "partner_notify", it) }
            Ui.button(sy, "Your name", outlined = true) { Partner.askName(this, done = { recreate() }) }
            Ui.button(sy, "Who uses this phone?", outlined = true) { Partner.askWho(this) { recreate() } }
            Ui.button(sy, "Change sync folder", outlined = true) { syncPicker.launch(null) }
            Ui.button(sy, "Stop syncing on this phone", outlined = true) { Sync.setFolder(this, null); recreate() }
        }
        val bk = Ui.card(root)
        Ui.hint(bk, "One .zip with all memos, categories, photos, videos, recordings and PDFs, plus the secret vault (still encrypted). Choose Google Drive in the share list to keep it safe.")
        Ui.button(bk, "Back up to Google Drive", icon = R.drawable.ic_download) { backup() }
        Ui.button(bk, "Restore from backup", outlined = true) {
            restorePicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }
        Ui.switch(bk, "Automatic daily backup", AutoBackup.on(this)) { on ->
            Prefs.setBool(this, "auto_backup", on); AutoBackup.schedule(this)
        }
        val last = AutoBackup.last(this)
        Ui.hint(bk, "Keeps the last 7 days in " + AutoBackup.where(this) + ". " +
            (if (last > 0) "Last: " + java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.ENGLISH).format(java.util.Date(last)) + "." else "") +
            AutoBackup.lastError(this).let { if (it.isNotBlank()) " ⚠️ $it" else "" } +
            " These files stay even if you uninstall the app — use them with Restore.")
        Ui.button(bk, "Choose backup folder", outlined = true) { folderPicker.launch(null) }
        Ui.button(bk, "Back up to that folder now", outlined = true) {
            Toast.makeText(this, "Backing up…", Toast.LENGTH_SHORT).show()
            Thread {
                val msg = try { "Saved to " + AutoBackup.run(this) } catch (e: Exception) { "Backup failed: ${e.message}" }
                runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); recreate() }
            }.start()
        }
        Ui.button(bk, "🗑 Trash (deleted memos)", outlined = true) { startActivity(Intent(this, TrashActivity::class.java)) }
        Ui.button(bk, "Export spreadsheet (CSV)", outlined = true) {
            try {
                ShareUtil.shareFile(this, CsvUtil.export(this, 0, "all"), "text/csv", "Save or send spreadsheet")
            } catch (e: Exception) {
                Toast.makeText(this, "Export failed", Toast.LENGTH_LONG).show()
            }
        }

        Ui.heading(root, "About")
        val about = Ui.card(root)
        Ui.hint(about, "Memo Rec 5.7 · your memos stay on this phone unless you send or back them up.")
        Ui.button(root, "Error log (stack traces)", outlined = true, icon = R.drawable.ic_info) { CrashLog.show(this) }
        var taps = 0
        about.setOnClickListener {
            if (Prefs.secretUnlocked(this)) return@setOnClickListener
            taps++
            val left = 20 - taps
            when {
                left <= 0 -> {
                    Prefs.setBool(this, "secret_unlocked", true)
                    Toast.makeText(this, "Secret settings unlocked", Toast.LENGTH_SHORT).show()
                    recreate()
                }
                left <= 5 -> Toast.makeText(this, "$left more…", Toast.LENGTH_SHORT).show()
            }
        }

        // ---- Secret settings (tap About 20 times) ----
        if (Prefs.secretUnlocked(this)) {
            Ui.heading(root, "Secret settings")
            val sec = Ui.card(root)
            Ui.switch(sec, "Delivery features", Prefs.driver(this)) { on ->
                Prefs.setBool(this, "driver_features", on)
                Categories.invalidate()
                changed = true
                updateWidgets()
            }
            Ui.hint(sec, "Job memo, Proof of delivery, Start / stop trip, Driving mode, mileage stats and the Job, Fuel and Car categories.")
            Ui.button(sec, "Hide secret settings", outlined = true) {
                Prefs.setBool(this, "secret_unlocked", false)
                recreate()
            }
        }
    }

    /** Refresh the home-screen widget so the Job button shows / hides. */
    private fun updateWidgets() {
        val mgr = android.appwidget.AppWidgetManager.getInstance(this)
        val ids = mgr.getAppWidgetIds(android.content.ComponentName(this, MemoWidget::class.java))
        if (ids.isNotEmpty()) MemoWidget().onUpdate(this, mgr, ids)
    }

    /** Multi-select chips for the idle animation styles. */
    private fun idlePicker(card: LinearLayout) {
        val group = com.google.android.material.chip.ChipGroup(this)
        val chosen = Prefs.idleStyles(this).toMutableSet()
        val chips = HashMap<String, com.google.android.material.chip.Chip>()
        var syncing = false
        for ((key, label) in IdleFx.STYLES) {
            val chip = layoutInflater.inflate(R.layout.item_chip, group, false) as com.google.android.material.chip.Chip
            chip.text = label
            chip.isChecked = key in chosen
            chips[key] = chip
            chip.setOnCheckedChangeListener { _, on ->
                if (syncing) return@setOnCheckedChangeListener
                if (on) {
                    // only one motion and one face at a time
                    val clash = when (key) {
                        in IdleFx.MOTIONS -> IdleFx.MOTIONS
                        in IdleFx.FACES -> IdleFx.FACES
                        else -> emptySet()
                    }
                    syncing = true
                    for (other in clash) if (other != key) {
                        chosen.remove(other); chips[other]?.isChecked = false
                    }
                    syncing = false
                    chosen += key
                } else chosen -= key
                Prefs.setString(this, "idle_styles", IdleFx.STYLES.keys.filter { it in chosen }.joinToString(","))
                changed = true
            }
            group.addView(chip)
        }
        card.addView(group, Ui.lp(this, 6))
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

    private fun toggle(parent: LinearLayout, options: List<Pair<String, String>>, current: String, onPick: (String) -> Unit) {
        val group = MaterialButtonToggleGroup(this)
        group.isSingleSelection = true
        group.isSelectionRequired = true
        val ids = HashMap<Int, String>()
        for ((key, label) in options) {
            val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            b.id = View.generateViewId()
            b.text = label
            b.textSize = 13f
            ids[b.id] = key
            group.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (key == current) group.check(b.id)
        }
        group.addOnButtonCheckedListener { _, id, checked -> if (checked) ids[id]?.let(onPick) }
        parent.addView(group, Ui.lp(this, 8))
    }

    /** Four theme cards with colour swatches, like the mock-ups. */
    private fun themePicker(card: LinearLayout) {
        val chosen = ThemeManager.chosen(this)
        val swatches = mapOf(
            ThemeManager.GLASS to intArrayOf(0xFF070B14.toInt(), 0xFF1F3A2C.toInt(), 0xFF5EF29A.toInt(), 0xFF7C3AED.toInt()),
            ThemeManager.AUTO to intArrayOf(0xFFF3F5F8.toInt(), 0xFF22C55E.toInt(), 0xFF0B0E11.toInt(), 0xFF00C853.toInt()),
            ThemeManager.NIGHT to intArrayOf(0xFF0B0E11.toInt(), 0xFF171B21.toInt(), 0xFF00C853.toInt(), 0xFFF59E0B.toInt()),
            ThemeManager.TACTICAL to intArrayOf(0xFFF3F5F8.toInt(), 0xFF1E293B.toInt(), 0xFFF97316.toInt(), 0xFF16A34A.toInt()),
            ThemeManager.DAYLIGHT to intArrayOf(0xFFF3F5F8.toInt(), 0xFFFFFFFF.toInt(), 0xFF22C55E.toInt(), 0xFF0F172A.toInt()),
            ThemeManager.NEON to intArrayOf(0xFF05080F.toInt(), 0xFF0E1524.toInt(), 0xFF00E5FF.toInt(), 0xFFB26BFF.toInt())
        )
        for ((key, desc) in ThemeManager.CHOICES) {
            val row = LinearLayout(this)
            row.gravity = Gravity.CENTER_VERTICAL
            val p = Ui.dp(this, 10)
            row.setPadding(p, p, p, p)
            if (key == chosen) row.setBackgroundResource(R.drawable.bg_nav_selected)
            val dots = LinearLayout(this)
            for (col in swatches[key] ?: intArrayOf()) {
                val d = View(this)
                d.background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(col)
                    setStroke(Ui.dp(this@SettingsActivity, 1), 0x33888888)
                }
                dots.addView(d, LinearLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 16)).apply { marginEnd = -Ui.dp(this@SettingsActivity, 4) })
            }
            row.addView(dots)
            val (title, sub) = desc.split(" · ", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            val texts = LinearLayout(this)
            texts.orientation = LinearLayout.VERTICAL
            texts.addView(TextView(this).apply {
                text = title; textSize = 16f; setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(if (key == chosen) c(R.attr.mrBadgeText) else c(R.attr.mrText))
            })
            texts.addView(TextView(this).apply { text = sub; textSize = 12.5f; setTextColor(c(R.attr.mrText2)) })
            row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dp(this@SettingsActivity, 16) })
            row.setOnClickListener {
                Ui.haptic(it)
                ThemeManager.set(this, key)
                refreshBubble()
                recreate()
            }
            card.addView(row, Ui.lp(this, 4))
        }
    }

    private fun backup() {
        Toast.makeText(this, "Preparing backup…", Toast.LENGTH_SHORT).show()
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
                ShareUtil.shareFile(this, result, "application/zip", "Save backup (choose Drive)")
            }
        }.start()
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        SettingsSections.apply(this, findViewById(R.id.container), intent.getStringExtra("section"))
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
