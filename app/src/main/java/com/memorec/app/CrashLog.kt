package com.memorec.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves the stack trace of crashes (and caught errors we report) to a file on the phone,
 * so it can be copied / shared for debugging. Nothing is sent anywhere by itself.
 */
object CrashLog {
    private const val MAX = 200_000

    private fun file(c: Context) = File(c.filesDir, "crash_log.txt")
    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun install(app: Context) {
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                write(app, "CRASH in thread ${t.name}", e)
                prefs(app).edit().putBoolean("crash_new", true).commit()
            } catch (_: Throwable) {}
            old?.uncaughtException(t, e)
        }
    }

    /** For errors that are caught but shouldn't be silent. */
    fun report(c: Context, where: String, e: Throwable) {
        try { write(c.applicationContext, "ERROR ($where)", e) } catch (_: Throwable) {}
    }

    private fun write(c: Context, title: String, e: Throwable) {
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        val v = try { c.packageManager.getPackageInfo(c.packageName, 0).versionName } catch (_: Throwable) { "?" }
        val entry = buildString {
            append("===== ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append(" · ").append(title).append('\n')
            append("Memo Rec ").append(v).append(" · Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(") · ")
            append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            append(sw.toString()).append('\n')
        }
        val f = file(c)
        val all = entry + (if (f.exists()) f.readText() else "")
        f.writeText(all.take(MAX))
    }

    fun text(c: Context): String = file(c).let { if (it.exists()) it.readText() else "" }

    fun clear(c: Context) { file(c).delete(); prefs(c).edit().putBoolean("crash_new", false).apply() }

    /** After a crash: offer to see / share the stack trace once. */
    fun checkAfterCrash(a: Activity) {
        if (!prefs(a).getBoolean("crash_new", false)) return
        prefs(a).edit().putBoolean("crash_new", false).apply()
        MaterialAlertDialogBuilder(a)
            .setTitle("Memo Rec closed unexpectedly")
            .setMessage("The error details (stack trace) were saved. Share them so the bug can be fixed?")
            .setPositiveButton("View") { _, _ -> show(a) }
            .setNegativeButton("Later", null)
            .show()
    }

    /** Viewer with Copy / Share / Clear. */
    fun show(a: Activity) {
        val t = text(a)
        if (t.isBlank()) { Toast.makeText(a, "No errors recorded 👍", Toast.LENGTH_SHORT).show(); return }
        val tv = TextView(a).apply {
            text = t.take(30_000); textSize = 11f; setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
            val p = Ui.dp(a, 16); setPadding(p, p, p, p)
        }
        val sv = android.widget.ScrollView(a).apply { addView(tv) }
        MaterialAlertDialogBuilder(a)
            .setTitle("Error log")
            .setView(sv)
            .setPositiveButton("Share") { _, _ ->
                a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Memo Rec error log").putExtra(Intent.EXTRA_TEXT, t.take(90_000)), "Share error log"))
            }
            .setNeutralButton("Copy") { _, _ ->
                val cm = a.getSystemService(android.content.ClipboardManager::class.java)
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Memo Rec error log", t.take(90_000)))
                Toast.makeText(a, "Copied", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Clear") { _, _ -> clear(a); Toast.makeText(a, "Cleared", Toast.LENGTH_SHORT).show() }
            .show()
    }
}
