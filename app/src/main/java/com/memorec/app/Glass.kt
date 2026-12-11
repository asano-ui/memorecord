package com.memorec.app

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch

// =====================================================================
//  Features you can switch off (first open, or Settings → Features)
// =====================================================================

object Features {
    const val TASKS = "tasks"
    const val MONEY = "money"
    const val AI = "ai"
    const val VAULT = "vault"

    private fun p(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun on(c: Context, key: String) = p(c).getBoolean("feat_$key", true)
    fun set(c: Context, key: String, v: Boolean) = p(c).edit().putBoolean("feat_$key", v).apply()
    fun onboarded(c: Context) = p(c).getBoolean("onboarded", false)
    fun setOnboarded(c: Context) = p(c).edit().putBoolean("onboarded", true).apply()
}

/** Glass helpers for views built in code. */
object GlassFx {
    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    /** See-through green with a bright edge (buttons, the floating bubble). */
    fun greenGlass(c: Context, radius: Float, oval: Boolean = false) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(0x8000C853.toInt(), 0x5914B8A6)
    ).apply {
        if (oval) shape = GradientDrawable.OVAL else cornerRadius = radius
        setStroke(dp(c, 1), 0xA65EF29A.toInt())
    }

    /** Floating bubble: thin glowing ring + green glass core. */
    fun bubble(c: Context): android.graphics.drawable.Drawable {
        val ring = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0); setStroke(dp(c, 2), 0x995EF29A.toInt()) }
        val core = greenGlass(c, 0f, oval = true)
        return android.graphics.drawable.LayerDrawable(arrayOf(ring, core)).apply {
            val i = dp(c, 5); setLayerInset(1, i, i, i, i)
        }
    }

    /** Dark frosted pill (floating menu over other apps). */
    fun darkGlass(c: Context, radius: Float) = GradientDrawable().apply {
        cornerRadius = radius
        setColor(0xD90F141E.toInt())
        setStroke(dp(c, 1), 0x33FFFFFF)
    }

    /** Coloured circle behind an icon. */
    fun tint(color: Int, alpha: Int = 56) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color)))
    }

    /** Light version of a colour for icons on dark glass. */
    fun light(color: Int): Int {
        val f = 0.35f
        return Color.rgb(
            (Color.red(color) + (255 - Color.red(color)) * f).toInt(),
            (Color.green(color) + (255 - Color.green(color)) * f).toInt(),
            (Color.blue(color) + (255 - Color.blue(color)) * f).toInt()
        )
    }
}

// =====================================================================
//  First open: what do you want Memo Rec for?
// =====================================================================

class WelcomeActivity : ThemedActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val edit = intent.getBooleanExtra("edit", false)
        val sv = ScrollView(this)
        sv.isFillViewport = true
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 20)
        root.setPadding(p, Ui.dp(this, 36), p, p)
        sv.addView(root)
        setContentView(sv)
        sv.fitsSystemWindows = true

        Ui.text(root, if (edit) "Features" else "What do you want Memo Rec for?", 26f, bold = true)
        Ui.hint(root, "Turn on only what you need. The rest stays hidden — you can change this anytime in Settings → Features.")
            .setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 10))

        fun row(title: String, sub: String, icon: Int, color: Int, key: String?) {
            val card = Ui.card(root)
            val r = LinearLayout(this)
            r.gravity = Gravity.CENTER_VERTICAL
            val iv = ImageView(this)
            iv.setImageResource(icon)
            iv.imageTintList = android.content.res.ColorStateList.valueOf(GlassFx.light(color))
            iv.background = GlassFx.tint(color, 60)
            val ip = Ui.dp(this, 10)
            iv.setPadding(ip, ip, ip, ip)
            r.addView(iv, LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)))
            val t = LinearLayout(this)
            t.orientation = LinearLayout.VERTICAL
            Ui.text(t, title, 16f, bold = true)
            Ui.hint(t, sub)
            r.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dp(this@WelcomeActivity, 14) })
            if (key == null) {
                r.addView(TextView(this).apply { text = "Always on"; textSize = 12f; setTextColor(c(R.attr.mrText2)) })
            } else {
                val sw = MaterialSwitch(this)
                sw.isChecked = Features.on(this, key)
                sw.setOnCheckedChangeListener { _, on -> Features.set(this, key, on) }
                r.addView(sw)
                card.setOnClickListener { sw.toggle() }
            }
            card.addView(r)
        }
        row("Memos", "Voice, text, photo and the floating button", R.drawable.ic_mic, 0xFF00C853.toInt(), null)
        row("Tasks & reminders", "Today list, overdue, morning summary", R.drawable.ic_today, 0xFFF87171.toInt(), Features.TASKS)
        row("Money", "Expenses, budgets, wallets, bills", R.drawable.ic_wallet, 0xFFFBBF24.toInt(), Features.MONEY)
        row("AI assistant", "Ask about your memos. Free Google key", R.drawable.ic_ai, 0xFF22C55E.toInt(), Features.AI)
        row("Secret vault", "Passwords, documents, seed phrases", R.drawable.ic_lock, 0xFFA855F7.toInt(), Features.VAULT)

        root.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        Ui.button(root, if (edit) "Done" else "Continue") { done() }
        if (!edit) Ui.button(root, "Turn everything on", outlined = true) {
            for (k in listOf(Features.TASKS, Features.MONEY, Features.AI, Features.VAULT)) Features.set(this, k, true)
            done()
        }
    }

    private fun done() {
        Features.setOnboarded(this)
        if (BubbleService.isRunning) startService(Intent(this, BubbleService::class.java)
            .setAction(BubbleService.ACTION_REFRESH).putExtra(BubbleService.EXTRA_FROM_UI, true))
        if (!intent.getBooleanExtra("edit", false)) startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        done()
    }
}

