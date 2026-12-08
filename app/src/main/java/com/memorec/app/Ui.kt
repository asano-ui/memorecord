package com.memorec.app

import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch

/** Small helpers to build the Settings and Stats screens in code. */
object Ui {
    fun dp(c: Context, v: Int) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics).toInt()

    private fun lp(c: Context, top: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(c, top) }

    fun heading(parent: LinearLayout, text: String): TextView {
        val c = parent.context
        val t = TextView(c, null, 0, R.style.Memo_Heading)
        t.text = text
        parent.addView(t, lp(c, 22))
        return t
    }

    /** A rounded card to group rows. */
    fun card(parent: LinearLayout): LinearLayout {
        val c = parent.context
        val card = LinearLayout(c)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundResource(R.drawable.bg_card)
        val p = dp(c, 14)
        card.setPadding(p, dp(c, 6), p, dp(c, 10))
        parent.addView(card, lp(c, 8))
        return card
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
        t.setTextColor(ContextCompat.getColor(c, R.color.text_secondary))
        t.textSize = 12f
        parent.addView(t, lp(c, 0))
        return t
    }

    fun field(
        parent: LinearLayout, hint: String, value: String, number: Boolean = false, phone: Boolean = false,
        onChange: (String) -> Unit
    ): EditText {
        val c = parent.context
        val e = EditText(c)
        e.hint = hint
        e.setText(value)
        e.setBackgroundResource(R.drawable.bg_input)
        val p = dp(c, 12)
        e.setPadding(p, p, p, p)
        e.setTextColor(ContextCompat.getColor(c, R.color.text_primary))
        e.setHintTextColor(ContextCompat.getColor(c, R.color.text_secondary))
        e.textSize = 15f
        e.inputType = when {
            number -> InputType.TYPE_CLASS_NUMBER
            phone -> InputType.TYPE_CLASS_PHONE
            else -> InputType.TYPE_CLASS_TEXT
        }
        e.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        e.doAfterTextChanged { onChange(it?.toString() ?: "") }
        parent.addView(e, lp(c, 8))
        return e
    }

    fun button(parent: LinearLayout, text: String, outlined: Boolean = false, onClick: () -> Unit): MaterialButton {
        val c = parent.context
        val style = if (outlined) com.google.android.material.R.attr.materialButtonOutlinedStyle
        else com.google.android.material.R.attr.materialButtonStyle
        val b = MaterialButton(c, null, style)
        b.text = text
        b.cornerRadius = dp(c, 14)
        b.setOnClickListener { onClick() }
        parent.addView(b, lp(c, 8))
        return b
    }

    /** Big number tile used by Stats. */
    fun tile(parent: LinearLayout, label: String, value: String): LinearLayout {
        val c = parent.context
        val box = LinearLayout(c)
        box.orientation = LinearLayout.VERTICAL
        box.setBackgroundResource(R.drawable.bg_card)
        val p = dp(c, 12)
        box.setPadding(p, p, p, p)
        val l = TextView(c)
        l.text = label
        l.textSize = 11f
        l.letterSpacing = 0.12f
        l.setTextColor(ContextCompat.getColor(c, R.color.text_secondary))
        val v = TextView(c)
        v.text = value
        v.textSize = 18f
        v.typeface = Typeface.MONOSPACE
        v.setTypeface(v.typeface, Typeface.BOLD)
        v.setTextColor(ContextCompat.getColor(c, R.color.neon))
        box.addView(l)
        box.addView(v)
        return box
    }

    fun row(parent: LinearLayout, left: String, right: String) {
        val c = parent.context
        val r = LinearLayout(c)
        r.orientation = LinearLayout.HORIZONTAL
        val p = dp(c, 6)
        r.setPadding(0, p, 0, p)
        val l = TextView(c)
        l.text = left
        l.textSize = 15f
        l.setTextColor(ContextCompat.getColor(c, R.color.text_primary))
        val rt = TextView(c)
        rt.text = right
        rt.textSize = 15f
        rt.typeface = Typeface.MONOSPACE
        rt.setTextColor(ContextCompat.getColor(c, R.color.neon))
        r.addView(l, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(rt)
        parent.addView(r)
    }
}
