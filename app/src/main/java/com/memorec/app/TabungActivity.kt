package com.memorec.app

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Tabung bersama: save together with your partner. */
class TabungActivity : ThemedActivity() {
    private lateinit var root: LinearLayout
    private val db by lazy { MemoDb(this) }
    private var goalId = 0L
    private val colA = 0xFFF5B83D.toInt() // me
    private val colB = 0xFFEC6FAE.toInt() // partner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        goalId = intent.getLongExtra("goal", 0L)
        val sv = ScrollView(this)
        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 18)
        root.setPadding(p, Ui.dp(this, 26), p, Ui.dp(this, 30))
        sv.addView(root)
        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.fitsSystemWindows = true
        page.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(layoutInflater.inflate(R.layout.bottom_nav, page, false))
        setContentView(page)
        BottomNav.setup(this, BottomNav.MONEY)
    }

    override fun onResume() { super.onResume(); build() }

    private fun dp(v: Int) = Ui.dp(this, v)
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun pill(text: String, color: Int): TextView = TextView(this).apply {
        this.text = text; textSize = 11.5f; setTextColor(color)
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(ColorUtils.setAlphaComponent(color, 40)); setStroke(dp(1), ColorUtils.setAlphaComponent(color, 120)) }
        setPadding(dp(9), dp(3), dp(9), dp(3))
    }

    /** RM3,120 (no cents when it's a whole number). */
    private fun rm(v: Double) = if (kotlin.math.abs(v - Math.round(v)) < 0.005) String.format(Locale.US, "RM%,d", Math.round(v)) else String.format(Locale.US, "RM%,.2f", v)

    private fun glass(fill: Int = 0x14FFFFFF, stroke: Int = 0x2EFFFFFF, radius: Int = 22): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat(); setColor(fill); setStroke(dp(1), stroke)
    }

    private fun tv(text: CharSequence, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color); if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun avatar(letter: String, col: Int, size: Int = 34) = TextView(this).apply {
        text = letter.take(1).uppercase(); gravity = Gravity.CENTER; textSize = size / 2.3f; setTypeface(Typeface.DEFAULT, Typeface.BOLD); setTextColor(0xFF1B1B1B.toInt())
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col) }
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    private fun bold(s: String, vararg parts: String): CharSequence {
        val sb = android.text.SpannableString(s)
        for (p in parts) { val k = s.indexOf(p); if (k >= 0) sb.setSpan(android.text.style.StyleSpan(Typeface.BOLD), k, k + p.length, 0) }
        return sb
    }

    private fun solidBtn(text: String, fill: Int, fg: Int, onClick: () -> Unit) = TextView(this).apply {
        this.text = text; gravity = Gravity.CENTER; textSize = 15f; setTypeface(Typeface.DEFAULT, Typeface.BOLD); setTextColor(fg)
        background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(fill) }
        setPadding(0, dp(13), 0, dp(13)); isClickable = true; isFocusable = true
        foreground = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(-1) })
        setOnClickListener { Ui.haptic(it); onClick() }
    }

    private fun build() {
        root.removeAllViews()
        val text = c(R.attr.mrText); val text2 = c(R.attr.mrText2)
        val goals = db.goals().filter { it.shared }
        val head = LinearLayout(this)
        head.gravity = Gravity.CENTER_VERTICAL
        head.addView(tv("Shared savings", 28f, text, true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(pill("⟳ Sync", c(R.attr.mrAccent)).apply {
            textSize = 13f; setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { toast("Syncing…"); Thread { val m = try { Sync.run(this@TabungActivity); "Synced" } catch (e: Exception) { "Sync failed: ${e.message}" }
                runOnUiThread { toast(m); build() } }.start() }
        })
        head.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_add); imageTintList = android.content.res.ColorStateList.valueOf(text)
            background = glass(radius = 14); val pd = dp(10); setPadding(pd, pd, pd, pd)
            contentDescription = "Invite partner"
            setOnClickListener { startActivity(android.content.Intent(this@TabungActivity, SettingsActivity::class.java).putExtra("section", "Backup & restore")) }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(10) })
        root.addView(head)

        if (goals.isEmpty()) {
            val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = glass(); setPadding(dp(18), dp(18), dp(18), dp(18)) }
            card.addView(tv("Save together", 18f, text, true))
            card.addView(tv("Make a goal you and your partner fill together. Each of you adds your own part and can set your own plan.", 14f, text2).apply { setPadding(0, dp(6), 0, dp(14)) })
            if (!Partner.hasPartner(this)) card.addView(tv("Tip: connect your partner first with the ＋ button above.", 13f, text2).apply { setPadding(0, 0, 0, dp(12)) })
            card.addView(solidBtn("＋ New shared savings", colA, 0xFF1B1B1B.toInt()) { newGoal() })
            root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
            return
        }
        val g = goals.firstOrNull { it.id == goalId } ?: goals.first()
        goalId = g.id
        if (goals.size > 1) {
            val row = LinearLayout(this)
            for (x in goals) row.addView(pill(x.label, if (x.id == g.id) c(R.attr.mrAccent) else text2).apply {
                setOnClickListener { goalId = x.id; build() }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6); topMargin = dp(12) })
            row.addView(pill("＋ New", text2).apply { setOnClickListener { newGoal() } }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
            root.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        }

        // phone: one column · tablet: goal on the left, activity on the right
        var main = root
        var side = root
        if (Ui.tablet(this)) {
            val cols = LinearLayout(this)
            main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            cols.addView(main, LinearLayout.LayoutParams(0, -2, 1.15f).apply { marginEnd = dp(20) })
            cols.addView(side, LinearLayout.LayoutParams(0, -2, 1f))
            root.addView(cols, LinearLayout.LayoutParams(-1, -2))
        }

        val people = Partner.goalPeople(this, g)
        val st = people.map { Partner.status(this, g, it) }
        val tgt = maxOf(g.target, 1.0)

        // ---- big glass card ----
        val hero = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = glass(0x1AFFFFFF, 0x38FFFFFF, 24); setPadding(dp(18), dp(18), dp(18), dp(16)) }
        val top = LinearLayout(this)
        top.addView(tv(g.name, 15f, text, true), LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(tv("Target " + rm(g.target), 13.5f, text2))
        hero.addView(top)
        hero.addView(tv(rm(g.saved), 40f, text, true), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
        val bar = LinearLayout(this)
        bar.background = GradientDrawable().apply { cornerRadius = dp(7).toFloat(); setColor(0x26FFFFFF) }
        bar.clipToOutline = true
        st.forEachIndexed { i, s -> if (s.saved > 0) bar.addView(View(this).apply { setBackgroundColor(if (i == 0) colA else colB) }, LinearLayout.LayoutParams(0, -1, (minOf(s.saved, tgt) / tgt).toFloat())) }
        bar.addView(View(this), LinearLayout.LayoutParams(0, -1, (maxOf(0.0, tgt - st.sumOf { it.saved }) / tgt).toFloat().coerceAtLeast(0.0001f)))
        hero.addView(bar, LinearLayout.LayoutParams(-1, dp(12)).apply { topMargin = dp(10) })
        val foot = LinearLayout(this)
        foot.addView(tv("${(g.saved / tgt * 100).toInt()}% reached", 13.5f, text2), LinearLayout.LayoutParams(0, -2, 1f))
        foot.addView(tv(if (g.saved >= g.target) "🎉 Reached!" else "Left " + rm(g.target - g.saved), 13.5f, text2))
        hero.addView(foot, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        main.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        // ---- two cards side by side: you + partner ----
        val tiles = LinearLayout(this)
        for (i in 0..1) {
            val s = st.getOrNull(i)
            val col = if (i == 0) colA else colB
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = glass(radius = 20); setPadding(dp(14), dp(14), dp(14), dp(14)) }
            val who = LinearLayout(this); who.gravity = Gravity.CENTER_VERTICAL
            val nm = if (s == null) "Partner" else if (i == 0) Partner.myName(this).ifBlank { "You" } else s.name
            who.addView(avatar(nm, col))
            val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            names.addView(tv(nm, 15f, text, true))
            names.addView(tv(if (i == 0) "You" else if (s == null) "Not connected" else "Partner", 11.5f, text2))
            who.addView(names, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
            t.addView(who)
            if (s == null) {
                t.addView(tv("Invite your partner to save together.", 13f, text2).apply { setPadding(0, dp(12), 0, dp(10)) })
                t.addView(pill("＋ Invite", col).apply { setOnClickListener {
                    startActivity(android.content.Intent(this@TabungActivity, SettingsActivity::class.java).putExtra("section", "Backup & restore")) } })
            } else {
                t.addView(tv(rm(s.saved), 26f, text, true), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
                t.addView(tv(if (s.hasPlan) s.plan.replace("RM ", "RM") else "No plan yet", 13f, col))
                val (label, pc) = when {
                    s.pausedUntil > 0 -> "☕ Break until " + SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(s.pausedUntil)) to text2
                    !s.hasPlan -> "• Set a plan" to text2
                    s.behind > 0 -> "• Behind " + rm(s.behind) to 0xFFF87171.toInt()
                    else -> "• On schedule" to 0xFF5EF29A.toInt()
                }
                t.addView(pill(label, pc).apply { if (i == 0 && !s.hasPlan) setOnClickListener { plan(g) } }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
            }
            tiles.addView(t, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i == 0) marginEnd = dp(12) })
        }
        main.addView(tiles, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        // ---- partner is behind / short this period ----
        st.getOrNull(1)?.let { s ->
            val short = s.periodAmt - s.periodSaved
            if (s.hasPlan && s.pausedUntil == 0L && (s.behind > 0 || (short > 0 && s.daysIn >= 1 && s.periodWord != "today"))) {
                val w = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = glass(0x26F87171, 0x4DF87171, 20); setPadding(dp(16), dp(16), dp(16), dp(16)) }
                val a = rm(s.periodSaved); val b = rm(s.periodAmt); val sh = rm(maxOf(short, s.behind))
                val msg = "${s.name} saved $a of $b ${s.periodWord}. Short $sh" + (if (s.daysIn > 0) ", ${s.daysIn} day${if (s.daysIn > 1) "s" else ""} in." else ".")
                val line = LinearLayout(this)
                line.addView(tv("🕒", 15f, text), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) })
                line.addView(tv(bold(msg, a, sh), 15f, text), LinearLayout.LayoutParams(0, -2, 1f))
                w.addView(line)
                val btns = LinearLayout(this)
                btns.addView(solidBtn("Remind", colA, 0xFF1B1B1B.toInt()) {
                    db.saveGoal(Partner.nudge(this, g, s.id)); Sync.now(this); toast("${s.name} will get a reminder after sync"); build()
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })
                btns.addView(solidBtn("Give a break", 0x26FFFFFF, text) { giveBreak(g, s) }, LinearLayout.LayoutParams(0, -2, 1f))
                w.addView(btns, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
                main.addView(w, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            }
        }

        // ---- my actions ----
        main.addView(solidBtn("＋ Save money", colA, 0xFF1B1B1B.toInt()) { amount("Save to ${g.name}") { a -> save(g, a) } },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        val small = LinearLayout(this)
        small.addView(solidBtn("－ Take out", 0x1AFFFFFF, text) { amount("Take from ${g.name}") { a -> save(g, -a) } }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        small.addView(solidBtn(if (st.firstOrNull()?.hasPlan == true) "My plan" else "Set my plan", 0x1AFFFFFF, text) { plan(g) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        small.addView(solidBtn("Edit", 0x1AFFFFFF, text) { startActivity(android.content.Intent(this, MoneyActivity::class.java)) }, LinearLayout.LayoutParams(0, -2, 1f))
        main.addView(small, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // ---- activity ----
        val log = Partner.goalLog(this, g)
        val ah = LinearLayout(this)
        ah.addView(tv("Recent activity", 16f, text, true), LinearLayout.LayoutParams(0, -2, 1f))
        if (log.isNotEmpty()) ah.addView(tv("${log.size} entries", 13f, text2))
        side.addView(ah, LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (side === root) dp(22) else dp(16) })
        val lc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = glass(radius = 20); setPadding(dp(14), dp(6), dp(14), dp(6)) }
        if (log.isEmpty()) lc.addView(tv("Nothing saved yet. Tap Save money to start.", 14f, text2).apply { setPadding(0, dp(12), 0, dp(12)) })
        val df = SimpleDateFormat("EEE, d MMM", Locale.ENGLISH)
        val me = Partner.myName(this).ifBlank { "You" }
        log.take(if (side === root) 15 else 30).forEachIndexed { k, (who, a, at) ->
            if (k > 0) lc.addView(View(this).apply { setBackgroundColor(0x1FFFFFFF) }, LinearLayout.LayoutParams(-1, dp(1)))
            val r = LinearLayout(this); r.gravity = Gravity.CENTER_VERTICAL; r.setPadding(0, dp(10), 0, dp(10))
            val isMe = who == "You"
            r.addView(avatar(if (isMe) me else who, if (isMe) colA else colB, 32))
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(tv((if (isMe) "You" else who) + (if (a >= 0) " saved" else " took out"), 15f, text, true))
            col.addView(tv(df.format(Date(at)), 12.5f, text2))
            r.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
            r.addView(tv((if (a >= 0) "+" else "−") + rm(kotlin.math.abs(a)), 16f, if (a >= 0) 0xFF5EF29A.toInt() else 0xFFF87171.toInt(), true))
            lc.addView(r)
        }
        side.addView(lc, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun save(g: Goal, a: Double) {
        val ng = Partner.addToGoal(this, g, a)
        db.saveGoal(ng)
        Sync.now(this)
        if (ng.saved >= ng.target && g.saved < g.target) toast("🎉 Goal reached: ${g.name}!") else toast(if (a >= 0) "Saved ${ShareUtil.money(a)}" else "Took out ${ShareUtil.money(-a)}")
        build()
    }

    /** Amount: the cash-register number pad opens straight away (no keyboard, no extra box). */
    private fun amount(title: String, done: (Double) -> Unit) =
        NumPad.ask(this, title, money = true, button = if (title.startsWith("Take")) "Take out" else "Save", onDone = done)

    private fun plan(g: Goal) {
        val b = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val f = Ui.field(b, "RM each time (0 = no plan)", "", decimal = true) {}
        var per = "week"
        val group = com.google.android.material.button.MaterialButtonToggleGroup(this).apply { isSingleSelection = true; isSelectionRequired = true }
        val ids = mutableMapOf<Int, String>()
        for ((k, label) in listOf("day" to "Day", "week" to "Week", "month" to "Month")) {
            val bt = com.google.android.material.button.MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            bt.id = View.generateViewId(); bt.text = label; ids[bt.id] = k
            group.addView(bt, LinearLayout.LayoutParams(0, -2, 1f))
            if (k == per) group.check(bt.id)
        }
        group.addOnButtonCheckedListener { _, id, checked -> if (checked) per = ids[id] ?: "week" }
        b.addView(group, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        MaterialAlertDialogBuilder(this).setTitle("My plan for ${g.name}").setView(b)
            .setPositiveButton("Save") { _, _ ->
                val a = Rm.parse(f.text.toString()) ?: 0.0
                db.saveGoal(Partner.setPlan(this, g, a, per)); Sync.now(this); build()
            }.setNegativeButton("Cancel", null).show()
        f.post { NumPad.show(f, money = true) }
    }

    private fun giveBreak(g: Goal, s: Partner.PStatus) {
        val opts = listOf(3, 7, 14, 30)
        MaterialAlertDialogBuilder(this).setTitle("Give ${s.name} a break")
            .setItems(opts.map { "$it days" }.toTypedArray()) { _, i ->
                db.saveGoal(Partner.pause(this, g, s.id, opts[i])); Sync.now(this)
                toast("${s.name}'s plan is paused for ${opts[i]} days"); build()
            }.show()
    }

    private fun newGoal() {
        val b = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val name = Ui.field(b, "What for? e.g. Our house fund", "") {}
        val tgt = Ui.field(b, "Target (RM)", "", decimal = true) {}
        MaterialAlertDialogBuilder(this).setTitle("New shared savings").setView(b)
            .setPositiveButton("Create") { _, _ ->
                val t = Rm.parse(tgt.text.toString())
                if (name.text.isBlank() || t == null || t <= 0) { toast("Enter a name and target"); return@setPositiveButton }
                goalId = db.saveGoal(Goal(name = name.text.toString().trim(), emoji = "💞", target = t, shared = true))
                Sync.now(this); build()
            }.setNegativeButton("Cancel", null).show()
    }
}
