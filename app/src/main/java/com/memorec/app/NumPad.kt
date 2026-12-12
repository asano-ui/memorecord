package com.memorec.app

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import java.util.Locale

/**
 * The same number pad as the expense screen, for every number box in the app.
 * Money: cash-register style (1 2 5 0 → 12.50, no dot to press, "00" key).
 * Whole numbers: plain digits.
 */
object NumPad {

    /** Use the pad instead of the keyboard for this box. */
    fun attach(e: EditText, money: Boolean, signed: Boolean = false) {
        e.showSoftInputOnFocus = false
        e.isCursorVisible = false
        e.setOnClickListener { show(e, money, signed) }
        e.setOnFocusChangeListener { v, has ->
            if (has) {
                (v.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
                show(e, money, signed)
            }
        }
    }

    private var open: BottomSheetDialog? = null

    fun show(e: EditText, money: Boolean, signed: Boolean = false) =
        sheet(e.context, (e.hint ?: "").toString(), e.text.toString(), money, signed, "Done", { e.setText(it) }, null, { e.clearFocus() })

    /**
     * Open the pad straight away, with no box behind it (e.g. "Save to Raya 2028").
     * [onDone] gets the amount when the big button is pressed; nothing happens on cancel.
     */
    fun ask(c: Context, title: String, money: Boolean = true, start: String = "", button: String = "Save", onDone: (Double) -> Unit) {
        var last = start
        sheet(c, title, start, money, false, button, { last = it }, {
            val v = last.toDoubleOrNull()
            if (v != null && v > 0) onDone(v)
        }, {})
    }

    private fun sheet(
        c: Context, label: String, startRaw: String, money: Boolean, signed: Boolean, button: String,
        onChange: (String) -> Unit, onDone: (() -> Unit)?, onClose: () -> Unit
    ) {
        if (open?.isShowing == true) return
        fun dp(v: Int) = Ui.dp(c, v)
        val raw = startRaw.replace(",", "").trim()
        var neg = signed && raw.startsWith("-")
        val start = raw.removePrefix("-").toDoubleOrNull()
        var digits = when {
            start == null || start == 0.0 -> ""
            money -> Math.round(start * 100).toString()
            else -> Math.round(start).toString()
        }

        val box = LinearLayout(c)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(18), dp(14), dp(18), dp(18))
        box.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadii = floatArrayOf(dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), 0f, 0f, 0f, 0f)
            setColor(c.themeColor(R.attr.mrSurface).let { if (android.graphics.Color.alpha(it) < 200) 0xF2121826.toInt() else it })
        }
        val title = TextView(c).apply { text = label; textSize = if (onDone != null) 17f else 13f
            if (onDone != null) setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
            setTextColor(c.themeColor(if (onDone != null) R.attr.mrText else R.attr.mrText2)) }
        box.addView(title)
        val shown = TextView(c).apply {
            textSize = 34f; gravity = Gravity.END
            setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
            setTextColor(c.themeColor(R.attr.mrText))
        }
        box.addView(shown, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) })

        fun value(): String {
            if (digits.isEmpty()) return ""
            val n = digits.toLong()
            val s = if (money) String.format(Locale.US, "%d.%02d", n / 100, n % 100) else n.toString()
            return (if (neg) "-" else "") + s
        }
        fun render() {
            val n = digits.toLongOrNull() ?: 0L
            shown.text = (if (neg) "−" else "") + if (money) String.format(Locale.US, "RM %,d.%02d", n / 100, n % 100) else String.format(Locale.US, "%,d", n)
            onChange(value())
        }
        fun key(k: String) {
            when (k) {
                "⌫" -> digits = digits.dropLast(1)
                "±" -> neg = !neg
                else -> {
                    val next = (digits + k).trimStart('0')
                    if (next.length <= (if (money) 9 else 7)) digits = next
                }
            }
            render()
        }

        val pad = GridLayout(c)
        pad.columnCount = 3
        val last = when { signed -> "±"; money -> "00"; else -> "" }
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", last, "0", "⌫")
        keys.forEachIndexed { i, k ->
            val b = MaterialButton(c, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            b.text = k
            b.textSize = 22f
            b.cornerRadius = dp(14)
            b.insetTop = 0; b.insetBottom = 0
            if (k.isEmpty()) b.visibility = View.INVISIBLE
            b.setOnClickListener { Ui.haptic(it); key(k) }
            if (k == "⌫") b.setOnLongClickListener { digits = ""; neg = false; render(); true }
            pad.addView(b, GridLayout.LayoutParams(GridLayout.spec(i / 3), GridLayout.spec(i % 3, 1f)).apply {
                width = 0; height = dp(56); setMargins(dp(3), dp(3), dp(3), dp(3))
            })
        }
        box.addView(pad, LinearLayout.LayoutParams(-1, -2))
        val d = BottomSheetDialog(c)
        val done = MaterialButton(c).apply { text = button; cornerRadius = dp(14); setOnClickListener { Ui.haptic(it); onDone?.invoke(); d.dismiss() } }
        box.addView(done, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(8) })
        if (signed && money) Ui.hint(box, "± makes it a minus amount")

        // not wider than a phone on tablets
        val wrap = android.widget.FrameLayout(c)
        val maxW = dp(480)
        wrap.addView(box, android.widget.FrameLayout.LayoutParams(if (c.resources.displayMetrics.widthPixels > maxW) maxW else -1, -2, Gravity.CENTER_HORIZONTAL))
        d.setContentView(wrap)
        (wrap.parent as? View)?.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        d.setOnShowListener { d.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED; d.behavior.skipCollapsed = true }
        d.setOnDismissListener { open = null; onClose() }
        open = d
        render()
        d.show()
    }
}
