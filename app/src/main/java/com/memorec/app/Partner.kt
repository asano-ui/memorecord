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
    fun myName(c: Context): String = p(c).getString("sync_person_name", "") ?: ""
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
        o.keys().asSequence().associateWith { o.optString(it) }
    } catch (e: Exception) { emptyMap() }

    fun partners(c: Context): Map<String, String> = people(c).filterKeys { it != personId(c) }
    fun hasPartner(c: Context) = partners(c).isNotEmpty()

    fun learn(c: Context, list: List<Pair<String, String>>) {
        val m = people(c).toMutableMap()
        m[personId(c)] = myName(c)
        for ((id, n) in list) if (id.isNotBlank()) m[id] = n.ifBlank { m[id] ?: "" }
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

    fun contribTotal(s: String): Double = try {
        val o = JSONObject(s.ifBlank { "{}" }); o.keys().asSequence().sumOf { o.optJSONObject(it)?.optDouble("a", 0.0) ?: 0.0 }
    } catch (e: Exception) { 0.0 }

    /** Each person's part: name -> amount. */
    fun contribParts(c: Context, g: Goal): List<Pair<String, Double>> = try {
        val o = JSONObject(g.contrib.ifBlank { "{}" })
        o.keys().asSequence().map { name(c, it).replaceFirstChar { ch -> ch.uppercase() } to (o.optJSONObject(it)?.optDouble("a", 0.0) ?: 0.0) }.toList()
    } catch (e: Exception) { emptyList() }

    /** Add (or take out) money. For a shared goal only my part changes. */
    fun addToGoal(c: Context, g: Goal, amount: Double): Goal {
        if (!g.shared) return g.copy(saved = (g.saved + amount).coerceAtLeast(0.0))
        val o = try { JSONObject(g.contrib.ifBlank { "{}" }) } catch (e: Exception) { JSONObject() }
        val me = personId(c)
        val cur = o.optJSONObject(me)?.optDouble("a", 0.0) ?: 0.0
        o.put(me, JSONObject().put("a", (cur + amount).coerceAtLeast(0.0)).put("t", System.currentTimeMillis()))
        val s = o.toString()
        return g.copy(contrib = s, saved = contribTotal(s))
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

    fun saveMoney(c: Context, id: String, name: String, m: JSONObject) {
        moneyFile(c, id).writeText(JSONObject(m.toString()).put("name", name).put("at", System.currentTimeMillis()).toString())
    }

    fun money(c: Context, id: String): JSONObject? = try { JSONObject(moneyFile(c, id).readText()) } catch (e: Exception) { null }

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
        val f = Ui.field(box, "Your name, e.g. Murni", if (newPerson) "" else myName(a)) {}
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
