package com.memorec.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.Calendar
import java.util.Locale

/** A payment found in a bank / e-wallet notification. flow: -1 paid, +1 received. */
data class Payment(val amount: Double, val flow: Int, val merchant: String, val app: String, val key: String)

/**
 * Reads payment notifications from banks and e-wallets (Touch 'n Go, MAE, CIMB, GrabPay, ShopeePay, Boost…)
 * and offers to save them as expenses with one tap. Nothing leaves the phone.
 */
object PayReader {
    private const val CHANNEL = "payments"

    private val KNOWN = setOf(
        "my.com.tngdigital.ewallet", "com.maybank2u.life", "com.maybank2u.m2umobile", "com.cimb.cimbocto", "com.cimbmalaysia",
        "com.rhbgroup.rhbmobilebanking", "my.com.hongleongconnect.mobileconnect", "com.publicbank.pbengage",
        "com.grabtaxi.passenger", "com.shopee.my", "my.com.myboost", "com.tpaay.bigpay", "com.bankislam.go"
    )
    private val APP_WORDS = Regex(
        "bank|pay|wallet|\\bmae\\b|octo|maybank|cimb|rhb|public|hong leong|ambank|bsn|islam|muamalat|affin|alliance|uob|ocbc|hsbc|" +
            "touch|tng|boost|grab|shopee|setel|bigpay|mcash|gx|aeon|kfh|agro", RegexOption.IGNORE_CASE
    )
    private val CHAT = setOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "com.facebook.orca", "com.instagram.android")
    private val AMOUNT = Regex("""(?:RM|MYR)\s?([0-9]{1,3}(?:,[0-9]{3})+(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)""", RegexOption.IGNORE_CASE)
    private val OUT = Regex(
        "paid|payment|you pay|spent|debited|deducted|purchase|charged|transferred to|sent to|you sent|bayaran|dibayar|" +
            "ditolak|pembelian|pindahan ke|dipindahkan ke|transaction of|transaksi", RegexOption.IGNORE_CASE
    )
    private val IN = Regex(
        "received|credited|refund|cashback received|sent you|transferred to you|diterima|terima|dikreditkan|masuk ke|bayaran balik",
        RegexOption.IGNORE_CASE
    )
    private val SKIP = Regex(
        "top.?up|reload|tambah nilai|\\botp\\b|tac\\b|promo|voucher|% off|discount|diskaun|offer|tawaran|win |menang|failed|gagal|" +
            "unsuccessful|declined|ditolak oleh|pending|reminder|peringatan|due|bill is ready|statement",
        RegexOption.IGNORE_CASE
    )
    private val BANKISH = Regex("bank|card|kad|account|akaun|a/c|debit|credit|kredit|duitnow|fpx", RegexOption.IGNORE_CASE)
    private val MERCHANT = Regex(
        """(?:\bat|\bto|\bkepada|\bdi|\bfrom|\bdaripada)\s+([A-Za-z0-9][A-Za-z0-9 &'._-]{1,38}?)(?=\s+(?:on|pada|via|using|for|of|dengan|ref|is|has|was)\b|[.,!]|$)""",
        RegexOption.IGNORE_CASE
    )

    fun enabled(ctx: Context): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
        return flat.contains(ComponentName(ctx, PayListener::class.java).flattenToString())
    }

    fun settingsIntent() = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Returns a payment if the notification looks like one. */
    fun parse(pkg: String, appLabel: String, text: String): Payment? {
        if (pkg in CHAT) return null
        val sms = pkg.contains("messaging") || pkg.contains("mms") || pkg.contains(".sms")
        if (!sms && pkg !in KNOWN && !APP_WORDS.containsMatchIn(appLabel)) return null
        if (sms && !BANKISH.containsMatchIn(text)) return null
        if (SKIP.containsMatchIn(text)) return null
        val m = AMOUNT.find(text) ?: return null
        val amount = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        if (amount <= 0 || amount > 100_000) return null
        val isIn = IN.containsMatchIn(text)
        val isOut = OUT.containsMatchIn(text)
        val flow = when {
            isIn && !isOut -> 1
            isOut && !isIn -> -1
            isOut && isIn -> if (Regex("received|diterima|credited|dikreditkan", RegexOption.IGNORE_CASE).containsMatchIn(text)) 1 else -1
            else -> return null
        }
        val merchant = MERCHANT.find(text)?.groupValues?.get(1)?.trim()?.takeIf { s ->
            s.length >= 2 && !s.equals("you", true) && !s.matches(Regex("(?i)your( account)?|akaun anda|anda"))
        } ?: ""
        val minute = System.currentTimeMillis() / 600_000L // 10-minute window
        return Payment(amount, flow, merchant, appLabel, "$pkg|$amount|$flow|$minute")
    }

    private fun seen(ctx: Context, key: String): Boolean {
        val p = ctx.getSharedPreferences("pay_seen", Context.MODE_PRIVATE)
        if (p.contains(key)) return true
        val e = p.edit().putLong(key, System.currentTimeMillis())
        val cut = System.currentTimeMillis() - 86_400_000L
        for ((k, v) in p.all) if (v is Long && v < cut) e.remove(k)
        e.apply()
        return false
    }

    /** Wallet whose name matches the app (e.g. "TnG" for Touch 'n Go). */
    private fun walletFor(ctx: Context, app: String): String {
        val a = app.lowercase(Locale.ROOT)
        val alias = mapOf("tng" to "touch", "touch n go" to "touch", "mae" to "maybank", "m2u" to "maybank", "octo" to "cimb")
        for (w in MemoDb(ctx).wallets()) {
            val n = w.name.lowercase(Locale.ROOT)
            if (a.contains(n) || n.contains(a)) return w.name
            if (alias[n]?.let { a.contains(it) } == true) return w.name
        }
        return ""
    }

    fun handle(ctx: Context, p: Payment) {
        if (seen(ctx, p.key)) return
        val tag = SmartGuess.guess(ctx, p.merchant, p.flow > 0) ?: ""
        val wallet = walletFor(ctx, p.app)
        if (Prefs.payAuto(ctx)) {
            save(ctx, p.amount, p.flow, p.merchant, p.app, tag, wallet)
            notify(ctx, p, tag, wallet, saved = true)
        } else notify(ctx, p, tag, wallet, saved = false)
    }

    fun save(ctx: Context, amount: Double, flow: Int, merchant: String, app: String, tag: String, wallet: String): Memo {
        val db = MemoDb(ctx)
        val text = merchant.ifBlank { (if (flow > 0) "Received · " else "Paid · ") + app }
        val m = db.insert(Memo(type = MemoType.TEXT, text = text, tag = tag, amount = amount, flow = flow, wallet = wallet,
            extra = org.json.JSONObject().put("from", app).toString()))
        if (flow < 0) Budget.check(ctx, tag, amount)
        SmartGuess.learn(ctx, merchant, tag)
        return m
    }

    private fun notify(ctx: Context, p: Payment, tag: String, wallet: String, saved: Boolean) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Payments found", NotificationManager.IMPORTANCE_DEFAULT))
        val id = 20_000 + (p.key.hashCode() and 0x7fff)
        val catLabel = Categories.label(ctx, tag).ifBlank { "no category" }
        val title = (if (p.flow > 0) "+" else "−") + ShareUtil.money(p.amount) + (if (p.merchant.isNotBlank()) " · ${p.merchant}" else "") + " · ${p.app}"
        fun act(action: String, code: Int) = PendingIntent.getBroadcast(
            ctx, id * 4 + code,
            Intent(ctx, PayActionReceiver::class.java).setAction(action)
                .putExtra("nid", id).putExtra("amount", p.amount).putExtra("flow", p.flow).putExtra("merchant", p.merchant)
                .putExtra("app", p.app).putExtra("tag", tag).putExtra("wallet", wallet),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val edit = PendingIntent.getActivity(
            ctx, id * 4 + 3,
            Intent(ctx, QuickExpenseActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("amount", p.amount).putExtra("income", p.flow > 0).putExtra("note", p.merchant)
                .putExtra("tag", tag).putExtra("wallet", wallet),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_wallet)
            .setContentTitle(title)
            .setAutoCancel(true)
        if (saved) {
            b.setContentText("Saved as $catLabel" + if (wallet.isNotBlank()) " · $wallet" else "")
                .setContentIntent(PendingIntent.getActivity(ctx, id, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        } else {
            b.setContentText("Save as $catLabel?" + if (wallet.isNotBlank()) " · $wallet" else "")
                .setContentIntent(edit)
                .addAction(0, "Save", act(PayActionReceiver.SAVE, 0))
                .addAction(0, "Edit", edit)
                .addAction(0, "Ignore", act(PayActionReceiver.IGNORE, 1))
        }
        try {
            NotificationManagerCompat.from(ctx).notify(id, b.build())
        } catch (e: SecurityException) {
        }
    }
}

class PayListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        try { TapeNotes.capture(this, sbn) } catch (e: Exception) {}
        if (!Prefs.payReader(this)) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras ?: return
        val text = listOfNotNull(
            ex.getCharSequence(Notification.EXTRA_TITLE),
            ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT)
        ).joinToString(" · ")
        if (text.isBlank()) return
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (e: Exception) {
            sbn.packageName
        }
        val p = PayReader.parse(sbn.packageName, label, text) ?: return
        try {
            PayReader.handle(this, p)
        } catch (e: Exception) {
        }
    }
}

