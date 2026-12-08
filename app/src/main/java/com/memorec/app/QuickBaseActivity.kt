package com.memorec.app

import android.location.Location
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import java.util.Locale

/**
 * Shared parts of the pop-up capture screens:
 * tags, RM amount, reminder, auto GPS, and the Save / Send / Fav buttons.
 */
abstract class QuickBaseActivity : AppCompatActivity() {

    enum class Action { SAVE, SEND, FAV }

    protected var location: Location? = null
    protected var remindAt = 0L
    private var selectedTag = ""
    private lateinit var amountInput: EditText
    private lateinit var remindBtn: MaterialButton
    private var locStatus: TextView? = null
    private val chipTags = HashMap<Int, String>()

    /** Call after setContentView. [onAction] runs when Save / Send / Fav is tapped. */
    protected fun setupExtras(onAction: (Action) -> Unit) {
        amountInput = findViewById(R.id.amount)
        remindBtn = findViewById(R.id.btnRemind)
        locStatus = findViewById(R.id.locStatus)

        val group = findViewById<ChipGroup>(R.id.tagGroup)
        for (t in Tags.ALL) {
            val chip = LayoutInflater.from(this).inflate(R.layout.item_chip, group, false) as Chip
            chip.id = View.generateViewId()
            chip.text = Tags.label(t)
            chipTags[chip.id] = t
            group.addView(chip)
        }
        group.setOnCheckedStateChangeListener { _, ids ->
            selectedTag = ids.firstOrNull()?.let { chipTags[it] } ?: ""
            amountInput.visibility = if (selectedTag in Tags.WITH_AMOUNT) View.VISIBLE else View.GONE
        }

        remindBtn.setOnClickListener {
            Reminders.pick(this, remindAt > 0) { t ->
                remindAt = t
                remindBtn.text = if (t > 0) Reminders.format(t) else "Remind"
            }
        }

        findViewById<View>(R.id.btnCancel).setOnClickListener { onCancel() }
        findViewById<View>(R.id.btnSave).setOnClickListener { onAction(Action.SAVE) }
        findViewById<View>(R.id.btnSend).setOnClickListener { onAction(Action.SEND) }
        findViewById<View>(R.id.btnFav).apply {
            visibility = if (Prefs.favNumber(this@QuickBaseActivity).isNotBlank()) View.VISIBLE else View.GONE
            setOnClickListener { onAction(Action.FAV) }
        }
        val scrim: View? = findViewById(R.id.scrim)
        scrim?.setOnClickListener { onCancel() }

        if (Prefs.location(this) && LocationHelper.hasPermission(this)) {
            locStatus?.text = "📍 locating…"
            LocationHelper.fetch(this) { loc ->
                val cur = location
                if (cur == null || loc.time >= cur.time) {
                    location = loc
                    locStatus?.text = String.format(Locale.US, "📍 ±%.0fm", loc.accuracy)
                }
            }
        }
    }

    /** Pre-selects a tag (e.g. Money after a receipt scan). */
    protected fun selectTag(tag: String) {
        val id = chipTags.entries.firstOrNull { it.value == tag }?.key ?: return
        findViewById<ChipGroup>(R.id.tagGroup).check(id)
    }

    protected fun setAmount(v: Double) {
        amountInput.setText(String.format(Locale.US, "%.2f", v))
    }

    protected open fun onCancel() = finish()

    /** Adds tag / amount / GPS / reminder to [base], saves it, then sends if asked. */
    protected fun complete(base: Memo, action: Action) {
        val amount = if (selectedTag in Tags.WITH_AMOUNT)
            amountInput.text.toString().replace(",", ".").toDoubleOrNull() else null
        val loc = location
        val memo = MemoDb(this).insert(
            base.copy(
                tag = selectedTag,
                amount = amount,
                lat = loc?.latitude,
                lng = loc?.longitude,
                remindAt = remindAt
            )
        )
        if (memo.remindAt > 0) Reminders.schedule(this, memo)
        when (action) {
            Action.SEND -> ShareUtil.send(this, memo)
            Action.FAV -> ShareUtil.sendToFavourite(this, memo)
            Action.SAVE -> Toast.makeText(this, "Memo saved", Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
