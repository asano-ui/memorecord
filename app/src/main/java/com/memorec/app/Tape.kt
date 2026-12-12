package com.memorec.app

import android.app.Activity
import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.provider.CalendarContract
import android.service.notification.StatusBarNotification
import android.app.Notification
import android.text.TextUtils
import android.util.Xml
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * The news tape on Home: a strip of short live items (tasks, money, weather, prayer, news,
 * notifications…). Four styles: chips, flip, minimal, story. Every source can be turned off.
 */
object Tape {
    const val BAD = 1; const val WARN = 2; const val GOOD = 3; const val INFO = 0

    data class Item(val emoji: String, val text: String, val sub: String = "", val level: Int = INFO, val tap: ((Activity) -> Unit)? = null)

    /** key, label, default on */
    val SOURCES = listOf(
        Triple("tasks", "Tasks (overdue, next, done today)", true),
        Triple("reminders", "Next reminder", true),
        Triple("bills", "Bills due soon", true),
        Triple("money", "Today's net", true),
        Triple("budget", "Budgets almost used up", true),
        Triple("wallets", "Wallet balances", true),
        Triple("debts", "Debts", true),
        Triple("goals", "Savings goals", true),
        Triple("driver", "Driver: today's income and km", true),
        Triple("insight", "Spending this week vs last week", true),
        Triple("status", "Sync and backup status", true),
        Triple("countdown", "Countdowns (road tax, insurance, licence…)", true),
        Triple("weather", "Weather, rain and haze", true),
        Triple("prayer", "Next prayer time", true),
        Triple("hijri", "Hijri date", true),
        Triple("calendar", "Today's calendar events", true),
        Triple("news", "News headlines", true),
        Triple("petrol", "Petrol prices", true),
        Triple("currency", "Currency rate", true),
        Triple("crypto", "Crypto prices", true),
        Triple("battery", "Battery and charging", true),
        Triple("onthisday", "On this day (old memos)", true),
        Triple("pinned", "A pinned memo", true),
        Triple("checklist", "Unfinished checklists", true),
        Triple("partner", "What your partner added or finished", true),
        Triple("notif", "Notifications from apps you choose", true),
        Triple("custom", "Your own messages", true),
    )
    val STYLES = listOf("chips" to "Coloured chips", "flip" to "One line flip", "minimal" to "Minimal", "story" to "Story bars")

