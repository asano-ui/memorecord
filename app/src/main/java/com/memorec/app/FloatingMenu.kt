package com.memorec.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AnticipateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The floating menu lives in its OWN overlay window with a fixed size.
 * The floating button's window never changes size, so the button never jumps
 * (resizing an overlay window shows one stale frame shifted sideways).
 */
class FloatingMenu(private val ctx: Context, private val wm: WindowManager) {

    /** Set when the glass style failed on this phone: fall back to the plain pills. */
    var forcePlain = false
    private val glassOn get() = !forcePlain && ThemeManager.glass(ctx)
    private var root: FrameLayout? = null
    private var menu: LinearLayout? = null
    private var goo: View? = null
    private var up = false
    private var pad = 0
    private var bubbleH = 0
    private fun dp(v: Int) = Ui.dp(ctx, v)

    fun open(
        bubble: View,
        right: Boolean,
        items: List<BubbleMenu.Item>,
        onPick: (BubbleMenu.Item) -> Unit,
        onClose: () -> Unit
    ) {
        if (root != null || items.isEmpty()) return
        val screenH = ctx.resources.displayMetrics.heightPixels
        pad = dp(12)
        bubbleH = bubble.height.takeIf { it > 0 } ?: dp(60)
        val bubbleW = bubble.width.takeIf { it > 0 } ?: dp(60)
        val loc = IntArray(2)
        bubble.getLocationOnScreen(loc)

        // pills, measured first so the window gets its final size straight away
        val m = LinearLayout(ctx)
        m.orientation = LinearLayout.VERTICAL
        m.gravity = if (right) Gravity.END else Gravity.START
        m.clipChildren = false
        m.clipToPadding = false
        val gap = dp(14)
        val inset = (bubbleW / 2 - dp(27)).coerceAtLeast(0)
        val sideGravity = if (right) Gravity.END else Gravity.START

        fun addPills(list: List<BubbleMenu.Item>, downward: Boolean) {
            for (item in list) {
                m.addView(pill(item, onPick, right), LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(54)
                ).apply {
                    if (downward) topMargin = gap else bottomMargin = gap
                    if (right) marginEnd = inset else marginStart = inset
                })
            }
        }
        // decide direction: open downwards unless there isn't room
        addPills(items, true)
        m.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val pillsW = m.measuredWidth
        val pillsH = m.measuredHeight
        val width = maxOf(pillsW, bubbleW) + pad * 2
        val height = bubbleH + pillsH + pad * 2
        up = loc[1] + height > screenH - dp(24)
        if (up) {
            // closest item next to the button, so reverse the order when opening upwards
            m.removeAllViews()
            addPills(items.reversed(), false)
        }

        val r = FrameLayout(ctx)
        r.clipChildren = false
        r.clipToPadding = false
        r.setOnClickListener { onClose() } // tap the button (or empty space) to close

