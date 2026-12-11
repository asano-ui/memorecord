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
    private lateinit var calCard: CalendarCard
    /** Day picked on the calendar card (null = normal list). */
    private var dayFilter: Long? = null
    /** Date range from voice search ("last week"). */
    private var rangeFilter: Triple<Long, Long, String>? = null
    private var budgetCard: LinearLayout? = null
    /** Opened from Projects. */
    private var projectFilter: String? = null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("project")?.let { projectFilter = it; dayFilter = null; rangeFilter = null; applyFilter() }
    }

    private val voiceSearch = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val said = res.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return@registerForActivityResult
        val r = VoiceSearch.parse(this, said)
        dayFilter = null
        calCard.clearSelection()
        rangeFilter = if (r.from != null && r.to != null) Triple(r.from, r.to, r.label ?: "") else null
        filterTag = r.tag ?: ""
        val search = findViewById<EditText>(R.id.search)
        search.setText(r.rest)
        setupFilterChips()
        applyFilter()
        Toast.makeText(this, "🎤 \"$said\"", Toast.LENGTH_SHORT).show()
    }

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
            override fun onToggleDone(m: Memo, done: Boolean) = actions.onToggleDone(m, done)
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
        // swipe right = done (tasks) / pin, swipe left = Trash (with Undo)
        androidx.recyclerview.widget.ItemTouchHelper(object : androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(0,
            androidx.recyclerview.widget.ItemTouchHelper.LEFT or androidx.recyclerview.widget.ItemTouchHelper.RIGHT) {
            override fun onMove(rv: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder) = false
            override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) {
                val m = adapter.items.getOrNull(vh.bindingAdapterPosition) ?: run { refresh(); return }
                if (dir == androidx.recyclerview.widget.ItemTouchHelper.LEFT) actions.trash(m)
                else if (m.isTask) actions.onToggleDone(m, !m.done)
                else { db.update(m.copy(pinned = !m.pinned)); Toast.makeText(this@MainActivity, if (m.pinned) "Unpinned" else "📌 Pinned", Toast.LENGTH_SHORT).show(); refresh() }
            }
            override fun onChildDraw(cv: android.graphics.Canvas, rv: RecyclerView, vh: RecyclerView.ViewHolder, dX: Float, dY: Float, state: Int, active: Boolean) {
                if (state == androidx.recyclerview.widget.ItemTouchHelper.ACTION_STATE_SWIPE && dX != 0f) {
                    val v = vh.itemView
                    val m = adapter.items.getOrNull(vh.bindingAdapterPosition)
                    val p = android.graphics.Paint().apply { color = if (dX > 0) c(R.attr.mrGood) else c(R.attr.mrBad) }
                    cv.drawRoundRect(android.graphics.RectF(if (dX > 0) v.left.toFloat() else v.right + dX, v.top.toFloat(),
                        if (dX > 0) v.left + dX else v.right.toFloat(), v.bottom.toFloat()), 30f, 30f, p)
                    val tp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = Ui.dp(this@MainActivity, 15).toFloat(); typeface = android.graphics.Typeface.DEFAULT_BOLD }
                    val label = if (dX < 0) "🗑 Trash" else if (m?.isTask == true) (if (m.done) "↩ Not done" else "✓ Done") else if (m?.pinned == true) "Unpin" else "📌 Pin"
                    val y = v.top + v.height / 2f + tp.textSize / 3
                    if (dX > 0) cv.drawText(label, v.left + Ui.dp(this@MainActivity, 22).toFloat(), y, tp)
                    else cv.drawText(label, v.right - tp.measureText(label) - Ui.dp(this@MainActivity, 22), y, tp)
                }
                super.onChildDraw(cv, rv, vh, dX, dY, state, active)
            }
        }).attachToRecyclerView(findViewById(R.id.list))
        projectFilter = intent.getStringExtra("project")
        Summaries.schedule(this)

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

        calCard = CalendarCard(this, findViewById(R.id.calCard)) { day ->
            dayFilter = day
            applyFilter()
        }
        listTitle.setOnClickListener {
            if (dayFilter != null || rangeFilter != null || projectFilter != null) {
                dayFilter = null
                rangeFilter = null
                projectFilter = null
                calCard.clearSelection()
                applyFilter()
            }
        }
        // mic next to search
        val searchBox = findViewById<EditText>(R.id.search)
        (searchBox.parent as? LinearLayout)?.let { row ->
            val mic = android.widget.ImageView(this)
            mic.setImageResource(R.drawable.ic_mic)
            mic.imageTintList = ColorStateList.valueOf(c(R.attr.mrAccent))
            mic.contentDescription = "Voice search"
            val pd = Ui.dp(this, 4)
            mic.setPadding(pd, pd, pd, pd)
            mic.setOnClickListener {
                Ui.haptic(it)
                try { voiceSearch.launch(Speech.intent(this, "e.g. \"fuel last week\"")) }
                catch (e: Exception) { Toast.makeText(this, "Speech-to-text isn't available on this phone", Toast.LENGTH_LONG).show() }
            }
            row.addView(mic, LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)))
        }
        // this month's budget card, under the calendar
        val cal = findViewById<View>(R.id.calCard)
        (cal.parent as? LinearLayout)?.let { parent ->
            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.setBackgroundResource(R.drawable.bg_card)
            val p = Ui.dp(this, 16)
            card.setPadding(p, Ui.dp(this, 12), p, Ui.dp(this, 12))
            card.setOnClickListener { startActivity(Intent(this, MoneyActivity::class.java)) }
            parent.addView(card, parent.indexOfChild(cal) + 1, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(this@MainActivity, 12) })
            budgetCard = card
        }
        Thread {
            try { db.purgeTrash() } catch (e: Exception) {}
        }.start()
        AutoBackup.schedule(this)
        DailyCheck.schedule(this)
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
        try { Recurring.process(this) } catch (e: Exception) {}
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
            Triple("Expense", R.drawable.ic_wallet, QuickExpenseActivity::class.java),
            Triple("List", R.drawable.ic_list, QuickChecklistActivity::class.java),
            Triple("Ask AI", R.drawable.ic_ai, AssistantActivity::class.java),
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
        calCard.render(all)
        renderBudget()
        updateStatus()
    }

    /** Small "this month" money card on the dashboard. */
    private fun renderBudget() {
        val card = budgetCard ?: return
        card.removeAllViews()
        val now = System.currentTimeMillis()
        val month = all.filter { it.amount != null && it.type != MemoType.TRANSFER && it.shownAt >= Budget.monthStart() && it.shownAt <= now }
        val spent = month.sumOf { it.expense }
        val cats = Categories.all(this).filter { it.kind == Categories.EXPENSE }
        val head = LinearLayout(this)
        head.gravity = android.view.Gravity.CENTER_VERTICAL
        val t = TextView(this, null, 0, R.style.Memo_Heading)
        t.text = "// THIS MONTH"
        head.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val v = TextView(this)
        v.text = "−" + ShareUtil.money(spent)
        v.textSize = 18f
        v.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        v.setTextColor(c(R.attr.mrBad))
        head.addView(v)
        card.addView(head)
        val withBudget = cats.filter { it.budget > 0 }
        if (withBudget.isEmpty()) {
            val top = month.filter { it.flow < 0 }.groupBy { it.tag }.mapValues { e -> e.value.sumOf { it.expense } }.entries.sortedByDescending { it.value }.take(3)
            if (top.isEmpty()) Ui.hint(card, "Tap Expense above to record spending. Tap here for budgets, wallets, bills and more.")
            for ((tag, s) in top) Ui.row(card, Categories.label(this, tag).ifBlank { "Other" }, ShareUtil.money(s))
            if (top.isNotEmpty()) Ui.hint(card, "Tap to set budgets →")
            return
        }
        for (cat in withBudget.sortedByDescending { c -> month.filter { it.tag.equals(c.name, true) }.sumOf { it.expense } / c.budget }.take(4)) {
            val s = month.filter { it.tag.equals(cat.name, true) }.sumOf { it.expense }
            val col = when { s > cat.budget -> c(R.attr.mrBad); s >= cat.budget * 0.8 -> c(R.attr.mrWarn); else -> c(R.attr.mrGood) }
            Ui.row(card, cat.label, Rm.short(s) + " / " + Rm.short(cat.budget), col)
            Ui.progress(card, s / cat.budget, col)
        }
    }

    private fun applyFilter() {
        val q = query.lowercase()
        projectFilter?.let { p ->
            val list = all.filter { it.project == p && (q.isEmpty() || it.text.lowercase().contains(q)) }
                .sortedWith(compareBy<Memo> { it.done }.thenByDescending { it.shownAt })
            adapter.items = list
            empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            empty.text = "Nothing in this project."
            val spent = list.sumOf { it.expense }
            val tasks = list.filter { it.isTask }
            listTitle.text = "📁 $p · ${list.size}" + (if (tasks.isNotEmpty()) " · ${tasks.count { it.done }}/${tasks.size} done" else "") +
                (if (spent > 0) " · −" + ShareUtil.money(spent) else "") + "   ✕"
            return
        }
        val range = rangeFilter
        if (range != null && dayFilter == null) {
            val list = all.filter { m ->
                m.shownAt >= range.first && m.shownAt < range.second &&
                    (filterTag.isEmpty() || filterTag.startsWith("\u0000") || m.tag.equals(filterTag, true)) &&
                    (q.isEmpty() || m.text.lowercase().contains(q))
            }
            adapter.items = list
            findViewById<RecyclerView>(R.id.list).scheduleLayoutAnimation()
            empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            empty.text = "Nothing found."
            val spent = list.sumOf { it.expense }
            listTitle.text = range.third + (if (filterTag.isNotEmpty() && !filterTag.startsWith("\u0000")) " · " + Categories.label(this, filterTag) else "") +
                " · ${list.size}" + (if (spent > 0) " · −" + ShareUtil.money(spent) else "") + "   ✕"
            return
        }
        val day = dayFilter
        if (day != null) {
            val list = all.filter { it.shownAt >= day && it.shownAt < day + 86_400_000L &&
                (q.isEmpty() || it.text.lowercase().contains(q)) }.sortedBy { it.shownAt }
            adapter.items = list
            findViewById<RecyclerView>(R.id.list).scheduleLayoutAnimation()
            empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            empty.text = "Nothing on this day."
            listTitle.text = java.text.SimpleDateFormat("EEE, d MMM", java.util.Locale.ENGLISH)
                .format(java.util.Date(day)) + " · ${list.size}   ✕ show all"
            return
        }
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
        // upcoming: soonest first; everything else: newest first (pinned on top), overdue tasks first
        val overdueNow = if (filterTag == "") all.filter { it.overdue && it.shownAt < ShareUtil.startOfToday() } else emptyList()
        adapter.items = if (filterTag == FILTER_UPCOMING) items.sortedBy { it.shownAt }
        else overdueNow + items.filter { it !in overdueNow }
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
