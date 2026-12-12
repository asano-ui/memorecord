package com.memorec.app

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.CalendarContract
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// =====================================================================
//  Task actions
// =====================================================================

object Tasks {
    fun setDone(ctx: Context, m: Memo, done: Boolean): Memo {
        val db = MemoDb(ctx)
        val u = m.copy(doneAt = if (done) System.currentTimeMillis() else 0, task = true)
        db.update(u)
        if (done) {
            Reminders.cancel(ctx, u)
            NotificationManagerCompat.from(ctx).cancel(10_000 + m.id.toInt())
        } else if (u.remindAt > System.currentTimeMillis()) Reminders.schedule(ctx, u)
        changed(ctx)
        return u
    }

    /** Moves the task (and its reminder) to [t]. */
    fun moveTo(ctx: Context, m: Memo, t: Long): Memo {
        val db = MemoDb(ctx)
        Reminders.cancel(ctx, m)
        val u = m.copy(dueAt = t, remindAt = t, task = true, doneAt = 0)
        db.update(u)
        if (t > System.currentTimeMillis()) Reminders.schedule(ctx, u)
        changed(ctx)
        return u
    }

    /** Same time of day, on another day (9 am if it had no time). */
    fun moveToDay(ctx: Context, m: Memo, dayStart: Long): Memo {
        val c = Calendar.getInstance().apply { timeInMillis = dayStart }
        if (m.dueAt > 0) {
            val o = Calendar.getInstance().apply { timeInMillis = m.dueAt }
            c.set(Calendar.HOUR_OF_DAY, o.get(Calendar.HOUR_OF_DAY)); c.set(Calendar.MINUTE, o.get(Calendar.MINUTE))
        } else {
            c.set(Calendar.HOUR_OF_DAY, 9); c.set(Calendar.MINUTE, 0)
        }
        return moveTo(ctx, m, c.timeInMillis)
    }

    /** No date ("Someday"). */
    fun clearDate(ctx: Context, m: Memo): Memo {
        Reminders.cancel(ctx, m)
        val u = m.copy(dueAt = 0, remindAt = 0, task = true)
        MemoDb(ctx).update(u)
        changed(ctx)
        return u
    }

    fun tomorrow9(): Long = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, 1); set(Calendar.HOUR_OF_DAY, 9); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** Refresh widgets after any change. */
    fun changed(ctx: Context) {
        try { TodayWidget.update(ctx) } catch (e: Exception) {}
    }

    fun dayStart(t: Long) = Calendar.getInstance().apply {
        timeInMillis = t; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** Undone tasks that are overdue or due today, urgent first. */
    fun todayList(ctx: Context): List<Memo> {
        val end = dayStart(System.currentTimeMillis()) + 86_400_000L
        return MemoDb(ctx).tasks().filter { !it.done && it.dueAt in 1 until end }
            .sortedWith(compareByDescending<Memo> { it.overdue }.thenByDescending { it.priority }.thenBy { if (it.sort > 0) it.sort else Long.MAX_VALUE }.thenBy { it.dueAt })
    }
}

// =====================================================================
//  "Esok 3 petang ambil barang" -> tomorrow 3:00 PM
// =====================================================================