    fun p(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun on(c: Context) = p(c).getBoolean("tape_on", true)
    fun style(c: Context) = p(c).getString("tape_style", "flip") ?: "flip"
    fun src(c: Context, k: String) = p(c).getBoolean("tape_src_$k", SOURCES.firstOrNull { it.first == k }?.third ?: true)
    fun speed(c: Context) = p(c).getInt("tape_speed", 2)

    private fun money(v: Double) = "RM" + String.format(Locale.US, if (abs(v) >= 100) "%,.0f" else "%,.2f", v)
    private val tf get() = SimpleDateFormat("h:mm a", Locale.ENGLISH)
    private fun open(cls: Class<*>): (Activity) -> Unit = { a -> a.startActivity(Intent(a, cls)) }
    private fun url(u: String): (Activity) -> Unit = { a -> try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (_: Exception) {} }

    // ---------------- build the items ----------------

    fun items(c: Context): List<Item> {
        val out = mutableListOf<Item>()
        fun add(k: String, f: () -> Unit) { if (src(c, k)) try { f() } catch (e: Exception) { CrashLog.report(c, "tape $k", e) } }
        val db = MemoDb(c)
        val now = System.currentTimeMillis()
        val start = Tasks.dayStart(now)
        val end = start + 86_400_000L
        val all by lazy { db.all() }
        val cache = cache(c)

        add("tasks") {
            val todo = all.filter { it.isTask && !it.done && it.deletedAt == 0L }
            val over = todo.filter { it.dueAt in 1 until now }.sortedBy { it.dueAt }
            if (over.isNotEmpty()) out += Item("⚠️", if (over.size == 1) ShareUtil.title(over[0]).take(40) + " overdue" else "${over.size} tasks overdue",
                "since " + tf.format(Date(over[0].dueAt)), BAD, open(TodayActivity::class.java))
            todo.filter { it.dueAt >= now }.minByOrNull { it.dueAt }?.let { n ->
                out += Item("📌", "Next: " + ShareUtil.title(n).take(36), (if (n.dueAt < end) "" else SimpleDateFormat("EEE d MMM, ", Locale.ENGLISH).format(Date(n.dueAt))) + tf.format(Date(n.dueAt)), INFO, open(TodayActivity::class.java))
            }
            val done = all.count { it.done && it.doneAt >= start }
            if (done > 0) out += Item("✅", "$done done today", "keep going", GOOD, open(TodayActivity::class.java))
        }
        add("reminders") {
            all.filter { !it.isTask && it.remindAt > now && !it.done }.minByOrNull { it.remindAt }?.let {
                out += Item("⏰", ShareUtil.title(it).take(40), SimpleDateFormat("EEE d MMM, h:mm a", Locale.ENGLISH).format(Date(it.remindAt)))
            }
        }
        add("bills") {
            all.filter { it.amount != null && it.flow < 0 && it.repeat.isNotBlank() && it.dueAt in start until start + 4 * 86_400_000L }
                .sortedBy { it.dueAt }.take(2).forEach {
                    val d = ((Tasks.dayStart(it.dueAt) - start) / 86_400_000L).toInt()
                    out += Item("💸", "${ShareUtil.title(it).take(28)} ${money(it.amount ?: 0.0)}", if (d == 0) "due today" else "due in $d day${if (d > 1) "s" else ""}", if (d == 0) WARN else INFO, open(MoneyActivity::class.java))
                }
        }
        add("money") {
            val today = all.filter { it.amount != null && it.type != MemoType.TRANSFER && it.shownAt in start until end }
            if (today.isNotEmpty()) {
                val net = today.sumOf { it.income - it.expense }
                out += Item("💰", "Today " + (if (net >= 0) "+" else "−") + money(abs(net)), "${today.size} entries", if (net >= 0) GOOD else INFO, open(MoneyActivity::class.java))
            }
        }
        add("budget") {
            val m0 = Budget.monthStart()
            Categories.all(c).filter { it.budget > 0 }.map { it to db.spent(it.name, m0) / it.budget }.filter { it.second >= 0.8 }
                .sortedByDescending { it.second }.take(2).forEach { (cat, f) ->
                    out += Item(cat.emoji.ifBlank { "📊" }, "${cat.name} budget ${(f * 100).toInt()}%", money(maxOf(0.0, cat.budget * (1 - f))) + " left", if (f >= 1) BAD else WARN, open(MoneyActivity::class.java))
                }
        }
        add("wallets") {
            val ws = db.wallets()
            if (ws.isNotEmpty()) out += Item("👛", ws.take(3).joinToString(" · ") { "${it.name} ${money(db.balance(it))}" }, "wallets", INFO, open(MoneyActivity::class.java))
        }
        add("debts") {
            val ds = db.debts()
            val owed = ds.filter { it.dir > 0 }.sumOf { it.amount }
            val owe = ds.filter { it.dir < 0 }.sumOf { it.amount }
            if (owed > 0) out += Item("🤝", "Owed to you ${money(owed)}", ds.filter { it.dir > 0 }.take(2).joinToString(", ") { it.person }, INFO, open(MoneyActivity::class.java))
            if (owe > 0) out += Item("🤝", "You owe ${money(owe)}", ds.filter { it.dir < 0 }.take(2).joinToString(", ") { it.person }, WARN, open(MoneyActivity::class.java))
        }
        add("goals") {
            db.goals().filter { it.target > 0 && it.saved < it.target }.maxByOrNull { it.saved / it.target }?.let {
                out += Item(it.emoji.ifBlank { "🎯" }, "${it.name} ${(it.saved / it.target * 100).toInt()}%", money(it.target - it.saved) + " to go", GOOD, open(MoneyActivity::class.java))
            }
        }
        add("driver") {
            if (Prefs.driver(c)) {
                val today = all.filter { it.shownAt in start until end }
                val inc = today.filter { it.amount != null && it.flow > 0 }.sumOf { it.amount ?: 0.0 }
                val km = today.sumOf { it.distanceKm }
                if (inc > 0 || km > 0) out += Item("🚚", "Earned ${money(inc)} today", if (km > 0) String.format(Locale.US, "%.0f km driven", km) else "", GOOD, open(MoneyActivity::class.java))
            }
        }
        add("insight") {
            val wk = now - 7 * 86_400_000L
            val spent = { from: Long, to: Long -> db.between(from, to).filter { it.amount != null && it.type != MemoType.TRANSFER && it.shownAt <= now }.sumOf { it.expense } }
            val a = spent(wk, now + 1); val b = spent(wk - 7 * 86_400_000L, wk)
            if (a > 0 && b > 0) {
                val pct = ((a - b) / b * 100).toInt()
                if (abs(pct) >= 10) out += Item(if (pct > 0) "📈" else "📉", "Spending ${abs(pct)}% ${if (pct > 0) "higher" else "lower"} than last week",
                    money(a) + " in 7 days", if (pct > 0) WARN else GOOD, open(StatsActivity::class.java))
            }
        }
        add("status") {
            val err = Sync.lastError(c)
            if (Sync.folder(c) != null) out += if (err.isNotBlank()) Item("🔄", "Sync problem", err.take(40), BAD, open(SettingsActivity::class.java))
                else if (Sync.last(c) > 0) Item("🔄", "Sync OK", "last " + tf.format(Date(Sync.last(c))), GOOD) else Item("🔄", "Sync waiting", "", INFO)
            val lb = AutoBackup.last(c)
            if (AutoBackup.on(c) && lb > 0 && now - lb > 3 * 86_400_000L) out += Item("💾", "No backup for ${(now - lb) / 86_400_000L} days", "", WARN, open(SettingsActivity::class.java))
        }
        add("countdown") {
            countdowns(c).forEach { (name, day) ->
                val d = ((Tasks.dayStart(day) - start) / 86_400_000L).toInt()
                if (d in -30..120) out += Item("⏳", if (d >= 0) "$name: $d day${if (d == 1) "" else "s"} left" else "$name expired ${-d} days ago",
                    SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(Date(day)), if (d < 0) BAD else if (d <= 14) WARN else INFO)
            }
        }
        add("weather") {
            cache.optJSONObject("weather")?.let { w ->
                out += Item(w.optString("emoji", "🌤"), "${w.optInt("temp")}°C ${w.optString("desc")}", w.optString("rain"), INFO)
                if (w.optInt("aqi") > 100) out += Item("😷", "Haze: air quality ${w.optInt("aqi")}", "unhealthy, wear a mask", WARN)
            }
        }
        add("prayer") {
            cache.optJSONObject("prayer")?.let { pr ->
                if (pr.optLong("day") != start) return@let
                val names = listOf("Subuh" to "fajr", "Zohor" to "dhuhr", "Asar" to "asr", "Maghrib" to "maghrib", "Isyak" to "isha")
                val next = names.mapNotNull { (n, k) -> pr.optString(k).takeIf { it.isNotBlank() }?.let { n to timeToday(it, start) } }.firstOrNull { it.second > now }
                if (next != null) {
                    val mins = ((next.second - now) / 60_000).toInt()
                    out += Item("🕌", "${next.first} ${tf.format(Date(next.second))}", if (mins < 60) "in $mins min" else "in ${mins / 60}h ${mins % 60}m", if (mins <= 15) WARN else INFO)
                }
            }
        }
        add("hijri") {
            val ic = android.icu.util.IslamicCalendar()
            ic.calculationType = android.icu.util.IslamicCalendar.CalculationType.ISLAMIC_UMALQURA
            val months = listOf("Muharram", "Safar", "Rabiulawal", "Rabiulakhir", "Jamadilawal", "Jamadilakhir", "Rejab", "Syaaban", "Ramadan", "Syawal", "Zulkaedah", "Zulhijjah")
            out += Item("🌙", "${ic.get(android.icu.util.Calendar.DAY_OF_MONTH)} ${months[ic.get(android.icu.util.Calendar.MONTH)]} ${ic.get(android.icu.util.Calendar.YEAR)}H", "Hijri date")
        }
        add("calendar") {
            if (CalendarSync.allowed(c)) {
                val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { android.content.ContentUris.appendId(it, now); android.content.ContentUris.appendId(it, end) }.build()
                c.contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY), null, null,
                    CalendarContract.Instances.BEGIN + " ASC")?.use { cur ->
                    var n = 0
                    while (cur.moveToNext() && n < 2) {
                        val t = cur.getString(0) ?: continue
                        out += Item("📅", t.take(40), if (cur.getInt(2) == 1) "all day" else tf.format(Date(cur.getLong(1))))
                        n++
                    }
                }
            }
        }
        add("news") {
            cache.optJSONArray("news")?.let { arr ->
                for (i in 0 until minOf(5, arr.length())) {
                    val o = arr.optJSONObject(i) ?: continue
                    out += Item("📰", o.optString("t").take(90), o.optString("s"), INFO, o.optString("u").takeIf { it.startsWith("http") }?.let { url(it) })
                }
            }
        }
        add("petrol") {
            cache.optJSONObject("petrol")?.let { f ->
                out += Item("⛽", "RON95 RM${f.optString("ron95")} · RON97 RM${f.optString("ron97")} · Diesel RM${f.optString("diesel")}", "week of " + f.optString("date"))
            }
        }
        add("currency") {
            cache.optJSONObject("fx")?.let { f -> out += Item("💱", "1 ${f.optString("base")} = RM${String.format(Locale.US, "%.3f", f.optDouble("rate"))}", "exchange rate") }
        }
        add("crypto") {
            cache.optJSONArray("crypto")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val ch = o.optDouble("ch", 0.0)
                    out += Item("🪙", "${o.optString("n")} ${money(o.optDouble("p"))}", (if (ch >= 0) "▲ " else "▼ ") + String.format(Locale.US, "%.1f%% 24h", abs(ch)), if (ch >= 0) GOOD else BAD)
                }
            }
        }
        add("battery") {
            val b = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (b != null) {
                val lvl = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / maxOf(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
                val plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                val bm = c.getSystemService(BatteryManager::class.java)
                val ua = bm?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0L
                val ma = abs(if (abs(ua) > 20_000) ua / 1000 else ua)
                when {
                    plugged -> out += Item("🔌", "Charging $lvl%", if (ma > 0) "$ma mA" else "", GOOD)
                    lvl in 0..20 -> out += Item("🪫", "Battery $lvl% — plug in", "", BAD)
                    else -> out += Item("🔋", "Battery $lvl%", "")
                }
            }
        }
        add("onthisday") {
            val cal = Calendar.getInstance()
            val d = cal.get(Calendar.DAY_OF_MONTH); val m = cal.get(Calendar.MONTH); val y = cal.get(Calendar.YEAR)
            all.filter { val k = Calendar.getInstance().apply { timeInMillis = it.createdAt }; k.get(Calendar.DAY_OF_MONTH) == d && k.get(Calendar.MONTH) == m && k.get(Calendar.YEAR) < y }
                .take(1).forEach {
                    val yrs = y - Calendar.getInstance().apply { timeInMillis = it.createdAt }.get(Calendar.YEAR)
                    out += Item("🗓", ShareUtil.title(it).take(40), "$yrs year${if (yrs > 1) "s" else ""} ago today")
                }
        }
        add("pinned") {
            all.filter { it.pinned }.randomOrNull()?.let { out += Item("📍", ShareUtil.title(it).take(50), "pinned") }
        }
        add("checklist") {
            all.filter { it.type == MemoType.CHECK && it.deletedAt == 0L }.mapNotNull { m -> Checklist.items(m).count { !it.done }.takeIf { it > 0 }?.let { m to it } }
                .take(2).forEach { (m, n) -> out += Item("☑️", "${ShareUtil.title(m).take(30)}: $n left", "checklist") }
        }
        add("partner") {
            Partner.activity(c).take(3).forEach { o ->
                val verb = when (o.optString("k")) { "done" -> "finished"; "updated" -> "updated"; else -> "added" }
                out += Item("💞", "${o.optString("who")} $verb: ${o.optString("t")}", tf.format(Date(o.optLong("at"))), if (o.optString("k") == "done") GOOD else INFO, open(MainActivity::class.java))
            }
            val me = Partner.personId(c)
            val mineToDo = all.filter { it.assignee == me && !it.done && !Partner.mine(c, it) }
            if (mineToDo.isNotEmpty()) out += Item("👉", "${mineToDo.size} task${if (mineToDo.size > 1) "s" else ""} from ${Partner.name(c, mineToDo[0].owner).replaceFirstChar { it.uppercase() }}",
                ShareUtil.title(mineToDo[0]).take(40), WARN, open(TodayActivity::class.java))
        }
        add("notif") { TapeNotes.items(c).forEach { out += it } }
        add("custom") {
            (p(c).getString("tape_custom", "") ?: "").lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { out += Item("💬", it.take(90), "") }
        }
        // most important first
        return out.sortedBy { when (it.level) { BAD -> 0; WARN -> 1; else -> 2 } }
    }

    private fun timeToday(hhmm: String, start: Long): Long {
        val parts = hhmm.trim().split(":")
        val h = parts.getOrNull(0)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
        val m = parts.getOrNull(1)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
        return start + (h * 60 + m) * 60_000L
    }

    fun countdowns(c: Context): List<Pair<String, Long>> = try {
        val a = JSONArray(p(c).getString("tape_countdowns", "[]"))
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { it.optString("n") to it.optLong("d") } }.filter { it.second > 0 }
    } catch (e: Exception) { emptyList() }

    fun setCountdowns(c: Context, list: List<Pair<String, Long>>) {
        val a = JSONArray(); list.forEach { a.put(JSONObject().put("n", it.first).put("d", it.second)) }
        p(c).edit().putString("tape_countdowns", a.toString()).apply()
    }

    // ---------------- online data (cached, device only) ----------------

    private fun cacheFile(c: Context) = File(c.filesDir, "tape_cache.json")
    fun cache(c: Context): JSONObject = try { JSONObject(cacheFile(c).readText()) } catch (e: Exception) { JSONObject() }

    fun saveLocation(c: Context) {
        try { LocationHelper.fetch(c) { l -> p(c).edit().putFloat("device_tape_lat", l.latitude.toFloat()).putFloat("device_tape_lng", l.longitude.toFloat()).apply() } } catch (_: Exception) {}
    }

    fun schedule(c: Context) {
        val wm = WorkManager.getInstance(c)
        if (!on(c)) { wm.cancelUniqueWork("tape"); return }
        wm.enqueueUniquePeriodicWork("tape", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<TapeWorker>(1, TimeUnit.HOURS).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
    }

    /** Refresh when the app opens and the data is older than 30 min. */
    fun refreshSoon(c: Context, force: Boolean = false) {
        if (!on(c)) return
        if (!force && System.currentTimeMillis() - cache(c).optLong("at") < 30 * 60_000L) return
        WorkManager.getInstance(c).enqueueUniqueWork("tape_now", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<TapeWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
    }

    private fun get(u: String): String {
        val con = URL(u).openConnection() as HttpURLConnection
        con.connectTimeout = 12_000; con.readTimeout = 15_000
        con.setRequestProperty("User-Agent", "MemoRec/5 (Android)")
        con.setRequestProperty("Accept", "application/json, application/xml, text/xml, */*")
        return try { con.inputStream.bufferedReader().use { it.readText() } } finally { con.disconnect() }
    }

    fun fetch(c: Context) {
        val old = cache(c)
        val out = JSONObject(old.toString())
        val lat = p(c).getFloat("device_tape_lat", 3.139f).toDouble()
        val lng = p(c).getFloat("device_tape_lng", 101.687f).toDouble()
        fun step(k: String, f: () -> Unit) { if (src(c, k)) try { f() } catch (e: Exception) { CrashLog.report(c, "tape fetch $k", e) } }

        step("weather") {
            val j = JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lng&current=temperature_2m,weather_code&hourly=precipitation_probability&forecast_days=1&timezone=auto"))
            val cur = j.getJSONObject("current")
            val code = cur.optInt("weather_code")
            val (emoji, desc) = weather(code)
            val hours = j.getJSONObject("hourly")
            val times = hours.getJSONArray("time"); val prob = hours.getJSONArray("precipitation_probability")
            val nowH = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            var rain = "no rain expected today"
            for (i in 0 until times.length()) {
                val h = times.getString(i).substringAfter("T").substringBefore(":").toIntOrNull() ?: continue
                if (h >= nowH && prob.optInt(i) >= 60) { rain = "rain likely at " + (if (h == 0) "12 AM" else if (h < 12) "$h AM" else if (h == 12) "12 PM" else "${h - 12} PM"); break }
            }
            val w = JSONObject().put("temp", Math.round(cur.optDouble("temperature_2m"))).put("emoji", emoji).put("desc", desc).put("rain", rain)
            try {
                val aq = JSONObject(get("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lng&current=us_aqi"))
                w.put("aqi", aq.getJSONObject("current").optInt("us_aqi"))
            } catch (_: Exception) {}
            out.put("weather", w)
        }
        step("prayer") {
            val zone = p(c).getString("tape_zone", "SGR01")?.trim()?.uppercase()?.ifBlank { "SGR01" } ?: "SGR01"
            val pr = JSONObject().put("day", Tasks.dayStart(System.currentTimeMillis()))
            try {
                val j = JSONObject(get("https://www.e-solat.gov.my/index.php?r=esolatApi/takwimsolat&period=today&zone=$zone"))
                val t = j.getJSONArray("prayerTime").getJSONObject(0)
                for (k in listOf("fajr", "dhuhr", "asr", "maghrib", "isha")) pr.put(k, t.optString(k).take(5))
            } catch (e: Exception) {
                // backup source, worked out from the phone's location with JAKIM's method
                val j = JSONObject(get("https://api.aladhan.com/v1/timings?latitude=$lat&longitude=$lng&method=17")).getJSONObject("data").getJSONObject("timings")
                mapOf("fajr" to "Fajr", "dhuhr" to "Dhuhr", "asr" to "Asr", "maghrib" to "Maghrib", "isha" to "Isha").forEach { (k, v) -> pr.put(k, j.optString(v).take(5)) }
            }
            out.put("prayer", pr)
        }
        step("news") {
            val feeds = (p(c).getString("tape_news", DEFAULT_NEWS) ?: DEFAULT_NEWS).lines().map { it.trim() }.filter { it.startsWith("http") }
            val arr = JSONArray()
            for (f in feeds.take(4)) {
                try { rss(get(f)).take(if (feeds.size > 1) 3 else 6).forEach { arr.put(it) } } catch (e: Exception) { CrashLog.report(c, "tape rss $f", e) }
            }
            if (arr.length() > 0) out.put("news", arr)
        }
        step("petrol") {
            val j = JSONArray(get("https://api.data.gov.my/data-catalogue?id=fuelprice&sort=-date&limit=6"))
            for (i in 0 until j.length()) {
                val o = j.getJSONObject(i)
                if (o.optString("series_type") == "level" || !o.has("series_type")) {
                    out.put("petrol", JSONObject().put("ron95", fmt2(o.optDouble("ron95"))).put("ron97", fmt2(o.optDouble("ron97")))
                        .put("diesel", fmt2(o.optDouble("diesel"))).put("date", o.optString("date"))); break
                }
            }
        }
        step("currency") {
            val base = p(c).getString("tape_fx", "USD")?.trim()?.uppercase()?.ifBlank { "USD" } ?: "USD"
            val j = JSONObject(get("https://open.er-api.com/v6/latest/$base"))
            out.put("fx", JSONObject().put("base", base).put("rate", j.getJSONObject("rates").optDouble("MYR")))
        }
        step("crypto") {
            val ids = (p(c).getString("tape_crypto", "bitcoin") ?: "bitcoin").split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.take(4)
            if (ids.isNotEmpty()) {
                val j = JSONObject(get("https://api.coingecko.com/api/v3/simple/price?ids=${ids.joinToString(",")}&vs_currencies=myr&include_24hr_change=true"))
                val arr = JSONArray()
                for (id in ids) j.optJSONObject(id)?.let { arr.put(JSONObject().put("n", id.replaceFirstChar { it.uppercase() }).put("p", it.optDouble("myr")).put("ch", it.optDouble("myr_24h_change", 0.0))) }
                out.put("crypto", arr)
            }
        }
        out.put("at", System.currentTimeMillis())
        cacheFile(c).writeText(out.toString())
    }

    const val DEFAULT_NEWS = "https://news.google.com/rss?hl=ms&gl=MY&ceid=MY:ms"

    private fun fmt2(d: Double) = if (d.isNaN()) "-" else String.format(Locale.US, "%.2f", d)

    private fun rss(xml: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val pp = Xml.newPullParser()
        pp.setInput(xml.reader())
        var inItem = false; var title = ""; var link = ""; var src = ""; var tag = ""
        while (pp.next() != XmlPullParser.END_DOCUMENT) {
            when (pp.eventType) {
                XmlPullParser.START_TAG -> {
                    tag = pp.name ?: ""
                    if (tag == "item" || tag == "entry") { inItem = true; title = ""; link = ""; src = "" }
                    if (inItem && tag == "link" && pp.getAttributeValue(null, "href") != null) link = pp.getAttributeValue(null, "href")
                }
                XmlPullParser.TEXT -> if (inItem) when (tag) {
                    "title" -> title += pp.text
                    "link" -> link += pp.text.trim()
                    "source" -> src += pp.text
                }
                XmlPullParser.END_TAG -> {
                    if ((pp.name == "item" || pp.name == "entry") && inItem) {
                        inItem = false
                        var t = title.trim()
                        // Google News puts " - Source" at the end
                        if (src.isBlank() && t.contains(" - ")) { src = t.substringAfterLast(" - "); t = t.substringBeforeLast(" - ") }
                        if (t.isNotBlank()) out += JSONObject().put("t", t).put("u", link).put("s", src.trim())
                    }
                    tag = ""
                }
            }
        }
        return out
    }

    private fun weather(code: Int): Pair<String, String> = when (code) {
        0 -> "☀️" to "clear"
        1, 2 -> "🌤" to "partly cloudy"
        3 -> "☁️" to "cloudy"
        45, 48 -> "🌫" to "foggy"
        in 51..57 -> "🌦" to "drizzle"
        in 61..67, in 80..82 -> "🌧" to "rain"
        in 95..99 -> "⛈" to "thunderstorm"
        else -> "🌤" to ""
    }

    // ---------------- the view ----------------

    class Strip(val a: Activity) : FrameLayout(a) {
        private var list: List<Item> = emptyList()
        private var idx = 0
        private val handler = android.os.Handler(android.os.Looper.getMainLooper())
        private var ticker: Runnable? = null
        private var scroller: HorizontalScrollView? = null
        private var paused = false
        private fun dp(v: Int) = Ui.dp(a, v)
        private fun c(attr: Int) = a.themeColor(attr)
        private fun col(level: Int) = when (level) { BAD -> c(R.attr.mrBad); WARN -> c(R.attr.mrWarn); GOOD -> c(R.attr.mrGood); else -> c(R.attr.mrText2) }

        fun show(items: List<Item>) {
            list = items
            stop()
            removeAllViews()
            visibility = if (items.isEmpty()) GONE else VISIBLE
            if (items.isEmpty()) return
            when (style(a)) {
                "chips" -> marquee(true)
                "minimal" -> marquee(false)
                "story" -> story()
                else -> flip()
            }
        }

        private fun box(): GradientDrawable = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat(); setColor(c(R.attr.mrSurface)); setStroke(dp(1), c(R.attr.mrStroke))
        }

        private fun marquee(chips: Boolean) {
            val hs = object : HorizontalScrollView(a) {
                override fun onTouchEvent(ev: android.view.MotionEvent): Boolean {
                    paused = ev.actionMasked == android.view.MotionEvent.ACTION_DOWN || ev.actionMasked == android.view.MotionEvent.ACTION_MOVE
                    return super.onTouchEvent(ev)
                }
            }
            hs.isHorizontalScrollBarEnabled = false
            hs.isHorizontalFadingEdgeEnabled = true
            hs.setFadingEdgeLength(dp(28))
            val row = LinearLayout(a)
            row.gravity = Gravity.CENTER_VERTICAL
            hs.addView(row)
            val loop = list + list // twice, so it can loop without a jump
            for ((i, it) in loop.withIndex()) {
                val t = TextView(a)
                t.text = if (chips) "${it.emoji} ${it.text}" else "${it.text}"
                t.textSize = 12.5f
                t.maxLines = 1
                if (chips) {
                    val cc = col(it.level)
                    t.setTextColor(if (it.level == INFO) c(R.attr.mrText) else cc)
                    t.background = GradientDrawable().apply {
                        cornerRadius = dp(14).toFloat()
                        setColor(ColorUtils.setAlphaComponent(if (it.level == INFO) c(R.attr.mrText2) else cc, 36))
                        setStroke(dp(1), ColorUtils.setAlphaComponent(if (it.level == INFO) c(R.attr.mrText2) else cc, 110))
                    }
                    t.setPadding(dp(10), dp(5), dp(10), dp(5))
                    row.addView(t, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
                } else {
                    t.setTextColor(if (it.level == INFO) c(R.attr.mrText) else col(it.level))
                    row.addView(t)
                    row.addView(TextView(a).apply { text = "  •  "; setTextColor(c(R.attr.mrAccent)); textSize = 12.5f })
                }
                it.tap?.let { f -> t.setOnClickListener { _ -> f(a) } }
                if (i == 0 && !chips) t.setPadding(dp(4), 0, 0, 0)
            }
            if (!chips) {
                val wrap = LinearLayout(a)
                wrap.orientation = LinearLayout.VERTICAL
                wrap.addView(View2(a, c(R.attr.mrAccent)), LinearLayout.LayoutParams(-1, dp(1)))
                wrap.addView(hs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(6) })
                wrap.addView(View2(a, c(R.attr.mrAccent)), LinearLayout.LayoutParams(-1, dp(1)))
                addView(wrap, LayoutParams(-1, -2))
            } else addView(hs, LayoutParams(-1, -2))
            scroller = hs
            val step = when (speed(a)) { 1 -> 1; 3 -> 3; else -> 2 }
            ticker = object : Runnable {
                override fun run() {
                    if (!paused) {
                        val half = row.width / 2
                        if (half > 0) { if (hs.scrollX >= half) hs.scrollTo(hs.scrollX - half, 0) else hs.scrollBy(step, 0) }
                    }
                    handler.postDelayed(this, 16)
                }
            }
            start()
        }

        /** A thin coloured line. */
        private class View2(c: Context, color: Int) : android.view.View(c) { init { setBackgroundColor(ColorUtils.setAlphaComponent(color, 110)) } }

        private fun flip() {
            val bar = LinearLayout(a)
            bar.gravity = Gravity.CENTER_VERTICAL
            bar.background = box()
            bar.setPadding(dp(10), 0, dp(10), 0)
            val holder = FrameLayout(a)
            val count = TextView(a).apply { textSize = 11f; setTextColor(c(R.attr.mrText2)) }
            bar.addView(TextView(a).apply { text = "⚡"; textSize = 13f }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            bar.addView(holder, LinearLayout.LayoutParams(0, dp(34), 1f))
            bar.addView(count)
            addView(bar, LayoutParams(-1, dp(36)))
            fun render(animate: Boolean) {
                val it = list[idx % list.size]
                val t = TextView(a)
                t.text = "${it.emoji}  ${it.text}" + (if (it.sub.isNotBlank()) "  ·  ${it.sub}" else "")
                t.textSize = 13f
                t.maxLines = 1; t.ellipsize = TextUtils.TruncateAt.END
                t.gravity = Gravity.CENTER_VERTICAL
                t.setTextColor(if (it.level == INFO) c(R.attr.mrText) else col(it.level))
                val old = if (holder.childCount > 0) holder.getChildAt(0) else null
                holder.addView(t, LayoutParams(-1, -1))
                bar.setOnClickListener { _ -> it.tap?.invoke(a) }
                count.text = "${idx % list.size + 1}/${list.size}"
                if (animate && old != null) {
                    t.translationY = dp(24).toFloat(); t.alpha = 0f
                    t.animate().translationY(0f).alpha(1f).setDuration(320).start()
                    old.animate().translationY(-dp(24).toFloat()).alpha(0f).setDuration(320).withEndAction { holder.removeView(old) }.start()
                } else old?.let { o -> holder.removeView(o) }
            }
            render(false)
            val delay = when (speed(a)) { 1 -> 5000L; 3 -> 2600L; else -> 3600L }
            ticker = object : Runnable { override fun run() { if (!paused && list.size > 1) { idx++; render(true) }; handler.postDelayed(this, delay) } }
            start()
        }

        private fun story() {
            val col = LinearLayout(a)
            col.orientation = LinearLayout.VERTICAL
            val bars = LinearLayout(a)
            val n = minOf(list.size, 12)
            val fills = (0 until n).map {
                val track = FrameLayout(a)
                track.background = GradientDrawable().apply { cornerRadius = dp(2).toFloat(); setColor(ColorUtils.setAlphaComponent(c(R.attr.mrText2), 60)) }
                val f = android.view.View(a)
                f.background = GradientDrawable().apply { cornerRadius = dp(2).toFloat(); setColor(c(R.attr.mrAccent)) }
                f.pivotX = 0f; f.scaleX = 0f
                track.addView(f, LayoutParams(-1, -1))
                bars.addView(track, LinearLayout.LayoutParams(0, dp(3), 1f).apply { if (it < n - 1) marginEnd = dp(4) })
                f
            }
            col.addView(bars, LinearLayout.LayoutParams(-1, -2))
            val card = LinearLayout(a)
            card.gravity = Gravity.CENTER_VERTICAL
            card.background = box()
            card.setPadding(dp(10), dp(8), dp(10), dp(8))
            val icon = TextView(a).apply { textSize = 15f; gravity = Gravity.CENTER }
            val texts = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            val title = TextView(a).apply { textSize = 13f; setTypeface(Typeface.DEFAULT, Typeface.BOLD); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            val sub = TextView(a).apply { textSize = 11.5f; setTextColor(c(R.attr.mrText2)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            texts.addView(title); texts.addView(sub)
            card.addView(icon, LinearLayout.LayoutParams(dp(30), dp(30)))
            card.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
            col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            addView(col, LayoutParams(-1, -2))
            val delay = when (speed(a)) { 1 -> 5500L; 3 -> 3000L; else -> 4000L }
            fun render() {
                val k = idx % n
                val it = list[k]
                fills.forEachIndexed { i, f -> f.animate().cancel(); f.scaleX = if (i < k) 1f else 0f }
                fills[k].animate().scaleX(1f).setDuration(delay).setInterpolator(android.view.animation.LinearInterpolator()).start()
                icon.text = it.emoji
                icon.background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(ColorUtils.setAlphaComponent(if (it.level == INFO) c(R.attr.mrAccent) else col(it.level), 50)) }
                title.text = it.text
                title.setTextColor(if (it.level == INFO) c(R.attr.mrText) else col(it.level))
                sub.text = it.sub
                sub.visibility = if (it.sub.isBlank()) GONE else VISIBLE
            }
            card.setOnClickListener { _ -> idx++; render(); restart(delay) { idx++; render() } }
            card.setOnLongClickListener { _ -> list[idx % n].tap?.invoke(a); true }
            render()
            restart(delay) { idx++; render() }
        }

        private fun restart(delay: Long, f: () -> Unit) {
            stop()
            ticker = object : Runnable { override fun run() { f(); handler.postDelayed(this, delay) } }
            handler.postDelayed(ticker!!, delay)
        }

        private fun start() { ticker?.let { handler.removeCallbacks(it); handler.post(it) } }
        fun stop() { ticker?.let { handler.removeCallbacks(it) } }

        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); stop() }
        override fun onAttachedToWindow() { super.onAttachedToWindow(); if (ticker != null) start() }
    }
}

class TapeWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result = try { Tape.fetch(applicationContext); Result.success() } catch (e: Exception) { CrashLog.report(applicationContext, "tape", e); Result.retry() }
}

