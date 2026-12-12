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
    private var todayCard: LinearLayout? = null
    private var tape: Tape.Strip? = null
    /** Tablet: boxes under the calendar (quick add, this week, shared savings, pinned). */
    private var side: LinearLayout? = null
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
        if (filterTag.isNotEmpty()) (findViewById<View>(R.id.filterGroup).parent as View).visibility = View.VISIBLE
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
        if (!Features.onboarded(this)) {
            if (db.all().isNotEmpty()) Features.setOnboarded(this) // existing user: keep everything on
            else startActivity(Intent(this, WelcomeActivity::class.java))
        }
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
        // swipeable cards: Today · This month · Calendar
        val cal = findViewById<View>(R.id.calCard)
        (cal.parent as? LinearLayout)?.let { parent ->
            val idx = parent.indexOfChild(cal)
            parent.removeView(cal)
            val gap = Ui.dp(this, 12)
            val pageW = resources.displayMetrics.widthPixels - Ui.dp(this, 36 + 30)
            val hs = android.widget.HorizontalScrollView(this)
            hs.isHorizontalScrollBarEnabled = false
            hs.clipToPadding = false
            hs.clipChildren = false
            val row = LinearLayout(this)
            hs.addView(row)

            val today = LinearLayout(this)
            today.orientation = LinearLayout.VERTICAL
            today.setBackgroundResource(R.drawable.bg_hero)
            today.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14))
            today.setOnClickListener { startActivity(Intent(this, TodayActivity::class.java)) }
            todayCard = today

            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.setBackgroundResource(R.drawable.bg_card)
            val p = Ui.dp(this, 16)
            card.setPadding(p, Ui.dp(this, 12), p, Ui.dp(this, 12))
            card.setOnClickListener { startActivity(Intent(this, MoneyActivity::class.java)) }
            budgetCard = card

            val pages = mutableListOf<View>()
            if (Features.on(this, Features.TASKS)) pages += today
            if (Features.on(this, Features.MONEY)) pages += card
            pages += cal
            if (Ui.tablet(this)) {
                // tablet: Today and Money side by side; the calendar goes next to the list (see tabletHome)
                val pair = LinearLayout(this)
                pages.filter { it !== cal }.forEachIndexed { k, v ->
                    pair.addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (k == 0 && pages.size > 2) marginEnd = gap })
                }
                if (pair.childCount > 0) parent.addView(pair, idx, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = Ui.dp(this@MainActivity, 14)
                })
                parent.addView(cal, parent.indexOfChild(pair) + 1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                return@let
            }
            pages.forEachIndexed { k, v ->
                row.addView(v, LinearLayout.LayoutParams(pageW, LinearLayout.LayoutParams.MATCH_PARENT).apply { if (k < pages.size - 1) marginEnd = gap })
            }
            parent.addView(hs, idx, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(this@MainActivity, 14)
            })
            // page dots
            val dots = LinearLayout(this)
            dots.gravity = android.view.Gravity.CENTER
            val dotViews = pages.indices.map {
                View(this).also { d -> dots.addView(d, LinearLayout.LayoutParams(Ui.dp(this, 6), Ui.dp(this, 6)).apply { marginStart = Ui.dp(this@MainActivity, 3); marginEnd = Ui.dp(this@MainActivity, 3) }) }
            }
            fun showDot(page: Int) = dotViews.forEachIndexed { k, d ->
                d.layoutParams = (d.layoutParams as LinearLayout.LayoutParams).apply { width = Ui.dp(this@MainActivity, if (k == page) 18 else 6) }
                d.background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 20f; setColor(if (k == page) c(R.attr.mrAccent) else c(R.attr.mrStroke))
                }
            }
            showDot(0)
            if (pages.size > 1) parent.addView(dots, idx + 1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(this@MainActivity, 8)
            })
            fun pageAt(x: Int) = ((x + (pageW + gap) / 2) / (pageW + gap)).coerceIn(0, pages.size - 1)
            hs.setOnScrollChangeListener { _, x, _, _, _ -> showDot(pageAt(x)) }
            hs.setOnTouchListener { _, e ->
                if (e.actionMasked == android.view.MotionEvent.ACTION_UP || e.actionMasked == android.view.MotionEvent.ACTION_CANCEL) {
                    hs.postDelayed({ hs.smoothScrollTo(pageAt(hs.scrollX) * (pageW + gap), 0) }, 60)
                }
                false
            }
        }
        // tidy header: greeting + AI button, quick buttons and filters tucked away
        (findViewById<View>(R.id.btnTheme).parent as? LinearLayout)?.let { head ->
            // news tape right under the greeting
            (head.parent as? LinearLayout)?.let { col ->
                val strip = Tape.Strip(this)
                col.addView(strip, col.indexOfChild(head) + 1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = Ui.dp(this@MainActivity, 10)
                })
                tape = strip
            }
            (head.getChildAt(0) as? LinearLayout)?.let { t ->
                val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                (t.getChildAt(0) as? TextView)?.text = java.text.SimpleDateFormat("EEEE, d MMM", java.util.Locale.ENGLISH).format(java.util.Date())
                (t.getChildAt(1) as? TextView)?.text = when { h < 12 -> "Good morning"; h < 18 -> "Good afternoon"; else -> "Good evening" }
            }
        }
        (findViewById<View>(R.id.btnTheme) as? android.widget.ImageButton)?.let { b ->
            if (Features.on(this, Features.AI)) {
                b.setImageResource(R.drawable.ic_ai)
                b.imageTintList = ColorStateList.valueOf(c(R.attr.mrAccent))
                b.contentDescription = "Ask AI"
                b.setOnClickListener { startActivity(Intent(this, AssistantActivity::class.java)) }
            }
        }
        val filterBar = findViewById<View>(R.id.filterGroup).parent as View
        filterBar.visibility = View.GONE
        (searchBox.parent as? LinearLayout)?.let { row ->
            val f = android.widget.ImageView(this)
            f.setImageResource(R.drawable.ic_filter)
            f.imageTintList = ColorStateList.valueOf(c(R.attr.mrText2))
            f.contentDescription = "Filters"
            val pd = Ui.dp(this, 5)
            f.setPadding(pd, pd, pd, pd)
            f.setOnClickListener { Ui.haptic(it); filterBar.visibility = if (filterBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
            row.addView(f, row.childCount - 1, LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)))
        }
        if (Ui.tablet(this)) tabletHome()
        Thread {
            try { db.purgeTrash() } catch (e: Exception) {}
        }.start()
        AutoBackup.schedule(this)
        DailyCheck.schedule(this)
        buildQuickRow()
        (findViewById<View>(R.id.quickRow).parent as View).visibility = View.GONE // replaced by the + button
        builtDriver = Prefs.driver(this)
        findViewById<EditText>(R.id.search).doAfterTextChanged {
            query = it?.toString()?.trim() ?: ""
            applyFilter()
        }
        askFirstPermissions()
        // another phone's changes arrived: show them
        androidx.work.WorkManager.getInstance(this).getWorkInfosForUniqueWorkLiveData("memo_sync_now").observe(this) { infos ->
            if (infos.any { it.state == androidx.work.WorkInfo.State.SUCCEEDED }) refresh()
        }
        androidx.work.WorkManager.getInstance(this).getWorkInfosForUniqueWorkLiveData("tape_now").observe(this) { infos ->
            if (infos.any { it.state == androidx.work.WorkInfo.State.SUCCEEDED }) renderTape()
        }
    }

    private var builtDriver = false

    override fun onResume() {
        super.onResume()
        if (builtDriver != Prefs.driver(this)) {
            findViewById<LinearLayout>(R.id.quickRow).removeAllViews()
            buildQuickRow()
            builtDriver = Prefs.driver(this)
        }
        try { Recurring.process(this) } catch (e: Exception) { CrashLog.report(this, "recurring", e) }
        CrashLog.checkAfterCrash(this)
        try { Summaries.schedule(this); Summaries.catchUp(this) } catch (e: Exception) { CrashLog.report(this, "summary", e) }
        Sync.onOpen(this)
        Tape.saveLocation(this)
        Tape.refreshSoon(this)
        BottomNav.setup(this, BottomNav.HOME)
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
        // the status card only shows when the floating button is off (or for driver trips)
        (btnBubble.parent as View).visibility = if (!on || Prefs.driver(this)) View.VISIBLE else View.GONE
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
        renderToday()
        renderTape()
        renderSide()
        updateStatus()
    }

    /** Tablet: calendar on the left, recent activity on the right. */
    private fun tabletHome() {
        val cal = findViewById<View>(R.id.calCard)
        val title = findViewById<View>(R.id.listTitle)
        val col = title.parent as? LinearLayout ?: return
        val moving = listOf(title, findViewById<View>(R.id.search).parent as View, findViewById<View>(R.id.filterGroup).parent as View,
            findViewById<View>(R.id.list), findViewById<View>(R.id.empty))
        val at = col.indexOfChild(title)
        val split = LinearLayout(this)
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        split.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = Ui.dp(this@MainActivity, 14) })
        split.addView(right, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.35f))
        (cal.parent as? android.view.ViewGroup)?.removeView(cal)
        left.addView(cal, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(this@MainActivity, 14) })
        val sb = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(sb, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        side = sb
        for (v in moving) {
            val lp = v.layoutParams
            col.removeView(v)
            right.addView(v, lp)
        }
        col.addView(split, minOf(at, col.childCount), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun sideBox(title: String, action: String? = null, go: (() -> Unit)? = null): LinearLayout {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = Ui.dp(this@MainActivity, 18).toFloat(); setColor(c(R.attr.mrSurface)); setStroke(Ui.dp(this@MainActivity, 1), c(R.attr.mrStroke))
        }
        val p = Ui.dp(this, 14)
        box.setPadding(p, Ui.dp(this, 12), p, Ui.dp(this, 12))
        val head = LinearLayout(this)
        head.addView(TextView(this).apply { text = title; textSize = 11f; letterSpacing = 0.08f; setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD); setTextColor(c(R.attr.mrText2)) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (action != null) head.addView(TextView(this).apply { text = action; textSize = 12f; setTextColor(c(R.attr.mrAccent)) })
        box.addView(head)
        if (go != null) box.setOnClickListener { Ui.haptic(it); go() }
        side?.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(this@MainActivity, 12) })
        return box
    }

    private fun renderSide() {
        val sb = side ?: return
        sb.removeAllViews()
        val dp = { v: Int -> Ui.dp(this, v) }
        // ---- quick add ----
        val qa = sideBox("QUICK ADD")
        val row = LinearLayout(this)
        fun q(icon: String, label: String, tint: Int, go: () -> Unit) {
            val t = TextView(this)
            t.text = "$icon\n$label"; t.gravity = android.view.Gravity.CENTER; t.textSize = 12.5f; t.setTextColor(c(R.attr.mrText)); t.setLineSpacing(0f, 1.15f)
            t.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(12).toFloat(); setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(tint, 40)); setStroke(dp(1), androidx.core.graphics.ColorUtils.setAlphaComponent(tint, 115))
            }
            t.setPadding(0, dp(10), 0, dp(10))
            t.setOnClickListener { Ui.haptic(it); go() }
            row.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        }
        q("🎙", "Voice", 0xFFA78BFA.toInt()) { startActivity(Intent(this, QuickVoiceActivity::class.java)) }
        q("✏️", "Text", 0xFF5EF29A.toInt()) { startActivity(Intent(this, QuickTextActivity::class.java)) }
        q("📷", "Photo", 0xFF2DD4BF.toInt()) { startActivity(Intent(this, QuickCameraActivity::class.java)) }
        if (Features.on(this, Features.MONEY)) q("💸", "Expense", 0xFFF87171.toInt()) { startActivity(Intent(this, QuickExpenseActivity::class.java)) }
        qa.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val now = System.currentTimeMillis()
        val today = Tasks.dayStart(now)
        // ---- this week's spending ----
        if (Features.on(this, Features.MONEY)) {
            val from = today - 6 * 86_400_000L
            val spend = all.filter { it.amount != null && it.flow < 0 && it.type != MemoType.TRANSFER && it.shownAt in from..now }
            val prev = all.filter { it.amount != null && it.flow < 0 && it.type != MemoType.TRANSFER && it.shownAt in (from - 7 * 86_400_000L) until from }.sumOf { it.expense }
            if (spend.isNotEmpty() || prev > 0) {
                val total = spend.sumOf { it.expense }
                val wk = sideBox("THIS WEEK", "Charts ›") { startActivity(Intent(this, StatsActivity::class.java)) }
                val head = wk.getChildAt(0) as LinearLayout
                head.addView(TextView(this).apply {
                    val pct = if (prev > 0) ((total - prev) / prev * 100).toInt() else 0
                    text = ShareUtil.money(total) + (if (prev > 0 && pct != 0) (if (pct > 0) "  ▲ $pct%" else "  ▼ ${-pct}%") else "") + "   "
                    textSize = 13f; setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD); setTextColor(c(R.attr.mrText))
                }, 1)
                val days = (0..6).map { k -> val d0 = from + k * 86_400_000L; d0 to spend.filter { it.shownAt in d0 until d0 + 86_400_000L }.sumOf { it.expense } }
                val max = days.maxOf { it.second }.coerceAtLeast(1.0)
                val bars = LinearLayout(this); bars.gravity = android.view.Gravity.BOTTOM
                val labels = LinearLayout(this)
                val df = java.text.SimpleDateFormat("EE", java.util.Locale.ENGLISH)
                for ((d0, v) in days) {
                    val isToday = d0 == today
                    val col = c(R.attr.mrAccent)
                    bars.addView(View(this).apply {
                        background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(4).toFloat(); setColor(if (isToday) col else androidx.core.graphics.ColorUtils.setAlphaComponent(col, 110)) }
                    }, LinearLayout.LayoutParams(0, maxOf(dp(3), (dp(64) * v / max).toInt()), 1f).apply { marginEnd = dp(6) })
                    labels.addView(TextView(this).apply { text = df.format(java.util.Date(d0)).take(2); textSize = 10f; gravity = android.view.Gravity.CENTER; setTextColor(if (isToday) col else c(R.attr.mrText2)) },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
                }
                wk.addView(bars, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(64)).apply { topMargin = dp(10) })
                wk.addView(labels, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
                val top = spend.groupBy { it.tag.ifBlank { "Other" } }.mapValues { e -> e.value.sumOf { it.expense } }.entries.sortedByDescending { it.value }.take(2)
                if (top.isNotEmpty()) wk.addView(TextView(this).apply {
                    text = "Most: " + top.joinToString(" · ") { Categories.label(this@MainActivity, it.key).ifBlank { it.key } + " " + ShareUtil.money(it.value) }
                    textSize = 11.5f; setTextColor(c(R.attr.mrText2))
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            }
        }
        // ---- shared savings ----
        MemoDb(this).goals().firstOrNull { it.shared }?.let { g ->
            val sv = sideBox("💞 SHARED SAVINGS", "Open ›") { startActivity(Intent(this, TabungActivity::class.java).putExtra("goal", g.id)) }
            val r = LinearLayout(this)
            r.addView(TextView(this).apply { text = g.name; textSize = 14f; setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD); setTextColor(c(R.attr.mrText)) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(TextView(this).apply { text = ShareUtil.money(g.saved) + " / " + Rm.short(g.target); textSize = 12.5f; setTextColor(c(R.attr.mrText2)) })
            sv.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            val ppl = Partner.goalPeople(this, g).map { Partner.status(this, g, it) }
            val tgt = maxOf(g.target, 1.0)
            val bar = LinearLayout(this)
            bar.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(4).toFloat(); setColor(0x26FFFFFF) }
            bar.clipToOutline = true
            ppl.forEachIndexed { i, s -> if (s.saved > 0) bar.addView(View(this).apply { setBackgroundColor(if (i == 0) 0xFFF5B83D.toInt() else 0xFFEC6FAE.toInt()) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, (minOf(s.saved, tgt) / tgt).toFloat())) }
            bar.addView(View(this), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, (maxOf(0.0, tgt - g.saved) / tgt).toFloat().coerceAtLeast(0.0001f)))
            sv.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8)).apply { topMargin = dp(8) })
            if (ppl.isNotEmpty()) sv.addView(TextView(this).apply {
                val sp = android.text.SpannableStringBuilder()
                ppl.forEachIndexed { i, s ->
                    val st = sp.length
                    sp.append("● " + (if (i == 0) "You" else s.name) + " " + ShareUtil.money(s.saved) + "    ")
                    sp.setSpan(android.text.style.ForegroundColorSpan(if (i == 0) 0xFFF5B83D.toInt() else 0xFFEC6FAE.toInt()), st, sp.length, 0)
                }
                text = sp; textSize = 12f
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        // ---- pinned ----
        val pins = all.filter { it.pinned && it.deletedAt == 0L }.sortedByDescending { it.createdAt }.take(3)
        if (pins.isNotEmpty()) {
            val pb = sideBox("📌 PINNED")
            for (m in pins) pb.addView(TextView(this).apply {
                text = ShareUtil.title(m).take(80); textSize = 13f; setTextColor(c(R.attr.mrText)); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(c(R.attr.mrSurface2)) }
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(7) })
        }
    }

    private var tapeKey = ""
    private fun renderTape() {
        val t = tape ?: return
        if (!Tape.on(this)) { t.visibility = View.GONE; t.stop(); return }
        val items = try { Tape.items(this) } catch (e: Exception) { CrashLog.report(this, "tape", e); emptyList() }
        // don't restart the animation if nothing changed
        val key = Tape.style(this) + Tape.speed(this) + items.joinToString("|") { it.text + it.sub }
        if (key == tapeKey && t.childCount > 0) return
        tapeKey = key
        t.show(items)
    }

    /** Green glass "Today" card at the start of the swipe cards. */
    private fun renderToday() {
        val card = todayCard ?: return
        card.removeAllViews()
        val list = Tasks.todayList(this)
        val nowMs = System.currentTimeMillis()
        val start = Tasks.dayStart(nowMs)
        val overdue = list.count { it.dueAt in 1 until nowMs }
        val doneToday = all.count { it.done && it.doneAt >= start }
        val hero = c(R.attr.mrHeroText)
        val hero2 = c(R.attr.mrHeroText2)
        card.addView(TextView(this).apply { text = "TODAY"; textSize = 12f; letterSpacing = 0.12f; setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD); setTextColor(hero2) })
        card.addView(TextView(this).apply {
            text = if (list.isEmpty()) "All clear" else "${list.size} to do"
            textSize = 28f; setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD); setTextColor(hero)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(this@MainActivity, 6) })
        card.addView(TextView(this).apply {
            text = listOfNotNull(overdue.takeIf { it > 0 }?.let { "$it overdue" }, "$doneToday done").joinToString(" · ")
            textSize = 13f; setTextColor(hero2)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(this@MainActivity, 2) })
        val endToday = start + 86_400_000L
        val tFmt = java.text.SimpleDateFormat("h:mm a", java.util.Locale.ENGLISH)
        val dFmt = java.text.SimpleDateFormat("EEE d MMM, h:mm a", java.util.Locale.ENGLISH)
        fun section(title: String, items: List<Memo>) {
            if (items.isEmpty()) return
            card.addView(TextView(this).apply {
                text = title; textSize = 11f; letterSpacing = 0.12f; setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD); setTextColor(hero2)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(this@MainActivity, 10) })
            for (m in items) {
                val late = m.dueAt in 1 until nowMs
                val row = LinearLayout(this)
                row.gravity = android.view.Gravity.CENTER_VERTICAL
                row.addView(TextView(this).apply {
                    text = when {
                        m.dueAt <= 0 -> "Today"
                        m.dueAt < start -> "⚠ " + java.text.SimpleDateFormat("d MMM", java.util.Locale.ENGLISH).format(java.util.Date(m.dueAt))
                        m.dueAt < endToday -> (if (late) "⚠ " else "") + tFmt.format(java.util.Date(m.dueAt))
                        m.dueAt < endToday + 86_400_000L -> "Tmrw " + tFmt.format(java.util.Date(m.dueAt))
                        else -> dFmt.format(java.util.Date(m.dueAt))
                    }
                    textSize = 12.5f; setTextColor(if (late) c(R.attr.mrBad) else c(R.attr.mrAccent)); setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
                    maxLines = 1
                })
                row.addView(TextView(this).apply {
                    text = (if (m.priority > 0) "🔥 " else "") + ShareUtil.title(m); textSize = 13.5f; setTextColor(hero); maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dp(this@MainActivity, 10) })
                card.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(this@MainActivity, 5) })
            }
            if (title == "TO DO" && list.size > items.size) card.addView(TextView(this).apply {
                text = "+${list.size - items.size} more"; textSize = 12f; setTextColor(hero2)
            })
        }
        // today's (and overdue) tasks, then what's coming after today
        section("TO DO", list.take(4))
        val listIds = list.map { it.id }.toSet()
        section("UPCOMING", all.filter { it.isTask && !it.done && it.dueAt >= endToday && it.id !in listIds }.sortedBy { it.dueAt }.take(3))
        val total = list.size + doneToday
        if (total > 0) Ui.progress(card, doneToday.toDouble() / total, c(R.attr.mrAccent))
        card.addView(TextView(this).apply { text = "Open Today →"; textSize = 13f; setTextColor(c(R.attr.mrAccent)) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(this@MainActivity, 10) })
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
        val touched = RecentTouch.all(this)
        val nowMs = System.currentTimeMillis()
        val fresh = { m: Memo -> (touched[m.id] ?: 0L) > nowMs - 86_400_000L }
        val items0 = all.filter { m ->
            val future = m.shownAt >= endOfToday()
            val tagOk = when (filterTag) {
                "" -> !future || fresh(m) // just added/changed (e.g. by the AI) shows even if it's for later
                FILTER_UPCOMING -> future
                FILTER_PINNED -> m.pinned
                else -> !future && m.tag.equals(filterTag, true)
            }
            tagOk && (q.isEmpty() || m.text.lowercase().contains(q) || m.tag.lowercase().contains(q) ||
                MemoType.label(m.type).lowercase().contains(q))
        }
        // newest activity first: something the AI just added or changed jumps to the top
        val items = if (filterTag == "" && touched.isNotEmpty()) items0.sortedWith(
            compareByDescending<Memo> { it.pinned }.thenByDescending { maxOf(touched[it.id] ?: 0L, minOf(it.shownAt, nowMs)) }
        ) else items0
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
