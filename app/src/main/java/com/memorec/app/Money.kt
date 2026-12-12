package com.memorec.app

import android.content.ContentValues
import android.content.Context
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

data class Wallet(val id: Long = 0, val name: String, val emoji: String = "👛", val opening: Double = 0.0, val sort: Int = 0) {
    val label get() = "$emoji $name".trim()
}

data class Goal(
    val id: Long = 0, val name: String, val emoji: String = "🎯", val target: Double,
    val saved: Double = 0.0, val deadline: Long = 0, val created: Long = System.currentTimeMillis(),
    /** Tabung bersama: shared with the partner. contrib = {"person":{"a":amount,"t":time}}. */
    val shared: Boolean = false, val contrib: String = "", val owner: String = ""
) {
    val label get() = "$emoji $name".trim()
}

/** dir: +1 they owe me, -1 I owe them. */
data class Debt(
    val id: Long = 0, val person: String, val amount: Double, val dir: Int, val note: String = "",
    val dueAt: Long = 0, val settled: Boolean = false, val created: Long = System.currentTimeMillis(), val phone: String = ""
)

data class Preset(val id: Long = 0, val label: String, val amount: Double, val tag: String = "", val wallet: String = "", val sort: Int = 0)

// ---------------- wallets / goals / debts / presets storage ----------------

fun MemoDb.wallets(): List<Wallet> {
    val out = mutableListOf<Wallet>()
    readableDatabase.rawQuery("SELECT id, name, emoji, opening, sort FROM wallets ORDER BY sort, id", null).use { c ->
        while (c.moveToNext()) out += Wallet(c.getLong(0), c.getString(1), c.getString(2) ?: "", c.getDouble(3), c.getInt(4))
    }
    return out
}

fun MemoDb.saveWallet(w: Wallet): Long {
    val v = ContentValues().apply { put("name", w.name); put("emoji", w.emoji); put("opening", w.opening); put("sort", w.sort) }
    return if (w.id == 0L) writableDatabase.insert("wallets", null, v)
    else { writableDatabase.update("wallets", v, "id=?", arrayOf(w.id.toString())); w.id }
}

fun MemoDb.deleteWallet(w: Wallet) {
    writableDatabase.delete("wallets", "id=?", arrayOf(w.id.toString()))
}

fun MemoDb.renameWallet(old: String, new: String) {
    writableDatabase.execSQL("UPDATE memos SET wallet=? WHERE wallet=?", arrayOf(new, old))
    writableDatabase.execSQL("UPDATE presets SET wallet=? WHERE wallet=?", arrayOf(new, old))
}

/** Opening + income − spending + transfers in − transfers out (only things that already happened). */
fun MemoDb.balance(w: Wallet): Double {
    val now = System.currentTimeMillis()
    var b = w.opening
    for (m in withWallet(w.name)) {
        if (m.shownAt > now) continue
        val a = m.amount ?: continue
        if (m.type == MemoType.TRANSFER) {
            val to = try { JSONObject(m.extra).optString("to") } catch (e: Exception) { "" }
            if (m.wallet == w.name) b -= a
            if (to == w.name) b += a
        } else b += m.flow * a
    }
    return b
}

fun MemoDb.goals(): List<Goal> {
    val out = mutableListOf<Goal>()
    readableDatabase.rawQuery("SELECT id, name, emoji, target, saved, deadline, created, shared, contrib, owner FROM goals ORDER BY created", null).use { c ->
        while (c.moveToNext()) out += Goal(c.getLong(0), c.getString(1), c.getString(2) ?: "", c.getDouble(3), c.getDouble(4), c.getLong(5), c.getLong(6),
            c.getInt(7) == 1, c.getString(8) ?: "", c.getString(9) ?: "")
    }
    return out
}

fun MemoDb.saveGoal(g: Goal): Long {
    val v = ContentValues().apply {
        put("name", g.name); put("emoji", g.emoji); put("target", g.target); put("saved", g.saved)
        put("deadline", g.deadline); put("created", g.created)
        put("shared", if (g.shared) 1 else 0); put("contrib", g.contrib); put("owner", g.owner)
    }
    return if (g.id == 0L) writableDatabase.insert("goals", null, v)
    else { writableDatabase.update("goals", v, "id=?", arrayOf(g.id.toString())); g.id }
}

