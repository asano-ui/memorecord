package com.memorec.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import java.util.Locale

/**
 * Bar chart in the theme colours. One series (e.g. memos per hour) or two side by side
 * (income vs spending). Blank labels are skipped, like the 0 / 6 / 12 / 18 / 23 axis in the mock-ups.
 */
class BarChartView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    private var a: List<Float> = emptyList()
    private var b: List<Float>? = null
    private var labels: List<String> = emptyList()
    var showValues = true
    var onHero = false
        set(v) {
            field = v; refreshColors()
        }

    private var colorA = 0
    private var colorB = 0
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = Ui.dp(ctx, 11).toFloat(); textAlign = Paint.Align.CENTER
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = Ui.dp(ctx, 10).toFloat(); textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val rect = RectF()

    init {
        refreshColors()
    }

    private fun refreshColors() {
        val c = context
        colorA = c.themeColor(R.attr.mrAccent)
        colorB = c.themeColor(R.attr.mrBad)
        track.color = c.themeColor(R.attr.mrTrack)
        labelPaint.color = c.themeColor(if (onHero) R.attr.mrHeroText2 else R.attr.mrText2)
        valuePaint.color = c.themeColor(if (onHero) R.attr.mrHeroText else R.attr.mrText)
        invalidate()
    }

    fun set(values: List<Float>, labels: List<String>, second: List<Float>? = null, colorFirst: Int? = null) {
        a = values
        b = second
        this.labels = labels
        if (colorFirst != null) colorA = colorFirst
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val n = a.size
        if (n == 0) return
        val top = Ui.dp(context, if (showValues) 16 else 4).toFloat()
        val bottom = height - Ui.dp(context, 22).toFloat()
        val slot = width / n.toFloat()
        val two = b != null
        val barW = if (two) slot * 0.32f else slot * (if (n > 12) 0.62f else 0.5f)
        val max = maxOf(a.maxOrNull() ?: 0f, b?.maxOrNull() ?: 0f).coerceAtLeast(1f)
        val r = barW / 2
        val minH = Ui.dp(context, 3).toFloat()

        for (i in 0 until n) {
            val cx = slot * i + slot / 2
            if (two) {
                drawBar(canvas, cx - barW * 0.55f, barW, top, bottom, a[i], max, colorA, r, minH)
                drawBar(canvas, cx + barW * 0.55f, barW, top, bottom, b!![i], max, colorB, r, minH)
            } else drawBar(canvas, cx, barW, top, bottom, a[i], max, colorA, r, minH)
            val l = labels.getOrElse(i) { "" }
            if (l.isNotEmpty()) canvas.drawText(l, cx, height - Ui.dp(context, 5).toFloat(), labelPaint)
        }
    }

    private fun drawBar(c: Canvas, cx: Float, w: Float, top: Float, bottom: Float, v: Float, max: Float, color: Int, r: Float, minH: Float) {
        // faint track dash, like the empty hours in the mock-ups
        rect.set(cx - w / 2, bottom - minH, cx + w / 2, bottom)
        c.drawRoundRect(rect, minH, minH, track)
        if (v <= 0f) return
        val h = ((bottom - top) * (v / max)).coerceAtLeast(minH * 2)
        rect.set(cx - w / 2, bottom - h, cx + w / 2, bottom)
        barPaint.color = color
        c.drawRoundRect(rect, r.coerceAtMost(Ui.dp(context, 4).toFloat()), r.coerceAtMost(Ui.dp(context, 4).toFloat()), barPaint)
        if (showValues) {
            val txt = if (v >= 100) String.format(Locale.US, "%.0f", v) else if (v == v.toInt().toFloat()) v.toInt().toString()
            else String.format(Locale.US, "%.1f", v)
            c.drawText(txt, cx, bottom - h - Ui.dp(context, 4), valuePaint)
        }
    }
}
