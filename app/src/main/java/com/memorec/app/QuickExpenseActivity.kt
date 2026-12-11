package com.memorec.app

import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.location.Location
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Fast expense / income entry: number pad, category chips, presets, "same as last",
 * voice ("makan 12"), receipt scan, wallet, date and repeat.
 *
 * Extras: amount (Double), note, tag, wallet, income (Boolean), voice (Boolean: start the mic and save straight away),
 * repeat ("monthly"...), pickDate (Boolean).
 */
class QuickExpenseActivity : ThemedActivity() {

    override fun themeRes() = ThemeManager.quickStyle(this)

    private lateinit var card: LinearLayout
    private lateinit var amountView: TextView
    private lateinit var note: EditText
    private lateinit var catGroup: ChipGroup
    private var walletGroup: ChipGroup? = null
    private lateinit var dateChip: Chip
    private lateinit var repeatChip: Chip
    private lateinit var receiptChip: Chip
    private val db by lazy { MemoDb(this) }

    private var digits = ""
    private var income = false
    private var tag = ""
    private var userPickedCat = false
    private var wallet = ""
    private var day = 0L // 0 = now
    private var repeat = ""
    private var receiptPath: String? = null
    private var location: Location? = null
    private var autoSave = false
    private var saved = false
    private val chipCat = HashMap<Int, String>()
    private val chipWallet = HashMap<Int, String>()
    private var settingChips = false

    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (text.isNullOrBlank()) {
            if (autoSave) toast("Didn't catch that. Type it instead.")
            autoSave = false
            return@registerForActivityResult
        }
        val (amount, rest) = SmartGuess.parseSpoken(text)
        if (amount != null) setAmount(amount)
        note.setText(rest)
        val g = SmartGuess.guess(this, text, income)
        if (g != null) pickCat(g, user = false)
        if (autoSave && amount != null && tag.isNotBlank()) save()
        else if (autoSave) toast(if (amount == null) "Heard \"$text\" — type the amount" else "Pick a category")
        autoSave = false
    }

    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val p = receiptPath ?: return@registerForActivityResult
        if (!ok) { File(p).delete(); receiptPath = null; return@registerForActivityResult }
        receiptChip.text = "🧾 Reading…"
        if (Ai.ready(this) && Ai.receiptAi(this)) {
            Thread {
                val r = try { Ai.receipt(this, p) } catch (e: Exception) { null }
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (r == null) { readWithOcr(p); return@runOnUiThread }
                    receiptChip.text = "🧾 Receipt ✓ ✨"
                    r.total?.let { setAmount(it) }
                    if (r.shop.isNotBlank() && note.text.isBlank()) note.setText(r.shop)
                    r.date?.let { d -> if (d <= System.currentTimeMillis()) setDay(d) }
                    if (!userPickedCat) r.category?.let { pickCat(it, user = false) }
                    if (r.total == null) toast("Couldn't find the total. Type it in.")
                }
            }.start()
        } else readWithOcr(p)
    }

    private fun readWithOcr(p: String) {
        OcrUtil.scan(this, p) { text, amount ->
            receiptChip.text = "🧾 Receipt ✓"
            if (amount != null) setAmount(amount)
            if (text != null) {
                val shop = shopName(text)
                if (shop != null && note.text.isBlank()) note.setText(shop)
                receiptDate(text)?.let { d -> if (d <= System.currentTimeMillis()) setDay(d) }
                if (!userPickedCat) SmartGuess.guess(this, text, income)?.let { pickCat(it, user = false) }
            }
            if (amount == null) toast("Couldn't find the total. Type it in.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        income = intent.getBooleanExtra("income", false)
        repeat = intent.getStringExtra("repeat") ?: ""
        wallet = intent.getStringExtra("wallet") ?: Prefs.lastWallet(this).takeIf { w -> db.wallets().any { it.name == w } } ?: ""
        build()
        intent.getDoubleExtra("amount", -1.0).takeIf { it >= 0 }?.let { setAmount(it) }
        intent.getStringExtra("note")?.let { note.setText(it) }
        intent.getStringExtra("tag")?.let { if (it.isNotBlank()) pickCat(it, user = true) }
        if (intent.getBooleanExtra("pickDate", false)) pickDate()
        if (intent.getBooleanExtra("voice", false) && savedInstanceState == null) {
            autoSave = true
            listen()
        }
        if (Prefs.location(this) && LocationHelper.hasPermission(this)) LocationHelper.fetch(this) { location = it }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ---------------- layout ----------------

    private fun build() {
        val scrim = FrameLayout(this)
        scrim.setBackgroundColor(ContextCompat.getColor(this, R.color.scrim))
        scrim.setOnClickListener { finish() }
        val scroll = ScrollView(this)
        scroll.isFillViewport = false
        card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundResource(R.drawable.bg_card)
        card.isClickable = true
        val p = Ui.dp(this, 16)
        card.setPadding(p, p, p, p)
        scroll.addView(card)
        scrim.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            setMargins(Ui.dp(this@QuickExpenseActivity, 14), Ui.dp(this@QuickExpenseActivity, 24), Ui.dp(this@QuickExpenseActivity, 14), Ui.dp(this@QuickExpenseActivity, 24))
        })
        setContentView(scrim)
        fill()
    }

    private fun fill() {
        card.removeAllViews()
        // header: title + spend/income + mic
        val head = LinearLayout(this)
        head.gravity = Gravity.CENTER_VERTICAL
        val title = TextView(this, null, 0, R.style.Memo_Heading)
        title.text = "// MONEY"
        head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val toggle = MaterialButtonToggleGroup(this)
        toggle.isSingleSelection = true
        toggle.isSelectionRequired = true
        val bSpend = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply { id = View.generateViewId(); text = "Spend"; textSize = 12f }
        val bInc = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply { id = View.generateViewId(); text = "Income"; textSize = 12f }
        toggle.addView(bSpend)
        toggle.addView(bInc)
        toggle.check(if (income) bInc.id else bSpend.id)
        toggle.addOnButtonCheckedListener { _, id, on ->
            if (!on) return@addOnButtonCheckedListener
            val inc = id == bInc.id
            if (inc != income) { income = inc; tag = ""; userPickedCat = false; buildCats() ; updateAmountColor() }
        }
        head.addView(toggle)
        val mic = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
        mic.setIconResource(R.drawable.ic_mic)
        mic.iconPadding = 0
        mic.minWidth = 0
        mic.minimumWidth = 0
        mic.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0)
        mic.contentDescription = "Say it"
        mic.setOnClickListener { Ui.haptic(it); listen() }
        head.addView(mic, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = Ui.dp(this@QuickExpenseActivity, 6) })
        card.addView(head)

        amountView = TextView(this)
        amountView.textSize = 40f
        amountView.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        amountView.gravity = Gravity.CENTER
        amountView.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 2))
        card.addView(amountView)
        showAmount()

        note = Ui.field(card, "What for? e.g. nasi lemak, Shell, tol", "") {}
        note.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        note.doAfterTextChanged {
            if (!userPickedCat) SmartGuess.guess(this, it?.toString() ?: "", income)?.let { g -> pickCat(g, user = false) }
        }

        // presets + same as last
        val presetGroup = chipRow()
        db.lastMoney()?.let { last ->
            val chip = chip(presetGroup, "↺ " + (last.text.lines().first().take(14).ifBlank { Categories.label(this, last.tag) }) + " " + Rm.short(last.amount ?: 0.0))
            chip.setOnClickListener {
                income = last.flow > 0
                if (last.wallet.isNotBlank()) wallet = last.wallet
                fill()
                setAmount(last.amount ?: 0.0)
                note.setText(last.text.lines().first())
                pickCat(last.tag, user = true)
                toast("Copied — tap Save")
            }
        }
        for (pr in db.presets()) {
            val chip = chip(presetGroup, pr.label + " " + Rm.short(pr.amount))
            chip.setOnClickListener { savePreset(pr) }
            chip.setOnLongClickListener {
                MaterialAlertDialogBuilder(this).setTitle("Remove preset \"${pr.label}\"?")
                    .setPositiveButton("Remove") { _, _ -> db.deletePreset(pr); ExpenseWidget.update(this); fill() }
                    .setNegativeButton("Cancel", null).show()
                true
            }
        }
        if (presetGroup.childCount == 0) (presetGroup.parent as View).visibility = View.GONE

        catGroup = chipRow()
        buildCats()

        val wallets = db.wallets()
        if (wallets.isNotEmpty()) {
            val g = chipRow()
            walletGroup = g
            chipWallet.clear()
            val none = chip(g, "No wallet", checkable = true)
            chipWallet[none.id] = ""
            for (w in wallets) {
                val c = chip(g, w.label, checkable = true)
                chipWallet[c.id] = w.name
            }
            g.isSingleSelection = true
            g.isSelectionRequired = true
            g.check(chipWallet.entries.firstOrNull { it.value == wallet }?.key ?: none.id)
            g.setOnCheckedStateChangeListener { _, ids -> wallet = ids.firstOrNull()?.let { chipWallet[it] } ?: "" }
        } else walletGroup = null

        // date / repeat / receipt
        val opts = chipRow()
        dateChip = chip(opts, "📅 Today")
        dateChip.setOnClickListener { pickDate() }
        repeatChip = chip(opts, "🔁 Repeat")
        repeatChip.setOnClickListener { pickRepeat() }
        receiptChip = chip(opts, "🧾 Scan receipt")
        receiptChip.setOnClickListener { scanReceipt() }
        updateDateChip()
        updateRepeatChip()

        // number pad
        val pad = GridLayout(this)
        pad.columnCount = 3
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "00", "0", "⌫")
        keys.forEachIndexed { i, k ->
            val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            b.text = k
            b.textSize = 22f
            b.cornerRadius = Ui.dp(this, 14)
            b.insetTop = 0
            b.insetBottom = 0
            b.setOnClickListener { Ui.haptic(it); key(k) }
            if (k == "⌫") b.setOnLongClickListener { digits = ""; showAmount(); true }
            pad.addView(b, GridLayout.LayoutParams(GridLayout.spec(i / 3), GridLayout.spec(i % 3, 1f)).apply {
                width = 0
                height = Ui.dp(this@QuickExpenseActivity, 54)
                setMargins(Ui.dp(this@QuickExpenseActivity, 3), Ui.dp(this@QuickExpenseActivity, 3), Ui.dp(this@QuickExpenseActivity, 3), Ui.dp(this@QuickExpenseActivity, 3))
            })
        }
        card.addView(pad, Ui.lp(this, 10))

        // actions
        val act = LinearLayout(this)
        act.gravity = Gravity.CENTER_VERTICAL
        val cancel = MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle)
        cancel.text = "Cancel"
        cancel.setOnClickListener { finish() }
        act.addView(cancel)
        val presetBtn = MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle)
        presetBtn.text = "＋ Preset"
        presetBtn.setOnClickListener { addPreset() }
        act.addView(presetBtn)
        act.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val save = MaterialButton(this)
        save.text = "Save"
        save.cornerRadius = Ui.dp(this, 14)
        save.setOnClickListener { Ui.haptic(it); save() }
        act.addView(save)
        card.addView(act, Ui.lp(this, 10))
    }

    private fun chipRow(): ChipGroup {
        val hs = HorizontalScrollView(this)
        hs.isHorizontalScrollBarEnabled = false
        val g = ChipGroup(this)
        g.isSingleLine = true
        hs.addView(g)
        card.addView(hs, Ui.lp(this, 6))
        return g
    }

    private fun chip(g: ChipGroup, text: String, checkable: Boolean = false): Chip {
        val c = LayoutInflater.from(this).inflate(R.layout.item_chip, g, false) as Chip
        c.id = View.generateViewId()
        c.text = text
        c.isCheckable = checkable
        if (!checkable) c.isCheckedIconVisible = false
        g.addView(c)
        return c
    }

    private fun buildCats() {
        catGroup.setOnCheckedStateChangeListener(null)
        catGroup.removeAllViews()
        chipCat.clear()
        catGroup.isSingleSelection = true
        val cats = Categories.all(this).filter { if (income) it.kind == Categories.INCOME else it.kind == Categories.EXPENSE }
        for (c in cats) {
            val chip = chip(catGroup, c.label, checkable = true)
            chipCat[chip.id] = c.name
            if (c.name.equals(tag, true)) chip.isChecked = true
        }
        val add = chip(catGroup, "＋ New")
        add.setOnClickListener { startActivity(Intent(this, CategoriesActivity::class.java)) }
        catGroup.setOnCheckedStateChangeListener { _, ids ->
            tag = ids.firstOrNull()?.let { chipCat[it] } ?: ""
            if (!settingChips) userPickedCat = true
        }
    }

    private fun pickCat(name: String, user: Boolean) {
        val id = chipCat.entries.firstOrNull { it.value.equals(name, true) }?.key ?: return
        settingChips = !user
        catGroup.check(id)
        settingChips = false
        tag = chipCat[id] ?: name
        if (user) userPickedCat = true
    }

    // ---------------- amount ----------------

    /**
     * Cash-register style: digits fill in from the right, so there's no dot to press.
     * 1 2 5 0 -> RM 12.50 · 1 2 00 -> RM 12.00. [digits] holds sen.
     */
    private fun key(k: String) {
        when (k) {
            "⌫" -> digits = digits.dropLast(1)
            else -> {
                val next = (digits + k).trimStart('0')
                if (next.length > 9) return
                digits = next
            }
        }
        showAmount()
    }

    private fun setAmount(v: Double) {
        digits = Math.round(v * 100).toString().trimStart('0')
        if (::amountView.isInitialized) showAmount()
    }

    private fun amount(): Double? = digits.toLongOrNull()?.takeIf { it > 0 }?.let { it / 100.0 }

    private fun showAmount() {
        val sen = digits.toLongOrNull() ?: 0L
        amountView.text = String.format(Locale.US, "RM %,d.%02d", sen / 100, sen % 100)
        updateAmountColor()
    }

    private fun updateAmountColor() {
        if (::amountView.isInitialized) amountView.setTextColor(c(if (income) R.attr.mrGood else R.attr.mrBad))
    }

    // ---------------- date / repeat / receipt / voice ----------------

    private fun startOfDay(t: Long) = Calendar.getInstance().apply {
        timeInMillis = t; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun setDay(t: Long) {
        day = if (startOfDay(t) == startOfDay(System.currentTimeMillis())) 0 else startOfDay(t)
        updateDateChip()
    }

    private fun updateDateChip() {
        if (!::dateChip.isInitialized) return
        dateChip.text = if (day == 0L) "📅 Today" else "📅 " + SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(day)) +
            if (day > System.currentTimeMillis()) " · remind" else ""
    }

    private fun pickDate() {
        val c = Calendar.getInstance().apply { if (day > 0) timeInMillis = day }
        DatePickerDialog(this, { _, y, m, d ->
            setDay(Calendar.getInstance().apply { set(y, m, d, 12, 0, 0) }.timeInMillis)
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun updateRepeatChip() {
        if (::repeatChip.isInitialized) repeatChip.text = if (repeat.isEmpty()) "🔁 Repeat" else "🔁 " + Recurring.label(repeat)
    }

    private fun pickRepeat() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Repeat")
            .setItems(Recurring.CHOICES.map { it.second }.toTypedArray()) { _, w ->
                repeat = Recurring.CHOICES[w].first
                updateRepeatChip()
                if (repeat.isNotEmpty() && day == 0L) toast("Tip: tap 📅 to set the next due date (e.g. the 1st for rent).")
            }
            .show()
    }

    private fun scanReceipt() {
        val f = File(MemoDb.memoDir(this), "receipt_${System.currentTimeMillis()}.jpg")
        receiptPath = f.absolutePath
        try {
            camera.launch(AppFiles.uri(this, f))
        } catch (e: Exception) {
            toast("No camera app found")
        }
    }

    private fun shopName(text: String): String? = text.lines().map { it.trim() }.firstOrNull { l ->
        l.length in 3..40 && l.count { it.isLetter() } >= 3 &&
            !Regex("receipt|resit|invoice|tax|cukai|tel|phone|no\\.|www|http|date|tarikh", RegexOption.IGNORE_CASE).containsMatchIn(l)
    }?.split(" ")?.joinToString(" ") { w -> w.lowercase().replaceFirstChar { it.uppercase() } }

    private fun receiptDate(text: String): Long? {
        val m = Regex("""\b(\d{1,2})[/.-](\d{1,2})[/.-](\d{2,4})\b""").find(text) ?: return null
        val d = m.groupValues[1].toInt()
        val mo = m.groupValues[2].toInt()
        var y = m.groupValues[3].toInt()
        if (y < 100) y += 2000
        if (d !in 1..31 || mo !in 1..12 || y !in 2015..2100) return null
        return Calendar.getInstance().apply { set(y, mo - 1, d, 12, 0, 0) }.timeInMillis
    }

    private fun listen() {
        try {
            speech.launch(Speech.intent(this, if (income) "Say it, e.g. \"tips 20\"" else "Say it, e.g. \"makan 12\""))
        } catch (e: Exception) {
            autoSave = false
            toast("Speech-to-text isn't available on this phone")
        }
    }

    // ---------------- presets ----------------

    private fun addPreset() {
        val a = amount()
        if (a == null) { toast("Type the amount first, then tap ＋ Preset"); return }
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 20)
        box.setPadding(p, 0, p, 0)
        val name = Ui.field(box, "Button name, e.g. ☕ Kopi", note.text.toString().ifBlank { Categories.label(this, tag) }) {}
        MaterialAlertDialogBuilder(this)
            .setTitle("Save as preset (${ShareUtil.money(a)})")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val label = name.text.toString().trim().ifBlank { "Preset" }
                db.savePreset(Preset(label = label, amount = if (income) -a else a, tag = tag, wallet = wallet, sort = db.presets().size))
                ExpenseWidget.update(this)
                toast("Preset added. One tap saves it — also on the home-screen widget.")
                fill()
                setAmount(a)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun savePreset(pr: Preset) {
        income = pr.amount < 0 // income presets are stored negative
        setAmount(Math.abs(pr.amount))
        tag = pr.tag
        wallet = pr.wallet
        userPickedCat = true
        note.setText(pr.label)
        save()
    }

    // ---------------- save ----------------

    private fun save() {
        if (saved) return
        val a = amount()
        if (a == null) { toast("Type the amount"); return }
        saved = true
        val now = System.currentTimeMillis()
        val future = day > startOfDay(now) + 86_399_999L
        val created: Long
        var due = 0L
        var remind = 0L
        when {
            day == 0L -> created = now
            future -> {
                created = now
                due = Calendar.getInstance().apply { timeInMillis = day; set(Calendar.HOUR_OF_DAY, 9); set(Calendar.MINUTE, 0) }.timeInMillis
                remind = due
            }
            else -> {
                // earlier day: keep the time of day
                val t = Calendar.getInstance()
                created = Calendar.getInstance().apply {
                    timeInMillis = day
                    set(Calendar.HOUR_OF_DAY, t.get(Calendar.HOUR_OF_DAY)); set(Calendar.MINUTE, t.get(Calendar.MINUTE))
                }.timeInMillis
            }
        }
        val text = note.text.toString().trim().ifBlank { Categories.label(this, tag).ifBlank { if (income) "Income" else "Expense" } }
        val loc = location
        val m = db.insert(
            Memo(
                type = if (receiptPath != null) MemoType.PHOTO else MemoType.TEXT,
                text = text,
                path = receiptPath,
                createdAt = created,
                tag = tag,
                amount = a,
                flow = if (income) 1 else -1,
                wallet = wallet,
                repeat = repeat,
                dueAt = due,
                remindAt = remind,
                lat = loc?.latitude,
                lng = loc?.longitude
            )
        )
        if (m.remindAt > now) Reminders.schedule(this, m)
        if (repeat.isNotEmpty()) Recurring.process(this)
        if (!income) Budget.check(this, tag, a)
        SmartGuess.learn(this, text, tag)
        if (loc != null && tag.isNotBlank()) db.addPlace(loc.latitude, loc.longitude, tag)
        Prefs.setString(this, "last_wallet", wallet)
        done(m)
    }

    /** "✓ Saved" with Undo, then closes. */
    private fun done(m: Memo) {
        card.removeAllViews()
        val t = Ui.text(card, "✓ Saved", 22f, bold = true, attr = R.attr.mrGood)
        t.gravity = Gravity.CENTER
        val s = Ui.text(card, (if (m.flow > 0) "+" else "−") + ShareUtil.money(m.amount ?: 0.0) + "  ·  " +
            (Categories.label(this, m.tag).ifBlank { m.text }) + (if (m.wallet.isNotBlank()) "  ·  ${m.wallet}" else "") +
            (if (m.repeat.isNotBlank()) "\n🔁 " + Recurring.label(m.repeat) else "") +
            (if (m.dueAt > System.currentTimeMillis()) "\n⏰ " + Reminders.format(m.dueAt) else ""), 15f)
        s.gravity = Gravity.CENTER
        val undo = Ui.button(card, "Undo", outlined = true) {
            Reminders.cancel(this, m)
            db.delete(m)
            // also the next one a repeating bill already added
            if (m.repeat.isNotEmpty()) db.withRepeat().filter { it.id > m.id && it.text == m.text && it.amount == m.amount }
                .forEach { Reminders.cancel(this, it); db.delete(it) }
            toast("Removed")
            finish()
        }
        undo.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL; topMargin = Ui.dp(this@QuickExpenseActivity, 10)
        }
        Handler(Looper.getMainLooper()).postDelayed({ if (!isFinishing) finish() }, 2600)
    }

    companion object {
        fun open(c: Context, voice: Boolean = false) {
            c.startActivity(Intent(c, QuickExpenseActivity::class.java).putExtra("voice", voice).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
