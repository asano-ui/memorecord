package com.memorec.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlin.math.abs

/** Keeps the floating memo button on top of every app, plus the hands-free triggers. */
class BubbleService : Service() {

    companion object {
        @Volatile
        var isRunning = false
        const val ACTION_STOP = "com.memorec.app.STOP"
        const val ACTION_REFRESH = "com.memorec.app.REFRESH"
        const val ACTION_PAUSE_WAKE = "com.memorec.app.PAUSE_WAKE"
        /** Extra: started from an app screen (allowed to use the mic in the background). */
        const val EXTRA_FROM_UI = "from_ui"
        private const val CHANNEL = "bubble"
        private const val NOTIF_ID = 7
        private const val PREFS = "bubble"
        private var ref: java.lang.ref.WeakReference<BubbleService>? = null

        /** Voice screen tells the floating button to show (or hide) the red recording state. */
        fun setRecording(on: Boolean, startAt: Long) {
            ref?.get()?.showRecording(on, startAt)
        }
    }

    private var recording = false
    private var recStart = 0L
    private val recTick = object : Runnable {
        override fun run() {
            val r = root ?: return
            if (!recording) return
            r.findViewById<android.widget.TextView>(R.id.recTimer).text =
                ShareUtil.formatDuration(android.os.SystemClock.elapsedRealtime() - recStart)
            handler.postDelayed(this, 500)
        }
    }

    fun showRecording(on: Boolean, startAt: Long) {
        recording = on
        recStart = startAt
        val r = root ?: return
        val bubble = r.findViewById<View>(R.id.bubble)
        val icon = r.findViewById<android.widget.ImageView>(R.id.bubbleIcon)
        val timer = r.findViewById<android.widget.TextView>(R.id.recTimer)
        handler.removeCallbacks(recTick)
        if (on) stopIdle()
        if (on) {
            setMenu(false)
            bubble.setBackgroundResource(R.drawable.bubble_rec)
            bubble.alpha = 1f
            icon.setImageResource(R.drawable.ic_stop)
            icon.imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
            icon.translationY = -Ui.dp(this, 5).toFloat()
            icon.scaleX = 0.7f; icon.scaleY = 0.7f
            timer.visibility = View.VISIBLE
            handler.post(recTick)
        } else {
            bubble.setBackgroundResource(R.drawable.bubble_core)
            bubble.alpha = 0.85f
            icon.setImageResource(R.drawable.ic_plus)
            icon.imageTintList = android.content.res.ColorStateList.valueOf(r.context.themeColor(R.attr.mrOnAccent))
            icon.translationY = 0f
            icon.scaleX = 1f; icon.scaleY = 1f
            timer.visibility = View.GONE
            handler.postDelayed(restartIdle, 500)
        }
    }