/** Notifications from the apps the user picked, kept on this phone only. */
object TapeNotes {
    private fun file(c: Context) = File(c.filesDir, "tape_notes.json")
    fun apps(c: Context): Set<String> = Tape.p(c).getStringSet("tape_notif_apps", emptySet()) ?: emptySet()

    fun capture(c: Context, sbn: StatusBarNotification) {
        if (!Tape.on(c) || !Tape.src(c, "notif") || sbn.packageName !in apps(c)) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim() ?: ""
        if (title.isBlank() && text.isBlank()) return
        val kw = (Tape.p(c).getString("tape_notif_kw", "") ?: "").split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (kw.isNotEmpty() && kw.none { "$title $text".lowercase().contains(it) }) return
        val label = try { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(sbn.packageName, 0)).toString() } catch (e: Exception) { sbn.packageName }
        val arr = try { JSONArray(file(c).readText()) } catch (e: Exception) { JSONArray() }
        val keep = JSONArray()
        keep.put(JSONObject().put("pkg", sbn.packageName).put("app", label).put("t", title).put("x", text.take(160)).put("at", System.currentTimeMillis()))
        for (i in 0 until minOf(arr.length(), 29)) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("pkg") == sbn.packageName && o.optString("t") == title && o.optString("x") == text.take(160)) continue
            keep.put(o)
        }
        file(c).writeText(keep.toString())
    }

    fun items(c: Context): List<Tape.Item> {
        val hours = Tape.p(c).getInt("tape_notif_hours", 3)
        val hide = Tape.p(c).getBoolean("tape_notif_hide", false)
        val since = System.currentTimeMillis() - hours * 3_600_000L
        val arr = try { JSONArray(file(c).readText()) } catch (e: Exception) { return emptyList() }
        val out = mutableListOf<Tape.Item>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optLong("at") < since) continue
            val pkg = o.optString("pkg")
            val txt = if (hide) "${o.optString("app")} · ${o.optString("t")}" else "${o.optString("app")} · ${o.optString("t")}: ${o.optString("x")}"
            out += Tape.Item("🔔", txt.take(100), SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date(o.optLong("at"))), Tape.INFO) { a ->
                a.packageManager.getLaunchIntentForPackage(pkg)?.let { a.startActivity(it) }
            }
            if (out.size >= 4) break
        }
        return out
    }
}

