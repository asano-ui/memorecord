package com.memorec.app

import android.location.Location
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import java.util.Locale

/**
 * Shared parts of the pop-up capture screens:
 * category chips, RM amount, reminder, GPS (+ auto-category by place), and Save / Send / Fav.
 */
abstract class QuickBaseActivity : ThemedActivity() {

    enum class Action { SAVE, SEND, FAV }

    override fun themeRes() = ThemeManager.quickStyle(this)

    protected var location: Location? = null
    protected var remindAt = 0L
    protected var repeat = ""
    /** Set false when the user dismisses the detected date. */
    protected var smartDates = true
    protected var selected: Category? = null
    private lateinit var amountInput: EditText
    private lateinit var remindBtn: MaterialButton
    private var locStatus: TextView? = null
    private val chipCats = HashMap<Int, Category>()
    private var userPicked = false
    private var programmatic = false
    /** Blocks a second save when Save / Send is tapped twice quickly. */
    private var saved = false

    /** Category picked when the screen opens (e.g. "Job" for the job screen). */
    protected open val defaultCategory: String = ""

    /** Call after setContentView. [onAction] runs when Save / Send / Fav is tapped. */
    protected fun setupExtras(onAction: (Action) -> Unit) {
        amountInput = findViewById(R.id.amount)
        NumPad.attach(amountInput, money = true)
        remindBtn = findViewById(R.id.btnRemind)
        locStatus = findViewById(R.id.locStatus)

        val group = findViewById<ChipGroup>(R.id.tagGroup)
        for (cat in Categories.all(this)) {
            val chip = LayoutInflater.from(this).inflate(R.layout.item_chip, group, false) as Chip
            chip.id = View.generateViewId()
            chip.text = cat.label
            chipCats[chip.id] = cat
            group.addView(chip)
        }
        group.setOnCheckedStateChangeListener { _, ids ->
            selected = ids.firstOrNull()?.let { chipCats[it] }
            if (!programmatic) userPicked = true
            val cat = selected
            amountInput.visibility = if (cat?.hasAmount == true) View.VISIBLE else View.GONE
            amountInput.hint = if (cat?.kind == Categories.INCOME) "Income (RM)" else "Amount spent (RM)"
        }
        if (defaultCategory.isNotBlank()) selectCategory(defaultCategory, byUser = true)

        remindBtn.setOnClickListener {
            Reminders.pick(this, remindAt > 0) { t ->
                remindAt = t
                repeat = ""
                remindBtn.text = if (t > 0) Reminders.format(t) else "Remind"
                if (t > 0) Reminders.askRepeat(this) { r ->
                    repeat = r
                    remindBtn.text = Reminders.format(t) + if (r.isNotEmpty()) " 🔁" else ""
                }
            }
        }

        styleCard()
        fun wire(id: Int, a: Action) = findViewById<View>(id).setOnClickListener { Ui.haptic(it); onAction(a) }
        findViewById<View>(R.id.btnCancel).setOnClickListener { onCancel() }
        wire(R.id.btnSave, Action.SAVE)
        wire(R.id.btnSend, Action.SEND)
        findViewById<View>(R.id.btnFav).visibility =
            if (Prefs.favNumber(this).isNotBlank()) View.VISIBLE else View.GONE
        wire(R.id.btnFav, Action.FAV)
        val scrim: View? = findViewById(R.id.scrim)
        scrim?.setOnClickListener { onCancel() }

        if (Prefs.location(this) && LocationHelper.hasPermission(this)) {
            locStatus?.text = "📍 locating…"
            LocationHelper.fetch(this) { loc ->
                val cur = location
                if (cur == null || loc.time >= cur.time) {
                    location = loc
                    locStatus?.text = String.format(Locale.US, "📍 ±%.0fm", loc.accuracy)
                    autoCategory(loc)
                }
            }
        }
    }