/** Save / Ignore buttons on payment notifications, and one-tap presets from the widget. */
class PayActionReceiver : BroadcastReceiver() {
    companion object {
        const val SAVE = "com.memorec.app.PAY_SAVE"
        const val IGNORE = "com.memorec.app.PAY_IGNORE"
        const val PRESET = "com.memorec.app.PRESET"
    }

    override fun onReceive(ctx: Context, i: Intent) {
        val nid = i.getIntExtra("nid", 0)
        when (i.action) {
            SAVE -> {
                val m = PayReader.save(
                    ctx, i.getDoubleExtra("amount", 0.0), i.getIntExtra("flow", -1), i.getStringExtra("merchant") ?: "",
                    i.getStringExtra("app") ?: "", i.getStringExtra("tag") ?: "", i.getStringExtra("wallet") ?: ""
                )
                Toast.makeText(ctx, "Saved ${ShareUtil.money(m.amount ?: 0.0)}", Toast.LENGTH_SHORT).show()
            }
            PRESET -> {
                val p = MemoDb(ctx).presets().firstOrNull { it.id == i.getLongExtra("id", -1) } ?: return
                val income = p.amount < 0
                val amt = Math.abs(p.amount)
                MemoDb(ctx).insert(Memo(type = MemoType.TEXT, text = p.label, tag = p.tag, amount = amt, flow = if (income) 1 else -1, wallet = p.wallet))
                if (!income) Budget.check(ctx, p.tag, amt)
                Toast.makeText(ctx, "✓ ${p.label} ${ShareUtil.money(amt)} saved", Toast.LENGTH_SHORT).show()
            }
        }
        if (nid != 0) NotificationManagerCompat.from(ctx).cancel(nid)
    }
}

