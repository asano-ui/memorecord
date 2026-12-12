package com.memorec.app

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Today: overdue, today, tomorrow, this week and someday.
 *  - tick to finish · swipe right = done · swipe left = tomorrow
 *  - drag the ≡ handle to put tasks in your own order
 *  - long-press a task and drop it on a day at the top to move it
 */
class TodayActivity : ThemedActivity() {

    private sealed class Row {
        data class Header(val title: String, val key: String) : Row()
        data class Task(val m: Memo, val section: String) : Row()
    }

    private lateinit var list: RecyclerView
    private lateinit var strip: LinearLayout
    private lateinit var summary: TextView
    private lateinit var heroCount: TextView
    private lateinit var heroBar: LinearLayout
    private var tablet = false
    private val rows = mutableListOf<Row>()
    private val db by lazy { MemoDb(this) }
    private val tf = SimpleDateFormat("h:mm a", Locale.ENGLISH)
    private val df = SimpleDateFormat("EEE d MMM", Locale.ENGLISH)
    private lateinit var touch: ItemTouchHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.fitsSystemWindows = true
        setContentView(root)
        layoutInflater.inflate(R.layout.top_bar, root, true)
        findViewById<TextView>(R.id.screenTitle).text = "Today"
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        val action = findViewById<android.widget.ImageButton>(R.id.btnAction)
        action.visibility = View.VISIBLE
        action.setImageResource(R.drawable.ic_more)
        action.setOnClickListener {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setItems(arrayOf("✨  Plan my day (AI)", "🎯  Focus timer", "📁  Projects", "＋  New task")) { _, i ->
                    when (i) {
                        0 -> startActivity(Intent(this, AssistantActivity::class.java).putExtra("ask", "Plan my day"))
                        1 -> startActivity(Intent(this, FocusActivity::class.java))
                        2 -> startActivity(Intent(this, ProjectsActivity::class.java))
                        else -> startActivity(Intent(this, QuickTextActivity::class.java))
                    }
                }.show()
        }

        tablet = Ui.tablet(this)