object TaskParser {
    private val WEEKDAYS = mapOf(
        "isnin" to Calendar.MONDAY, "monday" to Calendar.MONDAY, "selasa" to Calendar.TUESDAY, "tuesday" to Calendar.TUESDAY,
        "rabu" to Calendar.WEDNESDAY, "wednesday" to Calendar.WEDNESDAY, "khamis" to Calendar.THURSDAY, "thursday" to Calendar.THURSDAY,
        "jumaat" to Calendar.FRIDAY, "friday" to Calendar.FRIDAY, "sabtu" to Calendar.SATURDAY, "saturday" to Calendar.SATURDAY,
        "ahad" to Calendar.SUNDAY, "sunday" to Calendar.SUNDAY
    )
    private val MONTHS = mapOf(
        "jan" to 0, "januari" to 0, "january" to 0, "feb" to 1, "februari" to 1, "february" to 1, "mac" to 2, "mar" to 2, "march" to 2,
        "apr" to 3, "april" to 3, "mei" to 4, "may" to 4, "jun" to 5, "june" to 5, "jul" to 6, "julai" to 6, "july" to 6,
        "ogos" to 7, "aug" to 7, "august" to 7, "sep" to 8, "sept" to 8, "september" to 8, "okt" to 9, "oct" to 9, "oktober" to 9, "october" to 9,
        "nov" to 10, "november" to 10, "dis" to 11, "dec" to 11, "disember" to 11, "december" to 11
    )

    /** Returns the time found in the text, or null. */
    fun parse(text: String, now: Long = System.currentTimeMillis()): Long? {
        val t = " " + text.lowercase(Locale.ROOT).replace(Regex("[,!?]"), " ") + " "
        val cal = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }

        // relative: "dalam 2 jam", "in 30 minutes", "lagi 10 minit"
        Regex("""(?:dalam|in|lagi)\s+(\d{1,3})\s*(jam|hours?|hrs?|minit|minutes?|mins?)\b""").find(t)?.let { m ->
            val n = m.groupValues[1].toInt()
            val hours = m.groupValues[2].startsWith("j") || m.groupValues[2].startsWith("h")
            return now + n * (if (hours) 3_600_000L else 60_000L)
        }

