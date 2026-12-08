package com.memorec.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class MainActivity : AppCompatActivity(), MemoAdapter.Listener {

    companion object {
        /** App lock: when the app was last seen unlocked. */
        private var unlockedAt = 0L
    }

    private lateinit var db: MemoDb
    private lateinit var adapter: MemoAdapter
    private lateinit var btnBubble: MaterialButton
    private lateinit var empty: TextView
    private lateinit var listTitle: TextView
    private lateinit var lockCover: View
    private var player: MediaPlayer? = null
    private var pendingBubbleStart = false
    private var prompting = false
    private var all: List<Memo> = emptyList()
    private var query = ""
    private var filterTag = ""
    private val chipTags = HashMap<Int, String>()

    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        db = MemoDb(this)
        adapter = MemoAdapter(this)
        btnBubble = findViewById(R.id.btnBubble)
        empty = findViewById(R.id.empty)
        listTitle = findViewById(R.id.listTitle)
        lockCover = findViewById(R.id.lockCover)

        findViewById<RecyclerView>(R.id.list).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
        }

        btnBubble.setOnClickListener {
            if (BubbleService.isRunning) {
                Prefs.setBool(this, "bubble_on", false)
                stopService(Intent(this, BubbleService::class.java))
                btnBubble.postDelayed({ updateBubbleButton() }, 300)
            } else startBubbleIfAllowed()
        }
        findViewById<View>(R.id.btnVoice).setOnClickListener { open(QuickVoiceActivity::class.java) }
        findViewById<View>(R.id.btnText).setOnClickListener { open(QuickTextActivity::class.java) }
        findViewById<View>(R.id.btnCamera).setOnClickListener { open(QuickCameraActivity::class.java) }
        findViewById<View>(R.id.btnVideo).setOnClickListener { open(QuickVideoActivity::class.java) }
        findViewById<View>(R.id.btnSettings).setOnClickListener { open(SettingsActivity::class.java) }
        findViewById<View>(R.id.btnStats).setOnClickListener { open(StatsActivity::class.java) }
        findViewById<View>(R.id.btnSummary).setOnClickListener { showSummary() }
        findViewById<View>(R.id.btnUnlock).setOnClickListener { askUnlock() }

        findViewById<EditText>(R.id.search).doAfterTextChanged {
            query = it?.toString()?.trim() ?: ""
            applyFilter()
        }
        setupFilterChips()
        askFirstPermissions()
    }

    override fun onResume() {
        super.onResume()
        refresh()
        if (pendingBubbleStart && Settings.canDrawOverlays(this)) {
            pendingBubbleStart = false
            startBubble()
        }
        updateBubbleButton()
        checkLock()
    }

    override fun onStop() {
        super.onStop()
        stopPlayer()
        if (lockCover.visibility != View.VISIBLE) unlockedAt = SystemClock.elapsedRealtime()
    }

    private fun askFirstPermissions() {
        val want = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) want += Manifest.permission.POST_NOTIFICATIONS
        if (Prefs.location(this)) {
            want += Manifest.permission.ACCESS_FINE_LOCATION
            want += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        val missing = want.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
    }

    // ---- App lock (Phase 5) ----

    private fun checkLock() {
        if (!Prefs.appLock(this)) {
            lockCover.visibility = View.GONE
            return
        }
        val fresh = unlockedAt != 0L && SystemClock.elapsedRealtime() - unlockedAt < 30_000
        if (fresh && lockCover.visibility != View.VISIBLE) return
        lockCover.visibility = View.VISIBLE
        askUnlock()
    }

    private fun askUnlock() {
        if (prompting) return
        val auth = BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(auth) != BiometricManager.BIOMETRIC_SUCCESS) {
            // nothing set up on the phone: don't lock the user out
            lockCover.visibility = View.GONE
            return
        }
        prompting = true
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    prompting = false
                    lockCover.visibility = View.GONE
                    unlockedAt = SystemClock.elapsedRealtime()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    prompting = false
                }
            })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock Memo Rec")
                .setSubtitle("Use your fingerprint or screen lock")
                .setAllowedAuthenticators(auth)
                .build()
        )
    }

    // ---- floating button ----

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
        Prefs.setBool(this, "bubble_on", true)
        ContextCompat.startForegroundService(
            this, Intent(this, BubbleService::class.java).putExtra(BubbleService.EXTRA_FROM_UI, true)
        )
        btnBubble.postDelayed({ updateBubbleButton() }, 300)
    }

    private fun updateBubbleButton() {
        btnBubble.text = if (BubbleService.isRunning) "Stop floating button" else "Start floating button"
    }

    private fun open(cls: Class<*>) {
        startActivity(Intent(this, cls))
    }

    // ---- list, search and tag filter ----

    private fun setupFilterChips() {
        val group = findViewById<ChipGroup>(R.id.filterGroup)
        val names = listOf("") + Tags.ALL
        for (t in names) {
            val chip = LayoutInflater.from(this).inflate(R.layout.item_chip, group, false) as Chip
            chip.id = View.generateViewId()
            chip.text = if (t.isBlank()) "All" else Tags.label(t)
            chipTags[chip.id] = t
            group.addView(chip)
            if (t.isBlank()) chip.isChecked = true
        }
        group.setOnCheckedStateChangeListener { _, ids ->
            filterTag = ids.firstOrNull()?.let { chipTags[it] } ?: ""
            applyFilter()
        }
    }

    private fun refresh() {
        all = db.all()
        applyFilter()
    }

    private fun applyFilter() {
        val q = query.lowercase()
        val items = all.filter { m ->
            (filterTag.isBlank() || m.tag == filterTag) &&
                (q.isEmpty() || m.text.lowercase().contains(q) || m.tag.lowercase().contains(q) ||
                    m.type.lowercase().contains(q))
        }
        adapter.items = items
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        empty.text = if (all.isEmpty()) "// no memos yet\nTap the floating button to capture one"
        else "// nothing matches"
        listTitle.text = if (items.size == all.size) "RECENT MEMOS · ${all.size}"
        else "SHOWING ${items.size} OF ${all.size}"
    }

    private fun showSummary() {
        val text = ShareUtil.todaySummary(this)
        val b = MaterialAlertDialogBuilder(this)
            .setTitle("Today's summary")
            .setMessage(text)
            .setNegativeButton("Close", null)
            .setPositiveButton("Send") { _, _ -> ShareUtil.sendText(this, text, "Send summary") }
        if (Prefs.favNumber(this).isNotBlank()) {
            b.setNeutralButton("Send to ★") { _, _ ->
                try {
                    ShareUtil.sendTextToWhatsApp(this, ShareUtil.normalizeNumber(Prefs.favNumber(this)), text)
                } catch (e: Exception) {
                    ShareUtil.sendText(this, text, "Send summary")
                }
            }
        }
        b.show()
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
        if (::adapter.isInitialized && adapter.playingId != -1L) adapter.playingId = -1
    }

    override fun onSend(m: Memo) = ShareUtil.send(this, m)

    override fun onMore(m: Memo, anchor: View) {
        val pm = PopupMenu(this, anchor)
        val fav = Prefs.favNumber(this).isNotBlank()
        if (fav) pm.menu.add(0, 1, 0, "★ Send to favourite")
        pm.menu.add(0, 2, 1, if (m.remindAt > System.currentTimeMillis()) "⏰ Change reminder" else "⏰ Remind me")
        if (m.hasLocation) {
            pm.menu.add(0, 3, 2, "📍 Open in Maps")
            pm.menu.add(0, 4, 3, "🚗 Navigate with Waze")
        }
        pm.menu.add(0, 5, 4, "🗑 Delete")
        pm.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> ShareUtil.sendToFavourite(this, m)
                2 -> Reminders.pick(this, m.remindAt > System.currentTimeMillis()) { t ->
                    Reminders.cancel(this, m)
                    val updated = m.copy(remindAt = t)
                    db.update(updated)
                    if (t > 0) {
                        Reminders.schedule(this, updated)
                        Toast.makeText(this, "Reminder set for " + Reminders.format(t), Toast.LENGTH_SHORT).show()
                    }
                    refresh()
                }
                3 -> LocationHelper.openMaps(this, m.lat!!, m.lng!!)
                4 -> LocationHelper.openWaze(this, m.lat!!, m.lng!!)
                5 -> confirmDelete(m)
            }
            true
        }
        pm.show()
    }

    private fun confirmDelete(m: Memo) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete memo?")
            .setMessage("This can't be undone.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                if (adapter.playingId == m.id) stopPlayer()
                Reminders.cancel(this, m)
                adapter.forget(m.path)
                db.delete(m)
                refresh()
            }
            .show()
    }

    override fun onOpenMedia(m: Memo) {
        val path = m.path ?: return
        val mime = if (m.type == MemoType.VIDEO) "video/*" else "image/*"
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(ShareUtil.uriFor(this, path), mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(this, "No app to open this", Toast.LENGTH_SHORT).show()
        }
    }
}
