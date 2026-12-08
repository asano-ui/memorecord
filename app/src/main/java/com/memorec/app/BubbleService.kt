package com.memorec.app

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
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
import kotlin.math.abs

/** Keeps the floating memo button on top of every app. */
class BubbleService : Service() {

    companion object {
        @Volatile
        var isRunning = false
        const val ACTION_STOP = "com.memorec.app.STOP"
        const val ACTION_REFRESH = "com.memorec.app.REFRESH"
        private const val CHANNEL = "bubble"
        private const val NOTIF_ID = 7
        private const val PREFS = "bubble"
    }

    private lateinit var wm: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private var root: View? = null
    private var menuOpen = false
    private val handler = Handler(Looper.getMainLooper())
    private val autoCollapse = Runnable { setMenu(false) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startAsForeground()
        addBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopSelf()
            ACTION_REFRESH -> handler.postDelayed({
                removeBubble()
                addBubble()
            }, 250)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        removeBubble()
        isRunning = false
        super.onDestroy()
    }

    private fun startAsForeground() {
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
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Memo Rec is ready")
            .setContentText("Tap the floating button to capture a memo")
            .setContentIntent(open)
            .addAction(0, "Hide button", stop)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIF_ID, n, type)
    }

    private fun addBubble() {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        val view = LayoutInflater.from(ThemePrefs.themedContext(this))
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
        view.findViewById<View>(R.id.mVoice).setOnClickListener { launch(QuickVoiceActivity::class.java) }
        view.findViewById<View>(R.id.mText).setOnClickListener { launch(QuickTextActivity::class.java) }
        view.findViewById<View>(R.id.mCamera).setOnClickListener { launch(QuickCameraActivity::class.java) }

        try {
            wm.addView(view, params)
            root = view
        } catch (e: Exception) {
            stopSelf()
        }
    }

    private fun removeBubble() {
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

    private fun setMenu(open: Boolean) {
        val r = root ?: return
        menuOpen = open
        r.findViewById<View>(R.id.menu).visibility = if (open) View.VISIBLE else View.GONE
        r.findViewById<View>(R.id.bubble).apply {
            alpha = if (open) 1f else 0.85f
            animate().rotation(if (open) 45f else 0f).setDuration(150).start()
        }
        handler.removeCallbacks(autoCollapse)
        if (open) {
            handler.postDelayed(autoCollapse, 5000)
            r.post { keepOnScreen() }
        }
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
                setMenu(false)
                startActivity(
                    Intent(this@BubbleService, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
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
                    handler.postDelayed(longPress, 600)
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
                    if (moved) {
                        snapToEdge()
                    } else if (!longFired && e.actionMasked == MotionEvent.ACTION_UP) {
                        setMenu(!menuOpen)
                    }
                }
            }
            return true
        }
    }
}
