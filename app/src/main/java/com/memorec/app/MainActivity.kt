package com.memorec.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Calendar

/** Dashboard: floating-button status, trip log, today's net profit, quick capture, activity list. */
class MainActivity : ThemedActivity() {

    companion object {
        private var unlockedAt = 0L
        private const val FILTER_PINNED = "\u0000pinned"
        private const val FILTER_UPCOMING = "\u0000upcoming"
    }

    private lateinit var db: MemoDb
    private lateinit var adapter: MemoAdapter
    private lateinit var actions: MemoActions
    private lateinit var btnBubble: MaterialButton
    private lateinit var btnTrip: MaterialButton
    private lateinit var empty: TextView
    private lateinit var listTitle: TextView
    private lateinit var lockCover: View
    private var pendingBubbleStart = false
    private var prompting = false
    private var all: List<Memo> = emptyList()
    private var query = ""
    private var filterTag = ""
    private val chipTags = HashMap<Int, String>()
    private val handler = Handler(Looper.getMainLooper())

    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    private val ticker = object : Runnable {
        override fun run() {
            updateStatus()
            handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        BottomNav.setup(this, BottomNav.HOME)

        db = MemoDb(this)
        adapter = MemoAdapter(object : MemoAdapter.Listener {
            override fun onPlay(m: Memo) = actions.onPlay(m)
            override fun onSend(m: Memo) = actions.onSend(m)
            override fun onMore(m: Memo, anchor: View) = actions.onMore(m, anchor)
            override fun onOpenMedia(m: Memo) = actions.onOpenMedia(m)
        })
        actions = MemoActions(this, adapter) { refresh() }
        btnBubble = findViewById(R.id.btnBubble)
        btnTrip = findViewById(R.id.btnTrip)
        empty = findViewById(R.id.empty)
        listTitle = findViewById(R.id.listTitle)
        lockCover = findViewById(R.id.lockCover)

        findViewById<RecyclerView>(R.id.list).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
        }

        btnBubble.setOnClickListener {
            Ui.haptic(it)
            if (BubbleService.isRunning) {
                Prefs.setBool(this, "bubble_on", false)
                stopService(Intent(this, BubbleService::class.java))
                handler.postDelayed({ updateStatus() }, 300)
            } else startBubbleIfAllowed()
        }
        btnTrip.setOnClickListener {
            Ui.haptic(it)
            if (TripService.running) TripService.stop(this) else startTrip()
            handler.postDelayed({ updateStatus(); refresh() }, 600)
        }
        findViewById<View>(R.id.btnTheme).setOnClickListener { ThemeManager.showPicker(this) { recreate() } }
        findViewById<View>(R.id.btnUnlock).setOnClickListener { askUnlock() }

        buildQuickRow()
        builtDriver = Prefs.driver(this)
        findViewById<EditText>(R.id.search).doAfterTextChanged {
            query = it?.toString()?.trim() ?: ""
            applyFilter()
        }
        askFirstPermissions()
    }

    private var builtDriver = false

    override fun onResume() {
        super.onResume()
        if (builtDriver != Prefs.driver(this)) {
            findViewById<LinearLayout>(R.id.quickRow).removeAllViews()
            buildQuickRow()
            builtDriver = Prefs.driver(this)
        }
        refresh()
        if (pendingBubbleStart && Settings.canDrawOverlays(this)) {
            pendingBubbleStart = false
            startBubble()
        }
        handler.post(ticker)
        checkLock()
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
    }

    override fun onStop() {
        super.onStop()
        actions.stop()
        if (lockCover.visibility != View.VISIBLE) unlockedAt = SystemClock.elapsedRealtime()
    }

    private fun askFirstPermissions() {
        val want = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) want += Manifest.permission.POST_NOTIFICATIONS
        if (Prefs.location(this)) {
            want += Manifest.permission.ACCESS_FINE_LOCATION
            want += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        val missing = want.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
    }

    // ---------------- quick capture row ----------------

    private fun buildQuickRow() {
        val row = findViewById<LinearLayout>(R.id.quickRow)
        val items = listOf(
            Triple("Voice", R.drawable.ic_mic, QuickVoiceActivity::class.java),
            Triple("Job", R.drawable.ic_box, QuickJobActivity::class.java),
            Triple("Text", R.drawable.ic_edit, QuickTextActivity::class.java),
            Triple("Photo", R.drawable.ic_camera, QuickCameraActivity::class.java),
            Triple("Video", R.drawable.ic_video, QuickVideoActivity::class.java),
            Triple("Proof", R.drawable.ic_verified, ProofActivity::class.java)
        )
        val driver = Prefs.driver(this)
        for ((label, icon, cls) in items) {
            if (!driver && (label == "Job" || label == "Proof")) continue
            val b = LayoutInflater.from(this).inflate(R.layout.item_quick_btn, row, false) as MaterialButton
            b.text = label
            b.setIconResource(icon)
            b.setOnClickListener { Ui.haptic(it); startActivity(Intent(this, cls)) }
            row.addView(b)
        }
    }

