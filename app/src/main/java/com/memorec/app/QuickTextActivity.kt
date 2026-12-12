package com.memorec.app

import android.content.ClipboardManager
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.util.Calendar
import java.util.Locale

/** The pop-up for a quick text memo: smart, with options in one row. */
class QuickTextActivity : QuickBaseActivity() {

    private lateinit var input: EditText

    // options picked in the pop-up
    private var asTask = false
    private var urgent = false
    private var project = ""
    private var checklist = false
    private var onlyMe = false
    private var giveTo = ""
    private var photo: File? = null
    private var pendingPhoto: File? = null
    private var beforeTidy: String? = null

    private lateinit var optRow: LinearLayout
    private lateinit var moneyHint: TextView
    private lateinit var suggestRow: LinearLayout
    private lateinit var suggestScroll: HorizontalScrollView
    private var pasteChip: Chip? = null
    private lateinit var thumb: ImageView
    private var expenseDismissed = false
    private val timeChips = mutableListOf<Pair<Chip, Long>>()

    private val dictate = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!text.isNullOrBlank()) {
            val cur = input.text.toString()
            input.setText(if (cur.isBlank()) text else "$cur $text")
            input.setSelection(input.text.length)
        }
    }

    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = pendingPhoto
        if (ok && f != null && f.exists() && f.length() > 0) setPhoto(f) else f?.delete()
    }

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            val f = File(MemoDb.memoDir(this), "photo_${System.currentTimeMillis()}.jpg")
            contentResolver.openInputStream(uri)?.use { inp -> f.outputStream().use { inp.copyTo(it) } }
            setPhoto(f)
        } catch (e: Exception) { Toast.makeText(this, "Couldn't add that photo", Toast.LENGTH_SHORT).show() }
    }

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quick_text)
        input = findViewById(R.id.input)
        asTask = intent.getBooleanExtra("task", false)

        setupExtras { action -> save(action) }
        findViewById<TextView?>(R.id.btnRemind)?.text = "Pick time"

        // header: bigger title
        val speak = findViewById<View>(R.id.btnDictate)
        (speak.parent as? LinearLayout)?.let { head ->
            (head.getChildAt(0) as? TextView)?.apply { textSize = 20f; setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD); letterSpacing = 0f; setTextColor(c(R.attr.mrText)) }
            val t = com.google.android.material.button.MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            t.text = "Template"
            t.setOnClickListener {
                Templates.pick(this, input.text.toString()) { tpl ->
                    input.setText(tpl)
                    input.setSelection(input.text.indexOf(": ").let { i -> if (i >= 0) i + 2 else input.text.length })
                }
            }
            head.addView(t, head.indexOfChild(speak), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
        speak.setOnClickListener {
            try { dictate.launch(Speech.intent(this, "Speak your memo")) } catch (e: Exception) {
                Toast.makeText(this, "Speech-to-text isn't available on this phone", Toast.LENGTH_LONG).show()
            }
        }
        input.minLines = 5

        val card = input.parent as LinearLayout
        var at = card.indexOfChild(input) + 1

        // smart hints under the text
        val dateHint = hintView(c(R.attr.mrAccent))
        card.addView(dateHint, at++)
        dateHint.setOnClickListener {
            smartDates = false
            dateHint.visibility = View.GONE
            Toast.makeText(this, "OK, no reminder from the text", Toast.LENGTH_SHORT).show()
        }
        moneyHint = hintView(c(R.attr.mrWarn))
        card.addView(moneyHint, at++)

        // suggestions: paste + words you use often
        suggestRow = LinearLayout(this)
        suggestScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(suggestRow) }
        card.addView(suggestScroll, at++, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        buildSuggestions()

        // photo preview
        thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE; clipToOutline = true
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(c(R.attr.mrSurface2)) }
            setOnClickListener { MaterialAlertDialogBuilder(this@QuickTextActivity).setMessage("Remove the photo?").setPositiveButton("Remove") { _, _ -> photo?.delete(); photo = null; visibility = View.GONE; buildOptions() }.setNegativeButton("Keep", null).show() }
        }
        card.addView(thumb, at++, LinearLayout.LayoutParams(dp(96), dp(96)).apply { topMargin = dp(8) })

        // options in one row
        optRow = LinearLayout(this)
        card.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(optRow) }, at++, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        buildOptions()

        // quick time chips, above the "Pick time" row
        findViewById<View>(R.id.btnRemind)?.let { rb ->
            val row = rb.parent as LinearLayout
            val extras = row.parent as LinearLayout
            val chips = LinearLayout(this)
            for ((label, t) in quickTimes()) {
                val ch = chip(label, true)
                ch.setOnClickListener {
                    val on = ch.isChecked
                    timeChips.forEach { (o, _) -> if (o !== ch) o.isChecked = false }
                    setReminder(if (on) t else 0L)
                }
                timeChips += ch to t
                chips.addView(ch, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
            }
            extras.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, extras.indexOfChild(row),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }

        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val txt = s?.toString() ?: ""
                if (!smartDates || !Prefs.smartDates(this@QuickTextActivity) || remindAt > 0) dateHint.visibility = View.GONE
                else {
                    val t = TaskParser.parse(txt)
                    dateHint.visibility = if (t == null) View.GONE else View.VISIBLE
                    if (t != null) dateHint.text = "⏰ Reminder: " + Reminders.format(t) + "   ✕ tap to ignore"
                }
                expenseHint(txt)
                pasteChip?.visibility = if (txt.isBlank()) View.VISIBLE else View.GONE
            }
        })
        input.requestFocus()
    }

    private fun hintView(color: Int) = TextView(this).apply {
        textSize = 13.5f; setTextColor(color); visibility = View.GONE; setPadding(dp(2), dp(6), 0, 0)
    }

    private fun chip(text: String, checkable: Boolean): Chip {
        val ch = LayoutInflater.from(this).inflate(R.layout.item_chip, null, false) as Chip
        ch.id = View.generateViewId()
        ch.text = text
        ch.isCheckable = checkable
        return ch
    }

    // ---------------- quick times ----------------

    private fun quickTimes(): List<Pair<String, Long>> {
        fun at(days: Int, h: Int, m: Int = 0) = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, days); set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val now = Calendar.getInstance()
        val h = now.get(Calendar.HOUR_OF_DAY)
        val out = mutableListOf<Pair<String, Long>>()
        if (h < 17) out += "Today 6pm" to at(0, 18) else if (h < 20) out += "Tonight 9pm" to at(0, 21)
        out += "In 1 hour" to (System.currentTimeMillis() + 3_600_000L)
        out += "Tomorrow 9am" to at(1, 9)
        val dow = now.get(Calendar.DAY_OF_WEEK)
        val toSat = ((Calendar.SATURDAY - dow) + 7) % 7
        out += "This weekend" to at(if (toSat == 0 && h >= 10) 7 else toSat, 10)
        val toMon = ((Calendar.MONDAY - dow) + 7) % 7
        out += "Next week" to at(if (toMon == 0) 7 else toMon, 9)
        return out
    }

    // ---------------- "makan 12" → expense ----------------

    private val numRe = Regex("(?i)(?<![\\d:.])(?:rm\\s?)?(\\d{1,5}(?:[.,]\\d{1,2})?)(?![\\d:])(?!\\s?(?:am|pm|pagi|petang|tengahari|malam|ptg|mlm|hb|haribulan|hari|minit|min|jam|km|kg|%|x\\b))")

    private fun expenseHint(txt: String) {
        if (expenseDismissed || checklist || txt.isBlank() || Regex("(?i)\\b(pukul|jam|pkl)\\s*\\d").containsMatchIn(txt)) { moneyHint.visibility = View.GONE; return }
        val m = numRe.find(txt)
        val v = m?.groupValues?.get(1)?.replace(",", ".")?.toDoubleOrNull()
        if (v == null || v <= 0) { moneyHint.visibility = View.GONE; return }
        val income = Regex("(?i)\\b(dapat|terima|gaji|income|received|komisen|tip)\\b").containsMatchIn(txt)
        val cat = SmartGuess.guess(this, txt, income)
        moneyHint.text = "💸 Save as ${if (income) "income" else "expense"} ${ShareUtil.money(v)}" + (cat?.let { " · " + Categories.label(this, it) } ?: "") + "?   Tap · ✕ hold to ignore"
        moneyHint.visibility = View.VISIBLE
        moneyHint.setOnClickListener {
            val name = cat ?: Categories.all(this).firstOrNull { it.kind == (if (income) Categories.INCOME else Categories.EXPENSE) }?.name
            if (name == null || !selectCategory(name)) { Toast.makeText(this, "Make an expense category first", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            setAmount(v)
            moneyHint.text = "✓ ${if (income) "Income" else "Expense"} ${ShareUtil.money(v)} · ${Categories.label(this, name)}"
            moneyHint.setOnClickListener(null)
        }
        moneyHint.setOnLongClickListener { expenseDismissed = true; moneyHint.visibility = View.GONE; true }
    }

    // ---------------- suggestions ----------------

    private fun buildSuggestions() {
        suggestRow.removeAllViews()
        val p = chip("📋 Paste", false).apply { visibility = View.GONE }
        suggestRow.addView(p, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        pasteChip = p
        val since = System.currentTimeMillis() - 90L * 86_400_000L
        val counts = HashMap<String, Pair<Int, Long>>()
        try {
            for (m in MemoDb(this).since(since)) {
                if (m.type != MemoType.TEXT && m.type != MemoType.VOICE) continue
                val t = m.text.trim()
                if (t.isEmpty() || t.length > 32 || t.contains('\n') || t.startsWith("Summary:")) continue
                val k = t.replaceFirstChar { it.uppercase() }
                val old = counts[k]
                counts[k] = ((old?.first ?: 0) + 1) to maxOf(old?.second ?: 0L, m.createdAt)
            }
        } catch (_: Exception) {}
        val top = counts.entries.sortedWith(compareByDescending<Map.Entry<String, Pair<Int, Long>>> { it.value.first }.thenByDescending { it.value.second }).take(8)
        for (e in top) {
            val ch = chip("↺ " + e.key, false)
            ch.setOnClickListener { input.setText(e.key); input.setSelection(input.text.length) }
            suggestRow.addView(ch, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        suggestScroll.visibility = if (top.isEmpty()) View.GONE else View.VISIBLE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        // the clipboard can only be read while the window has focus
        val clip = try { getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim() } catch (e: Exception) { null }
        val p = pasteChip ?: return
        if (clip.isNullOrBlank() || clip.length > 3000) { p.visibility = View.GONE; return }
        p.text = "📋 Paste: " + clip.replace("\n", " ").take(24) + if (clip.length > 24) "…" else ""
        p.visibility = if (input.text.isBlank()) View.VISIBLE else View.GONE
        suggestScroll.visibility = View.VISIBLE
        p.setOnClickListener { input.setText(clip); input.setSelection(input.text.length) }
    }

    // ---------------- options row ----------------

    private fun buildOptions() {
        optRow.removeAllViews()
        fun opt(label: String, on: Boolean, click: (Chip) -> Unit) {
            val ch = chip(label, true)
            ch.isChecked = on
            ch.setOnClickListener { Ui.haptic(it); click(ch) }
            optRow.addView(ch, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        opt("☑ Task", asTask) { asTask = it.isChecked }
        opt("🔥 Urgent", urgent) { urgent = it.isChecked; if (urgent && !asTask) { asTask = true; buildOptions() } }
        opt(if (project.isBlank()) "📁 Project" else "📁 $project", project.isNotBlank()) { pickProject() }
        opt("☰ Checklist", checklist) {
            checklist = it.isChecked
            input.hint = if (checklist) "One item per line…\n(first line ending with : is the title)" else "Type your memo…"
            expenseHint(input.text.toString())
        }
        opt(if (photo == null) "📷 Photo" else "📷 Change photo", photo != null) { it.isChecked = photo != null; addPhoto() }
        if (Partner.hasPartner(this)) {
            opt("🔒 Only me", onlyMe) { onlyMe = it.isChecked; if (onlyMe && giveTo.isNotBlank()) { giveTo = ""; buildOptions() } }
            val pn = Partner.partners(this).entries.firstOrNull()
            if (pn != null) opt("👉 Give to ${pn.value.ifBlank { "partner" }}", giveTo.isNotBlank()) {
                giveTo = if (it.isChecked) pn.key else ""
                if (giveTo.isNotBlank()) { onlyMe = false; asTask = true; buildOptions() }
            }
        }
        if (Ai.ready(this)) opt(if (beforeTidy != null) "↩ Undo tidy" else "✨ Tidy up", false) { it.isChecked = false; tidy() }
    }

    private fun pickProject() {
        val names = try { MemoDb(this).projects() } catch (e: Exception) { emptyList() }
        val opts = names.map { (if (it == project) "✓ " else "📁 ") + it } + listOfNotNull("＋ New project…", if (project.isNotBlank()) "✕ No project" else null)
        MaterialAlertDialogBuilder(this).setTitle("Project").setItems(opts.toTypedArray()) { _, i ->
            when {
                i < names.size -> { project = names[i]; buildOptions() }
                i == names.size -> {
                    val b = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
                    val f = Ui.field(b, "e.g. Car service, Moving house", "") {}
                    MaterialAlertDialogBuilder(this).setTitle("New project").setView(b)
                        .setPositiveButton("OK") { _, _ -> project = f.text.toString().trim(); buildOptions() }
                        .setNegativeButton("Cancel") { _, _ -> buildOptions() }.show()
                }
                else -> { project = ""; buildOptions() }
            }
        }.setOnCancelListener { buildOptions() }.show()
    }

    private fun addPhoto() {
        MaterialAlertDialogBuilder(this).setTitle("Add a photo")
            .setItems(arrayOf("📷 Take a photo", "🖼 From gallery")) { _, i ->
                if (i == 0) {
                    val f = File(MemoDb.memoDir(this), "photo_${System.currentTimeMillis()}.jpg")
                    pendingPhoto = f
                    try { takePhoto.launch(FileProvider.getUriForFile(this, "$packageName.files", f)) } catch (e: Exception) { Toast.makeText(this, "Camera isn't available", Toast.LENGTH_SHORT).show() }
                } else try { pickPhoto.launch("image/*") } catch (e: Exception) { Toast.makeText(this, "Gallery isn't available", Toast.LENGTH_SHORT).show() }
            }.show()
    }

    private fun setPhoto(f: File) {
        photo?.takeIf { it != f }?.delete()
        photo = f
        thumb.setImageBitmap(ImageUtil.loadThumb(f.absolutePath, 300))
        thumb.visibility = View.VISIBLE
        buildOptions()
    }

    private fun tidy() {
        beforeTidy?.let { input.setText(it); input.setSelection(input.text.length); beforeTidy = null; buildOptions(); return }
        val txt = input.text.toString().trim()
        if (txt.isEmpty()) { input.error = "Type something first"; return }
        Toast.makeText(this, "✨ Tidying…", Toast.LENGTH_SHORT).show()
        Thread {
            val r = try { Result.success(Ai.tidy(this, txt)) } catch (e: Exception) { Result.failure(e) }
            runOnUiThread {
                r.onSuccess { s -> if (s.isNotBlank()) { beforeTidy = txt; input.setText(s); input.setSelection(input.text.length); buildOptions() } }
                    .onFailure { e -> Toast.makeText(this, e.message ?: "AI error", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    // ---------------- save ----------------

    private fun save(action: Action) {
        val text = input.text.toString().trim()
        if (text.isEmpty() && photo == null) {
            input.error = "Type something first"
            return
        }
        val pic = photo
        var base = Memo(type = MemoType.TEXT, text = text, task = asTask || giveTo.isNotBlank(), priority = if (urgent) 1 else 0,
            project = project, onlyMe = onlyMe, assignee = giveTo)
        if (checklist) {
            val lines = text.lines().map { it.trim().trimStart('-', '•', '*', '☐', '☑').trim() }.filter { it.isNotEmpty() }
            val titled = lines.size > 1 && lines.first().endsWith(":")
            val title = if (titled) lines.first().removeSuffix(":").trim() else "Checklist"
            val items = (if (titled) lines.drop(1) else lines).map { Checklist.Item(it, false) }
            base = base.copy(type = MemoType.CHECK, text = title, extra = Checklist.extra(items))
        } else if (pic != null) {
            base = base.copy(type = MemoType.PHOTO, path = pic.absolutePath)
        }
        if (giveTo.isNotBlank()) Sync.now(this)
        complete(base, action)
        if (onlyMe || giveTo.isNotBlank() || Partner.hasPartner(this)) Sync.now(this)
    }

    override fun onCancel() {
        photo?.delete()
        super.onCancel()
    }
}