    private lateinit var wm: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private var root: View? = null
    private var menuOpen = false
    private var menuRight = false
    private val idleAnims = mutableListOf<android.animation.Animator>()
    private val restartIdle = Runnable { startIdle() }
    private var started = false
    private val handler = Handler(Looper.getMainLooper())
    private val autoCollapse = Runnable { setMenu(false) }
    private lateinit var handsFree: HandsFree

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ref = java.lang.ref.WeakReference(this)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        handsFree = HandsFree(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val fromUi = intent?.getBooleanExtra(EXTRA_FROM_UI, false) ?: false
        if (!started) {
            started = true
            startAsForeground(fromUi)
            addBubble()
            handsFree.start()
        }
        when (intent?.action) {
            ACTION_STOP -> {
                Prefs.setBool(this, "bubble_on", false)
                stopSelf()
            }
            ACTION_REFRESH -> {
                startAsForeground(fromUi)
                handler.postDelayed({
                    removeBubble()
                    addBubble()
                    handsFree.start()
                }, 250)
            }
            ACTION_PAUSE_WAKE -> handsFree.pauseWake()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        handsFree.stop()
        removeBubble()
        isRunning = false
        ref = null
        super.onDestroy()
    }

    private fun startAsForeground(fromUi: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Floating button", NotificationManager.IMPORTANCE_MIN)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, BubbleService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val extra = mutableListOf<String>()
        if (Prefs.shake(this)) extra += "shake"
        if (Prefs.headset(this)) extra += "headset button"
        if (Prefs.wakeWord(this)) extra += "\"record memo\""
        val text = if (extra.isEmpty()) "Tap the floating button to capture a memo"
        else "Hands-free: " + extra.joinToString(", ")
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Memo Rec is ready")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, "Hide button", stop)
            .setOngoing(true)
            .build()

        val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val wantMic = fromUi && Prefs.wakeWord(this) && micOk && Build.VERSION.SDK_INT >= 30
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, n, foregroundType(wantMic))
        } catch (e: Exception) {
            // mic type not allowed right now (e.g. after reboot) – run without it
            ServiceCompat.startForeground(this, NOTIF_ID, n, foregroundType(false))
        }
    }

    private fun foregroundType(mic: Boolean): Int {
        var t = 0
        if (Build.VERSION.SDK_INT >= 34) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        if (mic && Build.VERSION.SDK_INT >= 30) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        return t
    }

    private fun addBubble() {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        val view = LayoutInflater.from(ThemeManager.themedContext(this))
            .inflate(R.layout.overlay_bubble, null)
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("x", 0)
            y = prefs.getInt("y", 400)
        }

        val bubble = view.findViewById<View>(R.id.bubble)
        bubble.alpha = 0.85f
        bubble.setOnTouchListener(DragListener())
        buildMenu(view)

        try {
            wm.addView(view, params)
            root = view
            if (recording) showRecording(true, recStart)
            view.post { startIdle() }
        } catch (e: Exception) {
            stopSelf()
        }
    }

    /** Adds the menu buttons in the user's order (Settings → Floating menu). */
    private fun buildMenu(view: View) {
        val menu = view.findViewById<android.widget.LinearLayout>(R.id.menu)
        menu.removeAllViews()
        val ctx = view.context
        val onAccent = ctx.themeColor(R.attr.mrOnAccent)
        for (item in BubbleMenu.visible(this)) {
            // pill: icon + label, like the reference design
            val pill = android.widget.LinearLayout(ctx)
            pill.orientation = android.widget.LinearLayout.HORIZONTAL
            pill.gravity = android.view.Gravity.CENTER_VERTICAL
            pill.setBackgroundResource(R.drawable.bg_menu_pill)
            pill.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 24), 0)
            pill.elevation = Ui.dp(ctx, 4).toFloat()
            pill.contentDescription = item.label
            val iv = android.widget.ImageView(ctx)
            iv.setImageResource(item.icon)
            iv.imageTintList = android.content.res.ColorStateList.valueOf(onAccent)
            pill.addView(iv, android.widget.LinearLayout.LayoutParams(Ui.dp(ctx, 24), Ui.dp(ctx, 24)))
            val tv = android.widget.TextView(ctx)
            tv.text = item.short
            tv.textSize = 16f
            tv.setTextColor(onAccent)
            tv.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            tv.maxLines = 1
            pill.addView(tv, android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = Ui.dp(ctx, 14) })
            pill.setOnClickListener {
                it.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                if (item.key == "trip") {
                    setMenu(false)
                    if (TripService.running) TripService.stop(this) else TripService.start(this)
                } else launch(item.target)
            }
            menu.addView(pill, android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(ctx, 54)
            ).apply { topMargin = Ui.dp(ctx, 14) })
        }
    }

    /** True when the floating button sits on the right half of the screen. */
    private fun onRightSide(): Boolean {
        val r = root ?: return false
        val bubbleW = r.findViewById<View>(R.id.bubble).width.takeIf { it > 0 } ?: Ui.dp(this, 60)
        return params.x + bubbleW / 2 > resources.displayMetrics.widthPixels / 2
    }

    /** Puts the bubble, capsule and pills on the screen-edge side so the labels open inwards. */
    private fun alignToSide(r: View, right: Boolean) {
        val g = android.view.Gravity.TOP or if (right) android.view.Gravity.END else android.view.Gravity.START
        for (id in intArrayOf(R.id.bubble, R.id.goo, R.id.menu)) {
            val v = r.findViewById<View>(id)
            (v.layoutParams as android.widget.FrameLayout.LayoutParams).gravity = g
            v.requestLayout()
        }
        val menu = r.findViewById<android.widget.LinearLayout>(R.id.menu)
        menu.gravity = if (right) android.view.Gravity.END else android.view.Gravity.START
        // line the pills up under the middle of the bubble
        val bubbleW = Ui.dp(this, 60)
        val inset = bubbleW / 2 - Ui.dp(this, 27)
        menu.setPadding(if (right) 0 else inset.coerceAtLeast(0), menu.paddingTop, if (right) inset.coerceAtLeast(0) else 0, menu.paddingBottom)
        for (i in 0 until menu.childCount) {
            menu.getChildAt(i).pivotX = if (right) Float.MAX_VALUE else 0f
        }
    }

    /** Keeps the bubble in the same spot on screen after the window gets wider / narrower. */
    private fun keepBubbleInPlace(r: View, right: Boolean) {
        if (!right) return
        params.x = resources.displayMetrics.widthPixels - r.width
        try {
            wm.updateViewLayout(r, params)
        } catch (e: Exception) {
        }
    }

    // ---------------- idle animation: magnet + breathing ----------------

    private fun startIdle() {
        stopIdle()
        val r = root ?: return
        if (!Prefs.idleAnim(this) || recording || menuOpen) return
        val bubble = r.findViewById<android.widget.FrameLayout>(R.id.bubble)
        val k = when (Prefs.idleSpeed(this)) {
            "slow" -> 1.5f
            "fast" -> 0.65f
            else -> 1f
        }
        // breathing: grow and shrink slowly
        val breathe = android.animation.ObjectAnimator.ofPropertyValuesHolder(
            bubble,
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.07f),
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.07f)
        ).apply {
            duration = (1400 * k).toLong()
            repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode = android.animation.ValueAnimator.REVERSE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            start()
        }
        idleAnims += breathe

        // magnet: small particles get pulled into the button and vanish at its edge
        val color = r.context.themeColor(R.attr.mrAccent2)
        val size = Ui.dp(this, 6)
        val half = Ui.dp(this, 30).toFloat()
        val reach = Ui.dp(this, 15).toFloat()
        for (i in 0 until 4) {
            val dot = View(r.context)
            dot.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(color)
            }
            dot.alpha = 0f
            dot.tag = "magnet"
            bubble.addView(dot, 0, android.widget.FrameLayout.LayoutParams(size, size, android.view.Gravity.CENTER))
            var angle = Math.random() * 2 * Math.PI
            val anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = (1600 * k).toLong()
                startDelay = (i * 400 * k).toLong()
                repeatCount = android.animation.ValueAnimator.INFINITE
                interpolator = android.view.animation.AccelerateInterpolator(1.6f)
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationRepeat(animation: android.animation.Animator) {
                        angle = Math.random() * 2 * Math.PI
                    }
                })
                addUpdateListener { va ->
                    val t = va.animatedValue as Float
                    val rad = (half + reach) * (1 - t) + half * 0.9f * t
                    dot.translationX = (Math.cos(angle) * rad).toFloat()
                    dot.translationY = (Math.sin(angle) * rad).toFloat()
                    dot.alpha = when {
                        t < 0.25f -> t / 0.25f
                        t > 0.85f -> (1 - t) / 0.15f
                        else -> 1f
                    }
                    val sc = 1f - 0.45f * t
                    dot.scaleX = sc
                    dot.scaleY = sc
                }
                start()
            }
            idleAnims += anim
        }
    }

    private fun stopIdle() {
        handler.removeCallbacks(restartIdle)
        idleAnims.forEach { it.cancel() }
        idleAnims.clear()
        val b = root?.findViewById<android.widget.FrameLayout>(R.id.bubble) ?: return
        for (i in b.childCount - 1 downTo 0) if (b.getChildAt(i).tag == "magnet") b.removeViewAt(i)
        b.scaleX = 1f
        b.scaleY = 1f
    }

    private fun removeBubble() {
        stopIdle()
        root?.let {
            try {
                wm.removeView(it)
            } catch (e: Exception) {
                // already removed
            }
        }
        root = null
        menuOpen = false
    }

    private fun launch(cls: Class<*>) {
        setMenu(false)
        startActivity(Intent(this, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Opens / closes the menu with the fluid "goo" animation. */
    private fun setMenu(open: Boolean) {
        val r = root ?: return
        if (open == menuOpen) return
        menuOpen = open
        val menu = r.findViewById<android.widget.LinearLayout>(R.id.menu)
        val goo = r.findViewById<View>(R.id.goo)
        val bubble = r.findViewById<View>(R.id.bubble)
        val icon = r.findViewById<View>(R.id.bubbleIcon)
        handler.removeCallbacks(autoCollapse)
        icon.animate().rotation(if (open) 135f else 0f).setDuration(420)
            .setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
        bubble.alpha = if (open) 1f else 0.85f
        if (open) {
            stopIdle()
            val right = onRightSide()
            menuRight = right
            alignToSide(r, right)
            menu.visibility = View.VISIBLE
            r.post {
                keepBubbleInPlace(r, right)
                for (i in 0 until menu.childCount) menu.getChildAt(i).let { it.pivotX = if (right) it.width.toFloat() else 0f }
                keepOnScreen()
                animateOpen(menu, goo, bubble)
            }
            handler.postDelayed(autoCollapse, 6000)
        } else animateClose(menu, goo, bubble)
    }

    /** Height of the stretched capsule that holds the icons before they split off. */
    private fun capsuleHeight(bubble: View, n: Int) = bubble.height + Ui.dp(this, 22) * n

    /** Where child [i] sits while it is still inside the capsule (relative to its final place). */
    private fun packedOffset(menu: android.widget.LinearLayout, bubble: View, i: Int): Float {
        val ch = menu.getChildAt(i)
        val finalCenter = menu.top + ch.top + ch.height / 2f
        val packedCenter = bubble.top + bubble.height * 0.75f + Ui.dp(this, 22) * (i + 0.5f)
        return packedCenter - finalCenter
    }

    private fun gooTo(goo: View, vararg heights: Int, duration: Long) {
        val lp = goo.layoutParams
        android.animation.ValueAnimator.ofInt(*heights).apply {
            this.duration = duration
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener {
                lp.height = it.animatedValue as Int
                goo.layoutParams = lp
            }
            start()
        }
    }

    private fun animateOpen(menu: android.widget.LinearLayout, goo: View, bubble: View) {
        val n = menu.childCount
        if (n == 0) return
        // 1) the bubble stretches into a capsule, then 2) shrinks back as the buttons split off
        goo.visibility = View.VISIBLE
        goo.alpha = 1f
        gooTo(goo, bubble.height, capsuleHeight(bubble, n), bubble.height, duration = 560)
        goo.animate().alpha(0f).setStartDelay(300).setDuration(260).start()

        for (i in 0 until n) {
            val ch = menu.getChildAt(i)
            ch.animate().cancel()
            ch.translationY = packedOffset(menu, bubble, i)
            ch.scaleX = 0.45f
            ch.scaleY = 0.45f
            ch.alpha = 0f
            ch.animate()
                .translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                .setStartDelay(150L + i * 45L)
                .setDuration(460)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.6f))
                .start()
        }
        bubble.animate().scaleX(1.08f).scaleY(0.94f).setDuration(110).withEndAction {
            bubble.animate().scaleX(1f).scaleY(1f).setDuration(380)
                .setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
        }.start()
    }

    private fun animateClose(menu: android.widget.LinearLayout, goo: View, bubble: View) {
        val n = menu.childCount
        if (menu.visibility != View.VISIBLE || n == 0) {
            menu.visibility = View.GONE; goo.visibility = View.INVISIBLE; return
        }
        // buttons fly back into the capsule (bottom ones first), capsule shrinks into the bubble
        for (i in 0 until n) {
            val ch = menu.getChildAt(i)
            ch.animate().cancel()
            ch.animate()
                .translationY(packedOffset(menu, bubble, i)).scaleX(0.45f).scaleY(0.45f).alpha(0f)
                .setStartDelay((n - 1 - i) * 30L)
                .setDuration(240)
                .setInterpolator(android.view.animation.AnticipateInterpolator(1.2f))
                .start()
        }
        goo.visibility = View.VISIBLE
        goo.alpha = 0f
        goo.animate().alpha(1f).setStartDelay(90).setDuration(150).start()
        gooTo(goo, capsuleHeight(bubble, n), bubble.height, duration = 420)
        handler.postDelayed({
            val r = root ?: return@postDelayed
            if (menuOpen) return@postDelayed
            val m = r.findViewById<android.widget.LinearLayout>(R.id.menu)
            m.visibility = View.GONE
            r.findViewById<View>(R.id.goo).visibility = View.INVISIBLE
            for (i in 0 until m.childCount) m.getChildAt(i).apply {
                translationY = 0f; scaleX = 1f; scaleY = 1f; alpha = 1f
            }
            // window shrinks back to the bubble: keep it on the same edge
            r.post { keepBubbleInPlace(r, menuRight) }
            startIdle()
        }, 440)
    }

    private fun keepOnScreen() {
        val r = root ?: return
        val h = resources.displayMetrics.heightPixels
        if (params.y + r.height > h - 80) {
            params.y = maxOf(0, h - r.height - 80)
            wm.updateViewLayout(r, params)
        }
    }

    private fun snapToEdge() {
        val r = root ?: return
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        params.x = if (params.x + r.width / 2 < w / 2) 0 else w - r.width
        params.y = params.y.coerceIn(0, maxOf(0, h - r.height - 80))
        wm.updateViewLayout(r, params)
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putInt("x", params.x).putInt("y", params.y).apply()
    }

    /** Long-press: SOS (if turned on in Settings), otherwise open the memo list. */
    private fun onLongPress() {
        setMenu(false)
        val sos = Prefs.sosEnabled(this) && Prefs.sosNumber(this).isNotBlank()
        launch(if (sos) SosActivity::class.java else MainActivity::class.java)
    }

    private inner class DragListener : View.OnTouchListener {
        private var startX = 0
        private var startY = 0
        private var touchX = 0f
        private var touchY = 0f
        private var moved = false
        private var longFired = false

        private val longPress = Runnable {
            if (!moved) {
                longFired = true
                onLongPress()
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val r = root ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = e.rawX
                    touchY = e.rawY
                    moved = false
                    longFired = false
                    handler.postDelayed(longPress, 700)
                    stopIdle()
                    v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(90).start()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - touchX
                    val dy = e.rawY - touchY
                    if (!moved && abs(dx) + abs(dy) > 20) {
                        moved = true
                        handler.removeCallbacks(longPress)
                        if (menuOpen) setMenu(false)
                    }
                    if (moved) {
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        wm.updateViewLayout(r, params)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPress)
                    v.animate().scaleX(1f).scaleY(1f).setDuration(320)
                        .setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
                    handler.postDelayed(restartIdle, 700)
                    if (moved) {
                        snapToEdge()
                    } else if (!longFired && e.actionMasked == MotionEvent.ACTION_UP) {
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                        if (recording && QuickVoiceActivity.stopAndSave()) return true
                        setMenu(!menuOpen)
                    }
                }
            }
            return true
        }
    }
}
