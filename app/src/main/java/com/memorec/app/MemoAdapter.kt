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

        h.title.text = ShareUtil.title(m)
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
        h.time.text = (if (m.dueAt > 0) "⏰ " else "") +
            if (DateUtils.isToday(t)) timeFmt.format(Date(t)) else dayFmt.format(Date(t)) + " · " + timeFmt.format(Date(t))

        val meta = mutableListOf<String>()
        meta += rest
        if (m.type == MemoType.TRIP) meta += "⏱ " + ShareUtil.formatDuration(m.durationMs)
        if (m.hasLocation) meta += "📍 location saved"
        // reminder time is already shown top-right when the memo has moved to that day
        if (m.remindAt > System.currentTimeMillis() && m.remindAt != m.dueAt) meta += "⏰ " + Reminders.format(m.remindAt)
        if (m.dueAt > System.currentTimeMillis()) meta += "⏳ " + countdown(m.dueAt)
        if (m.dueAt > 0 && !DateUtils.isToday(m.createdAt) && DateUtils.isToday(m.dueAt))
            meta += "📝 written " + dayFmt.format(Date(m.createdAt))
        h.meta.text = meta.joinToString("\n")
        h.meta.visibility = if (meta.isEmpty()) View.GONE else View.VISIBLE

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
        h.play.text = if (playing) "Stop" else "Play"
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

    private var player: android.media.MediaPlayer? = null
    private val db = MemoDb(a)

    override fun onPlay(m: Memo) {
        if (adapter.playingId == m.id) {
            stop(); return
        }
        stop()
        val path = m.path ?: return
        try {
            player = android.media.MediaPlayer().apply {
                setDataSource(path)
                setOnCompletionListener { stop() }
                prepare()
                start()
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
                    val updated = m.copy(remindAt = t, dueAt = t)
                    db.update(updated)
                    if (t > 0) {
                        Reminders.schedule(a, updated)
                        android.widget.Toast.makeText(a, "Reminder set for " + Reminders.format(t), android.widget.Toast.LENGTH_SHORT).show()
                    }
                    onChanged()
                }
                6 -> LocationHelper.openMaps(a, m.lat!!, m.lng!!)
                7 -> LocationHelper.openWaze(a, m.lat!!, m.lng!!)
                8 -> confirmDelete(m)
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

    private fun confirmDelete(m: Memo) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
            .setTitle("Delete memo?")
            .setMessage("This can't be undone.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                if (adapter.playingId == m.id) stop()
                Reminders.cancel(a, m)
                adapter.forget(m.path)
                db.delete(m)
                onChanged()
            }
            .show()
    }

    override fun onOpenMedia(m: Memo) {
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
