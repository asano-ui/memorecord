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
        sv.fitsSystemWindows = true
        setContentView(sv)
    }

    override fun onResume() { super.onResume(); build() }

    private fun dp(v: Int) = Ui.dp(this, v)
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun pill(text: String, color: Int): TextView = TextView(this).apply {
        this.text = text; textSize = 11.5f; setTextColor(color)
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(ColorUtils.setAlphaComponent(color, 40)); setStroke(dp(1), ColorUtils.setAlphaComponent(color, 120)) }
        setPadding(dp(9), dp(3), dp(9), dp(3))
    }

    private fun build() {
        root.removeAllViews()
        val goals = db.goals().filter { it.shared }
        val head = LinearLayout(this)
        head.gravity = Gravity.CENTER_VERTICAL
        head.addView(TextView(this).apply { text = "Tabung bersama"; textSize = 24f; setTypeface(Typeface.DEFAULT, Typeface.BOLD); setTextColor(c(R.attr.mrText)) },
            LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(pill("⟳ Sync", c(R.attr.mrAccent)).apply {
            setOnClickListener { toast("Syncing…"); Thread { val m = try { Sync.run(this@TabungActivity); "Synced" } catch (e: Exception) { "Sync failed: ${e.message}" }
                runOnUiThread { toast(m); build() } }.start() }
        })
        root.addView(head)

        if (goals.isEmpty()) {
            val card = Ui.card(root)
            Ui.text(card, "No Tabung bersama yet", 16f, bold = true)
            Ui.hint(card, "Make a savings goal you and your partner fill together. Each of you adds your own part and can set your own plan.")
            if (!Partner.hasPartner(this)) Ui.hint(card, "First connect your partner: Settings → Backup & restore → Sync → Sharing with your partner.")
            Ui.button(card, "＋ New Tabung bersama") { newGoal() }
            return
        }
        val g = goals.firstOrNull { it.id == goalId } ?: goals.first()
        goalId = g.id
        if (goals.size > 1) {
            val row = LinearLayout(this)
            for (x in goals) row.addView(pill(x.label, if (x.id == g.id) c(R.attr.mrAccent) else c(R.attr.mrText2)).apply {
                setOnClickListener { goalId = x.id; build() }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6); topMargin = dp(10) })
            root.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        }

        val people = Partner.goalPeople(this, g)
        val st = people.map { Partner.status(this, g, it) }

        // ---- big card ----
        val hero = Ui.card(root, hero = true)
        val top = LinearLayout(this)
        top.addView(TextView(this).apply { text = g.label; textSize = 15f; setTypeface(Typeface.DEFAULT, Typeface.BOLD); setTextColor(c(R.attr.mrHeroText)) }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(TextView(this).apply { text = "Target " + ShareUtil.money(g.target); textSize = 12.5f; setTextColor(c(R.attr.mrHeroText2)) })
        hero.addView(top)
        hero.addView(TextView(this).apply { text = ShareUtil.money(g.saved); textSize = 34f; setTypeface(Typeface.DEFAULT, Typeface.BOLD); setTextColor(c(R.attr.mrHeroText)) },
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        // bar in two colours, one part per person
        val bar = LinearLayout(this)
        bar.background = GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setColor(ColorUtils.setAlphaComponent(c(R.attr.mrHeroText), 40)) }
        bar.clipToOutline = true
        val tgt = maxOf(g.target, g.saved, 1.0)
        st.forEachIndexed { i, s ->
            bar.addView(View(this).apply { setBackgroundColor(if (i == 0) colA else colB) }, LinearLayout.LayoutParams(0, -1, (s.saved / tgt).toFloat()))
        }
        bar.addView(View(this), LinearLayout.LayoutParams(0, -1, (maxOf(0.0, tgt - st.sumOf { it.saved }) / tgt).toFloat()))
        hero.addView(bar, LinearLayout.LayoutParams(-1, dp(10)).apply { topMargin = dp(10) })
        val foot = LinearLayout(this)
        foot.addView(TextView(this).apply { text = "${(g.saved / tgt * 100).toInt()}% reached"; textSize = 12.5f; setTextColor(c(R.attr.mrHeroText2)) }, LinearLayout.LayoutParams(0, -2, 1f))
        foot.addView(TextView(this).apply { text = if (g.saved >= g.target) "🎉 Reached!" else "Left " + ShareUtil.money(g.target - g.saved); textSize = 12.5f; setTextColor(c(R.attr.mrHeroText2)) })
        hero.addView(foot, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // ---- one tile per person ----
        val tiles = LinearLayout(this)
        st.forEachIndexed { i, s ->
            val t = Ui.card(LinearLayout(this))
            (t.parent as? android.view.ViewGroup)?.removeView(t)
            val col = if (i == 0) colA else colB
            val who = LinearLayout(this); who.gravity = Gravity.CENTER_VERTICAL
            who.addView(TextView(this).apply {
                text = s.name.take(1).uppercase(); gravity = Gravity.CENTER; textSize = 15f; setTypeface(Typeface.DEFAULT, Typeface.BOLD); setTextColor(0xFF1B1B1B.toInt())
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col) }
            }, LinearLayout.LayoutParams(dp(32), dp(32)))
            who.addView(TextView(this).apply { text = if (i == 0) "You" else s.name; textSize = 14f; setTypeface(Typeface.DEFAULT, Typeface.BOLD); setTextColor(c(R.attr.mrText)) },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            t.addView(who)
            t.addView(TextView(this).apply { text = ShareUtil.money(s.saved); textSize = 22f; setTypeface(Typeface.DEFAULT, Typeface.BOLD); setTextColor(c(R.attr.mrText)) },
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
            t.addView(TextView(this).apply { text = if (s.hasPlan) s.plan else "No plan"; textSize = 12f; setTextColor(col) })
            val (label, pc) = when {
                s.pausedUntil > 0 -> "☕ Break until " + SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(s.pausedUntil)) to c(R.attr.mrText2)
                !s.hasPlan -> "• No plan yet" to c(R.attr.mrText2)
                s.behind > 0 -> "• Behind " + ShareUtil.money(s.behind) to c(R.attr.mrBad)
                else -> "• On schedule" to c(R.attr.mrGood)
            }
            t.addView(pill(label, pc), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
            tiles.addView(t, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i == 0) marginEnd = dp(10) })
        }
        root.addView(tiles, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // ---- partner is behind / short this period ----
        st.drop(1).firstOrNull()?.let { s ->
            val short = s.periodAmt - s.periodSaved
            if (s.hasPlan && s.pausedUntil == 0L && (s.behind > 0 || (short > 0 && s.daysIn >= 1 && s.periodWord != "today"))) {
                val w = Ui.card(root)
                Ui.text(w, "⏰ ${s.name} saved ${ShareUtil.money(s.periodSaved)} of ${ShareUtil.money(s.periodAmt)} ${s.periodWord}." +
                    (if (short > 0) " Short ${ShareUtil.money(short)}." else "") +
                    (if (s.behind > 0) " Behind ${ShareUtil.money(s.behind)} overall." else "") +
                    (if (s.daysIn > 0) " ${s.daysIn} day${if (s.daysIn > 1) "s" else ""} in." else ""), 14f)
                val btns = LinearLayout(this)
                btns.addView(com.google.android.material.button.MaterialButton(this).apply {
                    text = "Remind"; setOnClickListener {
                        db.saveGoal(Partner.nudge(this@TabungActivity, g, s.id)); Sync.now(this@TabungActivity)
                        toast("${s.name} will get a reminder after sync"); build()
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                btns.addView(com.google.android.material.button.MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "Give a break"; setOnClickListener { giveBreak(g, s) }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                w.addView(btns, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }
        }

        // ---- my buttons ----
        val act = Ui.card(root)
        Ui.button(act, "＋ Save money") { amount("Save to ${g.name}") { a -> save(g, a) } }
        Ui.button(act, "－ Take money out", outlined = true) { amount("Take from ${g.name}") { a -> save(g, -a) } }
        Ui.button(act, if (st.firstOrNull()?.hasPlan == true) "My plan: ${st.first().plan}" else "Set my plan (e.g. RM38 a day)", outlined = true) { plan(g) }
        if (Partner.hasPartner(this) && st.size < 2) Ui.hint(act, "Your partner shows here after their phone syncs.")

        // ---- activity ----
        val log = Partner.goalLog(this, g)
        Ui.heading(root, "Recent activity")
        val lc = Ui.card(root)
        if (log.isEmpty()) Ui.hint(lc, "Nothing saved yet.")
        val df = SimpleDateFormat("EEE, d MMM · h:mm a", Locale.ENGLISH)
        for ((who, a, at) in log.take(15)) {
            Ui.row(lc, (if (a >= 0) "$who saved" else "$who took out") + "\n" + df.format(Date(at)),
                (if (a >= 0) "+" else "−") + ShareUtil.money(kotlin.math.abs(a)), c(if (a >= 0) R.attr.mrGood else R.attr.mrBad))
        }
        Ui.button(root, "✏️ Edit goal in Money", outlined = true) { startActivity(android.content.Intent(this, MoneyActivity::class.java)) }
    }

    private fun save(g: Goal, a: Double) {
        val ng = Partner.addToGoal(this, g, a)
        db.saveGoal(ng)
        Sync.now(this)
        if (ng.saved >= ng.target && g.saved < g.target) toast("🎉 Goal reached: ${g.name}!") else toast(if (a >= 0) "Saved ${ShareUtil.money(a)}" else "Took out ${ShareUtil.money(-a)}")
        build()
    }

    private fun amount(title: String, done: (Double) -> Unit) {
        val b = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val f = Ui.field(b, "RM", "", decimal = true) {}
        MaterialAlertDialogBuilder(this).setTitle(title).setView(b)
            .setPositiveButton("OK") { _, _ -> Rm.parse(f.text.toString())?.takeIf { it > 0 }?.let(done) }
            .setNegativeButton("Cancel", null).show()
    }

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
        val name = Ui.field(b, "What for? e.g. Simpanan Rumah Kita", "") {}
        val tgt = Ui.field(b, "Target (RM)", "", decimal = true) {}
        MaterialAlertDialogBuilder(this).setTitle("New Tabung bersama").setView(b)
            .setPositiveButton("Create") { _, _ ->
                val t = Rm.parse(tgt.text.toString())
                if (name.text.isBlank() || t == null || t <= 0) { toast("Enter a name and target"); return@setPositiveButton }
                goalId = db.saveGoal(Goal(name = name.text.toString().trim(), emoji = "💞", target = t, shared = true))
                Sync.now(this); build()
            }.setNegativeButton("Cancel", null).show()
    }
}
