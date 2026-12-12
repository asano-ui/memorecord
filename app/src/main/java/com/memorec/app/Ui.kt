package com.memorec.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator

/** Small helpers to build screens in code with the current theme colours. */
object Ui {
    fun dp(c: Context, v: Int) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics).toInt()

    fun lp(c: Context, top: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(c, top) }

    fun soft(color: Int, alpha: Int = 40) = ColorUtils.setAlphaComponent(color, alpha)

    /** Coloured pill: soft background + strong text. */
    fun pill(t: TextView, color: Int) {
        t.setTextColor(color)
        t.backgroundTintList = ColorStateList.valueOf(soft(color, 46))
    }

    fun haptic(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    fun heading(parent: LinearLayout, text: String): TextView {
        val c = parent.context
        val t = TextView(c, null, 0, R.style.Memo_Heading)
        t.text = text
        t.tag = "h:$text"
        parent.addView(t, lp(c, 22))
        return t
    }

    /** Wide screen (tablet or landscape): use two columns. */
    fun tablet(c: Context) = c.resources.configuration.screenWidthDp >= 720

    fun card(parent: LinearLayout, hero: Boolean = false): LinearLayout {
        val c = parent.context
        val card = LinearLayout(c)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundResource(if (hero) R.drawable.bg_hero else R.drawable.bg_card)
        val p = dp(c, 16)
        card.setPadding(p, dp(c, 10), p, dp(c, 12))
        parent.addView(card, lp(c, 8))
        return card
    }

    fun text(parent: LinearLayout, s: String, sizeSp: Float = 15f, bold: Boolean = false, attr: Int = R.attr.mrText): TextView {
        val c = parent.context
        val t = TextView(c)
        t.text = s
        t.textSize = sizeSp
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        t.setTextColor(c.themeColor(attr))
        parent.addView(t, lp(c, 0))
        return t
    }

    fun switch(parent: LinearLayout, text: String, checked: Boolean, onChange: (Boolean) -> Unit): MaterialSwitch {
        val sw = LayoutInflater.from(parent.context).inflate(R.layout.settings_row, parent, false) as MaterialSwitch
        sw.text = text
        sw.isChecked = checked
        sw.setOnCheckedChangeListener { _, v -> onChange(v) }
        parent.addView(sw)
        return sw
    }

    fun hint(parent: LinearLayout, text: String): TextView {
        val c = parent.context
        val t = TextView(c)
        t.text = text
        t.setTextColor(c.themeColor(R.attr.mrText2))
        t.textSize = 12.5f
        parent.addView(t, lp(c, 2))
        return t
    }

    fun field(
        parent: LinearLayout, hint: String, value: String, number: Boolean = false, phone: Boolean = false,
        decimal: Boolean = false, onChange: (String) -> Unit
    ): EditText {
        val c = parent.context
        val e = EditText(c)
        e.hint = hint
        e.setText(value)
        e.setBackgroundResource(R.drawable.bg_input)
        val p = dp(c, 12)
        e.setPadding(p, p, p, p)
        e.setTextColor(c.themeColor(R.attr.mrText))
        e.setHintTextColor(c.themeColor(R.attr.mrText2))
        e.textSize = 15f
        e.inputType = when {
            decimal -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            number -> InputType.TYPE_CLASS_NUMBER
            phone -> InputType.TYPE_CLASS_PHONE
            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        e.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        if (decimal || number) NumPad.attach(e, money = decimal)
        e.doAfterTextChanged { onChange(it?.toString() ?: "") }
        parent.addView(e, lp(c, 8))
        return e
    }

    fun button(parent: LinearLayout, text: String, outlined: Boolean = false, icon: Int = 0, onClick: () -> Unit): MaterialButton {
        val c = parent.context
        val style = if (outlined) com.google.android.material.R.attr.materialButtonOutlinedStyle
        else com.google.android.material.R.attr.materialButtonStyle
        val b = MaterialButton(c, null, style)
        b.text = text
        b.cornerRadius = dp(c, 14)
        if (icon != 0) b.setIconResource(icon)
        b.setOnClickListener { haptic(it); onClick() }
        parent.addView(b, lp(c, 8))
        return b
    }

    /** Big number tile (Stats, Calendar). */
    fun tile(c: Context, label: String, value: String, sub: String? = null, valueColor: Int = c.themeColor(R.attr.mrText)): LinearLayout {
        val box = LinearLayout(c)
        box.orientation = LinearLayout.VERTICAL
        box.setBackgroundResource(R.drawable.bg_card)
        val p = dp(c, 12)
        box.setPadding(p, p, p, p)
        val l = TextView(c)
        l.text = label
        l.textSize = 11.5f
        l.letterSpacing = 0.08f
        l.setTextColor(c.themeColor(R.attr.mrText2))
        val v = TextView(c)
        v.text = value
        v.textSize = 18f
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD))
        v.setTextColor(valueColor)
        box.addView(l)
        box.addView(v)
        if (sub != null) {
            val s = TextView(c)
            s.text = sub
            s.textSize = 11f
            s.setTextColor(c.themeColor(R.attr.mrText2))
            box.addView(s)
        }
        return box
    }

    fun tiles(parent: LinearLayout, vararg t: LinearLayout) {
        val c = parent.context
        val row = LinearLayout(c)
        row.orientation = LinearLayout.HORIZONTAL
        t.forEachIndexed { i, v ->
            row.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                if (i > 0) marginStart = dp(c, 8)
            })
        }
        parent.addView(row, lp(c, 8))
    }

    fun row(parent: LinearLayout, left: String, right: String, rightColor: Int? = null) {
        val c = parent.context
        val r = LinearLayout(c)
        r.orientation = LinearLayout.HORIZONTAL
        val p = dp(c, 7)
        r.setPadding(0, p, 0, p)
        val l = TextView(c)
        l.text = left
        l.textSize = 15f
        l.setTextColor(c.themeColor(R.attr.mrText))
        val rt = TextView(c)
        rt.text = right
        rt.textSize = 15f
        rt.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD))
        rt.setTextColor(rightColor ?: c.themeColor(R.attr.mrText))
        r.addView(l, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(rt)
        parent.addView(r)
    }

    fun progress(parent: LinearLayout, fraction: Double, color: Int) {
        val c = parent.context
        val bar = LinearProgressIndicator(c)
        bar.max = 1000
        bar.setProgressCompat((fraction.coerceIn(0.0, 1.0) * 1000).toInt(), false)
        bar.setIndicatorColor(color)
        bar.trackColor = c.themeColor(R.attr.mrTrack)
        bar.trackCornerRadius = dp(c, 4)
        bar.trackThickness = dp(c, 8)
        parent.addView(bar, lp(c, 2))
    }
}

