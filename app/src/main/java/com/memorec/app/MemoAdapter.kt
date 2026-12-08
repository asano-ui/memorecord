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
        fun onDelete(m: Memo)
        fun onOpenPhoto(m: Memo)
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
        val time: TextView = v.findViewById(R.id.time)
        val duration: TextView = v.findViewById(R.id.duration)
        val photo: ImageView = v.findViewById(R.id.photo)
        val text: TextView = v.findViewById(R.id.text)
        val play: MaterialButton = v.findViewById(R.id.btnPlay)
        val send: MaterialButton = v.findViewById(R.id.btnSend)
        val delete: MaterialButton = v.findViewById(R.id.btnDelete)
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
            else -> R.color.type_text
        }
        h.badge.text = m.type
        h.badge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, colorRes))
        h.time.text = fmt.format(Date(m.createdAt))

        val isVoice = m.type == MemoType.VOICE
        h.duration.visibility = if (isVoice) View.VISIBLE else View.GONE
        h.duration.text = ShareUtil.formatDuration(m.durationMs)

        h.text.text = m.text
        h.text.visibility = if (m.text.isBlank()) View.GONE else View.VISIBLE

        val path = m.path
        if (m.type == MemoType.PHOTO && path != null) {
            h.photo.visibility = View.VISIBLE
            val bmp = thumbs[path] ?: ImageUtil.loadThumb(path, 500)?.also { thumbs[path] = it }
            h.photo.setImageBitmap(bmp)
            h.photo.setOnClickListener { listener.onOpenPhoto(m) }
        } else {
            h.photo.visibility = View.GONE
            h.photo.setImageDrawable(null)
            h.photo.setOnClickListener(null)
        }

        h.play.visibility = if (isVoice) View.VISIBLE else View.GONE
        val playing = m.id == playingId
        h.play.text = if (playing) "Stop" else "Play"
        h.play.setIconResource(if (playing) R.drawable.ic_stop else R.drawable.ic_play)

        h.play.setOnClickListener { listener.onPlay(m) }
        h.send.setOnClickListener { listener.onSend(m) }
        h.delete.setOnClickListener { listener.onDelete(m) }
    }
}