// =====================================================================
//  The one + button: add something
// =====================================================================

object PlusSheet {
    fun show(a: ThemedActivity) {
        val d = BottomSheetDialog(a)
        val box = LinearLayout(a)
        box.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(a, 18)
        box.setPadding(p, Ui.dp(a, 10), p, Ui.dp(a, 24))
        box.background = GradientDrawable().apply {
            val r = Ui.dp(a, 26).toFloat()
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setColor(if (ThemeManager.glass(a)) 0xF2121826.toInt() else a.c(R.attr.mrSurface))
            setStroke(Ui.dp(a, 1), a.c(R.attr.mrStroke))
        }
        box.addView(View(a).apply {
            background = GradientDrawable().apply { cornerRadius = 10f; setColor(a.c(R.attr.mrStroke)) }
        }, LinearLayout.LayoutParams(Ui.dp(a, 40), Ui.dp(a, 5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = Ui.dp(a, 12) })
        Ui.text(box, "Add something", 18f, bold = true)

        data class T(val label: String, val icon: Int, val color: Int, val go: () -> Unit)
        val tiles = mutableListOf(
            T("Voice", R.drawable.ic_mic, 0xFF00C853.toInt()) { a.startActivity(Intent(a, QuickVoiceActivity::class.java)) },
            T("Text", R.drawable.ic_text_fields, 0xFF3B82F6.toInt()) { a.startActivity(Intent(a, QuickTextActivity::class.java)) },
            T("Photo", R.drawable.ic_camera, 0xFFA855F7.toInt()) { a.startActivity(Intent(a, QuickCameraActivity::class.java)) }
        )
        if (Features.on(a, Features.MONEY)) tiles += T("Expense", R.drawable.ic_wallet, 0xFFFBBF24.toInt()) { a.startActivity(Intent(a, QuickExpenseActivity::class.java)) }
        if (Features.on(a, Features.TASKS)) tiles += T("Task", R.drawable.ic_today, 0xFFF87171.toInt()) {
            a.startActivity(Intent(a, QuickTextActivity::class.java).putExtra("task", true))
        }
        tiles += T("Checklist", R.drawable.ic_list, 0xFF14B8A6.toInt()) { a.startActivity(Intent(a, QuickChecklistActivity::class.java)) }

        val grid = GridLayout(a)
        grid.columnCount = 3
        tiles.forEachIndexed { i, t ->
            val cell = LinearLayout(a)
            cell.orientation = LinearLayout.VERTICAL
            cell.gravity = Gravity.CENTER
            cell.background = GradientDrawable().apply {
                cornerRadius = Ui.dp(a, 18).toFloat()
                setColor(0x14FFFFFF)
                setStroke(Ui.dp(a, 1), a.c(R.attr.mrStroke))
            }
            val iv = ImageView(a)
            iv.setImageResource(t.icon)
            iv.imageTintList = android.content.res.ColorStateList.valueOf(GlassFx.light(t.color))
            iv.background = GlassFx.tint(t.color, 60)
            val ip = Ui.dp(a, 10)
            iv.setPadding(ip, ip, ip, ip)
            cell.addView(iv, LinearLayout.LayoutParams(Ui.dp(a, 42), Ui.dp(a, 42)))
            cell.addView(TextView(a).apply {
                text = t.label; textSize = 13.5f; setTypeface(Typeface.DEFAULT, Typeface.BOLD); setTextColor(a.c(R.attr.mrText))
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(a, 8) })
            cell.setOnClickListener { Ui.haptic(it); d.dismiss(); t.go() }
            grid.addView(cell, GridLayout.LayoutParams(GridLayout.spec(i / 3), GridLayout.spec(i % 3, 1f)).apply {
                width = 0; height = Ui.dp(a, 96)
                setMargins(Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 4))
            })
        }
        box.addView(grid, Ui.lp(a, 12))

        val aiOn = Features.on(a, Features.AI) && Ai.ready(a)
        val say = MaterialButton(a)
        say.text = if (aiOn) "Just say it — AI sorts it out" else "Just say it (voice memo)"
        say.setIconResource(if (aiOn) R.drawable.ic_ai else R.drawable.ic_mic)
        say.cornerRadius = Ui.dp(a, 16)
        say.minHeight = Ui.dp(a, 54)
        say.setOnClickListener {
            d.dismiss()
            if (aiOn) a.startActivity(Intent(a, AssistantActivity::class.java).putExtra("voice", true))
            else a.startActivity(Intent(a, QuickVoiceActivity::class.java))
        }
        box.addView(say, Ui.lp(a, 12))
        if (aiOn) Ui.hint(box, "e.g. \"Esok 3 petang ambil barang, makan 12 ringgit\"").apply {
            gravity = Gravity.CENTER; setPadding(0, Ui.dp(a, 6), 0, 0)
        }
        d.setContentView(box)
        d.setOnShowListener {
            d.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.setBackgroundColor(Color.TRANSPARENT)
        }
        d.show()
    }
}

