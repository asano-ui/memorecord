package com.memorec.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.Calendar

data class Category(
    val id: Long = 0,
    val name: String,
    val emoji: String,
    val color: Int,
    val kind: Int = Categories.NONE,
    val budget: Double = 0.0,
    val sort: Int = 0
) {
    val label get() = "$emoji $name".trim()
    val hasAmount get() = kind != Categories.NONE
    val kindLabel
        get() = when (kind) {
            Categories.INCOME -> "Income"
            Categories.EXPENSE -> "Expense"
            else -> "Note only"
        }
}

/** User-editable categories (the "tags" on memos). */
object Categories {
    const val NONE = 0
    const val INCOME = 1
    const val EXPENSE = 2

    val PALETTE = intArrayOf(
        0xFF22C55E.toInt(), 0xFF00C853.toInt(), 0xFF06B6D4.toInt(), 0xFF3B82F6.toInt(),
        0xFF8B5CF6.toInt(), 0xFFA855F7.toInt(), 0xFFEC4899.toInt(), 0xFFEF4444.toInt(),
        0xFFF97316.toInt(), 0xFFF59E0B.toInt(), 0xFFEAB308.toInt(), 0xFF64748B.toInt()
    )

    fun defaults() = listOf(
        Category(name = "Job", emoji = "📦", color = 0xFF22C55E.toInt(), kind = INCOME, sort = 0),
        Category(name = "Money", emoji = "💰", color = 0xFFF59E0B.toInt(), kind = EXPENSE, sort = 1),
        Category(name = "Fuel", emoji = "⛽", color = 0xFFEF4444.toInt(), kind = EXPENSE, sort = 2),
        Category(name = "Car", emoji = "🔧", color = 0xFF3B82F6.toInt(), kind = EXPENSE, sort = 3),
        Category(name = "Personal", emoji = "🏠", color = 0xFFA855F7.toInt(), kind = NONE, sort = 4)
    )

    @Volatile
    private var cache: List<Category>? = null

    /** Default delivery categories, hidden unless driver features are on. */
    val DRIVER_CATS = setOf("job", "fuel", "car")

    fun all(c: Context): List<Category> {
        val list = cache ?: MemoDb(c).categories().also { cache = it }
        if (Prefs.driver(c)) return list
        val p = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
        return list.filter { it.name.lowercase() !in DRIVER_CATS || p.getBoolean("cat_show_" + it.name.lowercase(), false) }
    }

    /** Shows a hidden delivery category again (the user added one with the same name). */
    fun unhide(c: Context, name: String) {
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("cat_show_" + name.lowercase(), true).apply()
        invalidate()
    }

    fun invalidate() {
        cache = null
    }

    fun find(c: Context, name: String): Category? =
        if (name.isBlank()) null else all(c).firstOrNull { it.name.equals(name, ignoreCase = true) }

    fun label(c: Context, name: String): String = if (name.isBlank()) "" else find(c, name)?.label ?: name

    fun emoji(c: Context, name: String): String = find(c, name)?.emoji ?: ""

    fun flowFor(cat: Category?): Int = when (cat?.kind) {
        INCOME -> 1
        EXPENSE -> -1
        else -> 0
    }
}

/** Monthly budget warnings for expense categories. */
object Budget {
    private const val CHANNEL = "budget"

    fun monthStart(): Long = Calendar.getInstance().apply {
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** Call after saving an expense. Warns at 80 % and when the budget is passed. */
    fun check(ctx: Context, tag: String, justAdded: Double) {
        val cat = Categories.find(ctx, tag) ?: return
        if (cat.kind != Categories.EXPENSE || cat.budget <= 0) return
        val spent = MemoDb(ctx).spent(cat.name, monthStart())
        val before = spent - justAdded
        val msg = when {
            spent > cat.budget && before <= cat.budget ->
                "Over budget! ${cat.label}: ${ShareUtil.money(spent)} of ${ShareUtil.money(cat.budget)} this month"
            spent >= cat.budget * 0.8 && before < cat.budget * 0.8 ->
                "80% of budget used. ${cat.label}: ${ShareUtil.money(spent)} of ${ShareUtil.money(cat.budget)}"
            else -> return
        }
        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Budget alerts", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            ctx, 77, Intent(ctx, StatsActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_chart)
            .setContentTitle("Budget alert")
            .setContentText(msg)
            .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(5000 + cat.id.toInt(), n)
        } catch (e: SecurityException) {
            // notifications off
        }
    }
}
