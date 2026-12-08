package com.memorec.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Phase 6: spending from memos that have an RM amount (Money, Fuel, Car tags). */
class StatsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scroll)
        findViewById<TextView>(R.id.screenTitle).text = "STATS"
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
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
        val all = MemoDb(this).since(weekStart(3).coerceAtMost(dayStart(-31)))
        val spent = all.filter { it.amount != null }
        fun sum(from: Long, to: Long = Long.MAX_VALUE) =
            spent.filter { it.createdAt in from until to }.sumOf { it.amount ?: 0.0 }

        val monthStart = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        // tiles
        Ui.heading(root, "// SPENDING")
        val tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(tiles, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = Ui.dp(this@StatsActivity, 8) })
        val gap = Ui.dp(this, 6)
        listOf(
            "TODAY" to sum(dayStart(0)),
            "THIS WEEK" to sum(weekStart(0)),
            "THIS MONTH" to MemoDb(this).since(monthStart).sumOf { it.amount ?: 0.0 }
        ).forEachIndexed { i, (label, v) ->
            val t = Ui.tile(tiles, label, ShareUtil.money(v))
            tiles.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) marginStart = gap
            })
        }

        // last 7 days chart
        Ui.heading(root, "// LAST 7 DAYS")
        val chartCard = Ui.card(root)
        val dayFmt = SimpleDateFormat("EEE", Locale.ENGLISH)
        val values = (6 downTo 0).map { back -> sum(dayStart(-back), dayStart(-back + 1)).toFloat() }
        val labels = (6 downTo 0).map { back -> dayFmt.format(Date(dayStart(-back))) }
        val chart = BarChartView(this)
        chart.set(values, labels)
        chartCard.addView(chart, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 190)))

        // by tag this week
        Ui.heading(root, "// THIS WEEK BY TAG")
        val tagCard = Ui.card(root)
        val week = spent.filter { it.createdAt >= weekStart(0) }
        if (week.isEmpty()) {
            Ui.hint(tagCard, "No amounts yet. Tag a memo as 💰 Money, ⛽ Fuel or 🔧 Car and enter the RM amount, or use Scan receipt on a photo.")
        } else {
            week.groupBy { it.tag.ifBlank { "Other" } }
                .map { (t, l) -> t to l.sumOf { it.amount ?: 0.0 } }
                .sortedByDescending { it.second }
                .forEach { (t, v) -> Ui.row(tagCard, Tags.label(t).ifBlank { t }, ShareUtil.money(v)) }
        }

        // weekly totals
        Ui.heading(root, "// WEEKLY TOTALS")
        val wkCard = Ui.card(root)
        val wkFmt = SimpleDateFormat("d MMM", Locale.ENGLISH)
        for (w in 0..3) {
            val from = weekStart(w)
            val to = if (w == 0) Long.MAX_VALUE else weekStart(w - 1)
            val label = if (w == 0) "This week" else "Week of " + wkFmt.format(Date(from))
            Ui.row(wkCard, label, ShareUtil.money(sum(from, to)))
        }

        // memo counts
        Ui.heading(root, "// MEMOS THIS WEEK")
        val cnt = Ui.card(root)
        val thisWeek = all.filter { it.createdAt >= weekStart(0) }
        listOf(MemoType.VOICE, MemoType.TEXT, MemoType.PHOTO, MemoType.VIDEO).forEach { t ->
            Ui.row(cnt, t.lowercase().replaceFirstChar { it.uppercase() }, thisWeek.count { it.type == t }.toString())
        }
    }
}

/** Simple neon bar chart. */
class BarChartView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    private var values: List<Float> = emptyList()
    private var labels: List<String> = emptyList()
    private val neon = ContextCompat.getColor(ctx, R.color.neon)
    private val neon2 = ContextCompat.getColor(ctx, R.color.neon2)
    private val track = ContextCompat.getColor(ctx, R.color.surface2)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(ctx, R.color.text_secondary)
        textSize = Ui.dp(ctx, 11).toFloat()
        textAlign = Paint.Align.CENTER
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(ctx, R.color.text_primary)
        textSize = Ui.dp(ctx, 10).toFloat()
        textAlign = Paint.Align.CENTER
        typeface = Typeface.MONOSPACE
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = track }
    private val rect = RectF()

    fun set(v: List<Float>, l: List<String>) {
        values = v
        labels = l
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (values.isEmpty()) return
        val n = values.size
        val top = Ui.dp(context, 18).toFloat()
        val bottom = height - Ui.dp(context, 22).toFloat()
        val slot = width / n.toFloat()
        val barW = slot * 0.5f
        val max = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)
        val r = barW / 2

        for (i in 0 until n) {
            val cx = slot * i + slot / 2
            rect.set(cx - barW / 2, top, cx + barW / 2, bottom)
            canvas.drawRoundRect(rect, r, r, trackPaint)

            val v = values[i]
            if (v > 0f) {
                val h = (bottom - top) * (v / max)
                val y = (bottom - h).coerceAtMost(bottom - barW)
                rect.set(cx - barW / 2, y, cx + barW / 2, bottom)
                barPaint.shader = LinearGradient(0f, y, 0f, bottom, neon, neon2, Shader.TileMode.CLAMP)
                canvas.drawRoundRect(rect, r, r, barPaint)
                val txt = if (v >= 100) String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.1f", v)
                canvas.drawText(txt, cx, y - Ui.dp(context, 4), valuePaint)
            }
            canvas.drawText(labels.getOrElse(i) { "" }, cx, height - Ui.dp(context, 5).toFloat(), labelPaint)
        }
    }
}