// =====================================================================
//  Settings: a short list of sections you tap into
// =====================================================================

object SettingsSections {
    data class Sec(val title: String, val sub: String, val icon: Int, val color: Int, val heads: List<String>, val feature: String? = null)

    private val SECS = listOf(
        Sec("Appearance", "Theme, floating button, animations", R.drawable.ic_category, 0xFFFBBF24.toInt(), listOf("Theme", "Floating menu")),
        Sec("Memos & capture", "Categories, voice, hands-free, sharing", R.drawable.ic_mic, 0xFF14B8A6.toInt(),
            listOf("Categories", "Hands-free", "Speech language", "Location & camera", "Sending", "Shortcuts")),
        Sec("Tasks & reminders", "Smart dates, summaries, calendar, focus", R.drawable.ic_today, 0xFFF87171.toInt(), listOf("Tasks & productivity"), Features.TASKS),
        Sec("Money", "Budgets, wallets, bank notifications", R.drawable.ic_wallet, 0xFFFBBF24.toInt(), listOf("Money"), Features.MONEY),
        Sec("AI assistant", "Gemini key, receipts, voice answers", R.drawable.ic_ai, 0xFF22C55E.toInt(), listOf("AI assistant"), Features.AI),
        Sec("Security & privacy", "App lock, secret vault, SOS", R.drawable.ic_lock, 0xFFA855F7.toInt(), listOf("Privacy", "SOS")),
        Sec("Backup & restore", "Daily backup, restore, trash, export", R.drawable.ic_download, 0xFF3B82F6.toInt(), listOf("Backup & export")),
        Sec("About", "Version and more", R.drawable.ic_info, 0xFF94A3B8.toInt(), listOf("About", "Secret settings"))
    )

    private fun texts(v: View): String = when (v) {
        is TextView -> v.text.toString()
        is ViewGroup -> (0 until v.childCount).joinToString(" ") { texts(v.getChildAt(it)) }
        else -> ""
    }