    /** Rounded glass card, not wider than 600dp on tablets, Save as the main button. */
    private fun styleCard() {
        val save = findViewById<MaterialButton>(R.id.btnSave)
        val card = (save.parent?.parent as? android.view.ViewGroup) ?: return
        card.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = Ui.dp(this@QuickBaseActivity, 26).toFloat()
            setColor(c(R.attr.mrSurface)); setStroke(Ui.dp(this@QuickBaseActivity, 1), c(R.attr.mrStroke))
        }
        val maxW = Ui.dp(this, 600)
        val w = resources.displayMetrics.widthPixels - Ui.dp(this, 32)
        (card.layoutParams as? android.widget.FrameLayout.LayoutParams)?.let { lp ->
            if (w > maxW) { lp.width = maxW; lp.gravity = android.view.Gravity.CENTER; card.layoutParams = lp }
        }
        val accent = c(R.attr.mrAccent)
        save.backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
        save.setTextColor(c(R.attr.mrOnAccent)); save.strokeWidth = 0
        findViewById<MaterialButton>(R.id.btnSend).apply {
            backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
            strokeColor = android.content.res.ColorStateList.valueOf(accent); strokeWidth = Ui.dp(this@QuickBaseActivity, 1)
            setTextColor(accent); iconTint = android.content.res.ColorStateList.valueOf(accent)
        }
    }

    /** Picks the category you usually use at this place (learned from earlier memos). */
    private fun autoCategory(loc: Location) {
        if (userPicked || !Prefs.autoTag(this)) return
        val tag = MemoDb(this).nearestTag(loc.latitude, loc.longitude) ?: return
        if (selectCategory(tag, byUser = false)) locStatus?.text = "📍 auto: " + Categories.label(this, tag)
    }

    protected fun selectCategory(name: String, byUser: Boolean = true): Boolean {
        val id = chipCats.entries.firstOrNull { it.value.name.equals(name, true) }?.key ?: return false
        programmatic = !byUser
        findViewById<ChipGroup>(R.id.tagGroup).check(id)
        programmatic = false
        if (byUser) userPicked = true
        return true
    }

    protected fun setAmount(v: Double) {
        amountInput.setText(String.format(Locale.US, "%.2f", v))
    }

    protected open fun onCancel() = finish()

    /** Sets (or clears with 0) the reminder from code, e.g. the quick time chips. */
    protected fun setReminder(t: Long) {
        remindAt = t
        repeat = ""
        remindBtn.text = if (t > 0) Reminders.format(t) else "Pick time"
    }

    private fun bubble(action: String) {
        if (!BubbleService.isRunning) return
        try { startService(android.content.Intent(this, BubbleService::class.java).setAction(action)) } catch (_: Exception) {}
    }

    override fun onStart() { super.onStart(); bubble(BubbleService.ACTION_HIDE) }
    override fun onStop() { super.onStop(); bubble(BubbleService.ACTION_SHOW) }

    /** Adds category / amount / GPS / reminder to [base], saves it, then sends if asked. */
    protected fun complete(base: Memo, action: Action) {
        if (saved) return
        saved = true
        val cat = selected
        val typed = if (cat?.hasAmount == true)
            amountInput.text.toString().replace(",", ".").toDoubleOrNull() else null
        val amount = base.amount ?: typed
        val flow = when {
            amount == null -> 0
            base.flow != 0 -> base.flow
            else -> Categories.flowFor(cat).takeIf { it != 0 } ?: -1
        }
        val loc = location
        val tag = cat?.name ?: base.tag
        val db = MemoDb(this)
        // "esok 3 petang …" -> reminder + task (unless you picked a time yourself)
        if (remindAt == 0L && smartDates && amount == null && (base.type == MemoType.TEXT || base.type == MemoType.VOICE) && Prefs.smartDates(this)) {
            TaskParser.parse(base.text)?.let { t ->
                remindAt = t
                android.widget.Toast.makeText(this, "⏰ Task set for " + Reminders.format(t), android.widget.Toast.LENGTH_LONG).show()
            }
        }
        val memo = db.insert(
            base.copy(
                tag = tag,
                amount = amount,
                flow = flow,
                lat = loc?.latitude ?: base.lat,
                lng = loc?.longitude ?: base.lng,
                remindAt = remindAt,
                dueAt = remindAt,
                repeat = repeat,
                task = base.task || (remindAt > 0 && amount == null)
            )
        )
        Tasks.changed(this)
        if (memo.remindAt > 0) Reminders.schedule(this, memo)
        if (loc != null && tag.isNotBlank()) db.addPlace(loc.latitude, loc.longitude, tag)
        if (flow < 0 && amount != null) Budget.check(this, tag, amount)
        if (amount != null) SmartGuess.learn(this, base.text, tag)
        when (action) {
            Action.SEND -> ShareUtil.send(this, memo)
            Action.FAV -> ShareUtil.sendToFavourite(this, memo)
            Action.SAVE -> Toast.makeText(this, "Memo saved", Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
