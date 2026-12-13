package com.memorec.app

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Sharing with a partner through the same sync folder.
 * Phones of the same person share everything. Between two people only memos, voice, photos,
 * tasks and checklists are shared (not "Only me" ones), plus Tabung bersama goals.
 * Each person's money can be looked at by the other, but never mixed.
 */
object Partner {
    const val DEFAULT = "p_default"
    private fun p(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun personId(c: Context): String = p(c).getString("sync_person_id", DEFAULT) ?: DEFAULT
    fun myName(c: Context): String = clean(p(c).getString("sync_person_name", "") ?: "")

    /** "null" / "Null" is not a name. */
    private fun clean(n: String) = n.trim().let { if (it.equals("null", true)) "" else it }
    fun setName(c: Context, n: String) = p(c).edit().putString("sync_person_name", n.trim()).apply()

    /** This phone belongs to someone new (the partner). */
    fun becomeNewPerson(c: Context, name: String) {
        p(c).edit().putString("sync_person_id", "p_" + UUID.randomUUID().toString().replace("-", "").take(12))
            .putString("sync_person_name", name.trim()).putString("sync_state_hash", "").apply()
        // memos already on this phone become theirs
        try { MemoDb(c).writableDatabase.execSQL("UPDATE memos SET owner=''") } catch (_: Exception) {}
    }

    fun becomePerson(c: Context, id: String, name: String) {
        p(c).edit().putString("sync_person_id", id).putString("sync_person_name", name.trim()).putString("sync_state_hash", "").apply()
    }

    /** Everyone seen in the sync folder: id -> name. */
    fun people(c: Context): Map<String, String> = try {
        val o = JSONObject(p(c).getString("sync_people", "{}") ?: "{}")
        o.keys().asSequence().associateWith { if (o.isNull(it)) "" else clean(o.optString(it)) }
    } catch (e: Exception) { emptyMap() }

    fun partners(c: Context): Map<String, String> = people(c).filterKeys { it != personId(c) }
    fun hasPartner(c: Context) = partners(c).isNotEmpty()

    fun learn(c: Context, list: List<Pair<String, String>>) {
        val m = people(c).toMutableMap()
        m[personId(c)] = myName(c)
        for ((id, n) in list) if (id.isNotBlank()) m[id] = clean(n).ifBlank { clean(m[id] ?: "") }
        val o = JSONObject(); m.forEach { (k, v) -> o.put(k, v) }
        p(c).edit().putString("sync_people", o.toString()).apply()
    }

    /** "you", or the partner's name. */
    fun name(c: Context, id: String): String = when {
        id.isBlank() || id == personId(c) -> "you"
        else -> people(c)[id]?.ifBlank { null } ?: "Partner"
    }

    fun mine(c: Context, m: Memo) = m.owner.isBlank() || m.owner == personId(c)

    // ---------------- Tabung bersama ----------------

    fun mergeContrib(a: String, b: String): String {
        val x = try { JSONObject(a.ifBlank { "{}" }) } catch (e: Exception) { JSONObject() }
        val y = try { JSONObject(b.ifBlank { "{}" }) } catch (e: Exception) { JSONObject() }
        val out = JSONObject()
        for (k in (x.keys().asSequence() + y.keys().asSequence()).toSortedSet()) {
            val ox = x.optJSONObject(k); val oy = y.optJSONObject(k)
            out.put(k, when { ox == null -> oy; oy == null -> ox; oy.optLong("t") > ox.optLong("t") -> oy; else -> ox })
        }
        return if (out.length() == 0) "" else out.toString()
    }

    /** Person keys start with "p_"; "pause_<id>" and "nudge_<id>" are set by the other person. */
    private fun isPerson(k: String) = k.startsWith("p_")
    fun contribObj(s: String): JSONObject = try { JSONObject(s.ifBlank { "{}" }) } catch (e: Exception) { JSONObject() }

    fun contribTotal(s: String): Double { val o = contribObj(s); return o.keys().asSequence().filter { isPerson(it) }.sumOf { o.optJSONObject(it)?.optDouble("a", 0.0) ?: 0.0 } }

    /** Each person's part: name -> amount. */
    fun contribParts(c: Context, g: Goal): List<Pair<String, Double>> {
        val o = contribObj(g.contrib)
        return o.keys().asSequence().filter { isPerson(it) }.map { name(c, it).replaceFirstChar { ch -> ch.uppercase() } to (o.optJSONObject(it)?.optDouble("a", 0.0) ?: 0.0) }.toList()
    }

    /** The two people of a shared goal: me first, then partner (even if they haven't saved yet). */
    fun goalPeople(c: Context, g: Goal): List<String> {
        val ids = (listOf(personId(c)) + contribObj(g.contrib).keys().asSequence().filter { isPerson(it) } + partners(c).keys).distinct()
        return ids.take(2)
    }

    private fun mutate(c: Context, g: Goal, key: String, f: (JSONObject) -> Unit): Goal {
        val o = contribObj(g.contrib)
        val x = o.optJSONObject(key) ?: JSONObject()
        f(x)
        x.put("t", System.currentTimeMillis())
        o.put(key, x)
        val s = o.toString()
        return g.copy(contrib = s, saved = contribTotal(s))
    }

    /** Add (or take out) money. For a shared goal only my part changes. */
    fun addToGoal(c: Context, g: Goal, amount: Double): Goal {
        if (!g.shared) return g.copy(saved = (g.saved + amount).coerceAtLeast(0.0))
        return mutate(c, g, personId(c)) { x ->
            x.put("a", (x.optDouble("a", 0.0) + amount).coerceAtLeast(0.0))
            val log = x.optJSONArray("log") ?: JSONArray()
            log.put(JSONObject().put("a", amount).put("at", System.currentTimeMillis()))
            val keep = JSONArray(); for (i in maxOf(0, log.length() - 30) until log.length()) keep.put(log.get(i))
            x.put("log", keep)
        }
    }

    /** My saving plan: amount every day / week / month, counted from now. */
    fun setPlan(c: Context, g: Goal, amount: Double, per: String): Goal = mutate(c, g, personId(c)) { x ->
        if (amount <= 0) x.remove("plan")
        else x.put("plan", JSONObject().put("amt", amount).put("per", per).put("start", System.currentTimeMillis()).put("base", x.optDouble("a", 0.0)))
    }

    /** Give someone a break: their plan doesn't count for these days. */
    fun pause(c: Context, g: Goal, who: String, days: Int): Goal = mutate(c, g, "pause_$who") { x ->
        x.put("from", System.currentTimeMillis()).put("until", System.currentTimeMillis() + days * 86_400_000L).put("by", personId(c))
    }

    /** Friendly reminder, shows on the other phone after sync. */
    fun nudge(c: Context, g: Goal, who: String): Goal = mutate(c, g, "nudge_$who") { x -> x.put("at", System.currentTimeMillis()).put("by", personId(c)) }

    data class PStatus(val id: String, val name: String, val saved: Double, val plan: String, val behind: Double,
                       val periodSaved: Double, val periodAmt: Double, val periodWord: String, val daysIn: Int, val pausedUntil: Long, val hasPlan: Boolean)

    private fun periodMs(per: String) = when (per) { "day" -> 86_400_000L; "month" -> 30L * 86_400_000L; else -> 7L * 86_400_000L }

    fun status(c: Context, g: Goal, id: String): PStatus {
        val o = contribObj(g.contrib)
        val x = o.optJSONObject(id) ?: JSONObject()
        val saved = x.optDouble("a", 0.0)
        val nm = name(c, id).replaceFirstChar { it.uppercase() }
        val pz = o.optJSONObject("pause_$id")
        val now = System.currentTimeMillis()
        val pausedUntil = pz?.optLong("until") ?: 0L
        val plan = x.optJSONObject("plan") ?: return PStatus(id, nm, saved, "", 0.0, 0.0, 0.0, "", 0, if (pausedUntil > now) pausedUntil else 0, false)
        val amt = plan.optDouble("amt"); val per = plan.optString("per", "week"); val start = plan.optLong("start")
        val len = periodMs(per)
        // time that counts = since the plan started, minus the break
        var elapsed = now - start
        if (pz != null) {
            val a = maxOf(start, pz.optLong("from")); val b = minOf(now, pz.optLong("until"))
            if (b > a) elapsed -= (b - a)
        }
        val periods = (elapsed / len).toInt() + 1 // the current period counts
        val due = amt * periods
        val put = saved - plan.optDouble("base", 0.0)
        val pStart = start + (periods - 1) * len
        val log = x.optJSONArray("log") ?: JSONArray()
        var inPeriod = 0.0
        for (i in 0 until log.length()) log.optJSONObject(i)?.let { if (it.optLong("at") >= pStart) inPeriod += it.optDouble("a") }
        // only call it "behind" for periods that are over (or the current one if nothing at all was put in)
        val dueEnded = amt * (periods - 1)
        val behind = maxOf(0.0, dueEnded - put)
        val word = when (per) { "day" -> "today"; "month" -> "this month"; else -> "this week" }
        val planTxt = ShareUtil.money(amt) + " / " + when (per) { "day" -> "day"; "month" -> "month"; else -> "week" }
        return PStatus(id, nm, saved, planTxt, behind, inPeriod, amt, word, ((now - pStart) / 86_400_000L).toInt(), if (pausedUntil > now) pausedUntil else 0, true)
            .let { if (due <= put) it.copy(behind = 0.0) else it }
    }

    /** Everyone's savings in one list, newest first: (name, amount, time). */
    fun goalLog(c: Context, g: Goal): List<Triple<String, Double, Long>> {
        val o = contribObj(g.contrib)
        val out = mutableListOf<Triple<String, Double, Long>>()
        for (k in o.keys().asSequence().filter { isPerson(it) }) {
            val log = o.optJSONObject(k)?.optJSONArray("log") ?: continue
            for (i in 0 until log.length()) log.optJSONObject(i)?.let { out += Triple(name(c, k).replaceFirstChar { ch -> ch.uppercase() }, it.optDouble("a"), it.optLong("at")) }
        }
        return out.sortedByDescending { it.third }
    }

    /** Turning a goal into Tabung bersama: what was saved so far counts as mine. */
    fun makeShared(c: Context, g: Goal, on: Boolean): Goal {
        if (on == g.shared) return g
        if (!on) return g.copy(shared = false)
        val s = if (g.contrib.isBlank() && g.saved > 0) JSONObject().put(personId(c), JSONObject().put("a", g.saved).put("t", System.currentTimeMillis())).toString() else g.contrib
        return g.copy(shared = true, contrib = s, saved = if (s.isBlank()) g.saved else contribTotal(s))
    }

    // ---------------- partner's money (read only) ----------------

    fun moneySummary(c: Context): JSONObject {
        val db = MemoDb(c)
        val m0 = Budget.monthStart()
        val month = db.all().filter { it.amount != null && it.type != MemoType.TRANSFER && it.shownAt >= m0 && it.shownAt <= System.currentTimeMillis() }
        val wallets = JSONArray()
        for (w in db.wallets()) wallets.put(JSONObject().put("n", w.name).put("e", w.emoji).put("b", db.balance(w)))
        val recent = JSONArray()
        db.all().filter { it.amount != null && it.type != MemoType.TRANSFER && !it.onlyMe }.sortedByDescending { it.shownAt }.take(40).forEach {
            recent.put(JSONObject().put("t", ShareUtil.title(it).take(60)).put("a", it.amount).put("f", it.flow).put("c", it.tag).put("w", it.wallet).put("at", it.shownAt))
        }
        return JSONObject().put("wallets", wallets).put("income", month.sumOf { it.income }).put("expense", month.sumOf { it.expense })
            .put("recent", recent).put("month", m0)
    }

    private fun moneyFile(c: Context, id: String) = File(c.filesDir, "partner_money_${id.filter { it.isLetterOrDigit() || it == '_' }}.json")

    /** Saves the partner's money and returns what's new since last time (for notifications). */
    fun saveMoney(c: Context, id: String, name: String, m: JSONObject): List<JSONObject> {
        val old = money(c, id)
        moneyFile(c, id).writeText(JSONObject(m.toString()).put("name", name).put("at", System.currentTimeMillis()).toString())
        if (old == null) return emptyList()
        fun key(o: JSONObject) = o.optLong("at").toString() + "|" + o.optDouble("a") + "|" + o.optString("t")
        val seen = mutableSetOf<String>()
        val oa = old.optJSONArray("recent") ?: JSONArray()
        for (i in 0 until oa.length()) oa.optJSONObject(i)?.let { seen += key(it) }
        val newest = (0 until oa.length()).mapNotNull { oa.optJSONObject(it)?.optLong("at") }.maxOrNull() ?: 0L
        val out = mutableListOf<JSONObject>()
        val na = m.optJSONArray("recent") ?: JSONArray()
        for (i in 0 until na.length()) {
            val o = na.optJSONObject(i) ?: continue
            if (key(o) in seen || o.optLong("at") < newest - 86_400_000L) continue
            val inc = o.optInt("f") > 0
            out += JSONObject().put("sp", id).put("who", name.ifBlank { "Partner" }).put("k", if (inc) "received" else "spent")
                .put("t", ShareUtil.money(o.optDouble("a")) + " · " + o.optString("t") + (o.optString("c").takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""))
                .put("at", System.currentTimeMillis())
        }
        return out
    }

    fun money(c: Context, id: String): JSONObject? = try { JSONObject(moneyFile(c, id).readText()) } catch (e: Exception) { null }

    /** What the partner did in a Tabung bersama: saved, took out, reminded me, gave me a break. */
    fun goalChanges(c: Context, before: String, after: String, sp: String, who: String, goal: String): List<JSONObject> {
        val a = contribObj(before); val b = contribObj(after)
        val out = mutableListOf<JSONObject>()
        val now = System.currentTimeMillis()
        val me = personId(c)
        val logA = a.optJSONObject(sp)?.optJSONArray("log") ?: JSONArray()
        val last = (0 until logA.length()).mapNotNull { logA.optJSONObject(it)?.optLong("at") }.maxOrNull() ?: 0L
        val logB = b.optJSONObject(sp)?.optJSONArray("log") ?: JSONArray()
        for (i in 0 until logB.length()) logB.optJSONObject(i)?.let {
            if (it.optLong("at") > last) out += JSONObject().put("sp", sp).put("who", who).put("k", if (it.optDouble("a") >= 0) "saved" else "took")
                .put("t", ShareUtil.money(kotlin.math.abs(it.optDouble("a"))) + " · " + goal).put("at", now)
        }
        val na = b.optJSONObject("nudge_$me"); val oa = a.optJSONObject("nudge_$me")
        if (na != null && na.optLong("t") > (oa?.optLong("t") ?: 0L)) out += JSONObject().put("sp", sp).put("who", who).put("k", "nudge").put("t", goal).put("at", now)
        val pb = b.optJSONObject("pause_$me"); val pa = a.optJSONObject("pause_$me")
        if (pb != null && pb.optLong("t") > (pa?.optLong("t") ?: 0L)) out += JSONObject().put("sp", sp).put("who", who).put("k", "break")
            .put("t", goal + " · until " + java.text.SimpleDateFormat("d MMM", java.util.Locale.ENGLISH).format(java.util.Date(pb.optLong("until")))).put("at", now)
        return out
    }

    /** One line for an activity entry. */
    fun describe(o: JSONObject): String {
        val who = o.optString("who").ifBlank { "Partner" }
        val t = o.optString("t")
        return when (o.optString("k")) {
            "added" -> "$who added: $t"
            "updated" -> "$who changed: $t"
            "done" -> "$who finished: $t"
            "deleted" -> "$who deleted: $t"
            "spent" -> "$who spent $t"
            "received" -> "$who received $t"
            "saved" -> "$who saved $t"
            "took" -> "$who took out $t"
            "created" -> "$who started shared savings: $t"
            "nudge" -> "$who reminds you to save: $t"
            "break" -> "$who gave you a break: $t"
            else -> "$who: $t"
        }
    }

    fun notifyOn(c: Context) = p(c).getBoolean("partner_notify", true)

    /** Pop-up on this phone for what the partner did. Skipped on the very first sync with them. */
    fun notifyChanges(c: Context, list: List<JSONObject>, partnersSeen: List<String>) {
        val pr = p(c)
        val firstTime = partnersSeen.filter { !pr.getBoolean("partner_seen_$it", false) }.toSet()
        partnersSeen.forEach { pr.edit().putBoolean("partner_seen_$it", true).apply() }
        if (!notifyOn(c)) return
        val show = list.filter { it.optString("sp") !in firstTime }
        if (show.isEmpty()) return
        try {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("partner", "From your partner", NotificationManager.IMPORTANCE_HIGH))
            val pi = PendingIntent.getActivity(c, 7101, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            for ((sp, items) in show.groupBy { it.optString("sp") }) {
                val who = items.first().optString("who").ifBlank { "Partner" }
                val lines = items.map { describe(it) }
                val b = NotificationCompat.Builder(c, "partner").setSmallIcon(R.drawable.ic_today).setContentIntent(pi).setAutoCancel(true)
                if (lines.size == 1) b.setContentTitle("💞 $who").setContentText(lines[0].removePrefix("$who ")).setStyle(NotificationCompat.BigTextStyle().bigText(lines[0]))
                else {
                    val st = NotificationCompat.InboxStyle().setBigContentTitle("💞 $who · ${lines.size} changes")
                    lines.take(7).forEach { st.addLine(it) }
                    if (lines.size > 7) st.setSummaryText("+${lines.size - 7} more")
                    b.setContentTitle("💞 $who · ${lines.size} changes").setContentText(lines.first()).setStyle(st)
                }
                NotificationManagerCompat.from(c).notify(7300 + (sp.hashCode() and 0xff), b.build())
            }
        } catch (_: SecurityException) {} catch (e: Exception) { CrashLog.report(c, "partner notify", e) }
    }

    // ---------------- activity + assigned tasks ----------------

    private fun actFile(c: Context) = File(c.filesDir, "partner_activity.json")

    fun addActivity(c: Context, list: List<JSONObject>) {
        val old = try { JSONArray(actFile(c).readText()) } catch (e: Exception) { JSONArray() }
        val out = JSONArray()
        list.takeLast(10).reversed().forEach { out.put(it) }
        for (i in 0 until old.length()) if (out.length() < 25) out.put(old.get(i))
        actFile(c).writeText(out.toString())
    }

    fun activity(c: Context, hours: Int = 24): List<JSONObject> {
        val since = System.currentTimeMillis() - hours * 3_600_000L
        val a = try { JSONArray(actFile(c).readText()) } catch (e: Exception) { return emptyList() }
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optLong("at") >= since }
    }

