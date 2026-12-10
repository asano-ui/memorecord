package com.memorec.app

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Typeface
import android.location.Geocoder
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

// =====================================================================
//  Share to Memo Rec (from WhatsApp, Gallery, Chrome…)
// =====================================================================

class ShareReceiveActivity : QuickBaseActivity() {
    private lateinit var input: EditText
    private val files = mutableListOf<Pair<String, String>>() // path to memo type

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quick_share)
        input = findViewById(R.id.input)
        val preview = findViewById<ImageView>(R.id.preview)
        val info = findViewById<TextView>(R.id.shareInfo)

        val text = listOfNotNull(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getStringExtra(Intent.EXTRA_TEXT))
            .filter { it.isNotBlank() }.distinct().joinToString("\n")
        input.setText(text)
        val uris = mutableListOf<Uri>()
        @Suppress("DEPRECATION")
        if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris += it }
        } else (intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { uris += it }

        if (uris.isNotEmpty()) {
            info.text = "Copying…"
            Thread {
                for (u in uris.take(20)) try {
                    val mime = contentResolver.getType(u) ?: intent.type ?: ""
                    val video = mime.startsWith("video/")
                    val ext = if (video) "mp4" else "jpg"
                    val f = File(MemoDb.memoDir(this), "shared_${System.currentTimeMillis()}_${files.size}.$ext")
                    contentResolver.openInputStream(u)?.use { inp -> FileOutputStream(f).use { inp.copyTo(it) } }
                    synchronized(files) { files += f.absolutePath to if (video) MemoType.VIDEO else MemoType.PHOTO }
                } catch (e: Exception) {
                }
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    info.text = when {
                        files.isEmpty() -> "Couldn't copy the file"
                        files.size == 1 -> if (files[0].second == MemoType.VIDEO) "🎬 Video" else "🖼 Photo"
                        else -> "${files.size} items — each becomes its own memo"
                    }
                    files.firstOrNull { it.second == MemoType.PHOTO }?.let { preview.setImageBitmap(ImageUtil.loadThumb(it.first, 600)); preview.visibility = View.VISIBLE }
                    files.firstOrNull { it.second == MemoType.VIDEO }?.let { ImageUtil.videoThumb(it.first)?.let { b -> preview.setImageBitmap(b); preview.visibility = View.VISIBLE } }
                }
            }.start()
        } else info.visibility = View.GONE

        setupExtras { action -> save(action) }
    }

    private fun save(action: Action) {
        val t = input.text.toString().trim()
        if (files.isEmpty()) {
            if (t.isEmpty()) { input.error = "Nothing to save"; return }
            complete(Memo(type = MemoType.TEXT, text = t), action)
            return
        }
        // extra files become their own memos with the same text; the first goes through the normal save
        val db = MemoDb(this)
        val tag = selected?.name ?: ""
        for ((path, type) in files.drop(1)) db.insert(Memo(type = type, text = t, path = path, tag = tag))
        val (p, type) = files[0]
        complete(Memo(type = type, text = t, path = p), action)
    }

    override fun onCancel() {
        files.forEach { File(it.first).delete() }
        finish()
    }
}

// =====================================================================
//  Checklist memos
// =====================================================================

object Checklist {
    data class Item(var text: String, var done: Boolean)

    fun items(m: Memo): MutableList<Item> = try {
        val a = JSONObject(m.extra.ifBlank { "{}" }).optJSONArray("items") ?: JSONArray()
        (0 until a.length()).map { i -> a.getJSONObject(i).let { Item(it.optString("t"), it.optBoolean("d")) } }.toMutableList()
    } catch (e: Exception) {
        mutableListOf()
    }

    fun extra(items: List<Item>): String =
        JSONObject().put("items", JSONArray().apply { items.forEach { put(JSONObject().put("t", it.text).put("d", it.done)) } }).toString()

    fun summary(m: Memo, max: Int = 8): String {
        val it = items(m)
        if (it.isEmpty()) return ""
        val lines = it.take(max).map { (if (it.done) "☑ " else "☐ ") + it.text }
        return lines.joinToString("\n") + (if (it.size > max) "\n… +${it.size - max} more" else "") +
            "\n${it.count { x -> x.done }}/${it.size} done"
    }
}

