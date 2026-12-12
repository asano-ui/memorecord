package com.memorec.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MemoAdapter(private val listener: Listener) : RecyclerView.Adapter<MemoAdapter.VH>() {

    interface Listener {
        fun onPlay(m: Memo)
        fun onSend(m: Memo)
        fun onMore(m: Memo, anchor: View)
        fun onOpenMedia(m: Memo)
        fun onToggleDone(m: Memo, done: Boolean) {}
    }

    var items: List<Memo> = emptyList()
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    var playingId: Long = -1
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    private val timeFmt = SimpleDateFormat("h:mm a", Locale.ENGLISH)
    private val dayFmt = SimpleDateFormat("d MMM", Locale.ENGLISH)
    private val thumbs = HashMap<String, Bitmap>()

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val stripe: View = v.findViewById(R.id.stripe)
        val check: android.widget.CheckBox = v.findViewById(R.id.taskCheck)
        val badge: TextView = v.findViewById(R.id.badge)
        val tag: TextView = v.findViewById(R.id.tag)
        val pin: View = v.findViewById(R.id.pin)
        val title: TextView = v.findViewById(R.id.title)
        val amount: TextView = v.findViewById(R.id.amount)
        val bigValue: TextView = v.findViewById(R.id.bigValue)
        val time: TextView = v.findViewById(R.id.time)
        val mediaBox: View = v.findViewById(R.id.mediaBox)
        val photo: ImageView = v.findViewById(R.id.photo)
        val videoIcon: View = v.findViewById(R.id.videoIcon)
        val meta: TextView = v.findViewById(R.id.meta)
        val play: MaterialButton = v.findViewById(R.id.btnPlay)
        val send: MaterialButton = v.findViewById(R.id.btnSend)
        val more: MaterialButton = v.findViewById(R.id.btnMore)
        /** "You" / partner's name chip, in each person's colour (only when sharing). */
        val who: TextView = TextView(v.context).also { w ->
            w.textSize = 12f
            w.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
            val d = v.resources.displayMetrics.density
            w.setPadding((8 * d).toInt(), (2 * d).toInt(), (8 * d).toInt(), (2 * d).toInt())
            (tag.parent as? android.widget.LinearLayout)?.let { row ->
                row.addView(w, row.indexOfChild(tag) + 1, android.widget.LinearLayout.LayoutParams(-2, -2).apply { marginStart = (8 * d).toInt() })
            }
            w.visibility = View.GONE
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_memo, parent, false)
        v.clipToOutline = true
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val m = items[position]
        val ctx = h.itemView.context
        val typeColor = ContextCompat.getColor(ctx, MemoType.color(m.type))
        val cat = Categories.find(ctx, m.tag)

        h.stripe.setBackgroundColor(cat?.color ?: typeColor)
        h.badge.text = MemoType.label(m.type)
        Ui.pill(h.badge, typeColor)
        h.tag.text = cat?.label ?: m.tag
        // don't repeat "Job · 📦 Job"
        val sameAsType = m.tag.equals(MemoType.label(m.type), ignoreCase = true)
        h.tag.visibility = if (m.tag.isBlank() || sameAsType) View.GONE else View.VISIBLE
        h.pin.visibility = if (m.pinned) View.VISIBLE else View.GONE

        h.title.text = (if (m.priority > 0) "🔥 " else "") + ShareUtil.title(m)
        // tasks: tick box, strike-through when done, red when overdue
        h.check.setOnCheckedChangeListener(null)
        h.check.visibility = if (m.isTask) View.VISIBLE else View.GONE
        h.check.isChecked = m.done
        h.check.setOnCheckedChangeListener { b, on -> Ui.haptic(b); listener.onToggleDone(m, on) }
        h.title.paintFlags = if (m.done) h.title.paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
            else h.title.paintFlags and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG.inv()
        h.itemView.alpha = if (m.done) 0.6f else 1f
        if (m.overdue || m.priority > 0) h.stripe.setBackgroundColor(ctx.themeColor(R.attr.mrBad))
        val rest = m.text.lines().drop(1).filter { it.isNotBlank() }

        // amount: green income / red expense
        if (m.amount != null) {
            h.amount.visibility = View.VISIBLE
            h.amount.text = ShareUtil.signed(m)
            h.amount.setTextColor(
                ctx.themeColor(
                    when {
                        m.flow > 0 -> R.attr.mrGood
                        m.flow < 0 -> R.attr.mrBad
                        else -> R.attr.mrText
                    }
                )
            )
        } else h.amount.visibility = View.GONE

        // big number on the right (duration / km)
        h.bigValue.text = when (m.type) {
            MemoType.VOICE, MemoType.VIDEO -> if (m.durationMs > 0) ShareUtil.formatDuration(m.durationMs) else ""
            MemoType.TRIP -> String.format(Locale.US, "%.1f", m.distanceKm)
            else -> ""
        }
        h.bigValue.visibility = if (h.bigValue.text.isEmpty()) View.GONE else View.VISIBLE
        val t = m.shownAt
        h.time.text = (if (m.overdue) "⚠️ overdue · " else if (m.done) "✓ " else if (m.dueAt > 0) "⏰ " else "") +
            if (DateUtils.isToday(t)) timeFmt.format(Date(t)) else dayFmt.format(Date(t)) + " · " + timeFmt.format(Date(t))
        h.time.setTextColor(ctx.themeColor(if (m.overdue) R.attr.mrBad else R.attr.mrText2))

        val meta = mutableListOf<String>()
        meta += rest
        if (m.type == MemoType.TRIP) meta += "⏱ " + ShareUtil.formatDuration(m.durationMs)
        if (m.hasLocation) meta += "📍 location saved"
        // reminder time is already shown top-right when the memo has moved to that day
        if (m.remindAt > System.currentTimeMillis() && m.remindAt != m.dueAt) meta += "⏰ " + Reminders.format(m.remindAt)
        if (m.dueAt > System.currentTimeMillis() && !m.done) meta += "⏳ " + countdown(m.dueAt)
        if (m.dueAt > 0 && !DateUtils.isToday(m.createdAt) && DateUtils.isToday(m.dueAt))
            meta += "📝 written " + dayFmt.format(Date(m.createdAt))
        if (m.repeat.isNotBlank()) meta += "🔁 " + Recurring.label(m.repeat)
        if (m.project.isNotBlank()) meta += "📁 " + m.project
        if (m.wallet.isNotBlank()) meta += "👛 " + m.wallet
        if (m.geo.isNotBlank()) meta += "📍 remind at " + GeoReminders.name(m).ifBlank { "a place" }
        if (m.type == MemoType.CHECK) meta.add(0, Checklist.summary(m))
        if (m.onlyMe) meta += "🔒 Only me"
        if (m.assignee.isNotBlank()) meta += "👉 for " + Partner.name(ctx, m.assignee)
        if (Partner.hasPartner(ctx)) {
            val mine = Partner.mine(ctx, m)
            val col = if (mine) 0xFFF5B83D.toInt() else 0xFFEC6FAE.toInt()
            val n = if (mine) "You" else Partner.name(ctx, m.owner).replaceFirstChar { it.uppercase() }
            h.who.text = "● $n"
            h.who.setTextColor(col)
            h.who.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 40f; setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(col, 38))
                setStroke(2, androidx.core.graphics.ColorUtils.setAlphaComponent(col, 120))
            }
            h.who.visibility = View.VISIBLE
        } else h.who.visibility = View.GONE
        h.meta.text = meta.joinToString("\n")
        h.meta.visibility = if (meta.isEmpty()) View.GONE else View.VISIBLE
        if (m.type == MemoType.CHECK) {
            h.meta.setOnClickListener { listener.onOpenMedia(m) }
            h.title.setOnClickListener { listener.onOpenMedia(m) }
        } else {
            h.meta.setOnClickListener(null); h.meta.isClickable = false
            h.title.setOnClickListener(null); h.title.isClickable = false
        }

        val path = m.path
        val visual = m.type == MemoType.PHOTO || m.type == MemoType.VIDEO || m.type == MemoType.PROOF
        if (visual && path != null) {
            h.mediaBox.visibility = View.VISIBLE
            h.videoIcon.visibility = if (m.type == MemoType.VIDEO) View.VISIBLE else View.GONE
            val bmp = thumbs[path] ?: when (m.type) {
                MemoType.VIDEO -> ImageUtil.videoThumb(path)
                MemoType.PROOF -> ProofPdf.thumb(path, 500)
                else -> ImageUtil.loadThumb(path, 500)
            }?.also { thumbs[path] = it }
            h.photo.scaleType = if (m.type == MemoType.PROOF) ImageView.ScaleType.FIT_START else ImageView.ScaleType.CENTER_CROP
            h.photo.setImageBitmap(bmp)
            h.mediaBox.setOnClickListener { listener.onOpenMedia(m) }
        } else {
            h.mediaBox.visibility = View.GONE
            h.photo.setImageDrawable(null)
            h.mediaBox.setOnClickListener(null)
        }

        h.play.visibility = if (m.type == MemoType.VOICE) View.VISIBLE else View.GONE
        val playing = m.id == playingId
        val speed = Prefs.playSpeed(ctx)
        h.play.text = if (playing) "Stop" else if (speed != 1f) "Play ${speedLabel(speed)}" else "Play"
        h.play.setIconResource(if (playing) R.drawable.ic_stop else R.drawable.ic_play)

        h.play.setOnClickListener { Ui.haptic(it); listener.onPlay(m) }
        h.send.setOnClickListener { Ui.haptic(it); listener.onSend(m) }
        h.more.setOnClickListener { listener.onMore(m, it) }
    }

    /** "today", "tomorrow", "in 5 days", "in 3 weeks" */
    private fun countdown(t: Long): String {
        val today = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val days = ((t - today) / 86_400_000L).toInt()
        return when {
            days <= 0 -> "today"
            days == 1 -> "tomorrow"
            days < 14 -> "in $days days"
            days < 60 -> "in ${days / 7} weeks"
            else -> "in ${days / 30} months"
        }
    }

    private fun speedLabel(s: Float) = (if (s % 1f == 0f) s.toInt().toString() else s.toString()) + "×"

    fun forget(path: String?) {
        if (path != null) thumbs.remove(path)
    }
}

