package com.memorec.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** One-month money report as a PDF: totals, categories, daily chart, wallets, all entries. */
object MonthReport {
    private const val W = 595
    private const val H = 842
    private const val M = 40f

    fun make(ctx: Context, from: Long, to: Long): File {
        val db = MemoDb(ctx)
        val now = System.currentTimeMillis()
        val list = db.between(from, to).filter { it.amount != null && it.type != MemoType.TRANSFER && it.shownAt <= now }.sortedBy { it.shownAt }
        val month = SimpleDateFormat("MMMM yyyy", Locale.ENGLISH).format(Date(from))
        val inc = list.sumOf { it.income }
        val exp = list.sumOf { it.expense }

        val doc = PdfDocument()
        var pageNo = 0
        var page: PdfDocument.Page? = null
        lateinit var cv: Canvas
        var y = 0f
        fun newPage() {
            page?.let { doc.finishPage(it) }
            pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo).create())
            cv = page!!.canvas
            y = M
        }
        fun paint(size: Float, bold: Boolean = false, color: Int = Color.rgb(15, 23, 42)) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; this.color = color; typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
        val green = Color.rgb(22, 163, 74)
        val red = Color.rgb(220, 38, 38)
        val grey = Color.rgb(100, 116, 139)
        fun need(h: Float) { if (y + h > H - M) newPage() }

        newPage()
        cv.drawText("Memo Rec · Money report", M, y + 12, paint(11f, color = grey)); y += 30
        cv.drawText(month, M, y + 20, paint(26f, true)); y += 46

        // totals
        val boxW = (W - 2 * M - 20) / 3
        listOf(Triple("INCOME", ShareUtil.money(inc), green), Triple("SPENT", ShareUtil.money(exp), red),
            Triple("NET", ShareUtil.net(inc - exp), if (inc - exp < 0) red else Color.rgb(15, 23, 42))).forEachIndexed { i, (l, v, col) ->
            val x = M + i * (boxW + 10)
            cv.drawRoundRect(RectF(x, y, x + boxW, y + 58), 10f, 10f, Paint().apply { color = Color.rgb(241, 245, 249) })
            cv.drawText(l, x + 12, y + 20, paint(9f, true, grey))
            cv.drawText(v, x + 12, y + 44, paint(16f, true, col))
        }
        y += 80

        // categories
        cv.drawText("Spending by category", M, y + 14, paint(14f, true)); y += 28
        val byCat = list.filter { it.flow < 0 }.groupBy { it.tag.ifBlank { "Other" } }.mapValues { e -> e.value.sumOf { it.expense } }
            .entries.sortedByDescending { it.value }
        val maxCat = byCat.maxOfOrNull { it.value } ?: 1.0
        if (byCat.isEmpty()) { cv.drawText("No spending this month.", M, y + 12, paint(11f, color = grey)); y += 24 }
        for ((tag, v) in byCat) {
            need(24f)
            val cat = Categories.find(ctx, tag)
            val budget = cat?.budget ?: 0.0
            cv.drawText((cat?.name ?: tag).take(22), M, y + 12, paint(11f))
            val bx = M + 150
            val bw = W - 2 * M - 150 - 120
            cv.drawRoundRect(RectF(bx, y + 3, bx + bw, y + 14), 5f, 5f, Paint().apply { color = Color.rgb(226, 232, 240) })
            cv.drawRoundRect(RectF(bx, y + 3, bx + (bw * (v / maxCat)).toFloat().coerceAtLeast(4f), y + 14), 5f, 5f,
                Paint().apply { color = cat?.color ?: red })
            val t = ShareUtil.money(v) + if (budget > 0) " / " + Rm.short(budget) else ""
            val tp = paint(11f, true, if (budget > 0 && v > budget) red else Color.rgb(15, 23, 42))
            cv.drawText(t, W - M - tp.measureText(t), y + 12, tp)
            y += 22
        }
        y += 14

        // daily chart
        need(170f)
        cv.drawText("Spending per day", M, y + 14, paint(14f, true)); y += 26
        val days = Calendar.getInstance().apply { timeInMillis = from }.getActualMaximum(Calendar.DAY_OF_MONTH)
        val perDay = DoubleArray(days)
        for (m in list) if (m.flow < 0) {
            val d = Calendar.getInstance().apply { timeInMillis = m.shownAt }.get(Calendar.DAY_OF_MONTH) - 1
            if (d in 0 until days) perDay[d] += m.expense
        }
        val maxDay = perDay.maxOrNull()?.takeIf { it > 0 } ?: 1.0
        val ch = 110f
        val cw = (W - 2 * M) / days
        for (d in 0 until days) {
            val h = (perDay[d] / maxDay * ch).toFloat()
            cv.drawRoundRect(RectF(M + d * cw + 1, y + ch - h, M + (d + 1) * cw - 1, y + ch), 2f, 2f, Paint().apply { color = red })
            if ((d + 1) % 5 == 0 || d == 0) cv.drawText("${d + 1}", M + d * cw, y + ch + 12, paint(8f, color = grey))
        }
        cv.drawText("max " + ShareUtil.money(maxDay), W - M - 80, y + 8, paint(8f, color = grey))
        y += ch + 30

        // wallets
        val wallets = db.wallets()
        if (wallets.isNotEmpty()) {
            need(30f + wallets.size * 18f)
            cv.drawText("Wallet balances (today)", M, y + 14, paint(14f, true)); y += 26
            for (w in wallets) {
                val b = db.balance(w)
                cv.drawText(w.name, M, y + 12, paint(11f))
                val t = ShareUtil.net(b)
                val p = paint(11f, true, if (b < 0) red else Color.rgb(15, 23, 42))
                cv.drawText(t, W - M - p.measureText(t), y + 12, p)
                y += 18
            }
            y += 14
        }

        // all entries
        need(40f)
        cv.drawText("All entries (${list.size})", M, y + 14, paint(14f, true)); y += 26
        val df = SimpleDateFormat("d MMM", Locale.ENGLISH)
        for (m in list) {
            need(16f)
            cv.drawText(df.format(Date(m.shownAt)), M, y + 10, paint(9.5f, color = grey))
            cv.drawText(m.text.lines().first().take(40), M + 50, y + 10, paint(9.5f))
            cv.drawText((Categories.find(ctx, m.tag)?.name ?: m.tag).take(14), M + 290, y + 10, paint(9.5f, color = grey))
            if (m.wallet.isNotBlank()) cv.drawText(m.wallet.take(10), M + 380, y + 10, paint(9.5f, color = grey))
            val t = (if (m.flow > 0) "+" else "−") + ShareUtil.money(m.amount ?: 0.0)
            val p = paint(9.5f, true, if (m.flow > 0) green else red)
            cv.drawText(t, W - M - p.measureText(t), y + 10, p)
            y += 15
        }
        need(20f)
        cv.drawText("Made with Memo Rec · " + SimpleDateFormat("d MMM yyyy, h:mm a", Locale.ENGLISH).format(Date()), M, y + 20, paint(8f, color = grey))
        page?.let { doc.finishPage(it) }

        val dir = File(ctx.cacheDir, "backup").apply { mkdirs() }
        val f = File(dir, "MemoRec-report-" + SimpleDateFormat("yyyy-MM", Locale.US).format(Date(from)) + ".pdf")
        FileOutputStream(f).use { doc.writeTo(it) }
        doc.close()
        return f
    }
}