/** 10 pm: "Today you spent RM 45. Anything missed?" */
object DailyCheck {
    private const val CHANNEL = "daily_check"

    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(ctx, 4242, Intent(ctx, DailyCheckReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (!Prefs.dailyCheck(ctx)) { am.cancel(pi); return }
        val c = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 22); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (c.timeInMillis <= System.currentTimeMillis() + 60_000) c.add(Calendar.DAY_OF_YEAR, 1)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.timeInMillis, pi)
    }

    fun show(ctx: Context) {
        val from = ShareUtil.startOfToday()
        val today = MemoDb(ctx).between(from, from + 86_400_000L).filter { it.amount != null && it.type != MemoType.TRANSFER && it.shownAt <= System.currentTimeMillis() }
        val spent = today.sumOf { it.expense }
        val msg = if (today.isEmpty()) "No spending recorded today. Anything missed?"
        else "Today: ${ShareUtil.money(spent)} spent (${today.count { it.flow < 0 }} items). Anything missed?"
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Daily spending check", NotificationManager.IMPORTANCE_DEFAULT))
        val add = PendingIntent.getActivity(ctx, 4243, Intent(ctx, QuickExpenseActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(ctx, 4244, Intent(ctx, MoneyActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_wallet)
            .setContentTitle("💸 Daily check")
            .setContentText(msg)
            .setContentIntent(open)
            .addAction(0, "＋ Add expense", add)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(4242, n)
        } catch (e: SecurityException) {
        }
    }
}

class DailyCheckReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        try { Recurring.process(ctx) } catch (e: Exception) {}
        if (Prefs.dailyCheck(ctx)) DailyCheck.show(ctx)
        DailyCheck.schedule(ctx)
    }
}

/** Home-screen widget: up to 3 one-tap presets + Expense + Say it. */
class ExpenseWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val presets = MemoDb(ctx).presets().take(3)
        val slots = listOf(R.id.wP1, R.id.wP2, R.id.wP3)
        for (id in ids) {
            val v = RemoteViews(ctx.packageName, R.layout.widget_expense)
            slots.forEachIndexed { i, slot ->
                val p = presets.getOrNull(i)
                if (p == null) v.setViewVisibility(slot, android.view.View.GONE) else {
                    v.setViewVisibility(slot, android.view.View.VISIBLE)
                    v.setTextViewText(slot, p.label + "\n" + Rm.short(Math.abs(p.amount)))
                    v.setOnClickPendingIntent(slot, PendingIntent.getBroadcast(
                        ctx, 7000 + p.id.toInt(),
                        Intent(ctx, PayActionReceiver::class.java).setAction(PayActionReceiver.PRESET).putExtra("id", p.id),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    ))
                }
            }
            v.setViewVisibility(R.id.wHint, if (presets.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE)
            v.setOnClickPendingIntent(R.id.wAdd, PendingIntent.getActivity(ctx, 7998,
                Intent(ctx, QuickExpenseActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            v.setOnClickPendingIntent(R.id.wSay, PendingIntent.getActivity(ctx, 7999,
                Intent(ctx, QuickExpenseActivity::class.java).putExtra("voice", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            mgr.updateAppWidget(id, v)
        }
    }

    companion object {
        fun update(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, ExpenseWidget::class.java))
            if (ids.isNotEmpty()) ExpenseWidget().onUpdate(ctx, mgr, ids)
        }
    }
}
