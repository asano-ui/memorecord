package com.memorec.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Google Gemini (free tier) with the user's own API key.
 * The key is locked with this phone's security chip. Nothing is sent unless the user asks.
 * The secret vault is never sent.
 */
object Ai {
    private const val BASE = "https://generativelanguage.googleapis.com/v1beta"
    const val KEY_PAGE = "https://aistudio.google.com/app/apikey"
    /** Tried in this order; the first one that exists is remembered. */
    private val MODELS = listOf("gemini-3.8-flash", "gemini-flash-latest", "gemini-3.6-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite")
    /** Old "AIza…" keys and the new "AQ.…" auth keys AI Studio now gives out. */
    private val KEY_RE = Regex("^(AIza[0-9A-Za-z_\\-]{30,45}|AQ\\.[0-9A-Za-z_\\-.]{20,300})$")

    class AiException(msg: String) : Exception(msg)

    private fun p(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun looksLikeKey(s: String) = KEY_RE.matches(s.trim())

    fun key(c: Context): String? = try {
        p(c).getString("ai_key", null)?.let { String(VaultCrypto.deviceOpen(VaultCrypto.unb64(it))) }
    } catch (e: Exception) {
        null
    }

    fun setKey(c: Context, k: String?) {
        if (k.isNullOrBlank()) p(c).edit().remove("ai_key").remove("ai_model").apply()
        else p(c).edit().putString("ai_key", VaultCrypto.b64(VaultCrypto.deviceSeal(k.trim().toByteArray()))).apply()
    }

    fun ready(c: Context) = key(c) != null

    fun receiptAi(c: Context) = p(c).getBoolean("ai_receipt", true)

    // ---------------- HTTP ----------------

    private fun call(c: Context, model: String, body: JSONObject): JSONObject {
        val k = key(c) ?: throw AiException("Add your free Gemini key first")
        val con = URL("$BASE/models/$model:generateContent").openConnection() as HttpURLConnection
        con.requestMethod = "POST"
        con.connectTimeout = 15_000
        con.readTimeout = 60_000
        con.doOutput = true
        con.setRequestProperty("Content-Type", "application/json")
        con.setRequestProperty("x-goog-api-key", k)
        try {
            con.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = con.responseCode
            val text = (if (code in 200..299) con.inputStream else con.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code in 200..299) return JSONObject(text)
            val msg = try { JSONObject(text).optJSONObject("error")?.optString("message") } catch (e: Exception) { null } ?: ""
            throw when {
                code == 404 -> AiException("MODEL_NOT_FOUND")
                code == 429 -> AiException("LIMIT")
                code == 400 && msg.contains("API key", true) -> AiException("This API key doesn't work. Check it in Settings → AI assistant.")
                code == 403 -> AiException("Google refused the key (403). Make a new key in AI Studio.")
                code >= 500 -> AiException("BUSY")
                else -> AiException("AI error $code: ${msg.take(160)}")
            }
        } catch (e: java.net.UnknownHostException) {
            throw AiException("No internet connection")
        } catch (e: java.net.SocketTimeoutException) {
            throw AiException("BUSY")
        } finally {
            con.disconnect()
        }
    }

    /**
     * Sends with the remembered model. If Google is busy it retries, then tries the next model
     * (each model has its own free limit), and skips models Google has retired.
     */
    private fun generate(c: Context, body: JSONObject): String {
        val saved = p(c).getString("ai_model", null)
        val order = (listOfNotNull(saved) + MODELS).distinct()
        var busy = false
        var limit = false
        for (m in order) {
            for (attempt in 0..2) {
                try {
                    val res = call(c, m, body)
                    if (m != saved && saved == null) p(c).edit().putString("ai_model", m).apply()
                    val parts = res.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                        ?: throw AiException(if (res.optJSONObject("promptFeedback") != null) "The AI wouldn't answer that." else "BUSY")
                    return (0 until parts.length()).joinToString("") { parts.getJSONObject(it).optString("text") }
                } catch (e: AiException) {
                    when (e.message) {
                        "MODEL_NOT_FOUND" -> { if (m == saved) p(c).edit().remove("ai_model").apply(); break }
                        "LIMIT" -> { limit = true; break }               // try the next model
                        "BUSY" -> {
                            busy = true
                            if (attempt < 2) Thread.sleep(if (attempt == 0) 1500L else 3500L) else break
                        }
                        else -> throw e
                    }
                }
            }
        }
        throw AiException(when {
            limit -> "Free limit reached for now. Wait a minute and try again."
            busy -> "Google AI is very busy right now. Try again in a minute."
            else -> "No Gemini model available for this key"
        })
    }

    fun model(c: Context) = p(c).getString("ai_model", MODELS.first()) ?: MODELS.first()

    /** Small test call. Returns null if OK, or the problem. */
    fun test(c: Context): String? = try {
        generate(c, JSONObject().put("contents", JSONArray().put(user("Reply with the word OK."))))
        null
    } catch (e: Exception) {
        e.message
    }

    private fun user(text: String) = JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))

    private fun jsonOut(s: String): JSONObject {
        val t = s.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val a = t.indexOf('{')
        val b = t.lastIndexOf('}')
        return if (a >= 0 && b > a) JSONObject(t.substring(a, b + 1)) else JSONObject().put("reply", s.trim())
    }

    // ---------------- assistant ----------------

    data class Turn(val fromUser: Boolean, val text: String)

    private const val RULES = """You are the assistant inside "Memo Rec", a personal memo, task and money app used in Malaysia (currency RM).
Answer in the same language the user writes in (Bahasa Melayu, English or a mix). Be short and practical, like a helpful friend. Use plain text, no markdown tables, no asterisks. Keep replies under 80 words unless the user asks for detail (they may be driving and listening).
Use ONLY the user's data given below to answer questions about their memos, tasks and money. If the data doesn't have the answer, say so.
When the user asks you to add, remind, save, plan, finish, move, change or delete something, put it in "actions": the app ONLY does what is in "actions". If "actions" is empty, nothing happens, so never say something is done, added, saved, moved or deleted unless the matching action is in "actions".
Existing memos and tasks have an id like #123 in the data below. To change one, use its number as "id".
If the user wants something none of the action types can do, say plainly that Memo Rec can't do that yet.
Times: use the user's local time, format yyyy-MM-ddTHH:mm. "Esok" = tomorrow, "lusa" = day after tomorrow, "petang" = afternoon, "malam" = night.
Reply ONLY with JSON in this shape:
{"reply":"text for the user","actions":[{"type":"task","text":"...","time":"yyyy-MM-ddTHH:mm or empty"},{"type":"expense","amount":12.5,"flow":"spend or income","category":"one of the user's categories or empty","note":"...","wallet":"wallet name or empty"},{"type":"memo","text":"..."},{"type":"checklist","title":"...","items":["...","..."],"time":"yyyy-MM-ddTHH:mm or empty"},{"type":"done","id":123},{"type":"undone","id":123},{"type":"move","id":123,"time":"yyyy-MM-ddTHH:mm or empty for no date"},{"type":"edit","id":123,"text":"new text"},{"type":"delete","id":123}]}
"done" = mark a task finished, "undone" = open it again, "move" = change a task's date/time or reminder, "edit" = change a memo's text, "delete" = move a memo or task to the trash.
An expense may also have "date":"yyyy-MM-dd" for a past day and "repeat":"daily|weekly|monthly|yearly" for a bill. A task may have "repeat" too.
More action types you can use in the same "actions" list:
""" + AiTools.SPEC + """
You can do anything listed above, several at once. If the user asks what you can do, tell them in short plain words (tasks, reminders, expenses, budgets, wallets, transfers, savings goals, debts, checklists, projects, categories, pins, repeats, trash, some settings, opening screens).
Use "checklist" when the user asks for a checklist or a list of things to do or buy.
"actions" can be empty []."""

    /** What the AI may know: tasks, recent memos, money, categories. Never the vault. */
    fun context(c: Context): String {
        val db = MemoDb(c)
        val now = System.currentTimeMillis()
        val f = SimpleDateFormat("EEE yyyy-MM-dd HH:mm", Locale.ENGLISH)
        val sb = StringBuilder()
        sb.append("Now: ").append(f.format(Date(now))).append("\n")
        sb.append("Categories: ").append(Categories.all(c).joinToString(", ") { it.name + if (it.kind == Categories.INCOME) " (income)" else "" }).append("\n")
        val wallets = db.wallets()
        if (wallets.isNotEmpty()) sb.append("Wallets: ").append(wallets.joinToString(", ") { "${it.name} RM%.2f".format(Locale.US, db.balance(it)) }).append("\n")
        val tasks = db.tasks().filter { !it.done }.sortedBy { if (it.dueAt == 0L) Long.MAX_VALUE else it.dueAt }.take(40)
        sb.append(AiTools.context(c))
        sb.append("\nOpen tasks (${tasks.size}):\n")
        for (t in tasks) sb.append("- ").append(if (t.dueAt > 0) f.format(Date(t.dueAt)) else "no date")
            .append(if (t.overdue) " OVERDUE" else "").append(if (t.priority > 0) " URGENT" else "")
            .append(if (t.project.isNotBlank()) " [${t.project}]" else "").append(" | #").append(t.id).append(" ").append(ShareUtil.title(t).take(90)).append("\n")
        val m0 = Budget.monthStart()
        val month = db.between(m0, now + 1).filter { it.amount != null && it.type != MemoType.TRANSFER && it.shownAt <= now }
        sb.append("\nThis month money: spent RM%.2f, income RM%.2f\n".format(Locale.US, month.sumOf { it.expense }, month.sumOf { it.income }))
        month.filter { it.flow < 0 }.groupBy { it.tag.ifBlank { "Other" } }.forEach { (k, v) -> sb.append("  $k: RM%.2f\n".format(Locale.US, v.sumOf { it.expense })) }
        sb.append("\nRecent memos (newest first):\n")
        for (m in db.all().filter { it.shownAt <= now + 30L * 86_400_000L }.sortedByDescending { it.shownAt }.take(120)) {
            val line = StringBuilder("- #").append(m.id).append(" ").append(f.format(Date(m.shownAt))).append(" | ").append(MemoType.label(m.type))
            if (m.tag.isNotBlank()) line.append(" | ").append(m.tag)
            m.amount?.let { line.append(" | ").append(if (m.flow > 0) "+" else "-").append("RM%.2f".format(Locale.US, it)) }
            if (m.wallet.isNotBlank()) line.append(" | ").append(m.wallet)
            if (m.isTask) line.append(if (m.done) " | done" else " | task")
            line.append(" | ").append((if (m.type == MemoType.CHECK) m.text + ": " + Checklist.items(m).joinToString(", ") { (if (it.done) "[x] " else "[ ] ") + it.text } else m.text)
                .replace('\n', ' ').take(160))
            sb.append(line).append("\n")
            if (sb.length > 24_000) break
        }
        return sb.toString()
    }

    data class Answer(val reply: String, val actions: List<JSONObject>)

    private val CLAIM = Regex("(?i)\\b(dah|sudah|telah|siap)\\s+(di)?(tambah|simpan|set|padam|buang|tanda|tandakan|ubah|tukar|alih|anjak|update|catat|rekod)|\\b(added|saved|deleted|removed|updated|moved|marked|rescheduled|changed|set a reminder)\\b")

    /** Edit actions point at an existing memo. */
    fun isEdit(a: JSONObject) = a.optString("type") in setOf("done", "undone", "move", "edit", "delete") || AiTools.handles(a)

    private fun target(c: Context, a: JSONObject): Memo? {
        val id = a.optString("id").trim().removePrefix("#").toLongOrNull() ?: return null
        return MemoDb(c).get(id)?.takeIf { it.deletedAt == 0L }
    }

    fun ask(c: Context, history: List<Turn>, question: String): Answer {
        val contents = JSONArray()
        for (t in history.takeLast(10)) contents.put(JSONObject().put("role", if (t.fromUser) "user" else "model")
            .put("parts", JSONArray().put(JSONObject().put("text", t.text))))
        contents.put(user(question))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", RULES + "\n\nUSER DATA:\n" + context(c)))))
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("temperature", 0.4))
        var o = jsonOut(generate(c, body))
        var acts = o.optJSONArray("actions") ?: JSONArray()
        // the model said it did something but sent no action: ask once more
        if (acts.length() == 0 && CLAIM.containsMatchIn(o.optString("reply"))) {
            try {
                contents.put(JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", o.toString()))))
                contents.put(user("Your reply says it is done, but \"actions\" is empty, so the app did nothing. Reply again with the correct actions. If no action type can do it, say Memo Rec can't do that yet."))
                body.put("contents", contents)
                val o2 = jsonOut(generate(c, body))
                o = o2
                acts = o2.optJSONArray("actions") ?: JSONArray()
            } catch (e: Exception) {}
        }
        return Answer(o.optString("reply").ifBlank { "OK." }, (0 until acts.length()).mapNotNull { acts.optJSONObject(it) })
    }

    /** Short summary of a long memo. */
    fun summarise(c: Context, text: String): String = generate(c, JSONObject()
        .put("contents", JSONArray().put(user("Summarise this memo in the same language it is written in. 3 short bullet points at most, then a line \"To do:\" with any tasks (or \"To do: none\"). Plain text.\n\n$text")))
        .put("generationConfig", JSONObject().put("temperature", 0.3))).trim()

    /** Fixes spelling and short forms, keeps the language and meaning. */
    fun tidy(c: Context, text: String): String = generate(c, JSONObject()
        .put("contents", JSONArray().put(user("Tidy up this note. Keep the same language (Malay, English or mixed) and the same meaning. " +
            "Fix spelling, expand short forms (e.g. x→tak, sy→saya, dgn→dengan, utk→untuk, yg→yang), fix capital letters and punctuation. " +
            "Don't add anything. Reply with the tidied note only.\n\n$text")))
        .put("generationConfig", JSONObject().put("temperature", 0.2))).trim().removeSurrounding("\"")

    data class Receipt(val total: Double?, val shop: String, val date: Long?, val category: String?)

    /** Reads a receipt photo. */
    fun receipt(c: Context, path: String): Receipt {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= 1200 || o.outHeight / (s * 2) >= 1600) s *= 2
        val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s }) ?: throw AiException("Can't read the photo")
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 80, bos)
        val cats = Categories.all(c).filter { it.kind == Categories.EXPENSE }.joinToString(", ") { it.name }
        val prompt = "This is a receipt photo from Malaysia. Reply ONLY JSON: {\"total\": number (the final amount paid in RM, or null), " +
            "\"shop\": \"shop name\", \"date\": \"yyyy-MM-dd or empty\", \"category\": \"best of: $cats, or empty\"}"
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray()
            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP))))
            .put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("temperature", 0.1))
        val j = jsonOut(generate(c, body))
        val total = if (j.isNull("total")) null else j.optDouble("total").takeIf { !it.isNaN() && it > 0 }
        val date = j.optString("date").takeIf { it.length == 10 }?.let {
            try { SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(it)?.time?.plus(12 * 3_600_000L) } catch (e: Exception) { null }
        }
        return Receipt(total, j.optString("shop"), date, j.optString("category").takeIf { it.isNotBlank() })
    }

    // ---------------- doing what the AI suggested ----------------

    fun describe(c: Context, a: JSONObject): String = if (AiTools.handles(a)) AiTools.describe(c, a) else when (a.optString("type")) {
        "task" -> "☑ Task: " + a.optString("text") + (parseTime(a.optString("time"))?.let { " · ⏰ " + Reminders.format(it) } ?: "")
        "expense" -> (if (a.optString("flow") == "income") "💰 Income " else "💸 Spend ") + "RM%.2f".format(Locale.US, a.optDouble("amount", 0.0)) +
            listOfNotNull(a.optString("note").takeIf { it.isNotBlank() }, a.optString("category").takeIf { it.isNotBlank() }, a.optString("wallet").takeIf { it.isNotBlank() })
                .joinToString(" · ", prefix = " · ")
        "checklist" -> "☑ Checklist: " + a.optString("title") + " (" + (a.optJSONArray("items")?.length() ?: 0) + " items)" +
            (parseTime(a.optString("time"))?.let { " · ⏰ " + Reminders.format(it) } ?: "")
        "done", "undone", "move", "edit", "delete" -> {
            val m = target(c, a)
            val name = m?.let { "“" + ShareUtil.title(it).take(40) + "”" } ?: "(not found #${a.optString("id")})"
            when (a.optString("type")) {
                "done" -> "✅ Mark done: $name"
                "undone" -> "↩ Reopen: $name"
                "move" -> "⏰ Move $name → " + (parseTime(a.optString("time"))?.let { Reminders.format(it) } ?: "no date")
                "edit" -> "✏️ Edit $name → " + a.optString("text").take(60)
                else -> "🗑 Delete $name"
            }
        }
        else -> "📝 Memo: " + a.optString("text")
    }

    private fun repeatOf(s: String) = when (s.lowercase().trim()) {
        "daily", "weekly", "monthly", "yearly" -> s.lowercase().trim()
        else -> ""
    }

    private fun parseTime(s: String): Long? {
        if (s.isBlank()) return null
        for (fmt in listOf("yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd")) {
            try { return SimpleDateFormat(fmt, Locale.US).parse(s)?.time } catch (e: Exception) {}
        }
        return null
    }

    fun autoAdd(c: Context) = p(c).getBoolean("ai_auto", true)
    fun speakAnswers(c: Context) = p(c).getBoolean("ai_speak", true)

    // ---------------- saved chat ----------------

    fun loadHistory(c: Context): MutableList<Turn> = try {
        val a = JSONArray(p(c).getString("ai_history", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Turn(o.optBoolean("u"), o.optString("t")) } }.toMutableList()
    } catch (e: Exception) { mutableListOf() }

    fun saveHistory(c: Context, h: List<Turn>) {
        val a = JSONArray()
        h.takeLast(40).forEach { a.put(JSONObject().put("u", it.fromUser).put("t", it.text)) }
        p(c).edit().putString("ai_history", a.toString()).apply()
    }

    /** Buttons that fit the moment. */
    fun suggestions(c: Context): List<String> {
        val out = mutableListOf<String>()
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val tasks = Tasks.todayList(c)
        val overdue = tasks.count { it.overdue && it.dueAt < Tasks.dayStart(System.currentTimeMillis()) }
        if (overdue > 0) out += "⚠️ $overdue tertunggak — mana dulu?"
        if (hour < 12) out += "☀️ Plan my day"
        if (hour >= 18) out += "💸 Belanja hari ni berapa?"
        if (hour >= 18) out += "📅 Esok ada apa?"
        if (tasks.isNotEmpty() && overdue == 0) out += "📋 Task hari ni apa?"
        out += "💰 Belanja bulan ni?"
        if (java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK) == java.util.Calendar.SUNDAY) out += "📊 Ringkaskan minggu ni"
        out += "⛽ Minyak bulan ni berapa?"
        return out.distinct()
    }

    /** Undo for something [apply] added. */
    private fun removeNew(c: Context, id: Long) {
        val db = MemoDb(c)
        val m = db.get(id) ?: return
        Reminders.cancel(c, m)
        db.delete(m)
        Tasks.changed(c)
    }

    /** Puts a memo back exactly as it was before an edit action. */
    private fun putBack(c: Context, old: Memo) {
        val db = MemoDb(c)
        db.get(old.id)?.let { Reminders.cancel(c, it) }
        if (old.deletedAt == 0L) db.restore(old)
        db.update(old)
        if (old.remindAt > System.currentTimeMillis() && old.doneAt == 0L) Reminders.schedule(c, old)
        Tasks.changed(c)
    }

    /** Does one action. Returns a short confirmation and a way to undo it (null = failed). */
    fun apply(c: Context, a: JSONObject): Pair<String, (() -> Unit)?> {
        if (AiTools.handles(a)) return AiTools.apply(c, a)
        if (isEdit(a)) {
            val m = target(c, a) ?: return "Not found" to null
            RecentTouch.touch(c, m.id)
            val db = MemoDb(c)
            val msg = when (a.optString("type")) {
                "done" -> { Tasks.setDone(c, m, true); "Marked done" }
                "undone" -> { Tasks.setDone(c, m, false); "Reopened" }
                "move" -> {
                    val t = parseTime(a.optString("time"))
                    if (t == null) Tasks.clearDate(c, m) else Tasks.moveTo(c, m, t)
                    "Moved"
                }
                "edit" -> {
                    val txt = a.optString("text").trim()
                    if (txt.isEmpty()) return "Skipped (no text)" to null
                    db.update(m.copy(text = txt)); Tasks.changed(c); "Edited"
                }
                else -> { Reminders.cancel(c, m); db.toTrash(m); Tasks.changed(c); "Moved to trash" }
            }
            return msg to { putBack(c, m) }
        }
        val (msg, id) = create(c, a)
        id?.let { RecentTouch.touch(c, it) }
        return msg to id?.let { nid -> { removeNew(c, nid) } }
    }

    private fun create(c: Context, a: JSONObject): Pair<String, Long?> {
        val db = MemoDb(c)
        return when (a.optString("type")) {
            "task" -> {
                val t = parseTime(a.optString("time"))?.takeIf { it > System.currentTimeMillis() - 60_000 } ?: 0L
                val m = db.insert(Memo(type = MemoType.TEXT, text = a.optString("text").ifBlank { "Task" }, task = true, dueAt = t, remindAt = t,
                    repeat = repeatOf(a.optString("repeat")).takeIf { t > 0 } ?: ""))
                if (t > 0) Reminders.schedule(c, m)
                Tasks.changed(c)
                "Task added" to m.id
            }
            "expense" -> {
                val amt = a.optDouble("amount", 0.0)
                if (amt <= 0) return "Skipped (no amount)" to null
                val income = a.optString("flow") == "income"
                val cat = Categories.all(c).firstOrNull { it.name.equals(a.optString("category"), true) }?.name
                    ?: SmartGuess.guess(c, a.optString("note"), income) ?: ""
                val wallet = db.wallets().firstOrNull { it.name.equals(a.optString("wallet"), true) }?.name ?: ""
                val day = parseTime(a.optString("date"))
                val rep = repeatOf(a.optString("repeat"))
                val now = System.currentTimeMillis()
                // past day: keep it on that day at noon; repeating bill: due on that day
                val created = if (day != null && day < Tasks.dayStart(now)) day + 12 * 3_600_000L else now
                val m = db.insert(Memo(type = MemoType.TEXT, text = a.optString("note").ifBlank { cat.ifBlank { if (income) "Income" else "Expense" } },
                    amount = amt, flow = if (income) 1 else -1, tag = cat, wallet = wallet, createdAt = created,
                    repeat = rep, dueAt = if (rep.isNotEmpty()) (day?.let { it + 9 * 3_600_000L } ?: now) else 0L))
                if (!income) Budget.check(c, cat, amt)
                "Saved RM%.2f".format(Locale.US, amt) to m.id
            }
            "checklist" -> {
                val arr = a.optJSONArray("items") ?: JSONArray()
                val items = (0 until arr.length()).map { Checklist.Item(arr.optString(it), false) }.filter { it.text.isNotBlank() }
                if (items.isEmpty()) return "Skipped (empty list)" to null
                val t = parseTime(a.optString("time"))?.takeIf { it > System.currentTimeMillis() - 60_000 } ?: 0L
                val m = db.insert(Memo(type = MemoType.CHECK, text = a.optString("title").ifBlank { "Checklist" },
                    extra = Checklist.extra(items), dueAt = t, remindAt = t, task = t > 0))
                if (t > 0) Reminders.schedule(c, m)
                Tasks.changed(c)
                "Checklist added" to m.id
            }
            else -> {
                val m = db.insert(Memo(type = MemoType.TEXT, text = a.optString("text").ifBlank { return "Skipped" to null }))
                "Memo saved" to m.id
            }
        }
    }
}


/** Memos changed or added just now (e.g. by the AI), so Home's Recent activity shows them on top. */
object RecentTouch {
    private const val KEEP = 3 * 86_400_000L
    private fun p(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun touch(c: Context, id: Long) {
        val now = System.currentTimeMillis()
        val m = all(c).filter { now - it.value < KEEP }.toMutableMap()
        m[id] = now
        val o = JSONObject()
        m.entries.sortedByDescending { it.value }.take(60).forEach { o.put(it.key.toString(), it.value) }
        p(c).edit().putString("recent_touch", o.toString()).apply()
    }

    fun all(c: Context): Map<Long, Long> = try {
        val o = JSONObject(p(c).getString("recent_touch", "{}") ?: "{}")
        o.keys().asSequence().mapNotNull { k -> k.toLongOrNull()?.let { it to o.getLong(k) } }.toMap()
    } catch (e: Exception) { emptyMap() }
}
