package com.memorec.app

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Bitmap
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

    private val fmt = SimpleDateFormat("EEE d MMM · h:mm a", Locale.ENGLISH)
    private val thumbs = HashMap<String, Bitmap>()

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val badge: TextView = v.findViewById(R.id.badge)
        val tag: TextView = v.findViewById(R.id.tag)
        val time: TextView = v.findViewById(R.id.time)
        val duration: TextView = v.findViewById(R.id.duration)
        val mediaBox: View = v.findViewById(R.id.mediaBox)
        val photo: ImageView = v.findViewById(R.id.photo)
        val videoIcon: View = v.findViewById(R.id.videoIcon)
        val text: TextView = v.findViewById(R.id.text)
        val meta: TextView = v.findViewById(R.id.meta)
        val play: MaterialButton = v.findViewById(R.id.btnPlay)
        val send: MaterialButton = v.findViewById(R.id.btnSend)
        val more: MaterialButton = v.findViewById(R.id.btnMore)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_memo, parent, false))

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val m = items[position]
        val ctx = h.itemView.context

        val colorRes = when (m.type) {
            MemoType.VOICE -> R.color.type_voice
            MemoType.PHOTO -> R.color.type_photo
            MemoType.VIDEO -> R.color.type_video
            else -> R.color.type_text
        }
        h.badge.text = m.type
        h.badge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, colorRes))
        h.tag.text = Tags.label(m.tag)
        h.tag.visibility = if (m.tag.isBlank()) View.GONE else View.VISIBLE
        h.time.text = fmt.format(Date(m.createdAt))

        val timed = m.type == MemoType.VOICE || m.type == MemoType.VIDEO
        h.duration.visibility = if (timed && m.durationMs > 0) View.VISIBLE else View.GONE
        h.duration.text = ShareUtil.formatDuration(m.durationMs)

        h.text.text = m.text
        h.text.visibility = if (m.text.isBlank()) View.GONE else View.VISIBLE

        val meta = mutableListOf<String>()
        m.amount?.let { meta += ShareUtil.money(it) }
        if (m.hasLocation) meta += "📍 location"
        if (m.remindAt > System.currentTimeMillis()) meta += "⏰ " + Reminders.format(m.remindAt)
        h.meta.text = meta.joinToString("   ")
        h.meta.visibility = if (meta.isEmpty()) View.GONE else View.VISIBLE

        val path = m.path
        val visual = (m.type == MemoType.PHOTO || m.type == MemoType.VIDEO) && path != null
        if (visual && path != null) {
            h.mediaBox.visibility = View.VISIBLE
            h.videoIcon.visibility = if (m.type == MemoType.VIDEO) View.VISIBLE else View.GONE
            val bmp = thumbs[path] ?: (if (m.type == MemoType.VIDEO) ImageUtil.videoThumb(path)
            else ImageUtil.loadThumb(path, 500))?.also { thumbs[path] = it }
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

        h.play.setOnClickListener { listener.onPlay(m) }
        h.send.setOnClickListener { listener.onSend(m) }
        h.more.setOnClickListener { listener.onMore(m, it) }
    }

    fun forget(path: String?) {
        if (path != null) thumbs.remove(path)
    }
}
