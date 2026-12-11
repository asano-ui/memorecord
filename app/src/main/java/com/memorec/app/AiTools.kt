package com.memorec.app

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Everything the AI assistant can do in the app besides adding tasks / expenses / memos.
 * Each action returns a short message and an undo (null = it didn't work).
 */
object AiTools {

    /** Action shapes the model is told about (one line each). */
    const val SPEC = """{"type":"budget","category":"Fuel","amount":300}  monthly budget for a category (amount 0 = remove budget; creates the category if missing)
{"type":"category","name":"Makan","emoji":"🍜","kind":"expense|income|note"}  new category
{"type":"wallet","name":"TNG","emoji":"📱","opening":50}  new wallet with starting balance
{"type":"transfer","from":"Cash","to":"TNG","amount":50,"note":""}  move money between wallets
{"type":"goal","name":"Tayar baru","target":800,"deadline":"yyyy-MM-dd or empty"}  new savings goal
{"type":"goal_add","name":"Tayar baru","amount":50}  put money into a savings goal (negative to take out)
{"type":"debt","person":"Ali","amount":50,"dir":"owes_me|i_owe","note":"","due":"yyyy-MM-dd or empty"}  record a debt
{"type":"debt_settle","person":"Ali"}  mark that person's debt as paid
{"type":"pin","id":123,"on":true}  pin / unpin a memo
{"type":"urgent","id":123,"on":true}  mark a task urgent or normal
{"type":"project","id":123,"name":"Pindah rumah or empty to remove"}  put a memo/task in a project
{"type":"repeat","id":123,"every":"daily|weekly|monthly|yearly|none"}  make a task or bill repeat
{"type":"recategorize","id":123,"category":"Fuel"}  change a memo's category
{"type":"check_add","id":123,"items":["...","..."]}  add items to an existing checklist
{"type":"check_tick","id":123,"item":"text of the item","done":true}  tick / untick a checklist item
{"type":"restore","id":123}  bring a memo back from the trash
{"type":"setting","key":"theme|speak|auto_add|morning_summary|weekly_summary|driver","value":"glass|auto|night|daylight|neon|tactical or on|off"}  change a setting
{"type":"open","screen":"today|money|stats|calendar|projects|categories|trash|settings|focus"}  open a screen in the app"""

    val TYPES = setOf("budget", "category", "wallet", "transfer", "goal", "goal_add", "debt", "debt_settle", "pin", "urgent",
        "project", "repeat", "recategorize", "check_add", "check_tick", "restore", "setting", "open")

    fun handles(a: JSONObject) = a.optString("type") in TYPES

    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private fun day(s: String): Long = try { if (s.isBlank()) 0L else dayFmt.parse(s)?.time ?: 0L } catch (e: Exception) { 0L }
    private fun money(v: Double) = "RM%.2f".format(Locale.US, v)

    private fun memo(c: Context, a: JSONObject): Memo? {
        val id = a.optString("id").trim().removePrefix("#").toLongOrNull() ?: return null
        return MemoDb(c).get(id)
    }

    private fun memoName(c: Context, a: JSONObject) = memo(c, a)?.let { "“" + ShareUtil.title(it).take(36) + "”" } ?: "(not found #${a.optString("id")})"

    private fun onOff(a: JSONObject, key: String = "on"): Boolean {
        val v = a.opt(key) ?: a.opt("value")
        return when (v) {
            is Boolean -> v
            else -> v?.toString()?.lowercase()?.trim() in setOf("on", "true", "yes", "1", "ya", "hidup")
        }
    }

    fun describe(c: Context, a: JSONObject): String = when (a.optString("type")) {
        "budget" -> if (a.optDouble("amount", 0.0) > 0) "📊 Budget ${a.optString("category")}: ${money(a.optDouble("amount"))} / month" else "📊 Remove budget: ${a.optString("category")}"
        "category" -> "🏷 New category: ${a.optString("emoji")} ${a.optString("name")}".replace("  ", " ")
        "wallet" -> "👛 New wallet: ${a.optString("name")}" + (a.optDouble("opening", 0.0).takeIf { it > 0 }?.let { " · ${money(it)}" } ?: "")
        "transfer" -> "🔁 ${money(a.optDouble("amount", 0.0))}: ${a.optString("from")} → ${a.optString("to")}"
        "goal" -> "🎯 New goal: ${a.optString("name")} · ${money(a.optDouble("target", 0.0))}"
        "goal_add" -> "🎯 ${if (a.optDouble("amount", 0.0) >= 0) "Save" else "Take out"} ${money(Math.abs(a.optDouble("amount", 0.0)))} · ${a.optString("name")}"
        "debt" -> if (a.optString("dir") == "i_owe") "🤝 I owe ${a.optString("person")} ${money(a.optDouble("amount", 0.0))}" else "🤝 ${a.optString("person")} owes me ${money(a.optDouble("amount", 0.0))}"
        "debt_settle" -> "✅ Debt paid: ${a.optString("person")}"
        "pin" -> (if (onOff(a)) "📌 Pin " else "📌 Unpin ") + memoName(c, a)
        "urgent" -> (if (onOff(a)) "🔥 Urgent: " else "Normal: ") + memoName(c, a)
        "project" -> "📁 " + memoName(c, a) + " → " + a.optString("name").ifBlank { "no project" }
        "repeat" -> "🔁 " + memoName(c, a) + " · " + Recurring.label(rep(a.optString("every"))).ifBlank { "Doesn't repeat" }
        "recategorize" -> "🏷 " + memoName(c, a) + " → " + a.optString("category")
        "check_add" -> "☑ Add ${a.optJSONArray("items")?.length() ?: 0} items to " + memoName(c, a)
        "check_tick" -> (if (a.optBoolean("done", true)) "☑ Tick " else "☐ Untick ") + "“${a.optString("item")}” in " + memoName(c, a)
        "restore" -> "♻️ Restore " + memoName(c, a)
        "setting" -> "⚙️ ${a.optString("key")} → ${a.optString("value")}"
        "open" -> "➡️ Open ${a.optString("screen")}"
        else -> a.toString()
    }

    private fun rep(s: String) = when (s.lowercase().trim()) {
        "daily", "day", "harian", "setiap hari" -> "daily"
        "weekly", "week", "mingguan" -> "weekly"
        "monthly", "month", "bulanan" -> "monthly"
        "yearly", "year", "tahunan" -> "yearly"
        else -> ""
    }

    private fun findCat(c: Context, name: String): Category? =
        MemoDb(c).categories().firstOrNull { it.name.equals(name.trim(), true) || it.label.equals(name.trim(), true) }

    private fun findWallet(db: MemoDb, name: String): Wallet? =
        db.wallets().firstOrNull { it.name.equals(name.trim(), true) } ?: db.wallets().firstOrNull { it.name.contains(name.trim(), true) }

    /** Memo-changing actions: undo puts the old copy back. */
    private fun changeMemo(c: Context, a: JSONObject, msg: String, f: (Memo) -> Memo): Pair<String, (() -> Unit)?> {
        val m = memo(c, a)?.takeIf { it.deletedAt == 0L } ?: return "Not found" to null
        val db = MemoDb(c)
        val u = f(m)
        db.update(u)
        RecentTouch.touch(c, m.id)
        Tasks.changed(c)
        return msg to { db.update(m); Tasks.changed(c) }
    }

    fun apply(c: Context, a: JSONObject): Pair<String, (() -> Unit)?> {
        val db = MemoDb(c)
        when (a.optString("type")) {
            "budget" -> {
                val name = a.optString("category").trim().ifBlank { return "No category" to null }
                val amt = a.optDouble("amount", 0.0).coerceAtLeast(0.0)
                val old = findCat(c, name)
                if (old == null) {
                    if (amt <= 0) return "Category not found" to null
                    val id = db.insertCategory(Category(name = name.replaceFirstChar { it.uppercase() }, emoji = "💸",
                        color = Categories.PALETTE[(name.hashCode() and 0x7fffffff) % Categories.PALETTE.size],
                        kind = Categories.EXPENSE, budget = amt, sort = db.categories().size))
                    Categories.invalidate()
                    return "Budget set" to { db.categories().firstOrNull { it.id == id }?.let { db.deleteCategory(it) }; Categories.invalidate() }
                }
                db.updateCategory(old.copy(budget = amt, kind = if (old.kind == Categories.NONE) Categories.EXPENSE else old.kind))
                Categories.invalidate()
                return (if (amt > 0) "Budget set" else "Budget removed") to { db.updateCategory(old); Categories.invalidate() }
            }
            "category" -> {
                val name = a.optString("name").trim().ifBlank { return "No name" to null }
                findCat(c, name)?.let { f ->
                    if (Categories.all(c).any { it.id == f.id }) return "Already exists" to null
                    Categories.unhide(c, f.name)
                    return "Category added" to {}
                }
                val kind = when (a.optString("kind").lowercase()) { "income" -> Categories.INCOME; "note" -> Categories.NONE; else -> Categories.EXPENSE }
                val id = db.insertCategory(Category(name = name, emoji = a.optString("emoji").ifBlank { "🏷" },
                    color = Categories.PALETTE[(name.hashCode() and 0x7fffffff) % Categories.PALETTE.size], kind = kind, sort = db.categories().size))
                Categories.invalidate()
                return "Category added" to { db.categories().firstOrNull { it.id == id }?.let { db.deleteCategory(it) }; Categories.invalidate() }
            }
            "wallet" -> {
                val name = a.optString("name").trim().ifBlank { return "No name" to null }
                if (db.wallets().any { it.name.equals(name, true) }) return "Already exists" to null
                val id = db.saveWallet(Wallet(name = name, emoji = a.optString("emoji").ifBlank { "👛" }, opening = a.optDouble("opening", 0.0), sort = db.wallets().size))
                return "Wallet added" to { db.wallets().firstOrNull { it.id == id }?.let { db.deleteWallet(it) } }
            }
            "transfer" -> {
                val amt = a.optDouble("amount", 0.0)
                if (amt <= 0) return "No amount" to null
                val from = findWallet(db, a.optString("from")) ?: return "Wallet “${a.optString("from")}” not found" to null
                val to = findWallet(db, a.optString("to")) ?: return "Wallet “${a.optString("to")}” not found" to null
                if (from.id == to.id) return "Same wallet" to null
                val m = db.insert(Memo(type = MemoType.TRANSFER, text = a.optString("note").ifBlank { "${from.name} → ${to.name}" }, amount = amt, flow = 0,
                    wallet = from.name, extra = JSONObject().put("to", to.name).toString()))
                RecentTouch.touch(c, m.id)
                return "Transferred" to { db.delete(m) }
            }
            "goal" -> {
                val name = a.optString("name").trim().ifBlank { return "No name" to null }
                val target = a.optDouble("target", 0.0)
                if (target <= 0) return "No target" to null
                val id = db.saveGoal(Goal(name = name, emoji = a.optString("emoji").ifBlank { "🎯" }, target = target, deadline = day(a.optString("deadline"))))
                return "Goal added" to { db.goals().firstOrNull { it.id == id }?.let { db.deleteGoal(it) } }
            }
            "goal_add" -> {
                val n = a.optString("name").trim()
                val g = db.goals().firstOrNull { it.name.equals(n, true) } ?: db.goals().firstOrNull { it.name.contains(n, true) }
                    ?: return "Goal not found" to null
                val amt = a.optDouble("amount", 0.0)
                if (amt == 0.0) return "No amount" to null
                db.saveGoal(g.copy(saved = (g.saved + amt).coerceAtLeast(0.0)))
                return "Saved to goal" to { db.saveGoal(g) }
            }
            "debt" -> {
                val person = a.optString("person").trim().ifBlank { return "No name" to null }
                val amt = a.optDouble("amount", 0.0)
                if (amt <= 0) return "No amount" to null
                val id = db.saveDebt(Debt(person = person, amount = amt, dir = if (a.optString("dir") == "i_owe") -1 else 1,
                    note = a.optString("note"), dueAt = day(a.optString("due"))))
                return "Debt recorded" to { db.debt(id)?.let { db.deleteDebt(it) } }
            }
            "debt_settle" -> {
                val p = a.optString("person").trim()
                val list = db.debts().filter { it.person.equals(p, true) || it.person.contains(p, true) }
                if (list.isEmpty()) return "No open debt for $p" to null
                list.forEach { db.saveDebt(it.copy(settled = true)) }
                return "Marked paid" to { list.forEach { db.saveDebt(it) } }
            }
            "pin" -> return changeMemo(c, a, if (onOff(a)) "Pinned" else "Unpinned") { it.copy(pinned = onOff(a)) }
            "urgent" -> return changeMemo(c, a, "Updated") { it.copy(priority = if (onOff(a)) 1 else 0, task = true) }
            "project" -> return changeMemo(c, a, "Project set") { it.copy(project = a.optString("name").trim()) }
            "repeat" -> return changeMemo(c, a, "Repeat set") { it.copy(repeat = rep(a.optString("every"))) }
            "recategorize" -> {
                val cat = findCat(c, a.optString("category")) ?: return "Category not found" to null
                return changeMemo(c, a, "Category changed") { m ->
                    m.copy(tag = cat.name, flow = if (m.amount != null && cat.kind != Categories.NONE) Categories.flowFor(cat) else m.flow)
                }
            }
            "check_add" -> {
                val arr = a.optJSONArray("items") ?: JSONArray()
                val add = (0 until arr.length()).map { arr.optString(it).trim() }.filter { it.isNotEmpty() }
                if (add.isEmpty()) return "No items" to null
                return changeMemo(c, a, "Items added") { m ->
                    if (m.type != MemoType.CHECK) m else m.copy(extra = Checklist.extra(Checklist.items(m) + add.map { Checklist.Item(it, false) }))
                }
            }
            "check_tick" -> {
                val want = a.optString("item").trim().lowercase()
                var hit = false
                val r = changeMemo(c, a, "Updated") { m ->
                    val items = Checklist.items(m)
                    val it = items.firstOrNull { x -> x.text.lowercase() == want } ?: items.firstOrNull { x -> want.isNotEmpty() && x.text.lowercase().contains(want) }
                    if (it != null) { it.done = a.optBoolean("done", true); hit = true }
                    m.copy(extra = Checklist.extra(items))
                }
                return if (hit) r else { r.second?.invoke(); "Item not found" to null }
            }
            "restore" -> {
                val m = memo(c, a) ?: return "Not found" to null
                if (m.deletedAt == 0L) return "Not in trash" to null
                db.restore(m)
                if (m.remindAt > System.currentTimeMillis() && m.doneAt == 0L) Reminders.schedule(c, m)
                RecentTouch.touch(c, m.id)
                Tasks.changed(c)
                return "Restored" to { Reminders.cancel(c, m); db.toTrash(m); Tasks.changed(c) }
            }
            "setting" -> return setting(c, a.optString("key").lowercase().trim(), a)
            "open" -> {
                val cls = when (a.optString("screen").lowercase().trim()) {
                    "today", "tasks" -> TodayActivity::class.java
                    "money", "expenses", "budget", "wallets", "goals", "debts" -> MoneyActivity::class.java
                    "stats", "charts" -> StatsActivity::class.java
                    "calendar" -> CalendarActivity::class.java
                    "projects" -> ProjectsActivity::class.java
                    "categories" -> CategoriesActivity::class.java
                    "trash" -> TrashActivity::class.java
                    "settings" -> SettingsActivity::class.java
                    "focus" -> FocusActivity::class.java
                    "home" -> MainActivity::class.java
                    else -> return "Unknown screen" to null
                }
                c.startActivity(Intent(c, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "Opened" to {}
            }
        }
        return "Not supported" to null
    }

    private fun setting(c: Context, key: String, a: JSONObject): Pair<String, (() -> Unit)?> {
        val p = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
        fun bool(k: String, def: Boolean, after: () -> Unit = {}): Pair<String, (() -> Unit)?> {
            val old = p.getBoolean(k, def)
            val v = onOff(a, "value")
            p.edit().putBoolean(k, v).apply(); after()
            return (if (v) "Turned on" else "Turned off") to { p.edit().putBoolean(k, old).apply(); after() }
        }
        return when (key) {
            "theme" -> {
                val v = a.optString("value").lowercase().trim()
                if (ThemeManager.CHOICES.none { it.first == v }) return "Unknown theme" to null
                val old = ThemeManager.chosen(c)
                ThemeManager.set(c, v)
                "Theme changed (reopen the app)" to { ThemeManager.set(c, old) }
            }
            "speak" -> bool("ai_speak", true)
            "auto_add" -> bool("ai_auto", true)
            "morning_summary" -> bool("morning", true) { Summaries.schedule(c) }
            "weekly_summary" -> bool("weekly", true) { Summaries.schedule(c) }
            "driver" -> bool("driver_features", false) { Categories.invalidate() }
            else -> "Can't change that setting yet" to null
        }
    }

    /** Extra data for the model: budgets, goals, debts, projects. */
    fun context(c: Context): String {
        val db = MemoDb(c)
        val sb = StringBuilder()
        val m0 = Budget.monthStart()
        val budgets = Categories.all(c).filter { it.budget > 0 }
        if (budgets.isNotEmpty()) {
            sb.append("Budgets this month: ")
            sb.append(budgets.joinToString(", ") { "${it.name} ${money(db.spent(it.name, m0))} of ${money(it.budget)}" }).append("\n")
        }
        val goals = db.goals()
        if (goals.isNotEmpty()) sb.append("Savings goals: ").append(goals.joinToString(", ") {
            "${it.name} ${money(it.saved)} of ${money(it.target)}" + (if (it.deadline > 0) " by " + dayFmt.format(Date(it.deadline)) else "")
        }).append("\n")
        val debts = db.debts()
        if (debts.isNotEmpty()) sb.append("Open debts: ").append(debts.joinToString(", ") {
            (if (it.dir > 0) "${it.person} owes me " else "I owe ${it.person} ") + money(it.amount)
        }).append("\n")
        val projects = db.projects()
        if (projects.isNotEmpty()) sb.append("Projects: ").append(projects.joinToString(", ")).append("\n")
        sb.append("Settings: theme=${ThemeManager.chosen(c)}, speak=${Ai.speakAnswers(c)}, auto_add=${Ai.autoAdd(c)}, morning_summary=${Summaries.morningOn(c)}, weekly_summary=${Summaries.weeklyOn(c)}, driver=${Prefs.driver(c)}\n")
        val trash = db.trash().take(15)
        if (trash.isNotEmpty()) sb.append("In trash: ").append(trash.joinToString("; ") { "#${it.id} " + ShareUtil.title(it).take(40) }).append("\n")
        return sb.toString()
    }
}