    // ---------------- status card ----------------

    private fun updateStatus() {
        val on = BubbleService.isRunning
        val good = c(R.attr.mrGood)
        val warn = c(R.attr.mrWarn)
        findViewById<View>(R.id.statusDot).backgroundTintList = ColorStateList.valueOf(if (on) good else warn)
        val badge = findViewById<TextView>(R.id.statusBadge)
        badge.text = if (on) "Active" else "Standby"
        Ui.pill(badge, if (on) good else warn)
        findViewById<TextView>(R.id.statusTitle).text = if (on) "Floating button on" else "Floating button off"
        btnBubble.text = if (on) "Stop" else "Start"
        btnBubble.setIconResource(if (on) R.drawable.ic_stop else R.drawable.ic_play)

        (btnTrip.parent as View).visibility = if (Prefs.driver(this)) View.VISIBLE else View.GONE
        val trip = TripService.running
        findViewById<View>(R.id.tripDot).backgroundTintList =
            ColorStateList.valueOf(if (trip) good else c(R.attr.mrText2))
        findViewById<TextView>(R.id.tripText).text = TripService.status()
        btnTrip.text = if (trip) "Stop trip" else "Start trip"
    }

    private fun startTrip() {
        if (!LocationHelper.hasPermission(this)) {
            permissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            Toast.makeText(this, "Allow location, then tap Start trip again", Toast.LENGTH_LONG).show()
            return
        }
        TripService.start(this)
    }

    // ---------------- today hero card ----------------

    private fun updateHero() {
        val today = all.filter { it.shownAt >= ShareUtil.startOfToday() && it.shownAt < endOfToday() }
        val income = today.sumOf { it.income }
        val spent = today.sumOf { it.expense }
        val net = income - spent
        val value = findViewById<TextView>(R.id.heroValue)
        value.text = ShareUtil.net(net)
        value.setTextColor(if (net < 0) c(R.attr.mrBad) else c(R.attr.mrHeroText))
        val jobs = today.count { it.type == MemoType.JOB }
        findViewById<TextView>(R.id.heroSub).text =
            "Income ${ShareUtil.money(income)} · Spent ${ShareUtil.money(spent)}" +
                if (jobs > 0) "\n$jobs job${if (jobs == 1) "" else "s"} · ${today.size} memos" else "\n${today.size} memos today"
        val badge = findViewById<TextView>(R.id.heroBadge)
        val km = today.filter { it.type == MemoType.TRIP }.sumOf { it.distanceKm } + if (TripService.running) TripService.km else 0.0
        badge.text = if (km > 0) String.format(java.util.Locale.US, "%.1f km", km) else "Today"

        val perHour = FloatArray(24)
        val cal = Calendar.getInstance()
        for (m in today) {
            cal.timeInMillis = m.createdAt
            perHour[cal.get(Calendar.HOUR_OF_DAY)] += 1f
        }
        val labels = (0..23).map { if (it in listOf(0, 6, 12, 18, 23)) it.toString() else "" }
        val chart = findViewById<BarChartView>(R.id.heroChart)
        chart.showValues = false
        chart.onHero = true
        chart.set(perHour.toList(), labels)
        findViewById<TextView>(R.id.heroLegend).text = "▮ memos per hour"
    }

    private fun endOfToday() = ShareUtil.startOfToday() + 24L * 3600 * 1000

    // ---------------- list, search and filter ----------------