/** Settings → News tape. */
class TapeSettingsActivity : ThemedActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sv = ScrollView(this)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        val pd = Ui.dp(this, 18)
        root.setPadding(pd, Ui.dp(this, 28), pd, pd)
        sv.addView(root)
        sv.fitsSystemWindows = true
        setContentView(sv)
        val p = Tape.p(this)
        fun changed() { Tape.refreshSoon(this, force = true) }

        Ui.text(root, "News tape", 24f, bold = true)
        Ui.hint(root, "The scrolling strip under \"Good morning\" on Home.")
        val top = Ui.card(root)
        Ui.switch(top, "Show the tape", Tape.on(this)) { Prefs.setBool(this, "tape_on", it); Tape.schedule(this) }

        Ui.heading(root, "Style")
        val st = Ui.card(root)
        val styleBtns = mutableListOf<com.google.android.material.button.MaterialButton>()
        for ((k, label) in Tape.STYLES) {
            styleBtns += Ui.button(st, (if (Tape.style(this) == k) "✓ " else "") + label, outlined = Tape.style(this) != k) {
                Prefs.setString(this, "tape_style", k); recreate()
            }
        }
        Ui.text(st, "Speed", 14f, bold = true)
        val speeds = listOf(1 to "Slow", 2 to "Normal", 3 to "Fast")
        for ((v, label) in speeds) Ui.button(st, (if (Tape.speed(this) == v) "✓ " else "") + label, outlined = Tape.speed(this) != v) {
            p.edit().putInt("tape_speed", v).apply(); recreate()
        }

        Ui.heading(root, "What to show")
        val src = Ui.card(root)
        for ((k, label, _) in Tape.SOURCES) Ui.switch(src, label, Tape.src(this, k)) { p.edit().putBoolean("tape_src_$k", it).apply(); changed() }

        Ui.heading(root, "Countdowns")
        val cd = Ui.card(root)
        Ui.hint(cd, "Road tax, insurance, licence, anything with a date. Shows from 120 days before.")
        val list = Tape.countdowns(this).toMutableList()
        val df = SimpleDateFormat("d MMM yyyy", Locale.ENGLISH)
        for (item in list) Ui.button(cd, "⏳ ${item.first} · ${df.format(Date(item.second))}  ✕", outlined = true) {
            Tape.setCountdowns(this, list - item); recreate()
        }
        Ui.button(cd, "Add countdown") {
            val f = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pd, Ui.dp(this@TapeSettingsActivity, 8), pd, 0) }
            val name = Ui.field(f, "Name, e.g. Roadtax", "") {}
            MaterialAlertDialogBuilder(this).setTitle("New countdown").setView(f)
                .setPositiveButton("Pick date") { _, _ ->
                    val n = name.text.toString().trim().ifBlank { "Countdown" }
                    val cal = Calendar.getInstance()
                    DatePickerDialog(this, { _, y, m, d ->
                        val t = Calendar.getInstance().apply { set(y, m, d, 9, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
                        Tape.setCountdowns(this, list + (n to t)); recreate()
                    }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
                }.setNegativeButton("Cancel", null).show()
        }

        Ui.heading(root, "Notifications")
        val nt = Ui.card(root)
        val apps = TapeNotes.apps(this)
        Ui.hint(nt, if (apps.isEmpty()) "No apps chosen yet." else "From: " + apps.joinToString(", ") { pkg -> try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { pkg } })
        if (!PayReader.enabled(this)) Ui.hint(nt, "⚠️ Memo Rec needs notification access. Turn it on in the next screen.")
        Ui.button(nt, "Choose apps", outlined = true) { pickApps() }
        Ui.field(nt, "Only with these words (comma separated, optional)", p.getString("tape_notif_kw", "") ?: "") { p.edit().putString("tape_notif_kw", it).apply() }
        Ui.switch(nt, "Hide message text (show app and sender only)", p.getBoolean("tape_notif_hide", false)) { p.edit().putBoolean("tape_notif_hide", it).apply() }
        Ui.field(nt, "Keep for how many hours", p.getInt("tape_notif_hours", 3).toString(), number = true) {
            it.toIntOrNull()?.let { h -> p.edit().putInt("tape_notif_hours", h.coerceIn(1, 48)).apply() }
        }
        Ui.hint(nt, "Stays on this phone only. Not synced, not sent to the AI.")

        Ui.heading(root, "Online data")
        val on = Ui.card(root)
        Ui.hint(on, "Prayer zone (JAKIM code, e.g. SGR01 Gombak/Petaling, WLY01 KL, JHR02 Johor Bahru)")
        Ui.field(on, "SGR01", p.getString("tape_zone", "SGR01") ?: "SGR01") { p.edit().putString("tape_zone", it.uppercase()).apply(); changed() }
        Ui.hint(on, "News feeds (RSS links, one per line)")
        Ui.field(on, Tape.DEFAULT_NEWS, p.getString("tape_news", Tape.DEFAULT_NEWS) ?: "") { p.edit().putString("tape_news", it).apply(); changed() }.apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_VARIATION_URI
            maxLines = 5
        }
        Ui.hint(on, "Currency to show against RM")
        Ui.field(on, "USD", p.getString("tape_fx", "USD") ?: "USD") { p.edit().putString("tape_fx", it.uppercase()).apply(); changed() }
        Ui.hint(on, "Crypto (CoinGecko names, comma separated)")
        Ui.field(on, "bitcoin, ethereum", p.getString("tape_crypto", "bitcoin") ?: "bitcoin") { p.edit().putString("tape_crypto", it).apply(); changed() }
        Ui.hint(on, "Weather uses your phone's location (Kuala Lumpur if location is off). Data refreshes every hour.")
        Ui.button(on, "Refresh now", outlined = true) {
            Toast.makeText(this, "Refreshing…", Toast.LENGTH_SHORT).show()
            Tape.saveLocation(this)
            Thread { val msg = try { Tape.fetch(this); "Updated" } catch (e: Exception) { "Couldn't refresh: ${e.message}" }
                runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() } }.start()
        }

        Ui.heading(root, "Your own messages")
        val cu = Ui.card(root)
        Ui.field(cu, "One message per line, e.g. Jangan lupa minum air", p.getString("tape_custom", "") ?: "") { p.edit().putString("tape_custom", it).apply() }.apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 6
        }
    }

    private fun pickApps() {
        if (!PayReader.enabled(this)) {
            try { startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) } catch (_: Exception) {}
            Toast.makeText(this, "Turn on Memo Rec, then come back", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "Loading apps…", Toast.LENGTH_SHORT).show()
        Thread {
            val pm = packageManager
            val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = pm.queryIntentActivities(launch, 0).map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .distinctBy { it.first }.filter { it.first != packageName }.sortedBy { it.second.lowercase() }
            runOnUiThread {
                val chosen = TapeNotes.apps(this).toMutableSet()
                MaterialAlertDialogBuilder(this).setTitle("Show notifications from")
                    .setMultiChoiceItems(apps.map { it.second }.toTypedArray(), apps.map { it.first in chosen }.toBooleanArray()) { _, i, on ->
                        if (on) chosen += apps[i].first else chosen -= apps[i].first
                    }
                    .setPositiveButton("Save") { _, _ -> Tape.p(this).edit().putStringSet("tape_notif_apps", chosen.toSet()).apply(); recreate() }
                    .setNegativeButton("Cancel", null).show()
            }
        }.start()
    }
}
