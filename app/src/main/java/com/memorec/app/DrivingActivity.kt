package com.memorec.app

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.util.Locale

/** Driving mode: six huge buttons, screen stays on, today's net and trip at the top. */
class DrivingActivity : ThemedActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var tripLabel: TextView
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_driving)
        findViewById<View>(R.id.btnExit).setOnClickListener { finish() }

        val grid = findViewById<GridLayout>(R.id.driveGrid)
        tile(grid, "VOICE", R.drawable.ic_mic, ContextCompat.getColor(this, R.color.type_voice)) {
            startActivity(Intent(this, QuickVoiceActivity::class.java))
        }
        tile(grid, "JOB", R.drawable.ic_box, ContextCompat.getColor(this, R.color.type_job)) {
            startActivity(Intent(this, QuickJobActivity::class.java))
        }
        tile(grid, "PHOTO", R.drawable.ic_camera, ContextCompat.getColor(this, R.color.type_photo)) {
            startActivity(Intent(this, QuickCameraActivity::class.java))
        }
        tripLabel = tile(grid, "START TRIP", R.drawable.ic_route, ContextCompat.getColor(this, R.color.type_trip)) {
            if (TripService.running) TripService.stop(this) else TripService.start(this)
            handler.postDelayed({ refresh() }, 600)
        }
        tile(grid, "READ LAST", R.drawable.ic_volume, c(R.attr.mrAccent)) {
            val m = MemoDb(this).latest()
            if (m == null) Toast.makeText(this, "No memos yet", Toast.LENGTH_SHORT).show()
            else Tts.speak(this, Tts.spoken(this, m))
        }
        if (Prefs.sosEnabled(this) && Prefs.sosNumber(this).isNotBlank()) {
            tile(grid, "SOS", R.drawable.ic_sos, 0xFFFF3B5C.toInt()) {
                startActivity(Intent(this, SosActivity::class.java))
            }
        } else {
            tile(grid, "SUMMARY", R.drawable.ic_list, c(R.attr.mrAccent2)) {
                Tts.speak(this, spokenSummary())
                SummaryDialog.show(this)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    private fun spokenSummary(): String {
        val today = MemoDb(this).since(ShareUtil.startOfToday())
        val income = today.sumOf { it.income }
        val spent = today.sumOf { it.expense }
        val jobs = today.count { it.type == MemoType.JOB }
        return String.format(
            Locale.US, "Today: %d jobs. Income %.2f ringgit. Spent %.2f ringgit. Net %.2f ringgit.",
            jobs, income, spent, income - spent
        )
    }

    private fun refresh() {
        val today = MemoDb(this).since(ShareUtil.startOfToday())
        val net = today.sumOf { it.income - it.expense }
        val netView = findViewById<TextView>(R.id.driveNet)
        netView.text = "Net " + ShareUtil.net(net)
        netView.setTextColor(if (net < 0) c(R.attr.mrBad) else c(R.attr.mrText))
        findViewById<TextView>(R.id.driveTrip).text = TripService.status()
        tripLabel.text = if (TripService.running) String.format(Locale.US, "STOP TRIP\n%.1f km", TripService.km) else "START TRIP"
    }

    private fun tile(grid: GridLayout, label: String, icon: Int, color: Int, onClick: () -> Unit): TextView {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        box.setBackgroundResource(R.drawable.bg_card)
        box.backgroundTintList = null
        val iv = ImageView(this)
        iv.setImageResource(icon)
        iv.imageTintList = ColorStateList.valueOf(color)
        val tv = TextView(this)
        tv.text = label
        tv.gravity = Gravity.CENTER
        tv.textSize = 20f
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        tv.setTextColor(c(R.attr.mrText))
        box.addView(iv, LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56)))
        box.addView(tv)
        box.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            onClick()
        }
        val lp = GridLayout.LayoutParams(
            GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f)
        )
        lp.width = 0
        lp.height = 0
        val m = Ui.dp(this, 6)
        lp.setMargins(m, m, m, m)
        grid.addView(box, lp)
        return tv
    }
}
