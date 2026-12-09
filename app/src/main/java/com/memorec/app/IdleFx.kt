package com.memorec.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.Keyframe
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.AccelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.cos
import kotlin.math.sin

/**
 * Idle animations for the floating button. Styles can be combined:
 *  - one motion  : breathing, heartbeat, float
 *  - any effects : ripple, orbit, ring, magnet
 *  - one face    : eyes, snow
 */
class IdleFx(
    private val ctx: Context,
    private val bubble: FrameLayout,
    private val icon: View,
    private val k: Float
) {
    companion object {
        const val TAG = "idle"

        /** key to label, in the order shown in Settings */
        val STYLES = linkedMapOf(
            "breathing" to "Breathing",
            "ripple" to "Ripple",
            "orbit" to "Orbit",
            "ring" to "Spinning ring",
            "heartbeat" to "Heartbeat",
            "float" to "Float",
            "magnet" to "Magnet",
            "eyes" to "Eyes",
            "snow" to "Snow globe"
        )
        val MOTIONS = setOf("breathing", "heartbeat", "float")
        val FACES = setOf("eyes", "snow")
        const val DEFAULT = "breathing,magnet"
    }

    private val accent = bubble.context.themeColor(R.attr.mrAccent)
    private val accent2 = bubble.context.themeColor(R.attr.mrAccent2)
    private val onAccent = bubble.context.themeColor(R.attr.mrOnAccent)
    private val half = Ui.dp(ctx, 30).toFloat()
    private fun dp(v: Int) = Ui.dp(ctx, v)
    private fun ms(v: Int) = (v * k).toLong()

    fun start(styles: Set<String>, out: MutableList<Animator>) {
        when {
            "breathing" in styles -> out += breathing()
            "heartbeat" in styles -> out += heartbeat()
            "float" in styles -> out += float()
        }
        if ("ripple" in styles) out += ripple()
        if ("orbit" in styles) out += orbit()
        if ("ring" in styles) out += ring()
        if ("magnet" in styles) out += magnet()
        when {
            "eyes" in styles -> out += eyes()
            "snow" in styles -> out += snow()
        }
    }

    // ---------- helpers ----------

    private fun dot(size: Int, color: Int, index: Int = 0): View {
        val v = View(bubble.context)
        v.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        v.tag = TAG
        bubble.addView(v, index, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        return v
    }

    private fun repeat(a: ValueAnimator, reverse: Boolean = false): ValueAnimator {
        a.repeatCount = ValueAnimator.INFINITE
        if (reverse) a.repeatMode = ValueAnimator.REVERSE
        a.start()
        return a
    }

    // ---------- motions (move the whole button) ----------

    private fun breathing(): List<Animator> = listOf(repeat(
        ObjectAnimator.ofPropertyValuesHolder(
            bubble,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.07f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.07f)
        ).apply { duration = ms(1400); interpolator = AccelerateDecelerateInterpolator() }, reverse = true
    ))

    private fun heartbeat(): List<Animator> {
        fun frames() = arrayOf(
            Keyframe.ofFloat(0f, 1f), Keyframe.ofFloat(0.1f, 1.12f), Keyframe.ofFloat(0.2f, 1f),
            Keyframe.ofFloat(0.3f, 1.08f), Keyframe.ofFloat(0.4f, 1f), Keyframe.ofFloat(1f, 1f)
        )
        return listOf(repeat(
            ObjectAnimator.ofPropertyValuesHolder(
                bubble,
                PropertyValuesHolder.ofKeyframe(View.SCALE_X, *frames()),
                PropertyValuesHolder.ofKeyframe(View.SCALE_Y, *frames())
            ).apply { duration = ms(2200) }
        ))
    }

    private fun float(): List<Animator> = listOf(repeat(
        ObjectAnimator.ofFloat(bubble, View.TRANSLATION_Y, 0f, -dp(6).toFloat())
            .apply { duration = ms(1300); interpolator = AccelerateDecelerateInterpolator() }, reverse = true
    ))

    // ---------- effects around the button ----------

    private fun ripple(): List<Animator> = (0..1).map { i ->
        val ring = View(bubble.context)
        ring.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
            setStroke(dp(2), accent)
        }
        ring.tag = TAG
        bubble.addView(ring, 0, FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER))
        ring.alpha = 0f
        repeat(ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms(2400)
            startDelay = ms(1200) * i
            addUpdateListener {
                val t = it.animatedValue as Float
                val sc = 1f + 0.5f * t
                ring.scaleX = sc; ring.scaleY = sc
                ring.alpha = 0.6f * (1 - t)
            }
        })
    }

    private fun orbit(): List<Animator> {
        val d = dot(dp(8), accent2)
        val r = half + dp(8)
        return listOf(repeat(ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
            duration = ms(3000)
            interpolator = LinearInterpolator()
            addUpdateListener {
                val a = it.animatedValue as Float - (Math.PI / 2).toFloat()
                d.translationX = cos(a) * r
                d.translationY = sin(a) * r
            }
        }))
    }

    private fun ring(): List<Animator> {
        val arc = ArcView(bubble.context, accent2, dp(3).toFloat())
        arc.tag = TAG
        bubble.addView(arc, 0, FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER))
        return listOf(repeat(ObjectAnimator.ofFloat(arc, View.ROTATION, 0f, 360f).apply {
            duration = ms(1600)
            interpolator = LinearInterpolator()
        }))
    }

    private fun magnet(): List<Animator> = (0 until 4).map { i ->
        val d = dot(dp(6), accent2)
        d.alpha = 0f
        var angle = Math.random() * 2 * Math.PI
        val reach = dp(15).toFloat()
        repeat(ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms(1600)
            startDelay = ms(400) * i
            interpolator = AccelerateInterpolator(1.6f)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationRepeat(animation: Animator) {
                    angle = Math.random() * 2 * Math.PI
                }
            })
            addUpdateListener { va ->
                val t = va.animatedValue as Float
                val rad = (half + reach) * (1 - t) + half * 0.9f * t
                d.translationX = (cos(angle) * rad).toFloat()
                d.translationY = (sin(angle) * rad).toFloat()
                d.alpha = when {
                    t < 0.25f -> t / 0.25f
                    t > 0.85f -> (1 - t) / 0.15f
                    else -> 1f
                }
                val sc = 1f - 0.45f * t
                d.scaleX = sc; d.scaleY = sc
            }
        })
    }

    // ---------- faces (inside the button) ----------

    private fun eyes(): List<Animator> {
        icon.visibility = View.INVISIBLE
        val row = LinearLayout(bubble.context)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        row.tag = TAG
        val eyes = (0..1).map {
            View(bubble.context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(onAccent) }
                row.addView(this, LinearLayout.LayoutParams(dp(9), dp(13)).apply { marginStart = dp(4); marginEnd = dp(4) })
            }
        }
        bubble.addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        // look left / right
        val look = ObjectAnimator.ofPropertyValuesHolder(
            row, PropertyValuesHolder.ofKeyframe(
                View.TRANSLATION_X,
                Keyframe.ofFloat(0f, 0f), Keyframe.ofFloat(0.2f, 0f), Keyframe.ofFloat(0.3f, -dp(6).toFloat()),
                Keyframe.ofFloat(0.45f, -dp(6).toFloat()), Keyframe.ofFloat(0.55f, dp(6).toFloat()),
                Keyframe.ofFloat(0.7f, dp(6).toFloat()), Keyframe.ofFloat(0.8f, 0f), Keyframe.ofFloat(1f, 0f)
            )
        ).apply { duration = ms(5000) }
        // blink
        val blinks = eyes.map { e ->
            e.pivotY = dp(13) / 2f
            repeat(ObjectAnimator.ofPropertyValuesHolder(
                e, PropertyValuesHolder.ofKeyframe(
                    View.SCALE_Y,
                    Keyframe.ofFloat(0f, 1f), Keyframe.ofFloat(0.46f, 1f), Keyframe.ofFloat(0.48f, 0.1f),
                    Keyframe.ofFloat(0.5f, 1f), Keyframe.ofFloat(1f, 1f)
                )
            ).apply { duration = ms(4000) })
        }
        return listOf(repeat(look)) + blinks
    }

    private fun snow(): List<Animator> {
        val xs = listOf(-14, -4, 6, 14)
        return xs.mapIndexed { i, x ->
            val d = dot(dp(4), Color.argb(220, 255, 255, 255))
            d.translationX = dp(x).toFloat()
            d.alpha = 0f
            repeat(ValueAnimator.ofFloat(0f, 1f).apply {
                duration = ms(2200 + i * 250)
                startDelay = ms(500) * i
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val t = it.animatedValue as Float
                    d.translationY = -dp(20) + dp(40) * t
                    d.translationX = dp(x) + (sin(t * 6.28f) * dp(2))
                    d.alpha = when {
                        t < 0.15f -> t / 0.15f
                        t > 0.8f -> (1 - t) / 0.2f
                        else -> 1f
                    }
                }
            })
        }
    }

    /** A quarter-ish arc that spins around the button. */
    private class ArcView(c: Context, color: Int, stroke: Float) : View(c) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
        }
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val p = paint.strokeWidth
            rect.set(p, p, width - p, height - p)
            canvas.drawArc(rect, -90f, 120f, false, paint)
        }
    }
}