        // ---- hero: how many to do, progress, quick buttons ----
        val heroHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val hero = Ui.card(heroHost, hero = true)
        heroCount = TextView(this).apply { textSize = 26f; setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD); setTextColor(c(R.attr.mrHeroText)) }
        hero.addView(heroCount)
        summary = TextView(this)
        summary.setTextColor(c(R.attr.mrHeroText2))
        summary.textSize = 13f
        hero.addView(summary)
        heroBar = LinearLayout(this)
        hero.addView(heroBar, LinearLayout.LayoutParams(-1, Ui.dp(this, 8)).apply { topMargin = Ui.dp(this@TodayActivity, 10) })
        val btns = LinearLayout(this)
        fun hb(label: String, go: () -> Unit) {
            val t = TextView(this)
            t.text = label; t.textSize = 13f; t.gravity = Gravity.CENTER; t.setTextColor(c(R.attr.mrHeroText))
            t.background = GradientDrawable().apply { cornerRadius = Ui.dp(this@TodayActivity, 12).toFloat(); setColor(0x26FFFFFF); setStroke(Ui.dp(this@TodayActivity, 1), 0x40FFFFFF) }
            t.setPadding(Ui.dp(this, 6), Ui.dp(this, 9), Ui.dp(this, 6), Ui.dp(this, 9))
            t.setOnClickListener { Ui.haptic(it); go() }
            btns.addView(t, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(this@TodayActivity, 6) })
        }
        hb("＋ Task") { startActivity(Intent(this, QuickTextActivity::class.java).putExtra("task", true)) }
        hb("✨ Plan day") { startActivity(Intent(this, AssistantActivity::class.java).putExtra("ask", "Plan my day")) }
        hb("🎯 Focus") { startActivity(Intent(this, FocusActivity::class.java)) }
        if (tablet) hb("📁 Projects") { startActivity(Intent(this, ProjectsActivity::class.java)) }
        hero.addView(btns, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@TodayActivity, 12) })

        // day strip (drop targets): a row on a phone, a column on a tablet
        strip = LinearLayout(this)
        strip.orientation = if (tablet) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL

        list = RecyclerView(this)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        list.clipToPadding = false

        if (tablet) {
            val body = LinearLayout(this)
            val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(this@TodayActivity, 14), 0, Ui.dp(this@TodayActivity, 6), Ui.dp(this@TodayActivity, 20)) }
            side.addView(heroHost)
            side.addView(TextView(this, null, 0, R.style.Memo_Heading).apply { text = "Drop on a day" })
            strip.setPadding(0, Ui.dp(this, 4), 0, 0)
            side.addView(strip)
            val sideScroll = android.widget.ScrollView(this).apply { addView(side) }
            body.addView(sideScroll, LinearLayout.LayoutParams(Ui.dp(this, 340), ViewGroup.LayoutParams.MATCH_PARENT))
            list.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 18), Ui.dp(this, 20))
            body.addView(list, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            root.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            heroHost.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0)
            root.addView(heroHost)
            val hs = HorizontalScrollView(this)
            hs.isHorizontalScrollBarEnabled = false
            strip.setPadding(Ui.dp(this, 14), Ui.dp(this, 4), Ui.dp(this, 14), Ui.dp(this, 6))
            hs.addView(strip)
            root.addView(hs)
            list.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), Ui.dp(this, 20))
            root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        buildStrip()

        val nav = layoutInflater.inflate(R.layout.bottom_nav, root, false)
        root.addView(nav)
        BottomNav.setup(this, BottomNav.TODAY)

        touch = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun isLongPressDragEnabled() = false

            override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int =
                if (rows.getOrNull(vh.bindingAdapterPosition) is Row.Task) super.getMovementFlags(rv, vh) else 0

            override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
                val a = from.bindingAdapterPosition
                val b = to.bindingAdapterPosition
                val ra = rows.getOrNull(a) as? Row.Task ?: return false
                val rb = rows.getOrNull(b) as? Row.Task ?: return false
                if (ra.section != rb.section) return false // stay in the same section
                java.util.Collections.swap(rows, a, b)
                adapter.notifyItemMoved(a, b)
                return true
            }

            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                saveOrder()
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) {
                val r = rows.getOrNull(vh.bindingAdapterPosition) as? Row.Task ?: run { refresh(); return }
                if (dir == ItemTouchHelper.RIGHT) done(r.m, !r.m.done)
                else {
                    val before = r.m
                    Tasks.moveToDay(this@TodayActivity, r.m, Tasks.dayStart(System.currentTimeMillis() + 86_400_000L))
                    refresh()
                    Snackbar.make(list, "Moved to tomorrow", Snackbar.LENGTH_LONG).setAction("Undo") {
                        db.update(before); if (before.remindAt > System.currentTimeMillis()) Reminders.schedule(this@TodayActivity, before)
                        Tasks.changed(this@TodayActivity); refresh()
                    }.show()
                }
            }

            override fun onChildDraw(cv: Canvas, rv: RecyclerView, vh: RecyclerView.ViewHolder, dX: Float, dY: Float, state: Int, active: Boolean) {
                if (state == ItemTouchHelper.ACTION_STATE_SWIPE && dX != 0f) {
                    val v = vh.itemView
                    val p = Paint().apply { color = if (dX > 0) c(R.attr.mrGood) else c(R.attr.mrWarn) }
                    val r = android.graphics.RectF(
                        if (dX > 0) v.left.toFloat() else v.right + dX, v.top.toFloat() + Ui.dp(this@TodayActivity, 3),
                        if (dX > 0) v.left + dX else v.right.toFloat(), v.bottom.toFloat() - Ui.dp(this@TodayActivity, 3)
                    )
                    cv.drawRoundRect(r, 24f, 24f, p)
                    val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = Ui.dp(this@TodayActivity, 15).toFloat(); typeface = Typeface.DEFAULT_BOLD }
                    val label = if (dX > 0) "✓ Done" else "Tomorrow →"
                    val y = v.top + v.height / 2f + tp.textSize / 3
                    if (dX > 0) cv.drawText(label, v.left + Ui.dp(this@TodayActivity, 20).toFloat(), y, tp)
                    else cv.drawText(label, v.right - tp.measureText(label) - Ui.dp(this@TodayActivity, 20), y, tp)
                }
                super.onChildDraw(cv, rv, vh, dX, dY, state, active)
            }
        })
        touch.attachToRecyclerView(list)
    }

    override fun onResume() {
        super.onResume()
        try { Recurring.process(this) } catch (e: Exception) {}
        refresh()
    }

    // ---------------- data ----------------

    @SuppressLint("NotifyDataSetChanged")
    private fun refresh() {
        val now = System.currentTimeMillis()
        val today = Tasks.dayStart(now)
        val tomorrow = today + 86_400_000L
        val after = tomorrow + 86_400_000L
        val week = today + 8 * 86_400_000L
        val all = db.tasks()
        val order = compareByDescending<Memo> { it.priority }.thenBy { if (it.sort > 0) it.sort else Long.MAX_VALUE }.thenBy { it.dueAt }
        val overdue = all.filter { !it.done && it.dueAt in 1 until today }.sortedWith(order)
        val todayL = all.filter { !it.done && it.dueAt in today until tomorrow }.sortedWith(order)
        val tomorrowL = all.filter { !it.done && it.dueAt in tomorrow until after }.sortedWith(order)
        val weekL = all.filter { !it.done && it.dueAt in after until week }.sortedWith(order)
        val someday = all.filter { !it.done && it.dueAt == 0L }.sortedWith(order)
        val doneToday = all.filter { it.done && it.doneAt >= today }.sortedByDescending { it.doneAt }
        rows.clear()
        fun add(title: String, key: String, l: List<Memo>) {
            if (l.isEmpty()) return
            rows += Row.Header("$title · ${l.size}", key)
            l.forEach { rows += Row.Task(it, key) }
        }
        add("⚠️ Overdue", "overdue", overdue)
        add("Today", "today", todayL)
        add("Tomorrow", "tomorrow", tomorrowL)
        add("Next 7 days", "week", weekL)
        add("Someday (no date)", "someday", someday)
        add("✓ Done today", "done", doneToday)
        val left = overdue.size + todayL.size
        heroCount.text = when { all.isEmpty() -> "No tasks yet"; left == 0 -> "All done 🎉"; else -> "$left to do" }
        heroBar.removeAllViews()
        heroBar.background = GradientDrawable().apply { cornerRadius = Ui.dp(this@TodayActivity, 4).toFloat(); setColor(0x33FFFFFF) }
        heroBar.clipToOutline = true
        val tot = (left + doneToday.size).coerceAtLeast(1)
        if (doneToday.isNotEmpty()) heroBar.addView(View(this).apply { setBackgroundColor(c(R.attr.mrAccent)) }, LinearLayout.LayoutParams(0, -1, doneToday.size.toFloat()))
        heroBar.addView(View(this), LinearLayout.LayoutParams(0, -1, (tot - doneToday.size).toFloat().coerceAtLeast(0.001f)))
        if (tablet) buildStrip()
        summary.text = when {
            all.isEmpty() -> "No tasks yet. Write one like \"esok 3 petang ambil barang\" and it lands here."
            left == 0 -> "${doneToday.size} finished today"
            else -> (if (overdue.isNotEmpty()) "${overdue.size} overdue · " else "") + "${doneToday.size} done" +
                "\nSwipe → done · ← tomorrow · drag ≡ to order · hold & drop on a day"
        }
        adapter.notifyDataSetChanged()
    }

    private fun saveOrder() {
        var i = 1L
        for (r in rows) if (r is Row.Task && r.section != "done") {
            val m = db.get(r.m.id) ?: continue
            if (m.sort != i) db.update(m.copy(sort = i))
            i++
        }
        Tasks.changed(this)
        refresh()
    }

    private fun done(m: Memo, done: Boolean) {
        Tasks.setDone(this, m, done)
        refresh()
        if (done) Snackbar.make(list, "✓ " + ShareUtil.title(m).take(30), Snackbar.LENGTH_LONG).setAction("Undo") {
            Tasks.setDone(this, m, false); refresh()
        }.show()
    }

    // ---------------- day strip ----------------

    private fun buildStrip() {
        strip.removeAllViews()
        val today = Tasks.dayStart(System.currentTimeMillis())
        val fmt = SimpleDateFormat("EEE d", Locale.ENGLISH)
        val days = (0..6).map { today + it * 86_400_000L }
        for ((i, d) in days.withIndex()) chip(when (i) { 0 -> "Today"; 1 -> "Tomorrow"; else -> fmt.format(Date(d)) }, d)
        chip("Someday", -1)
    }

    private fun chip(label: String, day: Long) {
        val t = TextView(this)
        t.text = label
        t.textSize = 13f
        t.setTextColor(c(R.attr.mrText))
        t.gravity = Gravity.CENTER
        val p = Ui.dp(this, 12)
        t.setPadding(p, Ui.dp(this, 8), p, Ui.dp(this, 8))
        val bg = GradientDrawable().apply {
            cornerRadius = Ui.dp(this@TodayActivity, 18).toFloat()
            setColor(c(R.attr.mrSurface2))
            setStroke(Ui.dp(this@TodayActivity, 1), c(R.attr.mrStroke))
        }
        t.background = bg
        t.setOnDragListener { v, e ->
            when (e.action) {
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DRAG_ENTERED -> { bg.setColor(Ui.soft(c(R.attr.mrAccent), 90)); v.scaleX = 1.12f; v.scaleY = 1.12f; true }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> { bg.setColor(c(R.attr.mrSurface2)); v.scaleX = 1f; v.scaleY = 1f; true }
                DragEvent.ACTION_DROP -> {
                    val id = (e.localState as? Long) ?: return@setOnDragListener false
                    val m = db.get(id) ?: return@setOnDragListener false
                    Ui.haptic(v)
                    if (day < 0) Tasks.clearDate(this, m) else Tasks.moveToDay(this, m, day)
                    refresh()
                    Snackbar.make(list, "Moved to $label", Snackbar.LENGTH_SHORT).show()
                    true
                }
                else -> true
            }
        }
        // tap a day to see what's on it
        t.setOnClickListener {
            if (day < 0) return@setOnClickListener
            val l = db.tasks().filter { it.dueAt in day until day + 86_400_000L }
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle(df.format(Date(day)))
                .setMessage(if (l.isEmpty()) "Nothing on this day." else l.joinToString("\n") { (if (it.done) "☑ " else "☐ ") + tf.format(Date(it.dueAt)) + "  " + ShareUtil.title(it) })
                .setPositiveButton("OK", null).show()
        }
        if (tablet) {
            t.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            t.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12))
            val n = if (day < 0) db.tasks().count { !it.done && it.dueAt == 0L } else db.tasks().count { !it.done && it.dueAt in day until day + 86_400_000L }
            if (n > 0) t.text = "$label   ·  $n"
            strip.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.dp(this@TodayActivity, 6) })
        } else strip.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = Ui.dp(this@TodayActivity, 6) })
    }

    // ---------------- list ----------------

    private val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = rows.size
        override fun getItemViewType(position: Int) = if (rows[position] is Row.Header) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            if (viewType == 0) {
                val t = TextView(parent.context, null, 0, R.style.Memo_Heading)
                t.setPadding(Ui.dp(parent.context, 4), Ui.dp(parent.context, 16), 0, Ui.dp(parent.context, 6))
                return object : RecyclerView.ViewHolder(t) {}
            }
            val row = LinearLayout(parent.context)
            row.gravity = Gravity.CENTER_VERTICAL
            row.setBackgroundResource(R.drawable.bg_card)
            row.setPadding(Ui.dp(parent.context, 4), Ui.dp(parent.context, 6), Ui.dp(parent.context, 4), Ui.dp(parent.context, 6))
            row.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(parent.context, 3); bottomMargin = Ui.dp(parent.context, 3)
            }
            row.addView(CheckBox(parent.context).apply { id = R.id.tdCheck })
            val texts = LinearLayout(parent.context)
            texts.orientation = LinearLayout.VERTICAL
            texts.addView(TextView(parent.context).apply { id = R.id.tdTitle; textSize = 15.5f; maxLines = 2 })
            texts.addView(TextView(parent.context).apply { id = R.id.tdSub; textSize = 12.5f; setTextColor(c(R.attr.mrText2)) })
            row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(ImageView(parent.context).apply {
                id = R.id.tdHandle
                setImageResource(R.drawable.ic_drag)
                imageTintList = android.content.res.ColorStateList.valueOf(c(R.attr.mrText2))
                contentDescription = "Drag to reorder"
                val p = Ui.dp(parent.context, 12)
                setPadding(p, p, p, p)
            }, LinearLayout.LayoutParams(Ui.dp(parent.context, 48), Ui.dp(parent.context, 48)))
            return object : RecyclerView.ViewHolder(row) {}
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            when (val r = rows[position]) {
                is Row.Header -> {
                    (h.itemView as TextView).text = r.title
                    (h.itemView as TextView).setTextColor(if (r.key == "overdue") c(R.attr.mrBad) else c(R.attr.mrText2))
                }
                is Row.Task -> {
                    val m = r.m
                    val v = h.itemView
                    val cb = v.findViewById<CheckBox>(R.id.tdCheck)
                    val title = v.findViewById<TextView>(R.id.tdTitle)
                    val sub = v.findViewById<TextView>(R.id.tdSub)
                    val handle = v.findViewById<ImageView>(R.id.tdHandle)
                    cb.setOnCheckedChangeListener(null)
                    cb.isChecked = m.done
                    cb.setOnCheckedChangeListener { b, on -> Ui.haptic(b); done(m, on) }
                    title.text = (if (m.priority > 0) "🔥 " else "") + ShareUtil.title(m)
                    title.setTextColor(c(if (m.done) R.attr.mrText2 else R.attr.mrText))
                    title.paintFlags = if (m.done) title.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG else title.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                    val today = Tasks.dayStart(System.currentTimeMillis())
                    val whenTxt = when {
                        m.dueAt == 0L -> "no date"
                        r.section == "overdue" -> "⚠️ " + df.format(Date(m.dueAt)) + " " + tf.format(Date(m.dueAt))
                        m.dueAt in today until today + 86_400_000L || r.section == "tomorrow" -> tf.format(Date(m.dueAt))
                        else -> df.format(Date(m.dueAt)) + " · " + tf.format(Date(m.dueAt))
                    }
                    sub.text = listOfNotNull(whenTxt, m.project.takeIf { it.isNotBlank() }?.let { "📁 $it" },
                        Categories.label(this@TodayActivity, m.tag).takeIf { it.isNotBlank() }, m.repeat.takeIf { it.isNotBlank() }?.let { "🔁" }).joinToString(" · ")
                    sub.setTextColor(c(if (r.section == "overdue") R.attr.mrBad else R.attr.mrText2))
                    handle.visibility = if (r.section == "done") View.INVISIBLE else View.VISIBLE
                    handle.setOnTouchListener { _, e ->
                        if (e.actionMasked == MotionEvent.ACTION_DOWN) touch.startDrag(h)
                        false
                    }
                    v.setOnLongClickListener {
                        Ui.haptic(it)
                        it.startDragAndDrop(ClipData.newPlainText("task", m.id.toString()), View.DragShadowBuilder(it), m.id, 0)
                        true
                    }
                    v.setOnClickListener { menu(m) }
                }
            }
        }
    }

    private fun menu(m: Memo) {
        val opts = listOf(
            if (m.done) "☐  Not done" else "☑  Done",
            "⏰  Change date & time",
            if (m.priority > 0) "🔥  Not urgent" else "🔥  Urgent",
            "📁  Project…",
            "✕  No date (Someday)",
            "📋  Open in list"
        )
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle(ShareUtil.title(m).take(60))
            .setItems(opts.toTypedArray()) { _, i ->
                when (i) {
                    0 -> done(m, !m.done)
                    1 -> Reminders.pick(this, false) { t -> if (t > 0) { Tasks.moveTo(this, m, t); refresh() } }
                    2 -> { db.update(m.copy(priority = if (m.priority > 0) 0 else 1)); Tasks.changed(this); refresh() }
                    3 -> Projects.pick(this, m) { refresh() }
                    4 -> { Tasks.clearDate(this, m); refresh() }
                    else -> startActivity(Intent(this, MainActivity::class.java).putExtra("focusId", m.id))
                }
            }.show()
    }
}