/** New checklist, or open one (extra "id") to tick items. */
class QuickChecklistActivity : ThemedActivity() {
    override fun themeRes() = ThemeManager.quickStyle(this)

    private lateinit var title: EditText
    private lateinit var list: LinearLayout
    private val items = mutableListOf<Checklist.Item>()
    private var memo: Memo? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getLongExtra("id", -1)
        memo = if (id > 0) MemoDb(this).get(id) else null
        memo?.let { items += Checklist.items(it) }

        val scrim = FrameLayout(this)
        scrim.setBackgroundColor(ContextCompat.getColor(this, R.color.scrim))
        scrim.setOnClickListener { saveAndClose() }
        val scroll = ScrollView(this)
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundResource(R.drawable.bg_card)
        card.isClickable = true
        val p = Ui.dp(this, 16)
        card.setPadding(p, p, p, p)
        scroll.addView(card)
        scrim.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            setMargins(Ui.dp(this@QuickChecklistActivity, 16), Ui.dp(this@QuickChecklistActivity, 30), Ui.dp(this@QuickChecklistActivity, 16), Ui.dp(this@QuickChecklistActivity, 30))
        })
        setContentView(scrim)

        val h = TextView(this, null, 0, R.style.Memo_Heading)
        h.text = "// CHECKLIST"
        card.addView(h)
        title = Ui.field(card, "Title, e.g. Shopping list", memo?.text?.lines()?.firstOrNull() ?: "") {}
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        card.addView(list, Ui.lp(this, 6))
        val add = Ui.field(card, "＋ Add item, press Enter for the next", "") {}
        add.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        add.imeOptions = EditorInfo.IME_ACTION_NEXT
        add.setOnEditorActionListener { v, actionId, ev ->
            if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_DONE || ev?.keyCode == KeyEvent.KEYCODE_ENTER) {
                val t = v.text.toString().trim()
                if (t.isNotEmpty()) {
                    // pasting several lines adds several items
                    t.lines().map { it.trim().trimStart('-', '•', '*', ' ') }.filter { it.isNotEmpty() }.forEach { items += Checklist.Item(it, false) }
                    v.text = ""
                    render()
                }
                true
            } else false
        }
        val row = LinearLayout(this)
        row.gravity = Gravity.END
        val clear = com.google.android.material.button.MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle)
        clear.text = "Remove ticked"
        clear.setOnClickListener { items.removeAll { it.done }; render() }
        row.addView(clear)
        val save = com.google.android.material.button.MaterialButton(this)
        save.text = "Save"
        save.setOnClickListener { saveAndClose() }
        row.addView(save)
        card.addView(row, Ui.lp(this, 10))
        render()
        if (memo == null) add.requestFocus()
    }

    private fun render() {
        list.removeAllViews()
        items.forEachIndexed { i, it ->
            val r = LinearLayout(this)
            r.gravity = Gravity.CENTER_VERTICAL
            val cb = CheckBox(this)
            cb.isChecked = it.done
            cb.text = it.text
            cb.textSize = 16f
            cb.setTextColor(c(if (it.done) R.attr.mrText2 else R.attr.mrText))
            cb.paintFlags = if (it.done) cb.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG else cb.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            cb.setOnCheckedChangeListener { _, on -> it.done = on; Ui.haptic(cb); render() }
            r.addView(cb, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val del = ImageButton(this)
            del.setImageResource(R.drawable.ic_close)
            del.imageTintList = android.content.res.ColorStateList.valueOf(c(R.attr.mrText2))
            del.background = null
            del.setOnClickListener { items.removeAt(i); render() }
            r.addView(del, LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)))
            list.addView(r)
        }
    }

    private fun saveAndClose() {
        val t = title.text.toString().trim().ifBlank { "Checklist" }
        val db = MemoDb(this)
        val m = memo
        if (m == null) {
            if (items.isNotEmpty()) {
                db.insert(Memo(type = MemoType.CHECK, text = t, extra = Checklist.extra(items)))
                Toast.makeText(this, "Checklist saved", Toast.LENGTH_SHORT).show()
            }
        } else db.update(m.copy(text = t, extra = Checklist.extra(items)))
        finish()
    }

    override fun onBackPressed() {
        saveAndClose()
    }
}

// =====================================================================
//  Trash (30 days)
// =====================================================================

