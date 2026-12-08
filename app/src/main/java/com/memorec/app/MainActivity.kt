package com.memorec.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class MainActivity : AppCompatActivity(), MemoAdapter.Listener {

    private lateinit var db: MemoDb
    private lateinit var adapter: MemoAdapter
    private lateinit var btnBubble: MaterialButton
    private lateinit var empty: TextView
    private lateinit var listTitle: TextView
    private var player: MediaPlayer? = null
    private var pendingBubbleStart = false

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        db = MemoDb(this)
        adapter = MemoAdapter(this)
        btnBubble = findViewById(R.id.btnBubble)
        empty = findViewById(R.id.empty)
        listTitle = findViewById(R.id.listTitle)

        findViewById<RecyclerView>(R.id.list).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
        }

        setupThemeToggle()

        btnBubble.setOnClickListener {
            if (BubbleService.isRunning) {
                stopService(Intent(this, BubbleService::class.java))
                btnBubble.postDelayed({ updateBubbleButton() }, 300)
            } else {
                startBubbleIfAllowed()
            }
        }
        findViewById<View>(R.id.btnVoice).setOnClickListener { open(QuickVoiceActivity::class.java) }
        findViewById<View>(R.id.btnText).setOnClickListener { open(QuickTextActivity::class.java) }
        findViewById<View>(R.id.btnCamera).setOnClickListener { open(QuickCameraActivity::class.java) }

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        if (pendingBubbleStart && Settings.canDrawOverlays(this)) {
            pendingBubbleStart = false
            startBubble()
        }
        updateBubbleButton()
    }

    override fun onStop() {
        super.onStop()
        stopPlayer()
    }

    private fun setupThemeToggle() {
        val group = findViewById<MaterialButtonToggleGroup>(R.id.themeGroup)
        group.check(
            when (ThemePrefs.get(this)) {
                AppCompatDelegate.MODE_NIGHT_YES -> R.id.btnDark
                AppCompatDelegate.MODE_NIGHT_NO -> R.id.btnDay
                else -> R.id.btnAuto
            }
        )
        group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val mode = when (id) {
                R.id.btnDark -> AppCompatDelegate.MODE_NIGHT_YES
                R.id.btnDay -> AppCompatDelegate.MODE_NIGHT_NO
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            if (mode != ThemePrefs.get(this)) {
                if (BubbleService.isRunning) {
                    // Redraw the floating button in the new theme
                    startService(
                        Intent(this, BubbleService::class.java).setAction(BubbleService.ACTION_REFRESH)
                    )
                }
                ThemePrefs.set(this, mode) // recreates this screen in the new theme
            }
        }
    }

    private fun startBubbleIfAllowed() {
        if (Settings.canDrawOverlays(this)) {
            startBubble()
        } else {
            pendingBubbleStart = true
            Toast.makeText(this, "Allow \"Display over other apps\" for Memo Rec", Toast.LENGTH_LONG).show()
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }
    }

    private fun startBubble() {
        ContextCompat.startForegroundService(this, Intent(this, BubbleService::class.java))
        btnBubble.postDelayed({ updateBubbleButton() }, 300)
    }

    private fun updateBubbleButton() {
        btnBubble.text = if (BubbleService.isRunning) "Stop floating button" else "Start floating button"
    }

    private fun open(cls: Class<*>) {
        startActivity(Intent(this, cls))
    }

    private fun refresh() {
        val items = db.all()
        adapter.items = items
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        listTitle.text = "RECENT MEMOS · ${items.size}"
    }

    // ---- MemoAdapter.Listener ----

    override fun onPlay(m: Memo) {
        if (adapter.playingId == m.id) {
            stopPlayer()
            return
        }
        stopPlayer()
        val path = m.path ?: return
        try {
            player = MediaPlayer().apply {
                setDataSource(path)
                setOnCompletionListener { stopPlayer() }
                prepare()
                start()
            }
            adapter.playingId = m.id
        } catch (e: Exception) {
            stopPlayer()
            Toast.makeText(this, "Can't play this memo", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopPlayer() {
        player?.release()
        player = null
        if (adapter.playingId != -1L) adapter.playingId = -1
    }

    override fun onSend(m: Memo) {
        ShareUtil.send(this, m)
    }

    override fun onDelete(m: Memo) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete memo?")
            .setMessage("This can't be undone.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                if (adapter.playingId == m.id) stopPlayer()
                db.delete(m)
                refresh()
            }
            .show()
    }

    override fun onOpenPhoto(m: Memo) {
        val path = m.path ?: return
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(ShareUtil.uriFor(this, path), "image/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(this, "No app to view photos", Toast.LENGTH_SHORT).show()
        }
    }
}