        val vert = if (up) Gravity.BOTTOM else Gravity.TOP
        val g = View(ctx)
        if (glassOn) g.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(32).toFloat(); setColor(0x4D00C853); setStroke(dp(1), 0x805EF29A.toInt()) } else g.setBackgroundResource(R.drawable.bg_goo)
        g.elevation = dp(5).toFloat()
        g.visibility = View.INVISIBLE
        r.addView(g, FrameLayout.LayoutParams(bubbleW, bubbleH, vert or sideGravity).apply {
            setMargins(pad, pad, pad, pad)
        })
        r.addView(m, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, vert or sideGravity
        ).apply {
            if (up) bottomMargin = pad + bubbleH else topMargin = pad + bubbleH
            if (right) marginEnd = pad else marginStart = pad
        })

        val lp = WindowManager.LayoutParams(
            width, height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (right) loc[0] + bubbleW + pad - width else loc[0] - pad
            y = if (up) loc[1] + bubbleH + pad - height else loc[1] - pad
        }

        // hide pills until the first layout so nothing flashes in the wrong place
        for (i in 0 until m.childCount) m.getChildAt(i).alpha = 0f
        wm.addView(r, lp)
        root = r
        menu = m
        goo = g
        r.post { animateOpen() }
    }

    private fun pill(item: BubbleMenu.Item, onPick: (BubbleMenu.Item) -> Unit, right: Boolean): View {
        val glass = glassOn
        val onAccent = if (glass) 0xFFF1F5F9.toInt() else ctx.themeColor(R.attr.mrOnAccent)
        val pill = LinearLayout(ctx)
        pill.orientation = LinearLayout.HORIZONTAL
        pill.gravity = Gravity.CENTER_VERTICAL
        if (glass) {
            // dark frosted pill with a coloured icon circle: readable over any app
            pill.background = GlassFx.darkGlass(ctx, dp(28).toFloat())
            pill.setPadding(dp(6), 0, dp(20), 0)
        } else {
            pill.setBackgroundResource(R.drawable.bg_menu_pill)
            pill.setPadding(dp(20), 0, dp(24), 0)
        }
        pill.elevation = dp(4).toFloat()
        pill.contentDescription = item.label
        val iv = ImageView(ctx)
        iv.setImageResource(item.icon)
        if (glass) {
            val col = try { androidx.core.content.ContextCompat.getColor(ctx, item.color) } catch (e: Exception) { item.color }
            iv.imageTintList = android.content.res.ColorStateList.valueOf(GlassFx.light(col))
            iv.background = GlassFx.tint(col, 64)
            iv.setPadding(dp(9), dp(9), dp(9), dp(9))
            pill.addView(iv, LinearLayout.LayoutParams(dp(40), dp(40)))
        } else {
            iv.imageTintList = android.content.res.ColorStateList.valueOf(onAccent)
            pill.addView(iv, LinearLayout.LayoutParams(dp(24), dp(24)))
        }
        val tv = TextView(ctx)
        tv.text = item.short
        tv.textSize = 16f
        tv.setTextColor(onAccent)
        tv.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        tv.maxLines = 1
        pill.addView(tv, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(14) })
        pill.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onPick(item)
        }
        pill.pivotX = if (right) Float.MAX_VALUE else 0f
        return pill
    }

    /** Centre (in this window) of the floating button that sits underneath. */
    private fun bubbleCenter(r: View) = if (up) r.height - pad - bubbleH / 2f else pad + bubbleH / 2f

    private fun packedOffset(r: View, m: LinearLayout, i: Int): Float {
        val ch = m.getChildAt(i)
        val finalCenter = m.top + ch.top + ch.height / 2f
        val dir = if (up) -1 else 1
        val packed = bubbleCenter(r) + dir * (bubbleH * 0.25f + dp(22) * (i + 0.5f))
        return packed - finalCenter
    }

    private fun gooTo(g: View, vararg heights: Int, duration: Long) {
        val lp = g.layoutParams
        ValueAnimator.ofInt(*heights).apply {
            this.duration = duration
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                lp.height = it.animatedValue as Int
                g.layoutParams = lp
            }
            start()
        }
    }

    private fun animateOpen() {
        val r = root ?: return
        val m = menu ?: return
        val g = goo ?: return
        val n = m.childCount
        g.visibility = View.VISIBLE
        g.alpha = 1f
        gooTo(g, bubbleH, bubbleH + dp(22) * n, bubbleH, duration = 560)
        g.animate().alpha(0f).setStartDelay(300).setDuration(260).start()
        for (i in 0 until n) {
            val ch = m.getChildAt(i)
            ch.pivotX = if (m.gravity == Gravity.END) ch.width.toFloat() else 0f
            ch.translationY = packedOffset(r, m, i)
            ch.scaleX = 0.45f
            ch.scaleY = 0.45f
            ch.alpha = 0f
            ch.animate()
                .translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                .setStartDelay(150L + i * 45L)
                .setDuration(460)
                .setInterpolator(OvershootInterpolator(1.6f))
                .start()
        }
    }

    /** Folds the pills back into the button, then removes the window. */
    fun close() {
        val r = root ?: return
        val m = menu ?: return
        val g = goo ?: return
        root = null
        val n = m.childCount
        for (i in 0 until n) {
            val ch = m.getChildAt(i)
            ch.animate().cancel()
            ch.animate()
                .translationY(packedOffset(r, m, i)).scaleX(0.45f).scaleY(0.45f).alpha(0f)
                .setStartDelay((n - 1 - i) * 30L)
                .setDuration(240)
                .setInterpolator(AnticipateInterpolator(1.2f))
                .start()
        }
        g.visibility = View.VISIBLE
        g.alpha = 0f
        g.animate().alpha(1f).setStartDelay(90).setDuration(150).start()
        gooTo(g, bubbleH + dp(22) * n, bubbleH, duration = 420)
        r.postDelayed({ remove(r) }, 440)
    }

    fun closeNow() {
        val r = root ?: return
        root = null
        remove(r)
    }

    private fun remove(r: View) {
        try {
            wm.removeView(r)
        } catch (e: Exception) {
            // already gone
        }
    }
}