fun MemoDb.deleteGoal(g: Goal) {
    writableDatabase.delete("goals", "id=?", arrayOf(g.id.toString()))
}

fun MemoDb.debts(includeSettled: Boolean = false): List<Debt> {
    val out = mutableListOf<Debt>()
    readableDatabase.rawQuery(
        "SELECT id, person, amount, dir, note, due_at, settled, created, phone FROM debts" +
            (if (includeSettled) "" else " WHERE settled=0") + " ORDER BY settled, created DESC", null
    ).use { c ->
        while (c.moveToNext()) out += Debt(
            c.getLong(0), c.getString(1), c.getDouble(2), c.getInt(3), c.getString(4) ?: "",
            c.getLong(5), c.getInt(6) == 1, c.getLong(7), c.getString(8) ?: ""
        )
    }
    return out
}

fun MemoDb.debt(id: Long): Debt? = debts(true).firstOrNull { it.id == id }

fun MemoDb.saveDebt(d: Debt): Long {
    val v = ContentValues().apply {
        put("person", d.person); put("amount", d.amount); put("dir", d.dir); put("note", d.note)
        put("due_at", d.dueAt); put("settled", if (d.settled) 1 else 0); put("created", d.created); put("phone", d.phone)
    }
    return if (d.id == 0L) writableDatabase.insert("debts", null, v)
    else { writableDatabase.update("debts", v, "id=?", arrayOf(d.id.toString())); d.id }
}

fun MemoDb.deleteDebt(d: Debt) {
    writableDatabase.delete("debts", "id=?", arrayOf(d.id.toString()))
}

fun MemoDb.presets(): List<Preset> {
    val out = mutableListOf<Preset>()
    readableDatabase.rawQuery("SELECT id, label, amount, tag, wallet, sort FROM presets ORDER BY sort, id", null).use { c ->
        while (c.moveToNext()) out += Preset(c.getLong(0), c.getString(1), c.getDouble(2), c.getString(3) ?: "", c.getString(4) ?: "", c.getInt(5))
    }
    return out
}

fun MemoDb.savePreset(p: Preset): Long {
    val v = ContentValues().apply { put("label", p.label); put("amount", p.amount); put("tag", p.tag); put("wallet", p.wallet); put("sort", p.sort) }
    return if (p.id == 0L) writableDatabase.insert("presets", null, v)
    else { writableDatabase.update("presets", v, "id=?", arrayOf(p.id.toString())); p.id }
}

fun MemoDb.deletePreset(p: Preset) {
    writableDatabase.delete("presets", "id=?", arrayOf(p.id.toString()))
}

fun MemoDb.learnWord(word: String, tag: String) {
    // (no UPSERT: older phones have an older SQLite)
    val st = writableDatabase.compileStatement("UPDATE words SET n=n+1 WHERE word=? AND tag=?")
    st.bindString(1, word); st.bindString(2, tag)
    if (st.executeUpdateDelete() == 0) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO words(word, tag, n) VALUES(?, ?, 1)", arrayOf(word, tag))
    }
}

fun MemoDb.wordTags(words: List<String>): Map<String, Int> {
    if (words.isEmpty()) return emptyMap()
    val out = HashMap<String, Int>()
    val q = words.joinToString(",") { "?" }
    readableDatabase.rawQuery("SELECT tag, SUM(n) FROM words WHERE word IN ($q) GROUP BY tag", words.toTypedArray()).use { c ->
        while (c.moveToNext()) out[c.getString(0)] = c.getInt(1)
    }
    return out
}

/** Last money memo (for "same as last"). */
fun MemoDb.lastMoney(): Memo? = all().filter { it.amount != null && it.type != MemoType.TRANSFER }.maxByOrNull { it.createdAt }

// ---------------- smart category guess ----------------