        var dayFound = false
        var dayOffset = 0
        when {
            Regex(""" (lusa|day after tomorrow) """).containsMatchIn(t) -> { dayOffset = 2; dayFound = true }
            Regex(""" (esok|besok|tomorrow|tmr|tmrw) """).containsMatchIn(t) -> { dayOffset = 1; dayFound = true }
            Regex(""" (hari ini|harini|today|tonight|malam ni|malam ini|petang ni|pagi ni) """).containsMatchIn(t) -> { dayFound = true }
        }
        var date: Calendar? = null
        if (!dayFound) {
            // weekday: "isnin", "next monday", "isnin depan"
            for ((w, d) in WEEKDAYS) {
                val m = Regex(""" (next |depan )?$w( depan| ni| ini)? """).find(t) ?: continue
                val c = (cal.clone() as Calendar)
                var add = (d - c.get(Calendar.DAY_OF_WEEK) + 7) % 7
                if (add == 0) add = 7
                if (m.value.contains("next") || m.value.contains("depan")) { if (add < 7) add += 0 }
                c.add(Calendar.DAY_OF_YEAR, add)
                date = c
                dayFound = true
                break
            }
        }
        if (!dayFound) {
            // "12 dis", "12hb", "12/12", "dec 12"
            Regex("""\b(\d{1,2})(?:hb)?\s+([a-z]{3,9})\b""").findAll(t).firstOrNull { MONTHS.containsKey(it.groupValues[2]) }?.let { m ->
                date = dateOf(cal, m.groupValues[1].toInt(), MONTHS[m.groupValues[2]]!!)
            }
            if (date == null) Regex("""\b([a-z]{3,9})\s+(\d{1,2})\b""").findAll(t).firstOrNull { MONTHS.containsKey(it.groupValues[1]) }?.let { m ->
                date = dateOf(cal, m.groupValues[2].toInt(), MONTHS[m.groupValues[1]]!!)
            }
            if (date == null) Regex("""\b(\d{1,2})/(\d{1,2})(?:/\d{2,4})?\b""").find(t)?.let { m ->
                val d = m.groupValues[1].toInt(); val mo = m.groupValues[2].toInt() - 1
                if (d in 1..31 && mo in 0..11) date = dateOf(cal, d, mo)
            }
            if (date == null && Regex(""" (minggu depan|next week) """).containsMatchIn(t)) {
                date = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 7) }
            }
            if (date != null) dayFound = true
        }

        // time
        var hour = -1
        var minute = 0
        val timeRe = Regex("""(?:pukul|pkl|jam|at|@)?\s*\b(\d{1,2})(?:[:.](\d{2}))?\s*(am|pm|a\.m\.|p\.m\.|pagi|tengahari|tengah hari|petang|ptg|malam|mlm)\b""")
        val m1 = timeRe.find(t)
        val m2 = Regex("""(?:pukul|pkl|jam|at)\s+(\d{1,2})(?:[:.](\d{2}))?\b""").find(t)
        val m3 = Regex("""\b(\d{1,2}):(\d{2})\b""").find(t)
        when {
            m1 != null -> {
                hour = m1.groupValues[1].toInt(); minute = m1.groupValues[2].toIntOrNull() ?: 0
                when (m1.groupValues[3]) {
                    "am", "a.m.", "pagi" -> if (hour == 12) hour = 0
                    "pm", "p.m.", "petang", "ptg" -> if (hour < 12) hour += 12
                    "tengahari", "tengah hari" -> if (hour in 1..6) hour += 12
                    "malam", "mlm" -> if (hour == 12) hour = 0 else if (hour in 6..11) hour += 12 else if (hour in 1..3) hour += 0
                }
            }
            m2 != null -> {
                hour = m2.groupValues[1].toInt(); minute = m2.groupValues[2].toIntOrNull() ?: 0
                // "pukul 3" with no am/pm: daytime guess
                if (hour in 1..6) hour += 12
            }
            m3 != null -> { hour = m3.groupValues[1].toInt(); minute = m3.groupValues[2].toInt() }
        }
        if (hour !in 0..23 || minute !in 0..59) hour = -1
        if (hour < 0) {
            when {
                Regex(""" (tonight|malam ni|malam ini) """).containsMatchIn(t) -> hour = 20
                Regex(""" petang """).containsMatchIn(t) && dayFound -> hour = 15
                Regex(""" pagi """).containsMatchIn(t) && dayFound -> hour = 9
            }
        }
        if (!dayFound && hour < 0) return null

        val c = date ?: (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, dayOffset) }
        c.set(Calendar.HOUR_OF_DAY, if (hour >= 0) hour else 9)
        c.set(Calendar.MINUTE, if (hour >= 0) minute else 0)
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        // only a time, already passed today -> tomorrow
        if (!dayFound && c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis.takeIf { it > now - 60_000 }
    }

    private fun dateOf(now: Calendar, d: Int, month: Int): Calendar? {
        if (d !in 1..31) return null
        val c = (now.clone() as Calendar)
        c.set(Calendar.MONTH, month)
        c.set(Calendar.DAY_OF_MONTH, d.coerceAtMost(c.getActualMaximum(Calendar.DAY_OF_MONTH)))
        if (c.timeInMillis < Tasks.dayStart(now.timeInMillis)) c.add(Calendar.YEAR, 1)
        return c
    }
}

// =====================================================================
//  Buttons on the reminder notification: Done / 10 min / Tomorrow
// =====================================================================