/** Bottom navigation shared by the main screens. */
object BottomNav {
    const val HOME = 0
    const val DRIVE = 1
    const val CALENDAR = 2
    const val STATS = 3
    const val SETTINGS = 4
    const val MONEY = 5
    const val TODAY = 6

    /** -1 = the centre + button. Stats now lives inside Money. */
    private const val PLUS = -1

    private fun items(a: Activity) = listOfNotNull(
        Triple(HOME, "Home", R.drawable.ic_home),
        if (Features.on(a, Features.TASKS)) Triple(TODAY, "Today", R.drawable.ic_today) else null,
        Triple(PLUS, "", R.drawable.ic_plus),
        if (Features.on(a, Features.MONEY)) Triple(MONEY, "Money", R.drawable.ic_wallet) else Triple(STATS, "Stats", R.drawable.ic_chart),
        Triple(SETTINGS, "Settings", R.drawable.ic_settings)
    )

    fun setup(a: Activity, selected: Int) {
        val bar = a.findViewById<LinearLayout>(R.id.bottomNav) ?: return
        bar.removeAllViews()
        // a column down the left edge on tablets (navigation rail), a row at the bottom on phones
        val rail = bar.orientation == LinearLayout.VERTICAL
        bar.gravity = if (rail) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
        val accent = a.themeColor(R.attr.mrAccent)
        val muted = a.themeColor(R.attr.mrText2)
        for ((id, label, icon) in items(a)) {
            if (id == PLUS) {
                val plus = ImageView(a)
                plus.setImageResource(R.drawable.ic_plus)
                plus.imageTintList = ColorStateList.valueOf(a.themeColor(R.attr.mrOnAccent))
                plus.background = if (ThemeManager.glass(a)) GlassFx.greenGlass(a, 0f, oval = true)
                    else android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(accent) }
                val ip = Ui.dp(a, 13)
                plus.setPadding(ip, ip, ip, ip)
                plus.contentDescription = "Add"
                plus.setOnClickListener {
                    Ui.haptic(it)
                    if (a is ThemedActivity) PlusSheet.show(a)
                }
                if (rail) bar.addView(plus, 0, LinearLayout.LayoutParams(Ui.dp(a, 54), Ui.dp(a, 54)).apply { bottomMargin = Ui.dp(a, 18) })
                else bar.addView(plus, LinearLayout.LayoutParams(Ui.dp(a, 54), Ui.dp(a, 54)).apply {
                    marginStart = Ui.dp(a, 8); marginEnd = Ui.dp(a, 8)
                })
                continue
            }
            val item = LinearLayout(a)
            item.orientation = LinearLayout.VERTICAL
            item.gravity = Gravity.CENTER
            val p = Ui.dp(a, 6)
            item.setPadding(0, p, 0, p)
            val on = id == selected
            if (on) item.setBackgroundResource(R.drawable.bg_nav_selected)
            val iv = ImageView(a)
            iv.setImageResource(icon)
            iv.imageTintList = ColorStateList.valueOf(if (on) accent else muted)
            val tv = TextView(a)
            tv.text = label
            tv.textSize = 12f
            tv.setTextColor(if (on) accent else muted)
            if (on) tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            tv.gravity = Gravity.CENTER
            item.addView(iv, LinearLayout.LayoutParams(Ui.dp(a, 24), Ui.dp(a, 24)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            item.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = Ui.dp(a, 2) })
            item.setOnClickListener {
                if (on) return@setOnClickListener
                Ui.haptic(it)
                go(a, id)
            }
            if (rail) bar.addView(item, LinearLayout.LayoutParams(Ui.dp(a, 72), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = Ui.dp(a, 8)
            })
            else bar.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = Ui.dp(a, 2); marginEnd = Ui.dp(a, 2)
            })
        }
    }

    @Suppress("DEPRECATION")
    private fun go(a: Activity, id: Int) {
        val cls = when (id) {
            DRIVE -> DrivingActivity::class.java
            CALENDAR -> CalendarActivity::class.java
            STATS -> StatsActivity::class.java
            MONEY -> MoneyActivity::class.java
            TODAY -> TodayActivity::class.java
            SETTINGS -> SettingsActivity::class.java
            else -> MainActivity::class.java
        }
        val i = Intent(a, cls).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        a.startActivity(i)
        a.overridePendingTransition(0, 0)
        if (a !is MainActivity) a.finish()
    }
}