/** Guesses a category from words like "nasi lemak", "Shell", "tol". Learns from what you save. */
object SmartGuess {
    private val BUILT_IN = mapOf(
        "food" to listOf("makan", "nasi", "kopi", "teh", "mamak", "lunch", "dinner", "breakfast", "sarapan", "mcd", "mcdonald",
            "kfc", "roti", "mee", "mi", "ayam", "minum", "food", "foodpanda", "grabfood", "kedai makan", "restoran", "restaurant",
            "cafe", "starbucks", "zus", "tealive", "pizza", "burger", "marrybrown", "subway", "dominos", "secret recipe", "makanan", "air"),
        "fuel" to listOf("minyak", "petrol", "shell", "petronas", "caltex", "bhp", "petron", "fuel", "diesel", "ron95", "ron97", "setel"),
        "transport" to listOf("tol", "toll", "parking", "parkir", "letak kereta", "lrt", "mrt", "bas", "bus", "ktm", "teksi", "taxi", "grab", "touch n go reload"),
        "bills" to listOf("bil", "bill", "tnb", "elektrik", "electric", "letrik", "syabas", "air selangor", "indah water", "internet", "unifi", "maxis",
            "celcom", "digi", "umobile", "yes", "astro", "netflix", "spotify", "sewa", "rent", "insurans", "insurance", "takaful", "loan", "pinjaman", "ansuran"),
        "shopping" to listOf("shopee", "lazada", "baju", "kasut", "seluar", "mydin", "aeon", "tesco", "lotus", "giant", "speedmart", "99 speedmart",
            "kk mart", "family mart", "familymart", "7-eleven", "watsons", "guardian", "mr diy", "eco shop", "barang", "groceries", "grocery", "pasar"),
        "car" to listOf("servis", "service", "tayar", "tyre", "tire", "minyak hitam", "engine oil", "repair", "bengkel", "workshop", "cuci kereta",
            "car wash", "roadtax", "road tax", "cukai jalan", "saman", "spare part", "bateri", "battery"),
        "health" to listOf("klinik", "clinic", "doktor", "doctor", "ubat", "medicine", "farmasi", "pharmacy", "hospital", "dental", "gigi"),
        "money" to listOf("duit", "cash", "bayar", "pay")
    )

    /** Aliases so a built-in group matches the user's own category names. */
    private val ALIASES = mapOf(
        "food" to listOf("food", "makan", "makanan", "meal", "meals"),
        "fuel" to listOf("fuel", "minyak", "petrol"),
        "transport" to listOf("transport", "travel", "tol", "toll", "parking", "pengangkutan"),
        "bills" to listOf("bills", "bill", "bil", "utilities", "utiliti"),
        "shopping" to listOf("shopping", "groceries", "barang", "belanja"),
        "car" to listOf("car", "kereta", "vehicle", "motor"),
        "health" to listOf("health", "kesihatan", "medical"),
        "money" to listOf("money", "duit", "other", "lain-lain", "misc")
    )

    fun tokens(text: String): List<String> =
        text.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 2 && it.toDoubleOrNull() == null }

    fun learn(ctx: Context, text: String, tag: String) {
        if (tag.isBlank()) return
        val db = MemoDb(ctx)
        for (w in tokens(text).distinct().take(8)) db.learnWord(w, tag)
    }

    /** Category name, or null. Only returns categories that exist. */
    fun guess(ctx: Context, text: String, income: Boolean = false): String? {
        val cats = Categories.all(ctx).filter { if (income) it.kind == Categories.INCOME else it.kind == Categories.EXPENSE }
        if (cats.isEmpty() || text.isBlank()) return null
        // 1. a category name said directly ("food 12")
        val low = text.lowercase(Locale.ROOT)
        val words = tokens(text)
        cats.firstOrNull { c -> words.contains(c.name.lowercase(Locale.ROOT)) }?.let { return it.name }
        // 2. learned from your own memos
        MemoDb(ctx).wordTags(words).entries.filter { e -> cats.any { it.name.equals(e.key, true) } }
            .maxByOrNull { it.value }?.let { return cats.first { c -> c.name.equals(it.key, true) }.name }
        // 3. built-in Malaysian words
        for ((group, keys) in BUILT_IN) {
            val hit = keys.any { k -> if (k.contains(' ')) low.contains(k) else words.contains(k) }
            if (!hit) continue
            val names = ALIASES[group] ?: listOf(group)
            cats.firstOrNull { c -> names.any { it.equals(c.name, true) } }?.let { return it.name }
        }
        return null
    }

    private val AMOUNT = Regex("""(?:rm\s*)?(\d{1,6}(?:[.,]\d{1,2})?)\s*(?:ringgit|rm|sen)?""", RegexOption.IGNORE_CASE)

    /** "makan 12" / "minyak RM50.50" / "12 ringgit 50 sen nasi lemak" -> (12.0, "makan") */
    fun parseSpoken(text: String): Pair<Double?, String> {
        var t = text.trim()
        // "12 ringgit 50 sen" / "12 ringgit 50"
        Regex("""(\d{1,6})\s*ringgit\s*(\d{1,2})\s*(?:sen)?""", RegexOption.IGNORE_CASE).find(t)?.let { m ->
            val v = m.groupValues[1].toDouble() + m.groupValues[2].toDouble() / 100
            return v to t.removeRange(m.range).trim()
        }
        val m = AMOUNT.findAll(t).firstOrNull { it.groupValues[1].isNotEmpty() } ?: return null to t
        val v = m.groupValues[1].replace(",", ".").toDoubleOrNull()
        t = t.removeRange(m.range).replace(Regex("\\s+"), " ").trim()
        return v to t
    }
}