/** Play / send / pin / remind / read aloud / delete — shared by Home and Calendar. */
class MemoActions(
    private val a: ThemedActivity,
    private val adapter: MemoAdapter,
    private val onChanged: () -> Unit
) : MemoAdapter.Listener {

    private var player: androidx.media3.exoplayer.ExoPlayer? = null
    private val db = MemoDb(a)

    override fun onPlay(m: Memo) {
        if (adapter.playingId == m.id) {
            stop(); return
        }
        stop()
        val path = m.path ?: return
        try {
            player = androidx.media3.exoplayer.ExoPlayer.Builder(a).build().apply {
                setMediaItem(androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(java.io.File(path))))
                playbackParameters = androidx.media3.common.PlaybackParameters(Prefs.playSpeed(a))
                skipSilenceEnabled = Prefs.skipSilence(a)
                addListener(object : androidx.media3.common.Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == androidx.media3.common.Player.STATE_ENDED) stop()
                    }
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        stop()
                        android.widget.Toast.makeText(a, "Can't play this memo", android.widget.Toast.LENGTH_SHORT).show()
                    }
                })
                prepare()
                play()
            }
            adapter.playingId = m.id
        } catch (e: Exception) {
            stop()
            android.widget.Toast.makeText(a, "Can't play this memo", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun stop() {
        player?.release()
        player = null
        if (adapter.playingId != -1L) adapter.playingId = -1
    }

    override fun onSend(m: Memo) = ShareUtil.send(a, m)

    override fun onMore(m: Memo, anchor: View) {
        val pm = android.widget.PopupMenu(a, anchor)
        val menu = pm.menu
        if (Prefs.favNumber(a).isNotBlank()) menu.add(0, 1, 0, "★ Send to favourite")
        menu.add(0, 2, 1, "🔊 Read aloud")
        menu.add(0, 3, 2, if (m.pinned) "📌 Unpin" else "📌 Pin to top")
        menu.add(0, 4, 3, "🏷 Change category")
        menu.add(0, 5, 4, if (m.remindAt > System.currentTimeMillis()) "⏰ Change reminder" else "⏰ Remind me")
        if (m.hasLocation) {
            menu.add(0, 6, 5, "📍 Open in Maps")
            menu.add(0, 7, 6, "🚗 Navigate with Waze")
        }
        if (m.isTask) menu.add(0, 13, 0, if (m.done) "☐ Mark not done" else "☑ Mark done")
        else menu.add(0, 13, 0, "☑ Make it a task")
        menu.add(0, 14, 1, if (m.priority > 0) "🔥 Not urgent" else "🔥 Mark urgent")
        menu.add(0, 15, 5, if (m.project.isNotBlank()) "📁 Project: ${m.project}" else "📁 Add to project")
        if (m.text.length > 60) menu.add(0, 16, 1, "✨ Summarise (AI)")
        menu.add(0, 9, 5, if (m.geo.isNotBlank()) "📍 Change place reminder" else "📍 Remind me at a place")
        if (m.type == MemoType.VOICE) {
            menu.add(0, 10, 6, "⏩ Play speed: " + Prefs.playSpeed(a).let { if (it % 1f == 0f) it.toInt().toString() else it.toString() } + "×")
            menu.add(0, 11, 6, if (Prefs.skipSilence(a)) "🔇 Skip silence: ON" else "🔇 Skip silence: OFF")
        }
        if (m.type == MemoType.CHECK) menu.add(0, 12, 0, "☑ Open checklist")
        val money = m.amount != null || m.type == MemoType.TRANSFER
        if (Partner.hasPartner(a) && !money) {
            if (Partner.mine(a, m)) menu.add(0, 17, 6, if (m.onlyMe) "🔓 Share with partner" else "🔒 Only me (hide from partner)")
            if (!m.onlyMe) {
                val pn = Partner.partners(a)
                pn.forEach { (id, n) -> if (m.assignee != id) menu.add(0, 18, 6, "👉 Give to ${n.ifBlank { "partner" }}") }
                if (m.assignee != Partner.personId(a)) menu.add(0, 19, 6, "👉 Give to me")
                if (m.assignee.isNotBlank()) menu.add(0, 20, 6, "👉 Not given to anyone")
            }
        }
        menu.add(0, 8, 7, "🗑 Delete")
        pm.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> ShareUtil.sendToFavourite(a, m)
                2 -> Tts.speak(a, Tts.spoken(a, m))
                3 -> {
                    db.update(m.copy(pinned = !m.pinned)); onChanged()
                }
                4 -> changeCategory(m)
                5 -> Reminders.pick(a, m.remindAt > System.currentTimeMillis()) { t ->
                    Reminders.cancel(a, m)
                    val updated = m.copy(remindAt = t, dueAt = t, repeat = if (t > 0) m.repeat else "")
                    db.update(updated)
                    if (t > 0) {
                        Reminders.schedule(a, updated)
                        android.widget.Toast.makeText(a, "Reminder set for " + Reminders.format(t), android.widget.Toast.LENGTH_SHORT).show()
                        Reminders.askRepeat(a) { r -> db.update(updated.copy(repeat = r)); onChanged() }
                    }
                    onChanged()
                }
                6 -> LocationHelper.openMaps(a, m.lat!!, m.lng!!)
                7 -> LocationHelper.openWaze(a, m.lat!!, m.lng!!)
                8 -> confirmDelete(m)
                9 -> GeoReminders.pick(a, m) { onChanged() }
                10 -> {
                    val speeds = listOf(1f, 1.25f, 1.5f, 2f)
                    val next = speeds[(speeds.indexOf(Prefs.playSpeed(a)) + 1) % speeds.size]
                    a.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().putFloat("play_speed", next).apply()
                    player?.playbackParameters = androidx.media3.common.PlaybackParameters(next)
                    adapter.notifyDataSetChanged()
                }
                11 -> {
                    val on = !Prefs.skipSilence(a)
                    Prefs.setBool(a, "skip_silence", on)
                    player?.skipSilenceEnabled = on
                    android.widget.Toast.makeText(a, if (on) "Silent parts are skipped" else "Plays everything", android.widget.Toast.LENGTH_SHORT).show()
                }
                12 -> onOpenMedia(m)
                13 -> onToggleDone(m, if (m.isTask) !m.done else false).also {
                    if (!m.isTask) { db.update(m.copy(task = true)); Tasks.changed(a); onChanged() }
                }
                14 -> { db.update(m.copy(priority = if (m.priority > 0) 0 else 1)); Tasks.changed(a); onChanged() }
                15 -> Projects.pick(a, m) { onChanged() }
                16 -> summarise(m)
                17 -> { db.update(m.copy(onlyMe = !m.onlyMe, assignee = if (!m.onlyMe) "" else m.assignee)); Sync.now(a); onChanged()
                    android.widget.Toast.makeText(a, if (m.onlyMe) "Shared with your partner" else "Only you can see this now", android.widget.Toast.LENGTH_SHORT).show() }
                18 -> { val pid = Partner.partners(a).keys.firstOrNull() ?: ""
                    db.update(m.copy(assignee = pid, task = true)); Tasks.changed(a); Sync.now(a); onChanged()
                    android.widget.Toast.makeText(a, "Given to ${Partner.name(a, pid)} — they'll get a notification after sync", android.widget.Toast.LENGTH_SHORT).show() }
                19 -> { db.update(m.copy(assignee = Partner.personId(a), task = true)); Tasks.changed(a); Sync.now(a); onChanged() }
                20 -> { db.update(m.copy(assignee = "")); Sync.now(a); onChanged() }
            }
            true
        }
        pm.show()
    }

    private fun changeCategory(m: Memo) {
        val cats = Categories.all(a)
        val names = listOf("None") + cats.map { it.label }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
            .setTitle("Category")
            .setItems(names.toTypedArray()) { _, which ->
                val cat = if (which == 0) null else cats[which - 1]
                val flow = if (m.amount == null) 0 else Categories.flowFor(cat).takeIf { it != 0 } ?: m.flow
                db.update(m.copy(tag = cat?.name ?: "", flow = flow))
                onChanged()
            }
            .show()
    }

    override fun onToggleDone(m: Memo, done: Boolean) {
        if (!m.isTask) return
        Tasks.setDone(a, m, done)
        onChanged()
        if (done) com.google.android.material.snackbar.Snackbar.make(a.findViewById(android.R.id.content), "✓ Done", com.google.android.material.snackbar.Snackbar.LENGTH_SHORT)
            .setAction("Undo") { Tasks.setDone(a, m, false); onChanged() }.show()
    }

    /** Moves to Trash (kept 30 days) with Undo. */
    fun trash(m: Memo) = confirmDelete(m)

    private fun summarise(m: Memo) {
        if (!Ai.ready(a)) {
            android.widget.Toast.makeText(a, "Set up the free AI first", android.widget.Toast.LENGTH_SHORT).show()
            a.startActivity(android.content.Intent(a, AssistantActivity::class.java))
            return
        }
        val d = com.google.android.material.dialog.MaterialAlertDialogBuilder(a).setMessage("✨ Summarising…").setCancelable(false).show()
        Thread {
            val r = try { Result.success(Ai.summarise(a, m.text)) } catch (e: Exception) { Result.failure(e) }
            a.runOnUiThread {
                d.dismiss()
                r.onSuccess { s ->
                    com.google.android.material.dialog.MaterialAlertDialogBuilder(a).setTitle("✨ Summary").setMessage(s)
                        .setPositiveButton("Save as memo") { _, _ -> db.insert(Memo(type = MemoType.TEXT, text = "Summary: " + s, tag = m.tag, project = m.project)); onChanged() }
                        .setNegativeButton("Close", null).show()
                }.onFailure { e -> android.widget.Toast.makeText(a, e.message ?: "AI error", android.widget.Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    /** Moves to Trash (kept 30 days) with Undo. */
    private fun confirmDelete(m: Memo) {
        if (adapter.playingId == m.id) stop()
        Reminders.cancel(a, m)
        GeoReminders.remove(a, m)
        CalendarSync.remove(a, m)
        db.toTrash(m)
        Tasks.changed(a)
        onChanged()
        com.google.android.material.snackbar.Snackbar.make(a.findViewById(android.R.id.content), "Moved to Trash", com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
            .setAction("Undo") {
                db.restore(m)
                if (m.remindAt > System.currentTimeMillis()) Reminders.schedule(a, m)
                if (m.geo.isNotBlank()) GeoReminders.register(a, m)
                onChanged()
            }.show()
    }

    override fun onOpenMedia(m: Memo) {
        if (m.type == MemoType.CHECK) {
            a.startActivity(android.content.Intent(a, QuickChecklistActivity::class.java).putExtra("id", m.id))
            return
        }
        val path = m.path ?: return
        val mime = when (m.type) {
            MemoType.VIDEO -> "video/*"
            MemoType.PROOF -> "application/pdf"
            else -> "image/*"
        }
        val i = android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(ShareUtil.uriFor(a, path), mime)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            a.startActivity(i)
        } catch (e: Exception) {
            android.widget.Toast.makeText(a, "No app to open this", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}