    private fun setupFilterChips() {
        val group = findViewById<ChipGroup>(R.id.filterGroup)
        group.setOnCheckedStateChangeListener(null)
        group.removeAllViews()
        chipTags.clear()
        val upcoming = all.count { it.shownAt >= endOfToday() }
        val names = listOf("" to "All", FILTER_UPCOMING to "⏰ Upcoming" + if (upcoming > 0) " $upcoming" else "",
            FILTER_PINNED to "📌 Pinned") +
            Categories.all(this).map { it.name to it.label }
        for ((key, label) in names) {
            val chip = LayoutInflater.from(this).inflate(R.layout.item_chip, group, false) as Chip
            chip.id = View.generateViewId()
            chip.text = label
            chipTags[chip.id] = key
            group.addView(chip)
            if (key == filterTag) chip.isChecked = true
        }
        if (group.checkedChipId == View.NO_ID) {
            filterTag = ""
            (group.getChildAt(0) as Chip).isChecked = true
        }
        group.setOnCheckedStateChangeListener { _, ids ->
            filterTag = ids.firstOrNull()?.let { chipTags[it] } ?: ""
            applyFilter()
        }
    }

    private fun refresh() {
        all = db.all()
        setupFilterChips()
        applyFilter()
        updateHero()
        updateStatus()
    }

    private fun applyFilter() {
        val q = query.lowercase()
        val items = all.filter { m ->
            val future = m.shownAt >= endOfToday()
            val tagOk = when (filterTag) {
                "" -> !future
                FILTER_UPCOMING -> future
                FILTER_PINNED -> m.pinned
                else -> !future && m.tag.equals(filterTag, true)
            }
            tagOk && (q.isEmpty() || m.text.lowercase().contains(q) || m.tag.lowercase().contains(q) ||
                MemoType.label(m.type).lowercase().contains(q))
        }
        // upcoming: soonest first; everything else: newest first (pinned on top)
        adapter.items = if (filterTag == FILTER_UPCOMING) items.sortedBy { it.shownAt } else items
        findViewById<RecyclerView>(R.id.list).scheduleLayoutAnimation()
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        empty.text = if (all.isEmpty()) "No memos yet.\nTap Start, then use the floating button to capture one."
        else "Nothing matches."
        listTitle.text = when (filterTag) {
            FILTER_UPCOMING -> "Upcoming · ${items.size}"
            "" -> "Recent activity · ${items.size}"
            else -> "Showing ${items.size}"
        }
        if (filterTag == FILTER_UPCOMING && items.isEmpty()) empty.text = "No upcoming memos.\nAdd a reminder to a memo and it moves to that day."
    }

    // ---------------- floating button ----------------

    private fun startBubbleIfAllowed() {
        if (Settings.canDrawOverlays(this)) {
            startBubble()
        } else {
            pendingBubbleStart = true
            Toast.makeText(this, "Allow \"Display over other apps\" for Memo Rec", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
    }

    private fun startBubble() {
        Prefs.setBool(this, "bubble_on", true)
        ContextCompat.startForegroundService(
            this, Intent(this, BubbleService::class.java).putExtra(BubbleService.EXTRA_FROM_UI, true)
        )
        handler.postDelayed({ updateStatus() }, 300)
    }

    // ---------------- app lock ----------------

    private fun checkLock() {
        if (!Prefs.appLock(this)) {
            lockCover.visibility = View.GONE
            return
        }
        val fresh = unlockedAt != 0L && SystemClock.elapsedRealtime() - unlockedAt < 30_000
        if (fresh && lockCover.visibility != View.VISIBLE) return
        lockCover.visibility = View.VISIBLE
        askUnlock()
    }

    private fun askUnlock() {
        if (prompting) return
        val auth = BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(auth) != BiometricManager.BIOMETRIC_SUCCESS) {
            lockCover.visibility = View.GONE
            return
        }
        prompting = true
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    prompting = false
                    lockCover.visibility = View.GONE
                    unlockedAt = SystemClock.elapsedRealtime()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    prompting = false
                }
            })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock Memo Rec")
                .setSubtitle("Use your fingerprint or screen lock")
                .setAllowedAuthenticators(auth)
                .build()
        )
    }
}

/** Daily summary dialog (used by Stats and Driving mode). */
object SummaryDialog {
    fun show(a: android.app.Activity) {
        val text = ShareUtil.todaySummary(a)
        val b = MaterialAlertDialogBuilder(a)
            .setTitle("Today's summary")
            .setMessage(text)
            .setNegativeButton("Close", null)
            .setPositiveButton("Send") { _, _ -> ShareUtil.sendText(a, text, "Send summary") }
        if (Prefs.favNumber(a).isNotBlank()) {
            b.setNeutralButton("Send to ★") { _, _ ->
                try {
                    ShareUtil.sendTextToWhatsApp(a, ShareUtil.normalizeNumber(Prefs.favNumber(a)), text)
                } catch (e: Exception) {
                    ShareUtil.sendText(a, text, "Send summary")
                }
            }
        }
        b.show()
    }
}
