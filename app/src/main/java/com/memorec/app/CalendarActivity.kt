package com.memorec.app

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Month view: tap a day to see its memos and net profit. */
class CalendarActivity : ThemedActivity() {

    private val month = Calendar.getInstance()
    private var selectedDay = dayStart(System.currentTimeMillis())
    private lateinit var root: LinearLayout
    private lateinit var adapter: MemoAdapter
    private lateinit var actions: MemoActions
    private lateinit var grid: LinearLayout
    private lateinit var dayTitle: TextView
    private lateinit var daySub: TextView
    private lateinit var empty: TextView
    private var monthMemos: List<Memo> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scroll)
        findViewById<TextView>(R.id.screenTitle).text = "Calendar"
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        BottomNav.setup(this, BottomNav.CALENDAR)
        root = findViewById(R.id.container)
        month.set(Calendar.DAY_OF_MONTH, 1)

        // month switcher
        val nav = LinearLayout(this)
        nav.gravity = Gravity.CENTER_VERTICAL
        val prev = navButton(R.drawable.ic_chevron_left) { month.add(Calendar.MONTH, -1); build() }
        val title = TextView(this)
        title.id = View.generateViewId()
        title.textSize = 20f
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        title.setTextColor(c(R.attr.mrText))
        title.gravity = Gravity.CENTER
        val next = navButton(R.drawable.ic_chevron_right) { month.add(Calendar.MONTH, 1); build() }
        nav.addView(prev)
        nav.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        nav.addView(next)
        root.addView(nav, Ui.lp(this, 4))
        monthTitle = title

        val card = Ui.card(root)
        grid = LinearLayout(this)
        grid.orientation = LinearLayout.VERTICAL
        card.addView(grid)

        dayTitle = Ui.text(root, "", 19f, bold = true)
        (dayTitle.layoutParams as LinearLayout.LayoutParams).topMargin = Ui.dp(this, 18)
        daySub = Ui.text(root, "", 14f, attr = R.attr.mrText2)

        val list = RecyclerView(this)
        list.isNestedScrollingEnabled = false
        list.layoutManager = LinearLayoutManager(this)
        adapter = MemoAdapter(object : MemoAdapter.Listener {
            override fun onPlay(m: Memo) = actions.onPlay(m)
            override fun onSend(m: Memo) = actions.onSend(m)
            override fun onMore(m: Memo, anchor: View) = actions.onMore(m, anchor)
            override fun onOpenMedia(m: Memo) = actions.onOpenMedia(m)
            override fun onToggleDone(m: Memo, done: Boolean) = actions.onToggleDone(m, done)
        })
        actions = MemoActions(this, adapter) { build() }
        list.adapter = adapter
        root.addView(list, Ui.lp(this, 6))
        empty = Ui.hint(root, "No memos on this day.")
    }

    private var monthTitle: TextView? = null

    override fun onResume() {
        super.onResume()
        build()
    }

    override fun onStop() {
        super.onStop()
        actions.stop()
    }

    private fun navButton(icon: Int, onClick: () -> Unit): View {
        val b = android.widget.ImageButton(this)
        b.setImageResource(icon)
        b.imageTintList = ColorStateList.valueOf(c(R.attr.mrText))
        b.setBackgroundResource(R.drawable.bg_input)
        b.layoutParams = LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44))
        b.setOnClickListener { Ui.haptic(it); onClick() }
        return b
    }

    private fun dayStart(t: Long) = Calendar.getInstance().apply {
        timeInMillis = t
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun build() {
        monthTitle?.text = SimpleDateFormat("MMMM yyyy", Locale.ENGLISH).format(month.time)
        val from = month.timeInMillis
        val end = (month.clone() as Calendar).apply { add(Calendar.MONTH, 1) }.timeInMillis
        monthMemos = MemoDb(this).between(from, end)
        val byDay = monthMemos.groupBy { dayStart(it.shownAt) }

        grid.removeAllViews()
        val head = LinearLayout(this)
        for (d in listOf("M", "T", "W", "T", "F", "S", "S")) {
            val t = TextView(this)
            t.text = d
            t.gravity = Gravity.CENTER
            t.textSize = 12f
            t.setTextColor(c(R.attr.mrText2))
            head.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        grid.addView(head, Ui.lp(this, 4))

        val cal = month.clone() as Calendar
        val offset = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7 // Monday first
        val days = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val today = dayStart(System.currentTimeMillis())
        var day = 1 - offset
        while (day <= days) {
            val week = LinearLayout(this)
            for (col in 0 until 7) {
                val cell = LinearLayout(this)
                cell.orientation = LinearLayout.VERTICAL
                cell.gravity = Gravity.CENTER
                val p = Ui.dp(this, 4)
                cell.setPadding(0, p, 0, p)
                if (day in 1..days) {
                    cal.set(Calendar.DAY_OF_MONTH, day)
                    val start = dayStart(cal.timeInMillis)
                    val memos = byDay[start].orEmpty()
                    val num = TextView(this)
                    num.text = day.toString()
                    num.gravity = Gravity.CENTER
                    num.textSize = 15f
                    num.setTextColor(if (start == today) c(R.attr.mrAccent) else c(R.attr.mrText))
                    if (start == today) num.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                    cell.addView(num)
                    val net = memos.sumOf { it.income - it.expense }
                    val info = TextView(this)
                    info.gravity = Gravity.CENTER
                    info.textSize = 9.5f
                    info.text = when {
                        net != 0.0 -> String.format(Locale.US, "%s%.0f", if (net < 0) "−" else "+", kotlin.math.abs(net))
                        memos.isNotEmpty() -> "•".repeat(memos.size.coerceAtMost(3))
                        else -> " "
                    }
                    info.setTextColor(
                        when {
                            net > 0 -> c(R.attr.mrGood)
                            net < 0 -> c(R.attr.mrBad)
                            else -> c(R.attr.mrAccent)
                        }
                    )
                    cell.addView(info)
                    if (start == selectedDay) cell.setBackgroundResource(R.drawable.bg_nav_selected)
                    cell.setOnClickListener {
                        Ui.haptic(it)
                        selectedDay = start
                        build()
                    }
                }
                week.addView(cell, LinearLayout.LayoutParams(0, Ui.dp(this, 52), 1f))
                day++
            }
            grid.addView(week)
        }
        showDay()
    }

    private fun showDay() {
        val end = selectedDay + 24L * 3600 * 1000
        val memos = MemoDb(this).between(selectedDay, end)
        dayTitle.text = SimpleDateFormat("EEEE, d MMMM", Locale.ENGLISH).format(Date(selectedDay))
        val income = memos.sumOf { it.income }
        val spent = memos.sumOf { it.expense }
        val km = memos.filter { it.type == MemoType.TRIP }.sumOf { it.distanceKm }
        daySub.text = buildString {
            append("${memos.size} memo${if (memos.size == 1) "" else "s"}")
            if (income > 0 || spent > 0) append(" · net ").append(ShareUtil.net(income - spent))
            if (km > 0) append(String.format(Locale.US, " · %.1f km", km))
        }
        adapter.items = memos
        empty.visibility = if (memos.isEmpty()) View.VISIBLE else View.GONE
    }
}