    fun notifyAssigned(c: Context, m: Memo) {
        try {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("partner", "From your partner", NotificationManager.IMPORTANCE_HIGH))
            val pi = PendingIntent.getActivity(c, 7100, Intent(c, TodayActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            val who = name(c, m.owner).replaceFirstChar { it.uppercase() }
            val n = NotificationCompat.Builder(c, "partner").setSmallIcon(R.drawable.ic_today)
                .setContentTitle("$who gave you a task").setContentText(ShareUtil.title(m))
                .setStyle(NotificationCompat.BigTextStyle().bigText(ShareUtil.title(m) + (if (m.dueAt > 0) "\n⏰ " + Reminders.format(m.dueAt) else "")))
                .setContentIntent(pi).setAutoCancel(true).build()
            NotificationManagerCompat.from(c).notify((7200 + m.id % 500).toInt(), n)
        } catch (_: SecurityException) {} catch (e: Exception) { CrashLog.report(c, "partner notify", e) }
    }

    // ---------------- UI bits ----------------

    /** Ask who uses this phone (after picking the sync folder). */
    fun askWho(a: Activity, done: () -> Unit = {}) {
        val known = partners(a) + (personId(a) to myName(a))
        val opts = mutableListOf<Pair<String, () -> Unit>>()
        opts += "Me — same person as my other phone" to { if (myName(a).isBlank()) askName(a, done) else done() }
        known.filter { it.key != personId(a) && it.value.isNotBlank() }.forEach { (id, n) ->
            opts += "I'm $n" to { becomePerson(a, id, n); done() }
        }
        opts += "Someone else — my partner (a new person)" to { askName(a, done, newPerson = true) }
        MaterialAlertDialogBuilder(a).setTitle("Who uses this phone?")
            .setItems(opts.map { it.first }.toTypedArray()) { _, i -> opts[i].second() }
            .setCancelable(false).show()
    }

    fun askName(a: Activity, done: () -> Unit = {}, newPerson: Boolean = false) {
        val box = android.widget.LinearLayout(a).apply { orientation = android.widget.LinearLayout.VERTICAL; val p = Ui.dp(a, 20); setPadding(p, Ui.dp(a, 8), p, 0) }
        val f = Ui.field(box, "Your name", if (newPerson) "" else myName(a)) {}
        MaterialAlertDialogBuilder(a).setTitle(if (newPerson) "Your name" else "Your name (shown to your partner)").setView(box)
            .setPositiveButton("Save") { _, _ ->
                val n = f.text.toString().trim().ifBlank { "Me" }
                if (newPerson) becomeNewPerson(a, n) else setName(a, n)
                Sync.now(a)
                done()
            }.setNegativeButton("Cancel") { _, _ -> done() }.show()
    }

    /** Partner's wallets and spending, read only. */
    fun showMoney(a: Activity) {
        val ps = partners(a)
        if (ps.isEmpty()) { android.widget.Toast.makeText(a, "No partner yet. Set up sync with your partner first.", android.widget.Toast.LENGTH_LONG).show(); return }
        val id = ps.keys.first()
        val m = money(a, id)
        val sv = android.widget.ScrollView(a)
        val root = android.widget.LinearLayout(a).apply { orientation = android.widget.LinearLayout.VERTICAL; val p = Ui.dp(a, 18); setPadding(p, Ui.dp(a, 8), p, p) }
        sv.addView(root)
        if (m == null) Ui.hint(root, "Nothing yet. It shows after ${ps[id]?.ifBlank { "your partner" }}'s phone syncs.")
        else {
            Ui.tiles(root,
                Ui.tile(a, "INCOME", ShareUtil.money(m.optDouble("income")), "this month", a.themeColor(R.attr.mrGood)),
                Ui.tile(a, "SPENT", ShareUtil.money(m.optDouble("expense")), "this month", a.themeColor(R.attr.mrBad)))
            val ws = m.optJSONArray("wallets") ?: JSONArray()
            if (ws.length() > 0) Ui.text(root, "Wallets", 15f, bold = true).setPadding(0, Ui.dp(a, 12), 0, 0)
            for (i in 0 until ws.length()) ws.optJSONObject(i)?.let { Ui.row(root, "${it.optString("e")} ${it.optString("n")}".trim(), ShareUtil.money(it.optDouble("b"))) }
            val rc = m.optJSONArray("recent") ?: JSONArray()
            if (rc.length() > 0) Ui.text(root, "Recent", 15f, bold = true).setPadding(0, Ui.dp(a, 12), 0, 0)
            val df = java.text.SimpleDateFormat("d MMM", java.util.Locale.ENGLISH)
            for (i in 0 until rc.length()) rc.optJSONObject(i)?.let {
                val inc = it.optInt("f") > 0
                Ui.row(root, df.format(java.util.Date(it.optLong("at"))) + " · " + it.optString("t") + (it.optString("c").takeIf { c -> c.isNotBlank() }?.let { c -> " · $c" } ?: ""),
                    (if (inc) "+" else "−") + ShareUtil.money(it.optDouble("a")), a.themeColor(if (inc) R.attr.mrGood else R.attr.mrText))
            }
            Ui.hint(root, "Updated " + java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.ENGLISH).format(java.util.Date(m.optLong("at"))) + ". Read only — their money stays theirs.")
        }
        MaterialAlertDialogBuilder(a).setTitle("💞 " + (ps[id]?.ifBlank { null } ?: "Partner") + "'s money").setView(sv).setPositiveButton("Close", null).show()
    }
}