class ReminderActionReceiver : BroadcastReceiver() {
    companion object {
        const val DONE = "com.memorec.app.R_DONE"
        const val SNOOZE = "com.memorec.app.R_SNOOZE"
        const val TOMORROW = "com.memorec.app.R_TOMORROW"
        const val TOGGLE = "com.memorec.app.R_TOGGLE"

        fun pi(ctx: Context, action: String, id: Long, code: Int): PendingIntent = PendingIntent.getBroadcast(
            ctx, 500_000 + id.toInt() * 4 + code,
            Intent(ctx, ReminderActionReceiver::class.java).setAction(action).putExtra("id", id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    override fun onReceive(ctx: Context, i: Intent) {
        val db = MemoDb(ctx)
        val m = db.get(i.getLongExtra("id", -1)) ?: return
        NotificationManagerCompat.from(ctx).cancel(10_000 + m.id.toInt())
        when (i.action) {
            DONE -> { Tasks.setDone(ctx, m, true); Toast.makeText(ctx, "✓ Done", Toast.LENGTH_SHORT).show() }
            TOGGLE -> Tasks.setDone(ctx, m, !m.done)
            SNOOZE -> {
                Tasks.moveTo(ctx, m, System.currentTimeMillis() + 10 * 60_000L)
                Toast.makeText(ctx, "⏰ Again in 10 minutes", Toast.LENGTH_SHORT).show()
            }
            TOMORROW -> {
                val t = Tasks.moveToDay(ctx, m, Tasks.dayStart(System.currentTimeMillis() + 86_400_000L))
                Toast.makeText(ctx, "⏰ Moved to tomorrow " + SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date(t.dueAt)), Toast.LENGTH_SHORT).show()
            }
        }
    }
}

// =====================================================================
//  Morning summary (5 am) and weekly summary (Sunday 8 pm)
// =====================================================================

object Summaries {
    fun morningOn(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("morning", true)
    fun morningMin(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("morning_min", 5 * 60)
    fun weeklyOn(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("weekly", true)

    private fun pi(c: Context, kind: String, code: Int) = PendingIntent.getBroadcast(
        c, code, Intent(c, SummaryReceiver::class.java).setAction(kind), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val morning = pi(c, "morning", 4300)
        val weekly = pi(c, "weekly", 4301)
        am.cancel(morning); am.cancel(weekly)
        val now = System.currentTimeMillis()
        if (morningOn(c)) {
            val t = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, morningMin(c) / 60); set(Calendar.MINUTE, morningMin(c) % 60); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= now + 30_000) add(Calendar.DAY_OF_YEAR, 1)
            }
            setAlarm(am, t.timeInMillis, morning)
        }
        if (weeklyOn(c)) {
            val t = Calendar.getInstance().apply {
                set(Calendar.DAY_OF_WEEK, Calendar.SUNDAY); set(Calendar.HOUR_OF_DAY, 20); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                while (timeInMillis <= now + 30_000) add(Calendar.DAY_OF_YEAR, 7)
            }
            setAlarm(am, t.timeInMillis, weekly)
        }
    }

    /** Exact when allowed (phones like Honor delay the inexact ones by hours or drop them). */
    private fun setAlarm(am: AlarmManager, at: Long, pi: PendingIntent) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    /** The morning summary didn't come (phone asleep / app updated)? Show it when the app opens, until noon. */
    fun catchUp(c: Context) {
        if (!morningOn(c)) return
        val p = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val start = Tasks.dayStart(now)
        if (p.getLong("device_morning_day", 0) == start) return
        val at = start + morningMin(c) * 60_000L
        if (now in at..(start + 12 * 3_600_000L)) morning(c)
    }

    private fun post(c: Context, id: Int, title: String, text: String, big: String) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("summary", "Morning & weekly summary", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(c, id, Intent(c, TodayActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(c, "summary")
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(big))
            .setContentIntent(open).setAutoCancel(true).build()
        try { NotificationManagerCompat.from(c).notify(id, n) } catch (e: SecurityException) {}
    }

    fun morning(c: Context) {
        val db = MemoDb(c)
        val start = Tasks.dayStart(System.currentTimeMillis())
        val end = start + 86_400_000L
        val tasks = Tasks.todayList(c)
        val overdue = tasks.count { it.overdue && it.dueAt < start }
        val bills = db.between(start, end).filter { it.amount != null && it.flow < 0 && it.dueAt in start until end }
        val tf = SimpleDateFormat("h:mm a", Locale.ENGLISH)
        val lines = tasks.take(6).map { (if (it.priority > 0) "🔥 " else if (it.overdue && it.dueAt < start) "⚠️ " else "• ") +
            ShareUtil.title(it).take(40) + (if (it.dueAt >= start) "  " + tf.format(Date(it.dueAt)) else "") } +
            bills.map { "💸 ${it.text.lines().first().take(30)} ${ShareUtil.money(it.amount ?: 0.0)}" }
        val head = listOfNotNull(
            "${tasks.size - overdue} today",
            overdue.takeIf { it > 0 }?.let { "$it overdue" },
            bills.takeIf { it.isNotEmpty() }?.let { "bills ${ShareUtil.money(it.sumOf { b -> b.amount ?: 0.0 })}" }
        ).joinToString(" · ")
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putLong("device_morning_day", start).apply()
        post(c, 4300, "☀️ Good morning", if (tasks.isEmpty() && bills.isEmpty()) "Nothing planned today." else head,
            if (lines.isEmpty()) "Nothing planned today. Have a good one!" else head + "\n\n" + lines.joinToString("\n"))
    }

    fun weekly(c: Context) {
        val db = MemoDb(c)
        val now = System.currentTimeMillis()
        val weekAgo = now - 7 * 86_400_000L
        val all = db.tasks()
        val done = all.count { it.doneAt in weekAgo..now }
        val overdue = all.count { it.overdue }
        val money = db.between(weekAgo, now + 1).filter { it.amount != null && it.type != MemoType.TRANSFER && it.shownAt <= now }
        val spent = money.sumOf { it.expense }
        val inc = money.sumOf { it.income }
        val memos = db.since(weekAgo).size
        val text = "✓ $done done · ⚠️ $overdue overdue · −${ShareUtil.money(spent)}"
        post(c, 4301, "📊 Your week", text,
            "Tasks done: $done\nStill overdue: $overdue\nMemos saved: $memos\nSpent: ${ShareUtil.money(spent)}\nIncome: ${ShareUtil.money(inc)}")
    }
}

class SummaryReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        try { Recurring.process(c) } catch (e: Exception) {}
        when (i.action) {
            "morning" -> if (Summaries.morningOn(c)) Summaries.morning(c)
            "weekly" -> if (Summaries.weeklyOn(c)) Summaries.weekly(c)
        }
        Summaries.schedule(c)
        Tasks.changed(c)
    }
}

// =====================================================================
//  Phone / Google Calendar
// =====================================================================

object CalendarSync {
    fun on(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getLong("cal_id", -1) >= 0 && allowed(c)
    fun calId(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getLong("cal_id", -1)

    fun allowed(c: Context) =
        ContextCompat.checkSelfPermission(c, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(c, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** (id, "Calendar name · account") for calendars you can write to. */
    fun calendars(c: Context): List<Pair<Long, String>> {
        if (!allowed(c)) return emptyList()
        val out = mutableListOf<Pair<Long, String>>()
        try {
            c.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CalendarContract.Calendars.ACCOUNT_NAME),
                "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL}>=?", arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()), null
            )?.use { cur -> while (cur.moveToNext()) out += cur.getLong(0) to "${cur.getString(1)} · ${cur.getString(2)}" }
        } catch (e: Exception) {
        }
        return out
    }

    /** Adds or updates the event for a dated task. */
    fun upsert(c: Context, m: Memo) {
        if (!on(c) || m.dueAt <= 0 || m.deletedAt > 0) return
        try {
            val v = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calId(c))
                put(CalendarContract.Events.TITLE, (if (m.done) "✓ " else "") + ShareUtil.title(m).take(80))
                put(CalendarContract.Events.DESCRIPTION, m.text + "\n\n(from Memo Rec)")
                put(CalendarContract.Events.DTSTART, m.dueAt)
                put(CalendarContract.Events.DTEND, m.dueAt + 30 * 60_000L)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            }
            if (m.calEvent > 0) {
                val n = c.contentResolver.update(ContentUris_with(m.calEvent), v, null, null)
                if (n > 0) return
            }
            val uri = c.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v) ?: return
            val id = uri.lastPathSegment?.toLongOrNull() ?: return
            MemoDb(c).get(m.id)?.let { MemoDb(c).update(it.copy(calEvent = id)) }
        } catch (e: Exception) {
        }
    }

    fun remove(c: Context, m: Memo) {
        if (m.calEvent <= 0 || !allowed(c)) return
        try {
            c.contentResolver.delete(ContentUris_with(m.calEvent), null, null)
            MemoDb(c).get(m.id)?.let { MemoDb(c).update(it.copy(calEvent = 0)) }
        } catch (e: Exception) {
        }
    }

    private fun ContentUris_with(id: Long): Uri = android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)

    /** Adds every upcoming task. */
    fun syncAll(c: Context): Int {
        var n = 0
        for (m in MemoDb(c).tasks()) if (m.dueAt > System.currentTimeMillis() && !m.done) { upsert(c, m); n++ }
        return n
    }
}

