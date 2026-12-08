package com.memorec.app

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

object ShareUtil {

    fun uriFor(ctx: Context, path: String): Uri =
        FileProvider.getUriForFile(ctx, ctx.packageName + ".files", File(path))

    /** Opens the Android share sheet (WhatsApp, Telegram, email…) for a memo. */
    fun send(ctx: Context, m: Memo) {
        val i = Intent(Intent.ACTION_SEND)
        val path = m.path
        if (m.type == MemoType.TEXT || path == null) {
            i.type = "text/plain"
            i.putExtra(Intent.EXTRA_TEXT, m.text)
        } else {
            val uri = uriFor(ctx, path)
            i.type = if (m.type == MemoType.VOICE) "audio/*" else "image/jpeg"
            i.putExtra(Intent.EXTRA_STREAM, uri)
            i.clipData = ClipData.newRawUri("memo", uri)
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (m.text.isNotBlank()) i.putExtra(Intent.EXTRA_TEXT, m.text)
        }
        val chooser = Intent.createChooser(i, "Send memo")
        if (ctx !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(chooser)
    }

    fun formatDuration(ms: Long): String {
        val s = ms / 1000
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }
}
