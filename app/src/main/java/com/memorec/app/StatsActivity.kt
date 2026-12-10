package com.memorec.app

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Income, spending, net profit, budgets, mileage and exports. */
class StatsActivity : ThemedActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scroll)
        findViewById<TextView>(R.id.screenTitle).text = "Stats"
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        BottomNav.setup(this, BottomNav.STATS)
    }

    override fun onResume() {
        super.onResume()
        build()
    }

    private fun dayStart(offsetDays: Int): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, offsetDays)
    }.timeInMillis

    /** Monday 00:00 of this week, minus [weeksBack] weeks. */
    private fun weekStart(weeksBack: Int): Long = Calendar.getInstance().apply {
        firstDayOfWeek = Calendar.MONDAY
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
        if (timeInMillis > System.currentTimeMillis()) add(Calendar.WEEK_OF_YEAR, -1)
        add(Calendar.WEEK_OF_YEAR, -weeksBack)
    }.timeInMillis

    private fun build() {
        val root = findViewById<LinearLayout>(R.id.container)
        root.removeAllViews()
        val month = Budget.monthStart()
        val earliest = minOf(weekStart(3), month, dayStart(-6))
        val all = MemoDb(this).between(earliest, System.currentTimeMillis() + 1).filter { it.type != MemoType.TRANSFER }.map { it.copy(createdAt = it.shownAt) }
        fun inRange(m: Memo, from: Long, to: Long) = m.createdAt in from until to
        fun net(from: Long, to: Long = Long.MAX_VALUE) = all.filter { inRange(it, from, to) }.sumOf { it.income - it.expense }
        fun inc(from: Long) = all.filter { it.createdAt >= from }.sumOf { it.income }
        fun exp(from: Long) = all.filter { it.createdAt >= from }.sumOf { it.expense }

        val good = c(R.attr.mrGood)
        val bad = c(R.attr.mrBad)
        fun netColor(v: Double) = if (v < 0) bad else c(R.attr.mrText)

        Ui.heading(root, "Net profit")
        val nToday = net(dayStart(0))
        val nWeek = net(weekStart(0))
        val nMonth = net(month)
        Ui.tiles(
            root,
            Ui.tile(this, "TODAY", ShareUtil.net(nToday), "+${short(inc(dayStart(0)))} / −${short(exp(dayStart(0)))}", netColor(nToday)),
            Ui.tile(this, "THIS WEEK", ShareUtil.net(nWeek), "+${short(inc(weekStart(0)))} / −${short(exp(weekStart(0)))}", netColor(nWeek)),
            Ui.tile(this, "THIS MONTH", ShareUtil.net(nMonth), "+${short(inc(month))} / −${short(exp(month))}", netColor(nMonth))
        )

        // 7-day income vs spending
        Ui.heading(root, "Last 7 days")
        val chartCard = Ui.card(root)
        val dayFmt = SimpleDateFormat("EEE", Locale.ENGLISH)
        val incomes = (6 downTo 0).map { b -> all.filter { inRange(it, dayStart(-b), dayStart(-b + 1)) }.sumOf { it.income }.toFloat() }
        val spends = (6 downTo 0).map { b -> all.filter { inRange(it, dayStart(-b), dayStart(-b + 1)) }.sumOf { it.expense }.toFloat() }
        val labels = (6 downTo 0).map { b -> dayFmt.format(Date(dayStart(-b))) }
        val chart = BarChartView(this)
        chart.set(incomes, labels, spends, good)
        chartCard.addView(chart, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 200)))
        Ui.hint(chartCard, "▮ income (green)   ▮ spending (red)")

        // categories this month + budgets
        Ui.heading(root, "This month by category")
        val catCard = Ui.card(root)
        val monthMemos = all.filter { it.createdAt >= month && it.amount != null }
        if (monthMemos.isEmpty()) {
            Ui.hint(catCard, "No amounts yet. Pick an Income or Expense category on a memo and enter the RM amount. Scan receipt on a photo also fills it in.")
        } else {
            val cats = Categories.all(this)
            monthMemos.groupBy { it.tag.ifBlank { "Other" } }
                .map { (t, l) -> t to l }
                .sortedByDescending { (_, l) -> l.sumOf { it.amount ?: 0.0 } }
                .forEach { (t, l) ->
                    val cat = cats.firstOrNull { it.name.equals(t, true) }
                    val income = l.sumOf { it.income }
                    val spent = l.sumOf { it.expense }
                    val label = cat?.label ?: t
                    if (income > 0) Ui.row(catCard, label, "+" + ShareUtil.money(income), good)
                    if (spent > 0) {
                        val budget = cat?.budget ?: 0.0
                        Ui.row(catCard, label, "−" + ShareUtil.money(spent) + if (budget > 0) " / " + short(budget) else "", bad)
                        if (budget > 0) Ui.progress(catCard, spent / budget, if (spent > budget) bad else cat?.color ?: bad)
                    }
                }
        }

        // weekly
        Ui.heading(root, "Weekly net")
        val wkCard = Ui.card(root)
        val wkFmt = SimpleDateFormat("d MMM", Locale.ENGLISH)
        for (w in 0..3) {
            val from = weekStart(w)
            val to = if (w == 0) Long.MAX_VALUE else weekStart(w - 1)
            val v = net(from, to)
            Ui.row(wkCard, if (w == 0) "This week" else "Week of " + wkFmt.format(Date(from)), ShareUtil.net(v), netColor(v))
        }

        // mileage (delivery features only)
        if (Prefs.driver(this)) mileage(root, all, month, this::dayStart, this::weekStart, good)

        // counts
        Ui.heading(root, "Memos this week")
        val cnt = Ui.card(root)
        val week = all.filter { it.createdAt >= weekStart(0) }
        val types = if (Prefs.driver(this))
            listOf(MemoType.JOB, MemoType.VOICE, MemoType.TEXT, MemoType.PHOTO, MemoType.VIDEO, MemoType.PROOF, MemoType.TRIP)
        else listOf(MemoType.VOICE, MemoType.TEXT, MemoType.PHOTO, MemoType.VIDEO)
        types.forEach { t ->
            val n = week.count { it.type == t }
            Ui.row(cnt, MemoType.label(t), n.toString())
        }

        // exports
        reports(root, month)
    }

    private fun mileage(root: LinearLayout, all: List<Memo>, month: Long, dayStart: (Int) -> Long, weekStart: (Int) -> Long, good: Int) {
        fun inc(from: Long) = all.filter { it.createdAt >= from }.sumOf { it.income }
        Ui.heading(root, "Mileage")
        val kmCard = Ui.card(root)
        val trips = all.filter { it.type == MemoType.TRIP }
        fun km(from: Long) = trips.filter { it.createdAt >= from }.sumOf { it.distanceKm }
        Ui.row(kmCard, "Today", String.format(Locale.US, "%.1f km", km(dayStart(0))))
        Ui.row(kmCard, "This week", String.format(Locale.US, "%.1f km", km(weekStart(0))))
        Ui.row(kmCard, "This month", String.format(Locale.US, "%.1f km", km(month)))
        val fuel = all.filter { it.createdAt >= month && it.tag.equals("Fuel", true) }.sumOf { it.expense }
        val kmMonth = km(month)
        if (fuel > 0 && kmMonth > 0) Ui.row(kmCard, "Fuel cost per km", String.format(Locale.US, "RM %.2f", fuel / kmMonth))
        val incMonth = inc(month)
        if (incMonth > 0 && kmMonth > 0) Ui.row(kmCard, "Income per km", String.format(Locale.US, "RM %.2f", incMonth / kmMonth), good)
        Ui.hint(kmCard, "Use Start trip on the dashboard or in Driving mode to log km.")
    }

    private fun reports(root: LinearLayout, month: Long) {
        Ui.heading(root, "Reports")
        val ex = Ui.card(root)
        Ui.button(ex, "Today's summary", icon = R.drawable.ic_list) { SummaryDialog.show(this) }
        Ui.button(ex, "Export this month (Excel / CSV)", outlined = true, icon = R.drawable.ic_download) {
            exportCsv(month, SimpleDateFormat("yyyy-MM", Locale.US).format(Date()))
        }
        Ui.button(ex, "Export everything (CSV)", outlined = true, icon = R.drawable.ic_download) { exportCsv(0, "all") }
    }

    private fun short(v: Double) = if (v >= 1000) String.format(Locale.US, "%.1fk", v / 1000) else String.format(Locale.US, "%.0f", v)

    private fun exportCsv(from: Long, label: String) {
        try {
            val f = CsvUtil.export(this, from, label)
            ShareUtil.shareFile(this, f, "text/csv", "Save or send spreadsheet")
        } catch (e: Exception) {
            Toast.makeText(this, "Export failed", Toast.LENGTH_LONG).show()
        }
    }
}