// =====================================================================
//  Today widget (list you can tick)
// =====================================================================

class TodayWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val left = Tasks.todayList(ctx).size
        for (id in ids) {
            val v = RemoteViews(ctx.packageName, R.layout.widget_today)
            v.setTextViewText(R.id.wtTitle, if (left == 0) "Today · all done ✓" else "Today · $left left")
            val svc = Intent(ctx, TodayWidgetService::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            svc.data = Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME))
            v.setRemoteAdapter(R.id.wtList, svc)
            v.setEmptyView(R.id.wtList, R.id.wtEmpty)
            val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_UPDATE_CURRENT
            v.setPendingIntentTemplate(R.id.wtList, PendingIntent.getBroadcast(ctx, 8100,
                Intent(ctx, ReminderActionReceiver::class.java).setAction(ReminderActionReceiver.TOGGLE), flags))
            v.setOnClickPendingIntent(R.id.wtTitle, PendingIntent.getActivity(ctx, 8101,
                Intent(ctx, TodayActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
            v.setOnClickPendingIntent(R.id.wtAdd, PendingIntent.getActivity(ctx, 8102,
                Intent(ctx, QuickTextActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK), PendingIntent.FLAG_IMMUTABLE))
            mgr.updateAppWidget(id, v)
        }
        mgr.notifyAppWidgetViewDataChanged(ids, R.id.wtList)
    }

    companion object {
        fun update(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, TodayWidget::class.java))
            if (ids.isNotEmpty()) TodayWidget().onUpdate(ctx, mgr, ids)
        }
    }
}

class TodayWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = object : RemoteViewsFactory {
        private var items: List<Memo> = emptyList()
        private val tf = SimpleDateFormat("h:mm a", Locale.ENGLISH)
        private val df = SimpleDateFormat("d MMM", Locale.ENGLISH)
        override fun onCreate() {}
        override fun onDataSetChanged() { items = Tasks.todayList(applicationContext) }
        override fun onDestroy() {}
        override fun getCount() = items.size
        override fun getViewAt(position: Int): RemoteViews {
            val m = items.getOrNull(position) ?: return RemoteViews(packageName, R.layout.widget_today_row)
            val v = RemoteViews(packageName, R.layout.widget_today_row)
            val start = Tasks.dayStart(System.currentTimeMillis())
            v.setTextViewText(R.id.wrCheck, "☐")
            v.setTextViewText(R.id.wrText, (if (m.priority > 0) "🔥 " else "") + ShareUtil.title(m))
            v.setTextViewText(R.id.wrTime, if (m.dueAt < start) "⚠️ " + df.format(Date(m.dueAt)) else tf.format(Date(m.dueAt)))
            v.setOnClickFillInIntent(R.id.wrRow, Intent().putExtra("id", m.id))
            return v
        }
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = 1
        override fun getItemId(position: Int) = items.getOrNull(position)?.id ?: position.toLong()
        override fun hasStableIds() = true
    }
}

