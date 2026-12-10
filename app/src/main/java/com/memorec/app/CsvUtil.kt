package com.memorec.app

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Spreadsheet export (opens in Excel / Google Sheets). */
object CsvUtil {

    private fun esc(s: String): String {
        val t = s.replace("\r", " ").replace("\n", " / ")
        return if (t.contains(',') || t.contains('"')) "\"" + t.replace("\"", "\"\"") + "\"" else t
    }

    fun export(ctx: Context, from: Long, label: String, to: Long = Long.MAX_VALUE): File {
        val memos = MemoDb(ctx).since(from).filter { it.createdAt < to }.sortedBy { it.createdAt }
        val dir = File(ctx.cacheDir, "backup").apply { mkdirs() }
        val f = File(dir, "MemoRec-$label.csv")
        val d = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val t = SimpleDateFormat("HH:mm", Locale.US)
        f.bufferedWriter(Charsets.UTF_8).use { w ->
            w.write("﻿") // so Excel reads emoji and Malay text correctly
            w.write("Date,Time,Type,Category,Income (RM),Expense (RM),Wallet,Text,Distance (km),Duration,Latitude,Longitude,Map link\n")
            for (m in memos) {
                val row = listOf(
                    d.format(Date(m.createdAt)),
                    t.format(Date(m.createdAt)),
                    MemoType.label(m.type),
                    m.tag,
                    if (m.flow > 0) String.format(Locale.US, "%.2f", m.amount ?: 0.0) else "",
                    if (m.flow < 0) String.format(Locale.US, "%.2f", m.amount ?: 0.0) else "",
                    m.wallet,
                    m.text,
                    if (m.distanceKm > 0) String.format(Locale.US, "%.2f", m.distanceKm) else "",
                    if (m.durationMs > 0) ShareUtil.formatDuration(m.durationMs) else "",
                    m.lat?.let { String.format(Locale.US, "%.6f", it) } ?: "",
                    m.lng?.let { String.format(Locale.US, "%.6f", it) } ?: "",
                    if (m.lat != null && m.lng != null) LocationHelper.mapsUrl(m.lat, m.lng) else ""
                )
                w.write(row.joinToString(",") { esc(it) })
                w.write("\n")
            }
        }
        return f
    }
}