    /** Call after Settings has built every card. [open] = a section title, or null for the list. */
    fun apply(a: ThemedActivity, root: LinearLayout, open: String?) {
        val groups = LinkedHashMap<String, MutableList<View>>()
        var cur = "_top"
        for (i in 0 until root.childCount) {
            val v = root.getChildAt(i)
            (v.tag as? String)?.takeIf { it.startsWith("h:") }?.let { cur = it.removePrefix("h:") }
            groups.getOrPut(cur) { mutableListOf() }.add(v)
        }
        val title = a.findViewById<TextView>(R.id.screenTitle)
        if (open != null) {
            val sec = SECS.firstOrNull { it.title == open } ?: return
            root.removeAllViews()
            title.text = sec.title
            a.findViewById<View>(R.id.bottomNav)?.visibility = View.GONE
            for (h in sec.heads) groups[h]?.forEach { v ->
                // one heading equal to the page title is redundant
                if (sec.heads.size == 1 && (v.tag as? String) == "h:$h") return@forEach
                root.addView(v)
            }
            return
        }
        val found = groups.mapValues { e -> e.value.joinToString(" ") { texts(it) }.lowercase() }
        root.removeAllViews()
        val search = Ui.field(root, "Search settings", "") {}
        search.inputType = android.text.InputType.TYPE_CLASS_TEXT
        val list = LinearLayout(a)
        list.orientation = LinearLayout.VERTICAL
        root.addView(list)
        fun render(q: String) {
            list.removeAllViews()
            val shown = SECS.filter { s -> (s.feature == null || Features.on(a, s.feature)) && s.heads.any { groups.containsKey(it) } }
                .filter { s -> q.isBlank() || s.title.lowercase().contains(q) || s.heads.any { h -> found[h]?.contains(q) == true } }
            val card = Ui.card(list)
            card.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 4))
            val all = shown + if (q.isBlank()) listOf(Sec("Features", "Choose what shows in the app", R.drawable.ic_category, 0xFF94A3B8.toInt(), emptyList())) else emptyList()
            if (all.isEmpty()) Ui.hint(card, "Nothing found").setPadding(Ui.dp(a, 16), Ui.dp(a, 12), 0, Ui.dp(a, 12))
            all.forEachIndexed { i, s ->
                if (i > 0) card.addView(View(a).apply { setBackgroundColor(a.c(R.attr.mrStroke)) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = Ui.dp(a, 70) })
                val r = LinearLayout(a)
                r.gravity = Gravity.CENTER_VERTICAL
                val pad = Ui.dp(a, 14)
                r.setPadding(pad, Ui.dp(a, 12), pad, Ui.dp(a, 12))
                val iv = ImageView(a)
                iv.setImageResource(s.icon)
                iv.imageTintList = android.content.res.ColorStateList.valueOf(GlassFx.light(s.color))
                iv.background = GradientDrawable().apply {
                    cornerRadius = Ui.dp(a, 12).toFloat()
                    setColor(Color.argb(56, Color.red(s.color), Color.green(s.color), Color.blue(s.color)))
                }
                val ip = Ui.dp(a, 9)
                iv.setPadding(ip, ip, ip, ip)
                r.addView(iv, LinearLayout.LayoutParams(Ui.dp(a, 40), Ui.dp(a, 40)))
                val t = LinearLayout(a)
                t.orientation = LinearLayout.VERTICAL
                t.addView(TextView(a).apply { text = s.title; textSize = 15.5f; setTypeface(Typeface.DEFAULT, Typeface.BOLD); setTextColor(a.c(R.attr.mrText)) })
                t.addView(TextView(a).apply { text = s.sub; textSize = 12.5f; setTextColor(a.c(R.attr.mrText2)) })
                r.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dp(a, 14) })
                r.addView(ImageView(a).apply {
                    setImageResource(R.drawable.ic_chevron_right)
                    imageTintList = android.content.res.ColorStateList.valueOf(a.c(R.attr.mrText2))
                }, LinearLayout.LayoutParams(Ui.dp(a, 20), Ui.dp(a, 20)))
                r.setOnClickListener {
                    Ui.haptic(it)
                    if (s.title == "Features") a.startActivity(Intent(a, WelcomeActivity::class.java).putExtra("edit", true))
                    else a.startActivity(Intent(a, SettingsActivity::class.java).putExtra("section", s.title))
                }
                card.addView(r)
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = render(s?.toString()?.trim()?.lowercase() ?: "")
        })
        render("")
    }
}