class TrashActivity : ThemedActivity() {
    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scroll)
        findViewById<TextView>(R.id.screenTitle).text = "Trash"
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.bottomNav).visibility = View.GONE
        root = findViewById(R.id.container)
        build()
    }

    private fun build() {
        root.removeAllViews()
        val db = MemoDb(this)
        val list = db.trash()
        Ui.hint(root, "Deleted memos stay here for 30 days, then they're removed for good.").setPadding(0, Ui.dp(this, 6), 0, 0)
        if (list.isEmpty()) {
            Ui.text(root, "Trash is empty", 16f, bold = true).setPadding(0, Ui.dp(this, 30), 0, 0)
            return
        }
        val df = SimpleDateFormat("d MMM", Locale.ENGLISH)
        for (m in list) {
            val card = Ui.card(root)
            Ui.text(card, ShareUtil.title(m), 15f, bold = true)
            val days = 30 - ((System.currentTimeMillis() - m.deletedAt) / 86_400_000L)
            Ui.hint(card, MemoType.label(m.type) + (m.amount?.let { " · " + ShareUtil.signed(m) } ?: "") +
                " · deleted ${df.format(Date(m.deletedAt))} · gone in $days days")
            val row = LinearLayout(this)
            card.addView(row)
            val restore = com.google.android.material.button.MaterialButton(this)
            restore.text = "Restore"
            restore.setOnClickListener {
                db.restore(m)
                if (m.remindAt > System.currentTimeMillis()) Reminders.schedule(this, m)
                if (m.geo.isNotBlank()) GeoReminders.register(this, m)
                build()
            }
            row.addView(restore)
            val del = com.google.android.material.button.MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle)
            del.text = "Delete forever"
            del.setOnClickListener { db.delete(m); build() }
            row.addView(del, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = Ui.dp(this@TrashActivity, 8) })
        }
        Ui.button(root, "Empty trash", outlined = true, icon = R.drawable.ic_delete) {
            MaterialAlertDialogBuilder(this).setTitle("Empty trash?").setMessage("${list.size} memo(s) will be deleted for good.")
                .setPositiveButton("Delete all") { _, _ -> list.forEach { db.delete(it) }; build() }
                .setNegativeButton("Cancel", null).show()
        }
    }
}

// =====================================================================
//  Place reminders ("remind me when I reach Shell Kajang")
// =====================================================================

object GeoReminders {
    private fun pi(ctx: Context, id: Long): PendingIntent {
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_UPDATE_CURRENT
        return PendingIntent.getBroadcast(ctx, 600_000 + id.toInt(), Intent(ctx, GeoReceiver::class.java).putExtra("id", id), flags)
    }

