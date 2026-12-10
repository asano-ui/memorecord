package com.memorec.app

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object ShareUtil {

    fun uriFor(ctx: Context, path: String): Uri = AppFiles.uri(ctx, File(path))

    fun mime(m: Memo) = when (m.type) {
        MemoType.VOICE -> "audio/*"
        MemoType.PHOTO -> "image/jpeg"
        MemoType.VIDEO -> "video/mp4"
        MemoType.PROOF -> "application/pdf"
        else -> "text/plain"
    }

    /** Text that goes with a memo: category, amount, note and map link. */
    fun caption(ctx: Context, m: Memo): String {
        val parts = mutableListOf<String>()
        val head = listOf(Categories.label(ctx, m.tag), m.amount?.let { signed(m) } ?: "")
            .filter { it.isNotBlank() }.joinToString(" · ")
        if (head.isNotBlank()) parts += head
        if (m.type == MemoType.TRIP) parts += String.format(Locale.US, "🛣️ %.1f km · %s", m.distanceKm, formatDuration(m.durationMs))
        if (m.text.isNotBlank() && m.type != MemoType.TRIP) parts += m.text
        if (m.type == MemoType.CHECK) parts += Checklist.items(m).joinToString("\n") { (if (it.done) "☑ " else "☐ ") + it.text }
        val lat = m.lat
        val lng = m.lng
        if (lat != null && lng != null) parts += "📍 " + LocationHelper.mapsUrl(lat, lng)
        return parts.joinToString("\n")
    }

    private fun buildIntent(ctx: Context, m: Memo): Intent {
        val i = Intent(Intent.ACTION_SEND)
        val path = m.path
        val text = caption(ctx, m)
        if (path == null || !File(path).exists()) {
            i.type = "text/plain"
            i.putExtra(Intent.EXTRA_TEXT, text)
        } else {
            val uri = uriFor(ctx, path)
            i.type = mime(m)
            i.putExtra(Intent.EXTRA_STREAM, uri)
            i.clipData = ClipData.newRawUri("memo", uri)
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (text.isNotBlank()) i.putExtra(Intent.EXTRA_TEXT, text)
        }
        return i
    }

    /** Opens the Android share sheet (WhatsApp, Telegram, email…). */
    fun send(ctx: Context, m: Memo) {
        val chooser = Intent.createChooser(buildIntent(ctx, m), "Send memo")
        if (ctx !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(chooser)
    }

    fun sendText(ctx: Context, text: String, title: String = "Send") {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        val chooser = Intent.createChooser(i, title)
        if (ctx !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(chooser)
    }

    fun shareFile(ctx: Context, f: File, mime: String, title: String) {
        val uri = AppFiles.uri(ctx, f)
        val i = Intent(Intent.ACTION_SEND).setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri("file", uri)
        val chooser = Intent.createChooser(i, title)
        if (ctx !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(chooser)
    }

    fun whatsappPackage(ctx: Context): String? =
        listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull {
            try {
                ctx.packageManager.getPackageInfo(it, 0); true
            } catch (e: Exception) {
                false
            }
        }

    /** Malaysian numbers: 012-345 6789 -> 60123456789 */
    fun normalizeNumber(raw: String): String {
        var d = raw.filter { it.isDigit() }
        if (d.startsWith("0")) d = "6$d"
        return d
    }

    /** One-tap send to the favourite WhatsApp contact. */
    fun sendToFavourite(ctx: Context, m: Memo) {
        val num = normalizeNumber(Prefs.favNumber(ctx))
        if (num.isEmpty()) {
            Toast.makeText(ctx, "Set a favourite number in Settings first", Toast.LENGTH_LONG).show()
            ctx.startActivity(Intent(ctx, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val pkg = whatsappPackage(ctx)
        try {
            val path = m.path
            if (path == null || !File(path).exists()) {
                sendTextToWhatsApp(ctx, num, caption(ctx, m), pkg)
            } else {
                if (pkg == null) {
                    send(ctx, m); return
                }
                val i = buildIntent(ctx, m).setPackage(pkg).putExtra("jid", "$num@s.whatsapp.net")
                if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
            }
        } catch (e: Exception) {
            send(ctx, m)
        }
    }

    fun sendTextToWhatsApp(ctx: Context, num: String, text: String, pkg: String? = whatsappPackage(ctx)) {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$num?text=" + Uri.encode(text)))
        if (pkg != null) i.setPackage(pkg)
        if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    fun formatDuration(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
        else String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }

    fun money(v: Double) = String.format(Locale.US, "RM %,.2f", v)

    /** +RM 45.00 / −RM 12.00 / RM 5.00 */
    fun signed(m: Memo): String {
        val a = m.amount ?: return ""
        return when {
            m.flow > 0 -> "+" + money(a)
            m.flow < 0 -> "−" + money(a)
            else -> money(a)
        }
    }

    fun net(v: Double) = if (v < 0) "−" + money(-v) else money(v)

    fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** One-line title of a memo for lists, speech and the calendar. */
    fun title(m: Memo): String {
        val first = m.text.lineSequence().firstOrNull()?.trim().orEmpty()
        return when {
            m.type == MemoType.TRIP -> String.format(Locale.US, "Trip · %.1f km", m.distanceKm)
            first.isNotEmpty() -> first
            m.type == MemoType.VOICE -> "Voice memo"
            m.type == MemoType.PHOTO -> "Photo memo"
            m.type == MemoType.VIDEO -> "Video memo"
            m.type == MemoType.PROOF -> "Proof of delivery"
            else -> "Memo"
        }
    }

    /** Plain-text report of today's memos. */
    fun todaySummary(ctx: Context): String {
        val memos = MemoDb(ctx).since(startOfToday()).sortedBy { it.createdAt }
        val day = SimpleDateFormat("EEE d MMM yyyy", Locale.ENGLISH).format(Date())
        val time = SimpleDateFormat("h:mm a", Locale.ENGLISH)
        val sb = StringBuilder()
        sb.append("MEMO REC · Daily summary\n").append(day).append(" · ")
            .append(memos.size).append(if (memos.size == 1) " memo" else " memos").append("\n")

        val income = memos.sumOf { it.income }
        val spent = memos.sumOf { it.expense }
        val jobs = memos.count { it.type == MemoType.JOB }
        val km = memos.filter { it.type == MemoType.TRIP }.sumOf { it.distanceKm }
        if (income > 0 || spent > 0) {
            sb.append("Income: ").append(money(income)).append(if (jobs > 0) " ($jobs jobs)" else "").append("\n")
            sb.append("Spent: ").append(money(spent)).append("\n")
            sb.append("Net profit: ").append(net(income - spent)).append("\n")
        }
        if (km > 0) sb.append(String.format(Locale.US, "Distance: %.1f km\n", km))
        sb.append("\n")
        if (memos.isEmpty()) sb.append("No memos today.")
        for (m in memos) {
            sb.append(time.format(Date(m.createdAt))).append("  ")
            val emoji = Categories.emoji(ctx, m.tag)
            if (emoji.isNotBlank()) sb.append(emoji).append(" ")
            sb.append(MemoType.label(m.type))
            if (m.type == MemoType.VOICE) sb.append(" ").append(formatDuration(m.durationMs))
            if (m.amount != null) sb.append(" · ").append(signed(m))
            sb.append(" — ").append(title(m))
            val lat = m.lat
            val lng = m.lng
            if (lat != null && lng != null) sb.append("\n   📍 ").append(LocationHelper.mapsUrl(lat, lng))
            sb.append("\n")
        }
        return sb.toString().trimEnd()
    }
}

/** FileProvider wrapper so every screen uses the same authority. */
object AppFiles {
    fun uri(ctx: Context, f: File): Uri =
        androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
}