// =====================================================================
//  Focus timer
// =====================================================================

class FocusActivity : ThemedActivity() {
    private lateinit var clock: TextView
    private lateinit var startBtn: MaterialButton
    private lateinit var info: TextView
    private var timer: CountDownTimer? = null
    private val p by lazy { getSharedPreferences("settings", Context.MODE_PRIVATE) }

    private fun endAt() = p.getLong("focus_end", 0)
    private fun minutes() = p.getInt("focus_min", 25)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scroll)
        findViewById<TextView>(R.id.screenTitle).text = "Focus"
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.bottomNav).visibility = View.GONE
        val root = findViewById<LinearLayout>(R.id.container)

        val card = Ui.card(root, hero = true)
        clock = TextView(this)
        clock.textSize = 72f
        clock.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        clock.gravity = Gravity.CENTER
        clock.setTextColor(c(R.attr.mrHeroText))
        clock.setPadding(0, Ui.dp(this, 24), 0, Ui.dp(this, 8))
        card.addView(clock)
        info = TextView(this)
        info.gravity = Gravity.CENTER
        info.setTextColor(c(R.attr.mrHeroText2))
        info.setPadding(0, 0, 0, Ui.dp(this, 16))
        card.addView(info)

        startBtn = Ui.button(root, "Start", icon = R.drawable.ic_play) { if (endAt() > System.currentTimeMillis()) stop(true) else start() }
        Ui.heading(root, "Length")
        val row = LinearLayout(this)
        root.addView(row)
        for (mins in listOf(15, 25, 45, 60)) {
            val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            b.text = "$mins min"
            b.setOnClickListener { p.edit().putInt("focus_min", mins).apply(); if (endAt() <= System.currentTimeMillis()) render() }
            row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = Ui.dp(this@FocusActivity, 4) })
        }
        Ui.hint(root, "Put the phone down and do one thing. You'll get a buzz when time's up, even if you leave this screen.")
            .setPadding(0, Ui.dp(this, 12), 0, 0)
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onPause() {
        super.onPause()
        timer?.cancel()
    }

    private fun sessionsToday(): Int {
        val day = p.getLong("focus_day", 0)
        return if (day == Tasks.dayStart(System.currentTimeMillis())) p.getInt("focus_count", 0) else 0
    }

    private fun render() {
        timer?.cancel()
        val left = endAt() - System.currentTimeMillis()
        val running = left > 0
        startBtn.text = if (running) "Stop" else "Start"
        info.text = if (running) "Focus… 🎯" else "Sessions today: ${sessionsToday()}"
        if (running) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            timer = object : CountDownTimer(left, 250) {
                override fun onTick(ms: Long) { clock.text = fmt(ms) }
                override fun onFinish() { clock.text = "00:00"; render() }
            }.start()
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            clock.text = fmt(minutes() * 60_000L)
        }
    }

    private fun fmt(ms: Long): String {
        val s = (ms + 999) / 1000
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }

    private fun alarmPi() = PendingIntent.getBroadcast(this, 4400, Intent(this, FocusReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun start() {
        val end = System.currentTimeMillis() + minutes() * 60_000L
        p.edit().putLong("focus_end", end).apply()
        val am = getSystemService(AlarmManager::class.java)
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, alarmPi())
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, alarmPi())
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, alarmPi())
        }
        render()
    }

    private fun stop(ask: Boolean) {
        if (ask) {
            MaterialAlertDialogBuilder(this).setTitle("Stop focus?").setPositiveButton("Stop") { _, _ -> stop(false) }
                .setNegativeButton("Keep going", null).show()
            return
        }
        p.edit().putLong("focus_end", 0).apply()
        getSystemService(AlarmManager::class.java).cancel(alarmPi())
        render()
    }
}

class FocusReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val p = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val today = Tasks.dayStart(System.currentTimeMillis())
        val count = if (p.getLong("focus_day", 0) == today) p.getInt("focus_count", 0) + 1 else 1
        p.edit().putLong("focus_end", 0).putLong("focus_day", today).putInt("focus_count", count).apply()
        try {
            val vib = c.getSystemService(Vibrator::class.java)
            vib?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400, 200, 600), -1))
        } catch (e: Exception) {}
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("focus", "Focus timer", NotificationManager.IMPORTANCE_HIGH))
        val n = NotificationCompat.Builder(c, "focus")
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle("🎯 Focus done!")
            .setContentText("Session $count today. Take a short break.")
            .setContentIntent(PendingIntent.getActivity(c, 4401, Intent(c, FocusActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true).build()
        try { NotificationManagerCompat.from(c).notify(4400, n) } catch (e: SecurityException) {}
    }
}

// =====================================================================
//  Projects
// =====================================================================

object Projects {
    /** Pick / create / remove the project of a memo. */
    fun pick(a: ThemedActivity, m: Memo, done: () -> Unit) {
        val db = MemoDb(a)
        val names = db.projects()
        val opts = names.map { (if (it == m.project) "✓ " else "📁 ") + it } + listOfNotNull("＋ New project…", if (m.project.isNotBlank()) "✕ Remove from project" else null)
        MaterialAlertDialogBuilder(a).setTitle("Project").setItems(opts.toTypedArray()) { _, i ->
            when {
                i < names.size -> { db.update(m.copy(project = names[i])); done() }
                i == names.size -> {
                    val b = LinearLayout(a)
                    b.orientation = LinearLayout.VERTICAL
                    b.setPadding(Ui.dp(a, 20), 0, Ui.dp(a, 20), 0)
                    val f = Ui.field(b, "e.g. Car service, Pindah rumah", "") {}
                    MaterialAlertDialogBuilder(a).setTitle("New project").setView(b)
                        .setPositiveButton("OK") { _, _ -> if (f.text.isNotBlank()) { db.update(m.copy(project = f.text.toString().trim())); done() } }
                        .setNegativeButton("Cancel", null).show()
                }
                else -> { db.update(m.copy(project = "")); done() }
            }
        }.show()
    }
}

class ProjectsActivity : ThemedActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scroll)
        findViewById<TextView>(R.id.screenTitle).text = "Projects"
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.bottomNav).visibility = View.GONE
    }

    override fun onResume() {
        super.onResume()
        val root = findViewById<LinearLayout>(R.id.container)
        root.removeAllViews()
        val db = MemoDb(this)
        val names = db.projects()
        Ui.hint(root, "Group memos, tasks, photos and costs for one job. Add a memo to a project from its ⋮ menu.")
            .setPadding(0, Ui.dp(this, 6), 0, 0)
        if (names.isEmpty()) {
            Ui.text(root, "No projects yet", 16f, bold = true).setPadding(0, Ui.dp(this, 24), 0, 0)
            return
        }
        for (n in names) {
            val list = db.inProject(n)
            val tasks = list.filter { it.isTask }
            val spent = list.sumOf { it.expense }
            val card = Ui.card(root)
            Ui.text(card, "📁 $n", 17f, bold = true)
            Ui.hint(card, listOfNotNull(
                "${list.size} memos",
                tasks.takeIf { it.isNotEmpty() }?.let { "${it.count { t -> t.done }}/${it.size} tasks done" },
                spent.takeIf { it > 0 }?.let { "spent ${ShareUtil.money(it)}" }
            ).joinToString(" · "))
            if (tasks.isNotEmpty()) Ui.progress(card, tasks.count { it.done }.toDouble() / tasks.size, c(R.attr.mrAccent))
            card.setOnClickListener {
                startActivity(Intent(this, MainActivity::class.java).putExtra("project", n).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
        }
    }
}