    fun has(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun hasBackground(ctx: Context) = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun register(ctx: Context, m: Memo) {
        if (m.geo.isBlank() || !has(ctx)) return
        val g = try { JSONObject(m.geo) } catch (e: Exception) { return }
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return
        try {
            lm.addProximityAlert(g.getDouble("lat"), g.getDouble("lng"), g.optDouble("r", 200.0).toFloat(), -1, pi(ctx, m.id))
        } catch (e: SecurityException) {
        } catch (e: Exception) {
        }
    }

    fun remove(ctx: Context, m: Memo) {
        try { ctx.getSystemService(LocationManager::class.java)?.removeProximityAlert(pi(ctx, m.id)) } catch (e: Exception) {}
    }

    fun registerAll(ctx: Context) = MemoDb(ctx).withGeo().forEach { register(ctx, it) }

    fun json(lat: Double, lng: Double, name: String, r: Int = 200): String =
        JSONObject().put("lat", lat).put("lng", lng).put("r", r).put("name", name).toString()

    fun name(m: Memo): String = try { JSONObject(m.geo).optString("name") } catch (e: Exception) { "" }

    /** Menu flow: here / search a place / remove. */
    fun pick(a: ThemedActivity, m: Memo, done: () -> Unit) {
        if (!has(a)) {
            ActivityCompat.requestPermissions(a, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 71)
            Toast.makeText(a, "Allow location, then try again", Toast.LENGTH_LONG).show()
            return
        }
        val opts = mutableListOf("📍 Where I am now", "🔎 Search a place…")
        if (m.geo.isNotBlank()) opts += "✕ Remove place reminder"
        MaterialAlertDialogBuilder(a).setTitle("Remind me when I arrive at…")
            .setItems(opts.toTypedArray()) { _, i ->
                val db = MemoDb(a)
                when (i) {
                    0 -> {
                        var got = false
                        Toast.makeText(a, "Finding where you are…", Toast.LENGTH_SHORT).show()
                        LocationHelper.fetch(a) { loc ->
                            if (got) return@fetch
                            got = true
                            set(a, m, json(loc.latitude, loc.longitude, "this place"), done)
                        }
                    }
                    1 -> search(a, m, done)
                    else -> { remove(a, m); db.update(m.copy(geo = "")); done() }
                }
            }.show()
    }

    private fun search(a: ThemedActivity, m: Memo, done: () -> Unit) {
        val b = LinearLayout(a)
        b.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(a, 20)
        b.setPadding(p, 0, p, 0)
        val f = Ui.field(b, "e.g. Shell Kajang, Mydin Seri Kembangan", "") {}
        MaterialAlertDialogBuilder(a).setTitle("Search a place").setView(b)
            .setPositiveButton("Search") { _, _ ->
                val q = f.text.toString().trim()
                if (q.isEmpty()) return@setPositiveButton
                Thread {
                    val found = try {
                        @Suppress("DEPRECATION")
                        Geocoder(a, Locale("ms", "MY")).getFromLocationName(q, 5) ?: emptyList()
                    } catch (e: Exception) { emptyList() }
                    a.runOnUiThread {
                        if (found.isEmpty()) { Toast.makeText(a, "Place not found. Try adding the town name.", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                        val labels = found.map { ad -> (0..ad.maxAddressLineIndex).joinToString(", ") { ad.getAddressLine(it) }.ifBlank { q } }
                        MaterialAlertDialogBuilder(a).setTitle("Which one?")
                            .setItems(labels.toTypedArray()) { _, i ->
                                set(a, m, json(found[i].latitude, found[i].longitude, q), done)
                            }.show()
                    }
                }.start()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun set(a: ThemedActivity, m: Memo, geo: String, done: () -> Unit) {
        val u = m.copy(geo = geo)
        MemoDb(a).update(u)
        register(a, u)
        Toast.makeText(a, "📍 I'll remind you when you arrive (within 200 m)", Toast.LENGTH_LONG).show()
        if (!hasBackground(a)) {
            MaterialAlertDialogBuilder(a).setTitle("Allow location all the time?")
                .setMessage("So the reminder works when Memo Rec is closed, choose \"Allow all the time\" on the next screen.")
                .setPositiveButton("OK") { _, _ ->
                    if (Build.VERSION.SDK_INT >= 29) ActivityCompat.requestPermissions(a, arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 72)
                }.setNegativeButton("Not now", null).show()
        }
        done()
    }
}

class GeoReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (!intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, false)) return
        val db = MemoDb(ctx)
        val m = db.get(intent.getLongExtra("id", -1)) ?: return
        if (m.geo.isBlank() || m.deletedAt > 0) return
        val place = GeoReminders.name(m)
        GeoReminders.remove(ctx, m)
        db.update(m.copy(geo = ""))
        Reminders.showNotification(ctx, m.copy(text = "📍 ${place.ifBlank { "You've arrived" }}\n" + m.text))
    }
}

// =====================================================================
//  Templates for text memos
// =====================================================================

object Templates {
    private val BUILT_IN = listOf(
        "🔧 Car service" to "Car service\nDate: \nWorkshop: \nMileage (km): \nWork done: \nCost: RM \nNext service at (km): ",
        "📝 Meeting notes" to "Meeting: \nWith: \nPoints:\n- \nTo do:\n- ",
        "💸 Expense" to "Bought: \nWhere: \nAmount: RM \nPaid with: ",
        "📅 Daily log" to "Today:\n- \nProblems:\n- \nTomorrow:\n- ",
        "👤 Contact" to "Name: \nPhone: \nAddress: \nNote: ",
        "🏥 Clinic visit" to "Clinic: \nDoctor: \nReason: \nMedicine: \nNext visit: "
    )

    private fun custom(c: Context): MutableList<Pair<String, String>> = try {
        val a = JSONArray(c.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("templates", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> o.getString("n") to o.getString("t") } }.toMutableList()
    } catch (e: Exception) { mutableListOf() }

    private fun saveCustom(c: Context, list: List<Pair<String, String>>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("n", it.first).put("t", it.second)) }
        Prefs.setString(c, "templates", a.toString())
    }

    fun pick(a: ThemedActivity, current: String, insert: (String) -> Unit) {
        val custom = custom(a)
        val all = custom.map { "⭐ " + it.first to it.second } + BUILT_IN
        val labels = all.map { it.first } + listOfNotNull(
            if (current.isNotBlank()) "＋ Save what I typed as a template" else null,
            if (custom.isNotEmpty()) "🗑 Delete one of my templates" else null
        )
        MaterialAlertDialogBuilder(a).setTitle("Templates")
            .setItems(labels.toTypedArray()) { _, i ->
                when {
                    i < all.size -> insert(all[i].second)
                    labels[i].startsWith("＋") -> {
                        val b = LinearLayout(a)
                        b.orientation = LinearLayout.VERTICAL
                        b.setPadding(Ui.dp(a, 20), 0, Ui.dp(a, 20), 0)
                        val f = Ui.field(b, "Template name", current.lines().first().take(24)) {}
                        MaterialAlertDialogBuilder(a).setTitle("Save template").setView(b)
                            .setPositiveButton("Save") { _, _ ->
                                custom += f.text.toString().trim().ifBlank { "My template" } to current
                                saveCustom(a, custom)
                                Toast.makeText(a, "Template saved", Toast.LENGTH_SHORT).show()
                            }.setNegativeButton("Cancel", null).show()
                    }
                    else -> MaterialAlertDialogBuilder(a).setTitle("Delete which?")
                        .setItems(custom.map { it.first }.toTypedArray()) { _, j -> custom.removeAt(j); saveCustom(a, custom) }.show()
                }
            }.show()
    }
}

// =====================================================================
//  Voice search ("fuel last week")
// =====================================================================

object VoiceSearch {
    data class Result(val tag: String?, val from: Long?, val to: Long?, val label: String?, val rest: String)

    fun parse(ctx: Context, said: String): Result {
        var t = " " + said.lowercase(Locale.ROOT) + " "
        val day = 86_400_000L
        val today = ShareUtil.startOfToday()
        val cal = java.util.Calendar.getInstance()
        val weekStart = java.util.Calendar.getInstance().apply {
            timeInMillis = today; firstDayOfWeek = java.util.Calendar.MONDAY
            set(java.util.Calendar.DAY_OF_WEEK, java.util.Calendar.MONDAY)
        }.timeInMillis.let { if (it > today) it - 7 * day else it }
        val monthStart = Budget.monthStart()
        val lastMonth = java.util.Calendar.getInstance().apply { timeInMillis = monthStart; add(java.util.Calendar.MONTH, -1) }.timeInMillis
        val ranges = listOf(
            listOf(" today ", " hari ini ") to Triple(today, today + day, "Today"),
            listOf(" yesterday ", " semalam ") to Triple(today - day, today, "Yesterday"),
            listOf(" this week ", " minggu ini ") to Triple(weekStart, today + day, "This week"),
            listOf(" last week ", " minggu lepas ", " minggu lalu ") to Triple(weekStart - 7 * day, weekStart, "Last week"),
            listOf(" this month ", " bulan ini ") to Triple(monthStart, today + day, "This month"),
            listOf(" last month ", " bulan lepas ", " bulan lalu ") to Triple(lastMonth, monthStart, "Last month")
        )
        var from: Long? = null
        var to: Long? = null
        var label: String? = null
        for ((words, r) in ranges) {
            val w = words.firstOrNull { t.contains(it) } ?: continue
            from = r.first; to = r.second; label = r.third
            t = t.replace(w, " ")
            break
        }
        cal.timeInMillis = System.currentTimeMillis()
        var tag: String? = null
        for (c in Categories.all(ctx)) {
            val n = " " + c.name.lowercase(Locale.ROOT) + " "
            if (t.contains(n)) { tag = c.name; t = t.replace(n, " "); break }
        }
        if (tag == null) SmartGuess.guess(ctx, t)?.let { g ->
            tag = g
            SmartGuess.tokens(t).firstOrNull()?.let { w -> t = t.replace(" $w ", " ") }
        }
        val rest = t.replace(Regex("\\b(show|find|cari|tunjuk|my|memo|memos|semua|all)\\b"), " ").replace(Regex("\\s+"), " ").trim()
        return Result(tag, from, to, label, rest)
    }
}

// =====================================================================
//  Automatic daily backup (whole app incl. encrypted vault)
// =====================================================================

object AutoBackup {
    private const val WORK = "auto_backup"
    private const val KEEP = 7

    fun on(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("auto_backup", true)
    fun folder(c: Context): Uri? = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("backup_tree", null)?.let { Uri.parse(it) }
    fun last(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getLong("backup_last", 0)
    fun lastError(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("backup_error", "") ?: ""

    fun where(c: Context): String = when {
        folder(c) != null -> "the folder you chose"
        Build.VERSION.SDK_INT >= 29 -> "Download/MemoRec on your phone"
        else -> "— choose a folder first"
    }

    fun schedule(c: Context) {
        val wm = WorkManager.getInstance(c)
        if (!on(c)) { wm.cancelUniqueWork(WORK); return }
        val req = PeriodicWorkRequestBuilder<BackupWorker>(24, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true).build())
            .setInitialDelay(2, TimeUnit.HOURS)
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** Makes a backup now and stores it. Returns where it went. */
    fun run(c: Context): String {
        val zip = BackupUtil.export(c)
        val tree = folder(c)
        val where: String
        if (tree != null) {
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val doc = DocumentsContract.createDocument(c.contentResolver, parent, "application/zip", zip.name)
                ?: throw IllegalStateException("Can't write to the backup folder")
            c.contentResolver.openOutputStream(doc)?.use { out -> zip.inputStream().use { it.copyTo(out) } }
            pruneTree(c, tree)
            where = "your folder"
        } else if (Build.VERSION.SDK_INT >= 29) {
            val v = android.content.ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, zip.name)
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/MemoRec")
            }
            val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: throw IllegalStateException("Can't save to Downloads")
            c.contentResolver.openOutputStream(uri)?.use { out -> zip.inputStream().use { it.copyTo(out) } }
            pruneDownloads(c)
            where = "Download/MemoRec"
        } else throw IllegalStateException("Choose a backup folder in Settings")
        zip.delete()
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putLong("backup_last", System.currentTimeMillis()).putString("backup_error", "").apply()
        return where
    }

    private fun pruneTree(c: Context, tree: Uri) {
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val found = mutableListOf<Pair<String, String>>()
        c.contentResolver.query(kids, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cur ->
            while (cur.moveToNext()) {
                val name = cur.getString(1) ?: continue
                if (name.startsWith("MemoRec-backup-") && name.endsWith(".zip")) found += cur.getString(0) to name
            }
        }
        found.sortedByDescending { it.second }.drop(KEEP).forEach { (id, _) ->
            try { DocumentsContract.deleteDocument(c.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, id)) } catch (e: Exception) {}
        }
    }

    private fun pruneDownloads(c: Context) {
        if (Build.VERSION.SDK_INT < 29) return
        val found = mutableListOf<Pair<Long, String>>()
        c.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME),
            "${MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE ?",
            arrayOf("Download/MemoRec%", "MemoRec-backup-%"), null
        )?.use { cur -> while (cur.moveToNext()) found += cur.getLong(0) to (cur.getString(1) ?: "") }
        found.sortedByDescending { it.second }.drop(KEEP).forEach { (id, _) ->
            try { c.contentResolver.delete(android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id), null, null) } catch (e: Exception) {}
        }
    }
}

class BackupWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result = try {
        AutoBackup.run(applicationContext)
        Result.success()
    } catch (e: Exception) {
        applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("backup_error", e.message ?: "failed").apply()
        val n = NotificationCompat.Builder(applicationContext, "backup")
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle("Daily backup didn't work")
            .setContentText(e.message ?: "Open Settings → Backup")
            .setContentIntent(PendingIntent.getActivity(applicationContext, 3131, Intent(applicationContext, SettingsActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true).build()
        try {
            applicationContext.getSystemService(android.app.NotificationManager::class.java)
                .createNotificationChannel(android.app.NotificationChannel("backup", "Backup", android.app.NotificationManager.IMPORTANCE_LOW))
            NotificationManagerCompat.from(applicationContext).notify(3131, n)
        } catch (x: SecurityException) {}
        Result.retry()
    }
}
