package com.memorec.app

import android.app.AlarmManager
import android.app.DatePickerDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Money hub: budgets, insights, wallets, recurring bills, savings goals, debts, split bill, reports. */
class MoneyActivity : ThemedActivity() {

    private lateinit var root: LinearLayout
    /** Where the next section goes (left or right column on a tablet). */
    private lateinit var col: LinearLayout
    private val db by lazy { MemoDb(this) }
    private val dFmt = SimpleDateFormat("d MMM", Locale.ENGLISH)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scroll)
        findViewById<TextView>(R.id.screenTitle).text = "Money"
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        BottomNav.setup(this, BottomNav.MONEY)
        root = findViewById(R.id.container)
    }

    override fun onResume() {
        super.onResume()
        try { Recurring.process(this) } catch (e: Exception) {}
        build()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun monthStart(back: Int = 0) = Calendar.getInstance().apply {
        timeInMillis = Budget.monthStart(); add(Calendar.MONTH, -back)
    }.timeInMillis

    /** Money memos that already happened in [from, to). */
    private fun money(from: Long, to: Long): List<Memo> {
        val now = System.currentTimeMillis()
        return db.between(from, to).filter { it.amount != null && it.type != MemoType.TRANSFER && it.shownAt <= now }
    }

    private fun build() {
        root.removeAllViews()
        val now = System.currentTimeMillis()
        val m0 = monthStart()
        val m1 = monthStart(1)
        val thisMonth = money(m0, now + 1)
        val lastMonth = money(m1, m0)
        val spent = thisMonth.sumOf { it.expense }
        val inc = thisMonth.sumOf { it.income }
        val good = c(R.attr.mrGood)
        val bad = c(R.attr.mrBad)

        val tablet = Ui.tablet(this)
        val wallets = db.wallets()
        val text2 = c(R.attr.mrText2)

        // ---- top: total + this month, and the 3 quick buttons ----
        val top = LinearLayout(this)
        top.orientation = if (tablet) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        root.addView(top, LinearLayout.LayoutParams(-1, -2))
        val heroHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        top.addView(heroHost, if (tablet) LinearLayout.LayoutParams(0, -2, 1.3f).apply { marginEnd = Ui.dp(this@MoneyActivity, 12) } else LinearLayout.LayoutParams(-1, -2))
        val hero = Ui.card(heroHost, hero = true)
        val heroT = c(R.attr.mrHeroText); val heroT2 = c(R.attr.mrHeroText2)
        val total = wallets.sumOf { db.balance(it) }
        hero.addView(TextView(this).apply { text = if (wallets.isNotEmpty()) "ALL WALLETS" else "THIS MONTH · NET"; textSize = 11f; letterSpacing = 0.1f; setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD); setTextColor(heroT2) })
        hero.addView(TextView(this).apply { text = if (wallets.isNotEmpty()) ShareUtil.net(total) else ShareUtil.net(inc - spent); textSize = 30f; setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD); setTextColor(heroT) })
        val days = ((now - m0) / 86_400_000L + 1).coerceAtLeast(1)
        hero.addView(TextView(this).apply {
            text = SimpleDateFormat("MMMM", Locale.ENGLISH).format(Date(m0)) + " · spent " + ShareUtil.money(spent) + " · in " + ShareUtil.money(inc) + " · net " + ShareUtil.net(inc - spent) +
                (if (spent > 0) "\n≈ " + Rm.short(spent / days) + " a day" else "")
            textSize = 12.5f; setTextColor(heroT2)
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = Ui.dp(this@MoneyActivity, 4) })

        val add = LinearLayout(this)
        top.addView(add, if (tablet) LinearLayout.LayoutParams(0, -1, 1f) else LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@MoneyActivity, 4) })
        fun quick(sign: String, label: String, tint: Int?, go: () -> Unit) {
            val t = TextView(this)
            t.text = "$sign\n$label"
            t.gravity = android.view.Gravity.CENTER
            t.textSize = 13.5f
            t.setTextColor(c(R.attr.mrText))
            t.setLineSpacing(0f, 1.1f)
            t.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = Ui.dp(this@MoneyActivity, 16).toFloat()
                setColor(if (tint != null) androidx.core.graphics.ColorUtils.setAlphaComponent(tint, 38) else c(R.attr.mrSurface))
                setStroke(Ui.dp(this@MoneyActivity, 1), if (tint != null) androidx.core.graphics.ColorUtils.setAlphaComponent(tint, 120) else c(R.attr.mrStroke))
            }
            t.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10))
            t.setOnClickListener { Ui.haptic(it); go() }
            add.addView(t, LinearLayout.LayoutParams(0, if (tablet) -1 else -2, 1f).apply {
                marginEnd = Ui.dp(this@MoneyActivity, 8); topMargin = Ui.dp(this@MoneyActivity, if (tablet) 10 else 2); bottomMargin = Ui.dp(this@MoneyActivity, if (tablet) 10 else 0)
            })
        }
        quick("−", "Spend", bad) { startActivity(Intent(this, QuickExpenseActivity::class.java)) }
        quick("+", "Income", good) { startActivity(Intent(this, QuickExpenseActivity::class.java).putExtra("income", true)) }
        quick("🎙", "Say", null) { startActivity(Intent(this, QuickExpenseActivity::class.java).putExtra("voice", true)) }

        // ---- columns: two on a tablet, one on a phone ----
        val left: LinearLayout; val right: LinearLayout
        if (tablet) {
            val cols = LinearLayout(this)
            left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            cols.addView(left, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(this@MoneyActivity, 12) })
            cols.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
            root.addView(cols, LinearLayout.LayoutParams(-1, -2))
        } else { left = root; right = root }

        col = left; budgets(thisMonth)
        if (!tablet) { col = root; walletsRow(wallets); goals(); recurring() }
        col = left; recent()
        col = left; debts()
        col = left; if (spent > 0 || lastMonth.isNotEmpty()) insights(thisMonth, lastMonth, days)
        if (tablet) { col = right; walletsRow(wallets); goals(); recurring() }
        col = right; tools()
    }

    private fun tools() {
        Ui.heading(col, "Tools")
        val list = mutableListOf<Pair<String, () -> Unit>>(
            "📊 Charts" to { startActivity(Intent(this, StatsActivity::class.java)) },
            "💞 Shared savings" to { startActivity(Intent(this, TabungActivity::class.java)) },
            "🧾 Split bill" to { splitBill() },
            "📄 PDF report" to { report(false) },
            "📑 Excel / CSV" to { report(true) })
        if (Partner.hasPartner(this)) list.add(2, "💞 " + (Partner.partners(this).values.firstOrNull()?.ifBlank { null } ?: "Partner") + "'s money" to { Partner.showMoney(this) })
        for (chunk in list.chunked(3)) {
            val row = LinearLayout(this)
            for ((label, go) in chunk) {
                val b = TextView(this)
                b.text = label; b.gravity = android.view.Gravity.CENTER; b.textSize = 13f; b.maxLines = 2
                b.setTextColor(c(R.attr.mrText))
                b.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = Ui.dp(this@MoneyActivity, 14).toFloat(); setColor(c(R.attr.mrSurface)); setStroke(Ui.dp(this@MoneyActivity, 1), c(R.attr.mrStroke)) }
                b.setPadding(Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12))
                b.setOnClickListener { Ui.haptic(it); go() }
                row.addView(b, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = Ui.dp(this@MoneyActivity, 8) })
            }
            repeat(3 - chunk.size) { row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginEnd = Ui.dp(this@MoneyActivity, 8) }) }
            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(this@MoneyActivity, 8) })
        }
    }

    /** Last few money entries. */
    private fun recent() {
        val list = db.all().filter { it.amount != null && it.type != MemoType.TRANSFER && it.shownAt <= System.currentTimeMillis() }.sortedByDescending { it.shownAt }.take(6)
        if (list.isEmpty()) return
        Ui.heading(col, "Recent")
        val card = Ui.card(col)
        for (m in list) {
            val inc = m.flow > 0
            Ui.row(card, ShareUtil.title(m).take(30) + (if (m.tag.isNotBlank()) " · " + Categories.label(this, m.tag) else ""),
                (if (inc) "+" else "−") + ShareUtil.money(m.amount ?: 0.0), c(if (inc) R.attr.mrGood else R.attr.mrBad))
        }
    }

    /** Wallets as small cards side by side. */
    private fun walletsRow(list: List<Wallet>) {
        val head = LinearLayout(this)
        head.gravity = android.view.Gravity.BOTTOM
        val h = Ui.heading(LinearLayout(this), "Wallets")
        (h.parent as? ViewGroup)?.removeView(h)
        head.addView(h, LinearLayout.LayoutParams(0, -2, 1f))
        fun link(t: String, go: () -> Unit) = TextView(this).apply {
            text = t; textSize = 13f; setTextColor(c(R.attr.mrAccent)); setPadding(Ui.dp(this@MoneyActivity, 10), 0, 0, Ui.dp(this@MoneyActivity, 6))
            setOnClickListener { Ui.haptic(it); go() }
        }
        if (list.size >= 2) head.addView(link("⇄ Transfer") { transfer(list) })
        head.addView(link("＋ Add") { editWallet(null) })
        col.addView(head, LinearLayout.LayoutParams(-1, -2))
        if (list.isEmpty()) { Ui.hint(Ui.card(col), "Track Cash, Bank, Touch 'n Go… Each expense can use a wallet and you'll see what's left in each."); return }
        val row = LinearLayout(this)
        val w = (resources.displayMetrics.widthPixels / (if (Ui.tablet(this)) 2 else 1) - Ui.dp(this, 60)) / 3
        for (x in list) {
            val b = db.balance(x)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = Ui.dp(this@MoneyActivity, 14).toFloat(); setColor(c(R.attr.mrSurface)); setStroke(Ui.dp(this@MoneyActivity, 1), c(R.attr.mrStroke)) }
                setPadding(Ui.dp(this@MoneyActivity, 12), Ui.dp(this@MoneyActivity, 10), Ui.dp(this@MoneyActivity, 12), Ui.dp(this@MoneyActivity, 10))
                setOnClickListener { Ui.haptic(it); walletMenu(x) }
            }
            card.addView(TextView(this).apply { text = x.label; textSize = 12f; setTextColor(c(R.attr.mrText2)); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            card.addView(TextView(this).apply { text = ShareUtil.net(b); textSize = 16f; setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD); setTextColor(if (b < 0) c(R.attr.mrBad) else c(R.attr.mrText)) })
            row.addView(card, LinearLayout.LayoutParams(maxOf(w, Ui.dp(this, 104)), -2).apply { marginEnd = Ui.dp(this@MoneyActivity, 8) })
        }
        col.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(this@MoneyActivity, 6) })
    }

    // ================= budgets =================

    private fun budgets(month: List<Memo>) {
        Ui.heading(col, "Budgets")
        val card = Ui.card(col)
        val cats = Categories.all(this).filter { it.kind == Categories.EXPENSE }
        if (cats.isEmpty()) {
            Ui.hint(card, "No expense categories yet. Add one in Settings → Categories.")
            return
        }
        val now = Calendar.getInstance()
        val dayFrac = now.get(Calendar.DAY_OF_MONTH).toDouble() / now.getActualMaximum(Calendar.DAY_OF_MONTH)
        val totalBudget = cats.sumOf { it.budget }
        val totalSpent = month.filter { m -> cats.any { it.name.equals(m.tag, true) } }.sumOf { it.expense }
        if (totalBudget > 0) {
            Ui.row(card, "All budgets", ShareUtil.money(totalSpent) + " / " + Rm.short(totalBudget), barColor(totalSpent, totalBudget))
            Ui.progress(card, totalSpent / totalBudget, barColor(totalSpent, totalBudget))
        }
        val withBudget = cats.filter { it.budget > 0 }
        val without = cats.filter { it.budget <= 0 }
        if (withBudget.isEmpty()) Ui.hint(card, "No budgets yet. Pick a category below to set a monthly limit.")
        for (cat in withBudget.sortedByDescending { c -> month.filter { it.tag.equals(c.name, true) }.sumOf { it.expense } / c.budget }) {
            val s = month.filter { it.tag.equals(cat.name, true) }.sumOf { it.expense }
            val row = LinearLayout(this)
            row.orientation = LinearLayout.VERTICAL
            row.setPadding(0, Ui.dp(this, 6), 0, 0)
            card.addView(row)
            Ui.row(row, cat.label, ShareUtil.money(s) + " / " + Rm.short(cat.budget), barColor(s, cat.budget))
            Ui.progress(row, s / cat.budget, barColor(s, cat.budget))
            val left = cat.budget - s
            Ui.hint(row, when {
                left < 0 -> "Over by ${ShareUtil.money(-left)}"
                s / cat.budget > dayFrac + 0.1 -> "${ShareUtil.money(left)} left · spending faster than the month"
                else -> "${ShareUtil.money(left)} left"
            })
            row.setOnClickListener { Ui.haptic(it); setBudget(cat) }
        }
        if (without.isNotEmpty()) {
            val t = TextView(this)
            val sb = android.text.SpannableStringBuilder("No budget: " + without.joinToString(" · ") { it.label } + "   ")
            val st = sb.length
            sb.append("＋ Set")
            sb.setSpan(android.text.style.ForegroundColorSpan(c(R.attr.mrAccent)), st, sb.length, 0)
            t.text = sb; t.textSize = 13f; t.setTextColor(c(R.attr.mrText2))
            t.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 2))
            t.setOnClickListener {
                MaterialAlertDialogBuilder(this).setTitle("Set a budget for").setItems(without.map { it.label }.toTypedArray()) { _, i -> setBudget(without[i]) }.show()
            }
            card.addView(t)
        }
    }

    private fun barColor(spent: Double, budget: Double) = when {
        spent > budget -> c(R.attr.mrBad)
        spent >= budget * 0.8 -> c(R.attr.mrWarn)
        else -> c(R.attr.mrGood)
    }

    private fun box(): LinearLayout {
        val b = LinearLayout(this)
        b.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 20)
        b.setPadding(p, 0, p, 0)
        return b
    }

    private fun num(e: EditText): EditText {
        e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        NumPad.attach(e, money = true)
        return e
    }

    private fun setBudget(cat: Category) {
        val b = box()
        Ui.hint(b, "Monthly budget for ${cat.label}. 0 = no budget.")
        val f = num(Ui.field(b, "RM", if (cat.budget > 0) String.format(Locale.US, "%.0f", cat.budget) else "") {})
        MaterialAlertDialogBuilder(this).setTitle("Budget").setView(b)
            .setPositiveButton("Save") { _, _ ->
                db.updateCategory(cat.copy(budget = Rm.parse(f.text.toString()) ?: 0.0))
                Categories.invalidate()
                build()
            }
            .setNegativeButton("Cancel", null).show()
    }

    // ================= insights =================

    private fun insights(month: List<Memo>, last: List<Memo>, days: Long) {
        Ui.heading(col, "Insights")
        val card = Ui.card(col)
        val spent = month.sumOf { it.expense }
        if (spent == 0.0 && last.isEmpty()) {
            Ui.hint(card, "Record a few expenses and tips will show here.")
            return
        }
        val tips = mutableListOf<String>()
        // same days last month, for a fair comparison
        val lastSameDays = last.filter { it.shownAt < monthStart(1) + days * 86_400_000L }.sumOf { it.expense }
        if (lastSameDays > 0) {
            val diff = spent - lastSameDays
            tips += if (diff > 0) "📈 ${ShareUtil.money(diff)} more than the same days last month"
            else "📉 ${ShareUtil.money(-diff)} less than the same days last month 👍"
        }
        val byCat = month.filter { it.flow < 0 }.groupBy { it.tag.ifBlank { "Other" } }.mapValues { e -> e.value.sumOf { it.expense } }
        val lastByCat = last.filter { it.flow < 0 }.groupBy { it.tag.ifBlank { "Other" } }.mapValues { e -> e.value.sumOf { it.expense } }
        byCat.entries.sortedByDescending { it.value }.take(3).forEachIndexed { i, e ->
            val pct = if (spent > 0) (e.value * 100 / spent).toInt() else 0
            tips += "${listOf("🥇", "🥈", "🥉")[i]} ${Categories.label(this, e.key).ifBlank { e.key }}: ${ShareUtil.money(e.value)} ($pct%)"
        }
        byCat.entries.map { e -> e to (e.value - (lastByCat[e.key] ?: 0.0) * days / 30.0) }
            .filter { it.second > 20 && (lastByCat[it.first.key] ?: 0.0) > 0 }
            .maxByOrNull { it.second }?.let { (e, _) ->
                tips += "⚠️ ${Categories.label(this, e.key).ifBlank { e.key }} is higher than usual this month"
            }
        val cal = Calendar.getInstance()
        val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        if (days >= 5 && spent > 0) tips += "🔮 At this rate: about ${ShareUtil.money(spent / days * daysInMonth)} by month end"
        val biggest = month.filter { it.flow < 0 }.maxByOrNull { it.expense }
        if (biggest != null) tips += "💥 Biggest: ${biggest.text.lines().first().take(30)} ${ShareUtil.money(biggest.expense)}"
        val lastTotal = last.sumOf { it.expense }
        if (lastTotal > 0) tips += "Last month total: ${ShareUtil.money(lastTotal)}"
        for (t in tips) Ui.text(card, t, 14.5f).setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4))
    }

    // ================= wallets =================

    private fun wallets() {
        Ui.heading(col, "Wallets")
        val card = Ui.card(col)
        val list = db.wallets()
        if (list.isEmpty()) Ui.hint(card, "Track Cash, Bank, Touch 'n Go… Each expense can use a wallet and you'll see what's left in each.")
        var total = 0.0
        for (w in list) {
            val b = db.balance(w)
            total += b
            val row = LinearLayout(this)
            row.orientation = LinearLayout.VERTICAL
            card.addView(row)
            Ui.row(row, w.label, ShareUtil.net(b), if (b < 0) c(R.attr.mrBad) else c(R.attr.mrText))
            row.setOnClickListener { Ui.haptic(it); walletMenu(w) }
        }
        if (list.size > 1) Ui.row(card, "Total", ShareUtil.net(total), c(R.attr.mrAccent))
        Ui.button(card, "＋ Add wallet", outlined = true) { editWallet(null) }
        if (list.size >= 2) Ui.button(card, "⇄ Transfer between wallets", outlined = true) { transfer(list) }
    }

    private fun walletMenu(w: Wallet) {
        MaterialAlertDialogBuilder(this).setTitle(w.label)
            .setItems(arrayOf("✏️ Edit", "📜 History", "🗑 Delete")) { _, i ->
                when (i) {
                    0 -> editWallet(w)
                    1 -> history(w)
                    2 -> MaterialAlertDialogBuilder(this).setTitle("Delete ${w.label}?")
                        .setMessage("Memos keep their amounts; they just won't belong to a wallet.")
                        .setPositiveButton("Delete") { _, _ -> db.renameWallet(w.name, ""); db.deleteWallet(w); build() }
                        .setNegativeButton("Cancel", null).show()
                }
            }.show()
    }

    private fun history(w: Wallet) {
        val now = System.currentTimeMillis()
        val list = db.withWallet(w.name).filter { it.shownAt <= now && it.amount != null }.sortedByDescending { it.shownAt }.take(60)
        val lines = list.joinToString("\n") { m ->
            val sign = when {
                m.type == MemoType.TRANSFER -> if (m.wallet == w.name) "−" else "+"
                m.flow > 0 -> "+"
                else -> "−"
            }
            dFmt.format(Date(m.shownAt)) + "  " + sign + ShareUtil.money(m.amount ?: 0.0) + "  " + m.text.lines().first().take(26)
        }
        MaterialAlertDialogBuilder(this).setTitle(w.label + " · " + ShareUtil.net(db.balance(w)))
            .setMessage(lines.ifBlank { "Nothing yet." }).setPositiveButton("OK", null).show()
    }

    private fun editWallet(w: Wallet?) {
        val b = box()
        val name = Ui.field(b, "Name, e.g. Cash, Maybank, TnG", w?.name ?: "") {}
        val emoji = Ui.field(b, "Emoji, e.g. 💵 🏦 📱", w?.emoji ?: "👛") {}
        Ui.hint(b, "Money in it right now (starting balance)")
        val open = num(Ui.field(b, "RM", w?.let { String.format(Locale.US, "%.2f", it.opening) } ?: "") {})
        open.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        NumPad.attach(open, money = true, signed = true)
        MaterialAlertDialogBuilder(this).setTitle(if (w == null) "New wallet" else "Edit wallet").setView(b)
            .setPositiveButton("Save") { _, _ ->
                val n = name.text.toString().trim()
                if (n.isEmpty()) return@setPositiveButton
                if (w != null && w.name != n) db.renameWallet(w.name, n)
                db.saveWallet(Wallet(w?.id ?: 0, n, emoji.text.toString().trim(), Rm.parse(open.text.toString()) ?: 0.0, w?.sort ?: db.wallets().size))
                build()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun transfer(list: List<Wallet>) {
        val names = list.map { it.label }.toTypedArray()
        var from = 0
        var to = 1
        val b = box()
        val amt = num(Ui.field(b, "Amount (RM)", "") {})
        val fromBtn = Ui.button(b, "From: ${names[from]}", outlined = true) {}
        val toBtn = Ui.button(b, "To: ${names[to]}", outlined = true) {}
        fromBtn.setOnClickListener { MaterialAlertDialogBuilder(this).setItems(names) { _, i -> from = i; fromBtn.text = "From: ${names[i]}" }.show() }
        toBtn.setOnClickListener { MaterialAlertDialogBuilder(this).setItems(names) { _, i -> to = i; toBtn.text = "To: ${names[i]}" }.show() }
        Ui.hint(b, "e.g. reload Touch 'n Go from your bank. Not counted as spending.")
        MaterialAlertDialogBuilder(this).setTitle("Transfer").setView(b)
            .setPositiveButton("Save") { _, _ ->
                val a = Rm.parse(amt.text.toString())
                if (a == null || a <= 0 || from == to) { toast("Check the amount and wallets"); return@setPositiveButton }
                db.insert(Memo(type = MemoType.TRANSFER, text = "${list[from].name} → ${list[to].name}", amount = a, flow = 0,
                    wallet = list[from].name, extra = JSONObject().put("to", list[to].name).toString()))
                build()
            }
            .setNegativeButton("Cancel", null).show()
    }

    // ================= recurring =================

    private fun recurring() {
        Ui.heading(col, "Bills & repeats")
        val card = Ui.card(col)
        val list = Recurring.active(this).sortedBy { it.shownAt }
        if (list.isEmpty()) Ui.hint(card, "Rent, phone bill, loan, insurance… set once and they're added every month, with a reminder.")
        var monthly = 0.0
        for (m in list) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.VERTICAL
            row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4))
            card.addView(row)
            val amt = m.amount?.let { (if (m.flow > 0) "+" else "") + ShareUtil.money(it) } ?: ""
            Ui.row(row, "🔁 " + m.text.lines().first().take(28), amt, if (m.flow > 0) c(R.attr.mrGood) else c(R.attr.mrText))
            val next = if (m.shownAt > System.currentTimeMillis()) "next " + dFmt.format(Date(m.shownAt)) else "last " + dFmt.format(Date(m.shownAt))
            Ui.hint(row, Recurring.label(m.repeat) + " · " + next + (if (m.wallet.isNotBlank()) " · ${m.wallet}" else ""))
            if (m.flow < 0) monthly += (m.amount ?: 0.0) * when (m.repeat) { "daily" -> 30.0; "weekly" -> 4.33; "yearly" -> 1 / 12.0; else -> 1.0 }
            row.setOnClickListener {
                MaterialAlertDialogBuilder(this).setTitle(m.text.lines().first())
                    .setItems(arrayOf("⏹ Stop repeating", "🔁 Change how often")) { _, i ->
                        if (i == 0) { Recurring.stop(this, m); toast("Stopped. Past ones are kept."); build() }
                        else MaterialAlertDialogBuilder(this).setItems(Recurring.CHOICES.drop(1).map { it.second }.toTypedArray()) { _, w ->
                            db.update(m.copy(repeat = Recurring.CHOICES[w + 1].first)); build()
                        }.show()
                    }.show()
            }
        }
        if (monthly > 0) Ui.row(card, "Fixed costs a month", "≈ " + ShareUtil.money(monthly), c(R.attr.mrAccent))
        Ui.button(card, "＋ Repeating bill", outlined = true) {
            startActivity(Intent(this, QuickExpenseActivity::class.java).putExtra("repeat", "monthly").putExtra("pickDate", true))
        }
    }

    // ================= goals =================

    private fun goals() {
        Ui.heading(col, "Savings")
        val card = Ui.card(col)
        val list = db.goals()
        if (list.isEmpty()) Ui.hint(card, "e.g. Save RM 3,000 for car repair. See how much to put aside each day.")
        for (g in list) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.VERTICAL
            row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 2))
            card.addView(row)
            val frac = if (g.target > 0) g.saved / g.target else 0.0
            Ui.row(row, (if (g.shared) "💞 " else "") + g.label, ShareUtil.money(g.saved) + " / " + Rm.short(g.target), c(R.attr.mrAccent))
            if (g.shared) Ui.hint(row, "Shared savings · " + Partner.contribParts(this, g).joinToString(" · ") { "${it.first} ${ShareUtil.money(it.second)}" }.ifBlank { "nothing saved yet" })
            Ui.progress(row, frac, if (frac >= 1) c(R.attr.mrGood) else c(R.attr.mrAccent))
            val left = g.target - g.saved
            Ui.hint(row, when {
                left <= 0 -> "🎉 Reached!"
                g.deadline > System.currentTimeMillis() -> {
                    val d = ((g.deadline - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(1)
                    "${ShareUtil.money(left)} to go · ${Rm.short(left / d)} a day until ${dFmt.format(Date(g.deadline))}"
                }
                else -> "${ShareUtil.money(left)} to go"
            })
            if (g.shared) {
                row.setOnClickListener { Ui.haptic(it); startActivity(Intent(this, TabungActivity::class.java).putExtra("goal", g.id)) }
                row.setOnLongClickListener { Ui.haptic(it); goalMenu(g); true }
            } else row.setOnClickListener { Ui.haptic(it); goalMenu(g) }
        }
        Ui.button(card, "＋ New goal", outlined = true) { editGoal(null) }
    }

    private fun goalMenu(g: Goal) {
        MaterialAlertDialogBuilder(this).setTitle(g.label)
            .setItems(arrayOf("➕ Add money", "➖ Take money out", "✏️ Edit", "🗑 Delete")) { _, i ->
                when (i) {
                    0, 1 -> {
                        val b = box()
                        val f = num(Ui.field(b, "RM", "") {})
                        MaterialAlertDialogBuilder(this).setTitle(if (i == 0) "Add to ${g.name}" else "Take from ${g.name}").setView(b)
                            .setPositiveButton("OK") { _, _ ->
                                val a = Rm.parse(f.text.toString()) ?: return@setPositiveButton
                                val ng = Partner.addToGoal(this, g, if (i == 0) a else -a)
                                val saved = ng.saved
                                db.saveGoal(ng)
                                if (g.shared) Sync.now(this)
                                if (saved >= g.target && g.saved < g.target) toast("🎉 Goal reached: ${g.name}!")
                                build()
                            }.setNegativeButton("Cancel", null).show()
                    }
                    2 -> editGoal(g)
                    3 -> { db.deleteGoal(g); build() }
                }
            }.show()
    }

    private fun editGoal(g: Goal?) {
        val b = box()
        val name = Ui.field(b, "What for? e.g. Car repair", g?.name ?: "") {}
        val emoji = Ui.field(b, "Emoji", g?.emoji ?: "🎯") {}
        val target = num(Ui.field(b, "Target (RM)", g?.let { String.format(Locale.US, "%.0f", it.target) } ?: "") {})
        val saved = num(Ui.field(b, "Saved so far (RM)", g?.let { String.format(Locale.US, "%.0f", it.saved) } ?: "") {})
        if (g?.shared == true) saved.isEnabled = false
        var shared = g?.shared ?: false
        if (Partner.hasPartner(this)) Ui.switch(b, "💞 Shared savings (save together with your partner)", shared) { shared = it }
        var deadline = g?.deadline ?: 0L
        val dl = Ui.button(b, if (deadline > 0) "By " + dFmt.format(Date(deadline)) else "📅 Set a date (optional)", outlined = true) {}
        dl.setOnClickListener {
            val c = Calendar.getInstance().apply { add(Calendar.MONTH, 3) }
            DatePickerDialog(this, { _, y, m, d ->
                deadline = Calendar.getInstance().apply { set(y, m, d, 23, 0, 0) }.timeInMillis
                dl.text = "By " + dFmt.format(Date(deadline))
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
        }
        MaterialAlertDialogBuilder(this).setTitle(if (g == null) "New goal" else "Edit goal").setView(b)
            .setPositiveButton("Save") { _, _ ->
                val t = Rm.parse(target.text.toString())
                if (name.text.isBlank() || t == null || t <= 0) { toast("Enter a name and target"); return@setPositiveButton }
                val base = Goal(g?.id ?: 0, name.text.toString().trim(), emoji.text.toString().trim(), t,
                    if (g?.shared == true) g.saved else Rm.parse(saved.text.toString()) ?: 0.0, deadline, g?.created ?: System.currentTimeMillis(),
                    g?.shared ?: false, g?.contrib ?: "", g?.owner ?: "")
                db.saveGoal(Partner.makeShared(this, base, shared))
                if (shared || g?.shared == true) Sync.now(this)
                build()
            }.setNegativeButton("Cancel", null).show()
    }

    // ================= debts =================

    private fun debts() {
        Ui.heading(col, "Debts")
        val card = Ui.card(col)
        val list = db.debts()
        val owedToMe = list.filter { it.dir > 0 }.sumOf { it.amount }
        val iOwe = list.filter { it.dir < 0 }.sumOf { it.amount }
        if (list.isEmpty()) Ui.hint(card, "Who owes you, and who you owe. Get a reminder to collect or pay.")
        else Ui.tiles(card,
            Ui.tile(this, "OWED TO ME", ShareUtil.money(owedToMe), null, c(R.attr.mrGood)),
            Ui.tile(this, "I OWE", ShareUtil.money(iOwe), null, c(R.attr.mrBad)))
        for (d in list) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.VERTICAL
            row.setPadding(0, Ui.dp(this, 6), 0, 0)
            card.addView(row)
            Ui.row(row, (if (d.dir > 0) "⬅ " else "➡ ") + d.person, ShareUtil.money(d.amount), if (d.dir > 0) c(R.attr.mrGood) else c(R.attr.mrBad))
            val sub = listOfNotNull(
                if (d.dir > 0) "owes you" else "you owe",
                d.note.takeIf { it.isNotBlank() },
                d.dueAt.takeIf { it > 0 }?.let { "due " + dFmt.format(Date(it)) + if (it < System.currentTimeMillis()) " ⚠️" else "" }
            )
            Ui.hint(row, sub.joinToString(" · "))
            row.setOnClickListener { Ui.haptic(it); debtMenu(d) }
        }
        Ui.button(card, "＋ Add debt", outlined = true) { editDebt(null) }
    }

    private fun debtMenu(d: Debt) {
        val items = arrayOf("✅ Paid / settled", if (d.dir > 0) "💬 Send a reminder" else "💬 Message ${d.person}", "✏️ Edit", "🗑 Delete")
        MaterialAlertDialogBuilder(this).setTitle(d.person + " · " + ShareUtil.money(d.amount))
            .setItems(items) { _, i ->
                when (i) {
                    0 -> settle(d)
                    1 -> {
                        val text = if (d.dir > 0) "Hi ${d.person}, just a reminder about the ${ShareUtil.money(d.amount)}" +
                            (if (d.note.isNotBlank()) " (${d.note})" else "") + ". Thanks!"
                        else "Hi ${d.person}, about the ${ShareUtil.money(d.amount)} I owe you" + (if (d.note.isNotBlank()) " (${d.note})" else "") + " — "
                        if (d.phone.isNotBlank()) try {
                            ShareUtil.sendTextToWhatsApp(this, ShareUtil.normalizeNumber(d.phone), text)
                        } catch (e: Exception) { ShareUtil.sendText(this, text, "Send") }
                        else ShareUtil.sendText(this, text, "Send reminder")
                    }
                    2 -> editDebt(d)
                    3 -> { DebtReminders.cancel(this, d); db.deleteDebt(d); build() }
                }
            }.show()
    }

    private fun settle(d: Debt) {
        MaterialAlertDialogBuilder(this).setTitle("Settled with ${d.person}")
            .setMessage(if (d.dir > 0) "Also record ${ShareUtil.money(d.amount)} as money received?" else "Also record ${ShareUtil.money(d.amount)} as spent?")
            .setPositiveButton("Yes, record it") { _, _ ->
                db.insert(Memo(type = MemoType.TEXT, text = (if (d.dir > 0) "Paid back by " else "Paid back to ") + d.person,
                    amount = d.amount, flow = if (d.dir > 0) 1 else -1, tag = ""))
                done(d)
            }
            .setNeutralButton("No, just close it") { _, _ -> done(d) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun done(d: Debt) {
        DebtReminders.cancel(this, d)
        db.saveDebt(d.copy(settled = true))
        toast("Settled ✓")
        build()
    }

    private fun editDebt(d: Debt?) {
        val b = box()
        var dir = d?.dir ?: 1
        val who = Ui.field(b, "Name", d?.person ?: "") {}
        val amt = num(Ui.field(b, "Amount (RM)", d?.let { String.format(Locale.US, "%.2f", it.amount) } ?: "") {})
        val dirBtn = Ui.button(b, if (dir > 0) "⬅ They owe me" else "➡ I owe them", outlined = true) {}
        dirBtn.setOnClickListener { dir = -dir; dirBtn.text = if (dir > 0) "⬅ They owe me" else "➡ I owe them" }
        val note = Ui.field(b, "For what? (optional)", d?.note ?: "") {}
        val phone = Ui.field(b, "WhatsApp number (optional)", d?.phone ?: "", phone = true) {}
        var due = d?.dueAt ?: 0L
        val dueBtn = Ui.button(b, if (due > 0) "Remind on " + dFmt.format(Date(due)) else "⏰ Remind me on… (optional)", outlined = true) {}
        dueBtn.setOnClickListener {
            val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 7) }
            DatePickerDialog(this, { _, y, m, day ->
                due = Calendar.getInstance().apply { set(y, m, day, 10, 0, 0) }.timeInMillis
                dueBtn.text = "Remind on " + dFmt.format(Date(due))
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
        }
        MaterialAlertDialogBuilder(this).setTitle(if (d == null) "New debt" else "Edit debt").setView(b)
            .setPositiveButton("Save") { _, _ ->
                val a = Rm.parse(amt.text.toString())
                if (who.text.isBlank() || a == null || a <= 0) { toast("Enter a name and amount"); return@setPositiveButton }
                val nd = Debt(d?.id ?: 0, who.text.toString().trim(), a, dir, note.text.toString().trim(), due, false,
                    d?.created ?: System.currentTimeMillis(), phone.text.toString().trim())
                val id = db.saveDebt(nd)
                DebtReminders.schedule(this, nd.copy(id = id))
                build()
            }.setNegativeButton("Cancel", null).show()
    }

    // ================= split bill =================

    private fun splitBill() {
        val b = box()
        val total = num(Ui.field(b, "Total bill (RM)", "") {})
        val names = Ui.field(b, "Names, comma separated (not you)", "") {}
        names.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        Ui.hint(b, "Or just a number of people, e.g. 4")
        val what = Ui.field(b, "For what? e.g. Dinner", "") {}
        val sw = Ui.switch(b, "Add them to Debts (they owe me)", true) {}
        val mine = Ui.switch(b, "Record my share as an expense", true) {}
        MaterialAlertDialogBuilder(this).setTitle("Split a bill").setView(b)
            .setPositiveButton("Split") { _, _ ->
                val t = Rm.parse(total.text.toString())
                val raw = names.text.toString().trim()
                val people = raw.toIntOrNull()?.let { n -> (1..n).map { "Friend $it" } }
                    ?: raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                if (t == null || t <= 0 || people.isEmpty()) { toast("Enter the total and who's sharing"); return@setPositiveButton }
                val share = Math.round(t / (people.size + 1) * 100) / 100.0
                val label = what.text.toString().trim().ifBlank { "Bill" }
                if (sw.isChecked && raw.toIntOrNull() == null) for (p in people) db.saveDebt(Debt(person = p, amount = share, dir = 1, note = label))
                if (mine.isChecked) db.insert(Memo(type = MemoType.TEXT, text = "$label (my share)", amount = share, flow = -1,
                    tag = SmartGuess.guess(this, label) ?: ""))
                val msg = "🧾 $label: ${ShareUtil.money(t)} ÷ ${people.size + 1} = ${ShareUtil.money(share)} each\n" +
                    people.joinToString("\n") { "• $it: ${ShareUtil.money(share)}" }
                MaterialAlertDialogBuilder(this).setTitle("${ShareUtil.money(share)} each").setMessage(msg)
                    .setPositiveButton("Send") { _, _ -> ShareUtil.sendText(this, msg, "Send split") }
                    .setNegativeButton("Close", null).show()
                build()
            }.setNegativeButton("Cancel", null).show()
    }

    // ================= reports =================

    private fun report(csv: Boolean) {
        val months = (0..11).map { monthStart(it) }
        val f = SimpleDateFormat("MMMM yyyy", Locale.ENGLISH)
        MaterialAlertDialogBuilder(this).setTitle("Which month?")
            .setItems(months.map { f.format(Date(it)) }.toTypedArray()) { _, i ->
                val from = months[i]
                val to = if (i == 0) System.currentTimeMillis() + 1 else months[i - 1]
                val label = SimpleDateFormat("yyyy-MM", Locale.US).format(Date(from))
                try {
                    if (csv) ShareUtil.shareFile(this, CsvUtil.export(this, from, label, to), "text/csv", "Save or send spreadsheet")
                    else ShareUtil.shareFile(this, MonthReport.make(this, from, to), "application/pdf", "Save or send report")
                } catch (e: Exception) {
                    toast("Report failed: ${e.message}")
                }
            }.show()
    }
}

/** Debt reminders (separate from memo reminders). */
object DebtReminders {
    private fun pi(ctx: Context, id: Long) = PendingIntent.getBroadcast(
        ctx, 900_000 + id.toInt(), Intent(ctx, DebtReceiver::class.java).putExtra("id", id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun schedule(ctx: Context, d: Debt) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        am.cancel(pi(ctx, d.id))
        if (d.dueAt > System.currentTimeMillis() && !d.settled) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, d.dueAt, pi(ctx, d.id))
    }

    fun cancel(ctx: Context, d: Debt) {
        ctx.getSystemService(AlarmManager::class.java)?.cancel(pi(ctx, d.id))
    }

    fun rescheduleAll(ctx: Context) = MemoDb(ctx).debts().forEach { schedule(ctx, it) }
}

class DebtReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val d = MemoDb(ctx).debt(intent.getLongExtra("id", -1)) ?: return
        if (d.settled) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("debts", "Debt reminders", NotificationManager.IMPORTANCE_HIGH))
        val text = if (d.dir > 0) "${d.person} owes you ${ShareUtil.money(d.amount)}" else "You owe ${d.person} ${ShareUtil.money(d.amount)}"
        val n = NotificationCompat.Builder(ctx, "debts")
            .setSmallIcon(R.drawable.ic_wallet)
            .setContentTitle(if (d.dir > 0) "💰 Time to collect" else "💸 Time to pay")
            .setContentText(text + if (d.note.isNotBlank()) " · ${d.note}" else "")
            .setContentIntent(PendingIntent.getActivity(ctx, 900_000 + d.id.toInt(), Intent(ctx, MoneyActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(900_000 + d.id.toInt(), n) } catch (e: SecurityException) {}
    }
}
