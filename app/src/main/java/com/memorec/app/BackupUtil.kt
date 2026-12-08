package com.memorec.app

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Backup = one zip with memos.json + all media files. Save it to Google Drive, restore it anywhere. */
object BackupUtil {

    fun export(ctx: Context): File {
        val dir = File(ctx.cacheDir, "backup").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val name = "MemoRec-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".zip"
        val out = File(dir, name)
        val memos = MemoDb(ctx).all()

        ZipOutputStream(FileOutputStream(out)).use { zip ->
            val arr = JSONArray()
            for (m in memos) {
                arr.put(JSONObject().apply {
                    put("type", m.type)
                    put("text", m.text)
                    put("file", m.path?.let { File(it).name } ?: JSONObject.NULL)
                    put("createdAt", m.createdAt)
                    put("durationMs", m.durationMs)
                    put("tag", m.tag)
                    put("lat", m.lat ?: JSONObject.NULL)
                    put("lng", m.lng ?: JSONObject.NULL)
                    put("amount", m.amount ?: JSONObject.NULL)
                    put("remindAt", m.remindAt)
                })
            }
            zip.putNextEntry(ZipEntry("memos.json"))
            zip.write(arr.toString(2).toByteArray())
            zip.closeEntry()

            for (m in memos) {
                val f = m.path?.let { File(it) } ?: continue
                if (!f.exists()) continue
                zip.putNextEntry(ZipEntry("files/" + f.name))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return out
    }

    /** Returns how many memos were added (existing ones are skipped). */
    fun restore(ctx: Context, uri: Uri): Int {
        val memoDir = MemoDb.memoDir(ctx)
        var json: String? = null
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    if (!e.isDirectory) {
                        if (e.name == "memos.json") {
                            val buf = ByteArrayOutputStream()
                            zip.copyTo(buf)
                            json = buf.toString("UTF-8")
                        } else if (e.name.startsWith("files/")) {
                            // keep only the file name (blocks "../" paths)
                            val safe = File(e.name).name
                            if (safe.isNotBlank()) FileOutputStream(File(memoDir, safe)).use { zip.copyTo(it) }
                        }
                    }
                    zip.closeEntry()
                    e = zip.nextEntry
                }
            }
        }
        val text = json ?: throw IllegalArgumentException("Not a Memo Rec backup")
        val db = MemoDb(ctx)
        val arr = JSONArray(text)
        var added = 0
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val type = o.getString("type")
            val createdAt = o.getLong("createdAt")
            if (db.exists(createdAt, type)) continue
            val file = if (o.isNull("file")) null else File(memoDir, File(o.getString("file")).name).absolutePath
            val m = db.insert(
                Memo(
                    type = type,
                    text = o.optString("text"),
                    path = file,
                    createdAt = createdAt,
                    durationMs = o.optLong("durationMs"),
                    tag = o.optString("tag"),
                    lat = if (o.isNull("lat")) null else o.getDouble("lat"),
                    lng = if (o.isNull("lng")) null else o.getDouble("lng"),
                    amount = if (o.isNull("amount")) null else o.getDouble("amount"),
                    remindAt = o.optLong("remindAt")
                )
            )
            Reminders.schedule(ctx, m)
            added++
        }
        return added
    }
}
