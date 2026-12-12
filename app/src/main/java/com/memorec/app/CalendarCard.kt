package com.memorec.app

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Dashboard calendar card, styled like a home-screen calendar widget:
 * left = weekday, big date, month, today's net; right = month grid, upcoming reminders, pinned memos.
 * Tapping a date filters the activity list to that day (tap again to clear).
 */
class CalendarCard(
    private val a: ThemedActivity,
    private val host: LinearLayout,
    private val onDay: (Long?) -> Unit
) {
    private val month: Calendar = Calendar.getInstance().apply { toMonthStart() }
    var selected: Long? = null
        private set
    private var memos: List<Memo> = emptyList()

    private fun dp(v: Int) = Ui.dp(a, v)
    private fun c(attr: Int) = a.themeColor(attr)

    private fun Calendar.toMonthStart() {
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    private fun dayStart(t: Long) = Calendar.getInstance().apply {
        timeInMillis = t
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun clearSelection() {
        selected = null
        render(memos)
    }

    fun render(all: List<Memo>) {
        memos = all
        host.removeAllViews()
        // soft "glass" gradient made from the theme colours
        val surface = c(R.attr.mrSurface)
        host.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                ColorUtils.blendARGB(surface, c(R.attr.mrAccent), 0.10f),
                surface,
                ColorUtils.blendARGB(surface, c(R.attr.mrAccent2), 0.14f)
            )
        ).apply {
            cornerRadius = dp(28).toFloat()
            setStroke(dp(1), c(R.attr.mrStroke))
        }
        host.setPadding(dp(16), dp(20), dp(16), dp(18))

        val row = LinearLayout(a)
        row.orientation = LinearLayout.HORIZONTAL
        host.addView(row)

        row.addView(leftColumn(), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        row.addView(View(a).apply { setBackgroundColor(c(R.attr.mrStroke)) },
            LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                marginStart = dp(10); marginEnd = dp(12)
            })
        row.addView(rightColumn(), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.85f))
    }

    // ---------------- left: today ----------------

    private fun leftColumn(): View {
        val now = Date()
        val col = LinearLayout(a)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL

        col.addView(text(SimpleDateFormat("EEEE", Locale.ENGLISH).format(now), 19f, R.attr.mrText2, bold = true))
        col.addView(TextView(a).apply {
            text = SimpleDateFormat("d", Locale.ENGLISH).format(now)
            textSize = 80f
            includeFontPadding = false
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(c(R.attr.mrText))
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(2)
        })
        col.addView(text(SimpleDateFormat("MMMM", Locale.ENGLISH).format(now), 20f, R.attr.mrText, bold = true))

        col.addView(View(a).apply { setBackgroundColor(c(R.attr.mrStroke)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(16); bottomMargin = dp(12); marginStart = dp(8); marginEnd = dp(8)
            })

        // push today's net to the bottom, like the weather in the reference
        col.addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
        val today = memos.filter { it.shownAt >= ShareUtil.startOfToday() && it.shownAt < ShareUtil.startOfToday() + 86_400_000L }
        val net = today.sumOf { it.income - it.expense }
        col.addView(TextView(a).apply {
            text = if (net < 0) "−RM" + String.format(Locale.US, "%.0f", -net) else "RM" + String.format(Locale.US, "%.0f", net)
            textSize = 30f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setTextColor(if (net < 0) c(R.attr.mrBad) else c(R.attr.mrText2))
            includeFontPadding = false
        })
        col.addView(text("net today · ${today.size} memo${if (today.size == 1) "" else "s"}", 12f, R.attr.mrText2))
        return col
    }

    // ---------------- right: month grid + upcoming + pinned ----------------

    private fun rightColumn(): View {
        val col = LinearLayout(a)
        col.orientation = LinearLayout.VERTICAL

        // month switcher (small, the grid is the star)
        val nav = LinearLayout(a)
        nav.gravity = Gravity.CENTER_VERTICAL
        nav.addView(arrow(R.drawable.ic_chevron_left) { month.add(Calendar.MONTH, -1); render(memos) })
        nav.addView(text(SimpleDateFormat("MMM yyyy", Locale.ENGLISH).format(month.time), 13f, R.attr.mrText2, bold = true).apply {
            gravity = Gravity.CENTER
            setOnClickListener { // tap the label to jump back to this month
                month.timeInMillis = System.currentTimeMillis(); month.toMonthStart(); render(memos)
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        nav.addView(arrow(R.drawable.ic_chevron_right) { month.add(Calendar.MONTH, 1); render(memos) })
        col.addView(nav)

        col.addView(grid())

        val now = System.currentTimeMillis()
        // open tasks that are due / overdue first, then what's coming
        val due = memos.filter { it.isTask && !it.done && it.dueAt in 1 until now }.sortedBy { it.dueAt }
        val coming = memos.filter { it.shownAt >= now && (it.dueAt > 0 || it.remindAt > 0) && !it.done }.sortedBy { it.shownAt }
        val upcoming = (due + coming).distinctBy { it.id }.take(3)
        for (m in upcoming) col.addView(eventRow(m), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        val pinned = memos.filter { it.pinned }.take(3)
        if (pinned.isNotEmpty()) col.addView(pinnedCard(pinned), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        if (upcoming.isEmpty() && pinned.isEmpty()) {
            col.addView(text("No upcoming reminders", 12f, R.attr.mrText2).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, 0)
            })
        }
        return col
    }

    private fun grid(): View {
        val g = LinearLayout(a)
        g.orientation = LinearLayout.VERTICAL
        val cal = month.clone() as Calendar
        val first = cal.get(Calendar.DAY_OF_WEEK) - 1 // Sunday first, like the reference
        cal.add(Calendar.DAY_OF_MONTH, -first)
        val thisMonth = month.get(Calendar.MONTH)
        val today = dayStart(System.currentTimeMillis())
        val withMemos = memos.map { dayStart(it.shownAt) }.toHashSet()
        val weeks = if (first + month.getActualMaximum(Calendar.DAY_OF_MONTH) > 35) 6 else 5

        repeat(weeks) {
            val week = LinearLayout(a)
            for (col in 0 until 7) {
                val day = dayStart(cal.timeInMillis)
                val inMonth = cal.get(Calendar.MONTH) == thisMonth
                week.addView(cell(cal.get(Calendar.DAY_OF_MONTH), day, inMonth, col == 0, day == today, day in withMemos),
                    LinearLayout.LayoutParams(0, dp(36), 1f))
                cal.add(Calendar.DAY_OF_MONTH, 1)
            }
            g.addView(week)
        }
        return g
    }

    private fun cell(n: Int, day: Long, inMonth: Boolean, sunday: Boolean, isToday: Boolean, hasMemo: Boolean): View {
        val box = LinearLayout(a)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        val num = TextView(a)
        num.text = n.toString()
        num.textSize = 14f
        num.gravity = Gravity.CENTER
        num.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        val text = c(R.attr.mrText)
        when {
            isToday -> {
                num.setTextColor(c(R.attr.mrBg))
                num.background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(text) }
            }
            day == selected -> {
                num.setTextColor(c(R.attr.mrBadgeText))
                num.background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(c(R.attr.mrBadgeBg)) }
            }
            else -> num.setTextColor(
                when {
                    !inMonth -> ColorUtils.setAlphaComponent(text, 60)
                    sunday -> ColorUtils.setAlphaComponent(text, 120)
                    else -> text
                }
            )
        }
        box.addView(num, LinearLayout.LayoutParams(dp(28), dp(26)))
        val dot = View(a)
        dot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c(R.attr.mrAccent)) }
        dot.visibility = if (hasMemo && inMonth && !isToday) View.VISIBLE else View.INVISIBLE
        box.addView(dot, LinearLayout.LayoutParams(dp(4), dp(4)).apply { topMargin = dp(2) })
        box.setOnClickListener {
            Ui.haptic(it)
            selected = if (selected == day) null else day
            if (!inMonth) {
                month.timeInMillis = day; month.toMonthStart()
            }
            render(memos)
            onDay(selected)
        }
        return box
    }

    private fun eventRow(m: Memo): View {
        val r = LinearLayout(a)
        r.gravity = Gravity.CENTER_VERTICAL
        r.background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            val s2 = c(R.attr.mrSurface2)
            setColor(if (android.graphics.Color.alpha(s2) < 255) s2 else ColorUtils.setAlphaComponent(s2, 200))
        }
        r.setPadding(dp(10), dp(8), dp(10), dp(8))
        r.addView(ImageView(a).apply {
            setImageResource(R.drawable.ic_calendar)
            imageTintList = ColorStateList.valueOf(c(R.attr.mrText2))
        }, LinearLayout.LayoutParams(dp(22), dp(22)))
        val texts = LinearLayout(a)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(text(ShareUtil.title(m), 13.5f, R.attr.mrText, bold = true).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        val late = m.isTask && !m.done && m.dueAt in 1 until System.currentTimeMillis()
        texts.addView(text((if (late) "⚠ overdue · " else "") + SimpleDateFormat("d/M  h:mm a", Locale.ENGLISH).format(Date(m.shownAt)), 11.5f,
            if (late) R.attr.mrBad else R.attr.mrText2))
        r.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) })
        r.setOnClickListener {
            Ui.haptic(it)
            selected = dayStart(m.shownAt)
            month.timeInMillis = m.shownAt; month.toMonthStart()
            render(memos)
            onDay(selected)
        }
        return r
    }

    private fun pinnedCard(list: List<Memo>): View {
        val card = LinearLayout(a)
        card.orientation = LinearLayout.VERTICAL
        card.background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(c(R.attr.mrText))
        }
        card.setPadding(dp(12), dp(10), dp(12), dp(10))
        list.forEachIndexed { i, m ->
            card.addView(TextView(a).apply {
                text = "◉  " + ShareUtil.title(m)
                textSize = 13f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(c(R.attr.mrBg))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (i > 0) topMargin = dp(8)
            })
        }
        return card
    }

    // ---------------- helpers ----------------

    private fun text(s: String, size: Float, attr: Int, bold: Boolean = false) = TextView(a).apply {
        text = s
        textSize = size
        setTextColor(c(attr))
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun arrow(icon: Int, onClick: () -> Unit) = ImageView(a).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(c(R.attr.mrText2))
        val p = dp(4)
        setPadding(p, p, p, p)
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
        setOnClickListener { Ui.haptic(it); onClick() }
    }
}