// ---------------- repeating memos (bills, reminders) ----------------

object Recurring {
    val CHOICES = listOf("" to "Doesn't repeat", "daily" to "Every day", "weekly" to "Every week", "monthly" to "Every month", "yearly" to "Every year")

    fun label(r: String) = CHOICES.firstOrNull { it.first == r }?.second ?: ""

    fun next(t: Long, r: String): Long {
        if (t <= 0) return 0
        val c = Calendar.getInstance().apply { timeInMillis = t }
        when (r) {
            "daily" -> c.add(Calendar.DAY_OF_YEAR, 1)
            "weekly" -> c.add(Calendar.WEEK_OF_YEAR, 1)
            "monthly" -> c.add(Calendar.MONTH, 1)
            "yearly" -> c.add(Calendar.YEAR, 1)
            else -> return 0
        }
        return c.timeInMillis
    }

    private fun made(m: Memo) = try { JSONObject(m.extra.ifBlank { "{}" }).optBoolean("nextMade") } catch (e: Exception) { false }

    /** The latest memo of each repeating series (what the Money screen lists). */
    fun active(ctx: Context): List<Memo> = MemoDb(ctx).withRepeat().filter { !made(it) }

    /**
     * When a repeating memo's day has come, adds the next one (and its reminder).
     * Safe to call often: app open, reminder fired, daily check.
     */
    fun process(ctx: Context) {
        val db = MemoDb(ctx)
        val now = System.currentTimeMillis()
        var guard = 0
        var changed = true
        while (changed && guard++ < 400) {
            changed = false
            for (m in db.withRepeat()) {
                if (made(m) || m.shownAt > now) continue
                val due = if (m.dueAt > 0) m.dueAt else m.createdAt
                val nextDue = next(due, m.repeat)
                if (nextDue <= 0) continue
                val gap = if (m.remindAt > 0 && m.dueAt > 0) m.dueAt - m.remindAt else -1L
                val nextRemind = when {
                    gap >= 0 -> nextDue - gap
                    m.remindAt > 0 -> next(m.remindAt, m.repeat)
                    else -> 0L
                }
                val extra = try { JSONObject(m.extra.ifBlank { "{}" }) } catch (e: Exception) { JSONObject() }
                extra.remove("nextMade")
                val n = db.insert(
                    m.copy(id = 0, createdAt = now, dueAt = nextDue, remindAt = nextRemind, pinned = false, extra = extra.toString(), doneAt = 0, calEvent = 0, sort = 0)
                )
                if (n.remindAt > now) Reminders.schedule(ctx, n)
                val mark = try { JSONObject(m.extra.ifBlank { "{}" }) } catch (e: Exception) { JSONObject().put("old", m.extra) }
                db.update(m.copy(extra = mark.put("nextMade", true).toString(), remindAt = 0))
                changed = true
            }
        }
    }

    /** Stops a series (keeps the memos already made). */
    fun stop(ctx: Context, m: Memo) {
        val db = MemoDb(ctx)
        Reminders.cancel(ctx, m)
        if (m.shownAt > System.currentTimeMillis()) db.toTrash(m) else db.update(m.copy(repeat = ""))
    }
}

/** Money formatting helpers. */
object Rm {
    fun parse(s: String): Double? = s.replace("RM", "", true).replace(",", ".").trim().toDoubleOrNull()
    fun short(v: Double) = if (v >= 1000) String.format(Locale.US, "RM %.1fk", v / 1000) else String.format(Locale.US, "RM %.0f", v)
}
